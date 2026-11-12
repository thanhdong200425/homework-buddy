package com.dong.homeworkbuddy.core.ai

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import androidx.exifinterface.media.ExifInterface
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException

/**
 * Makes a camera photo small enough for Claude, without losing more detail than needed.
 * - Claude resizes any image above [MAX_EDGE] px or [MAX_VISUAL_TOKENS] visual tokens.
 *   We resize on the tablet first, so we control the quality and upload fewer bytes.
 * - The tablet uploads the JPEG to our server (R2). The server gives Claude a short-lived URL to it.
 * - The size math is in [ImageMath] (no Android code), so JVM unit tests can run it.
 */
object ImagePreparer {
    const val MAX_EDGE = 2576
    const val MAX_VISUAL_TOKENS = 4784
    const val JPEG_QUALITY = 85

    /** Visual tokens for a w × h image: one token per 28 × 28 px cell. */
    fun visualTokens(w: Int, h: Int): Int = ImageMath.visualTokens(w, h)

    /**
     * The biggest size with the same aspect ratio (rounded to whole px) where the long edge is at most
     * [MAX_EDGE] and the image uses at most [MAX_VISUAL_TOKENS]. Never bigger than the input.
     */
    fun targetSize(w: Int, h: Int): Pair<Int, Int> = ImageMath.targetSize(w, h)

    /**
     * Reads a photo file, turns it upright (EXIF orientation), resizes it to [targetSize]
     * and encodes it as JPEG [JPEG_QUALITY].
     * - [PreparedImage.photoId] comes from [photoIdOf]: the file name without ".jpg".
     * - Slow (decodes a 13 MP photo). Call it on a background dispatcher.
     * - Throws [IOException] if the file is not an image that Android can decode.
     *   The caller turns this into an `AppResult.Error`.
     */
    fun prepare(file: File): PreparedImage {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        val rawW = bounds.outWidth
        val rawH = bounds.outHeight
        if (rawW <= 0 || rawH <= 0) throw IOException("Cannot read the image size of ${file.name}")

        val orientation = readOrientation(file)
        // For 90° and 270° turns, the upright image has width and height swapped.
        val swap = orientation in SWAPPED_ORIENTATIONS
        val (outW, outH) = targetSize(if (swap) rawH else rawW, if (swap) rawW else rawH)

        // inSampleSize lets the decoder skip pixels, so a very big photo never sits fully in memory.
        // The sample is a power of 2 and keeps the decoded image at least as big as the target.
        val sample = ImageMath.sampleSize(
            srcW = rawW,
            srcH = rawH,
            dstW = if (swap) outH else outW,
            dstH = if (swap) outW else outH,
        )
        val decodeOptions = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val decoded = BitmapFactory.decodeFile(file.path, decodeOptions)
            ?: throw IOException("Cannot decode ${file.name}")

        // Rotate and scale in one step, so only two bitmaps exist at the same time.
        val output = try {
            drawUpright(decoded, orientation, outW, outH)
        } finally {
            decoded.recycle()
        }

        try {
            val bytes = ByteArrayOutputStream().use { out ->
                if (!output.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, out)) {
                    throw IOException("Cannot encode ${file.name} as JPEG")
                }
                out.toByteArray()
            }
            return PreparedImage(photoId = photoIdOf(file), jpeg = bytes, width = outW, height = outH)
        } finally {
            output.recycle()
        }
    }

    /**
     * The id of a photo file: its name without the extension.
     * The repositories save photos as `<photoId>.jpg`, so this is the id of the Room row too.
     */
    fun photoIdOf(file: File): String = file.nameWithoutExtension

    private val SWAPPED_ORIENTATIONS = setOf(
        ExifInterface.ORIENTATION_ROTATE_90,
        ExifInterface.ORIENTATION_ROTATE_270,
        ExifInterface.ORIENTATION_TRANSPOSE,
        ExifInterface.ORIENTATION_TRANSVERSE,
    )

    /** A photo without readable EXIF data is treated as already upright. */
    private fun readOrientation(file: File): Int = try {
        ExifInterface(file).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
    } catch (_: IOException) {
        ExifInterface.ORIENTATION_NORMAL
    }

    /** Draws [src] upright into a new bitmap of exactly [outW] × [outH] px. */
    private fun drawUpright(src: Bitmap, orientation: Int, outW: Int, outH: Int): Bitmap {
        val matrix = orientationMatrix(orientation)
        // After the turn, the image can sit at negative coordinates. Move it back to (0, 0), then scale.
        val turned = RectF(0f, 0f, src.width.toFloat(), src.height.toFloat())
        matrix.mapRect(turned)
        matrix.postTranslate(-turned.left, -turned.top)
        matrix.postScale(outW / turned.width(), outH / turned.height())

        val out = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        // JPEG has no transparency. White is a better background than black for a page.
        canvas.drawColor(Color.WHITE)
        // Bilinear filter. It is good enough because inSampleSize keeps the scale factor below 2.
        canvas.drawBitmap(src, matrix, Paint(Paint.FILTER_BITMAP_FLAG))
        return out
    }

    /** The turn and flip that make the raw pixels upright, for each EXIF orientation value. */
    private fun orientationMatrix(orientation: Int): Matrix = Matrix().apply {
        when (orientation) {
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> setScale(-1f, 1f)

            ExifInterface.ORIENTATION_ROTATE_180 -> setRotate(180f)

            ExifInterface.ORIENTATION_FLIP_VERTICAL -> setScale(1f, -1f)

            ExifInterface.ORIENTATION_TRANSPOSE -> {
                setRotate(90f)
                postScale(-1f, 1f)
            }

            ExifInterface.ORIENTATION_ROTATE_90 -> setRotate(90f)

            ExifInterface.ORIENTATION_TRANSVERSE -> {
                setRotate(-90f)
                postScale(-1f, 1f)
            }

            ExifInterface.ORIENTATION_ROTATE_270 -> setRotate(-90f)

            else -> Unit
        }
    }
}

/** Size math for [ImagePreparer]. Plain Kotlin only, so it runs in JVM unit tests. */
internal object ImageMath {
    private const val CELL_PX = 28

    fun visualTokens(w: Int, h: Int): Int = ceilDiv(w, CELL_PX) * ceilDiv(h, CELL_PX)

    fun targetSize(w: Int, h: Int): Pair<Int, Int> {
        require(w > 0 && h > 0) { "Image size must be positive, got ${w}x$h" }
        val long = maxOf(w, h)
        val short = minOf(w, h)
        // Try every long edge from the biggest allowed one down, and take the first that fits.
        // The short edge only grows with the long edge, so the first fit is the biggest fit.
        // At most MAX_EDGE steps of integer math, so a binary search is not worth the extra code.
        // A long edge of 1 px always fits, so first() always finds a value.
        val outLong = (minOf(long, ImagePreparer.MAX_EDGE) downTo 1).first { candidate ->
            visualTokens(candidate, shortEdgeFor(candidate, long, short)) <= ImagePreparer.MAX_VISUAL_TOKENS
        }
        val outShort = shortEdgeFor(outLong, long, short)
        return if (w >= h) outLong to outShort else outShort to outLong
    }

    /**
     * The biggest power of 2 that the decoder can skip, while the decoded image stays at least
     * [dstW] × [dstH] px. Both sizes are in the raw (not rotated) orientation.
     */
    fun sampleSize(srcW: Int, srcH: Int, dstW: Int, dstH: Int): Int {
        require(dstW > 0 && dstH > 0) { "Target size must be positive, got ${dstW}x$dstH" }
        var sample = 1
        while (sample <= Int.MAX_VALUE / 4 && srcW / (sample * 2) >= dstW && srcH / (sample * 2) >= dstH) {
            sample *= 2
        }
        return sample
    }

    /** The short edge that keeps the aspect ratio for this long edge, rounded to the nearest px. */
    private fun shortEdgeFor(longEdge: Int, originalLong: Int, originalShort: Int): Int {
        val rounded = (longEdge.toLong() * originalShort + originalLong / 2) / originalLong
        return rounded.toInt().coerceAtLeast(1)
    }

    private fun ceilDiv(a: Int, b: Int): Int = (a + b - 1) / b
}
