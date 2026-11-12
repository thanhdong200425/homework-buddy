package com.dong.homeworkbuddy.core.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ImagePreparerTest {
    @Test
    fun visualTokensRoundUpToWholeCells() {
        assertEquals(1, ImagePreparer.visualTokens(1, 1))
        assertEquals(1, ImagePreparer.visualTokens(28, 28))
        assertEquals(4, ImagePreparer.visualTokens(29, 29))
        assertEquals(4_740, ImagePreparer.visualTokens(1659, 2212))
    }

    @Test
    fun portraitPhotoFromTheKnownExample() {
        val size = ImagePreparer.targetSize(3024, 4032)
        assertEquals(1659 to 2212, size)
        assertEquals(4_740, ImagePreparer.visualTokens(size.first, size.second))
        assertTrue(ImagePreparer.visualTokens(size.first, size.second) <= ImagePreparer.MAX_VISUAL_TOKENS)
        assertIsLargestFit(3024, 4032, size)
    }

    @Test
    fun landscapePhotoSwapsTheEdges() {
        val size = ImagePreparer.targetSize(4032, 3024)
        assertEquals(2212 to 1659, size)
        assertIsLargestFit(4032, 3024, size)
    }

    @Test
    fun tabletCameraPhoto() {
        // The 13 MP camera of the Galaxy Tab S10 FE.
        assertEquals(2212 to 1659, ImagePreparer.targetSize(4160, 3120))
        assertIsLargestFit(4160, 3120, ImagePreparer.targetSize(4160, 3120))
        assertEquals(1659 to 2212, ImagePreparer.targetSize(3120, 4160))
        assertIsLargestFit(3120, 4160, ImagePreparer.targetSize(3120, 4160))
    }

    @Test
    fun smallImageIsNotUpscaled() {
        assertEquals(800 to 600, ImagePreparer.targetSize(800, 600))
        assertEquals(1 to 1, ImagePreparer.targetSize(1, 1))
    }

    @Test
    fun veryLongImageRespectsMaxEdge() {
        val size = ImagePreparer.targetSize(1000, 5000)
        assertEquals(515 to ImagePreparer.MAX_EDGE, size)
        assertTrue(ImagePreparer.visualTokens(size.first, size.second) <= ImagePreparer.MAX_VISUAL_TOKENS)
        assertIsLargestFit(1000, 5000, size)
    }

    @Test
    fun squareImageWithinMaxEdgeIsLimitedByTokens() {
        // 2500 × 2500 is below MAX_EDGE but needs 90 × 90 = 8,100 tokens.
        val size = ImagePreparer.targetSize(2500, 2500)
        assertEquals(1932 to 1932, size)
        assertEquals(4_761, ImagePreparer.visualTokens(1932, 1932))
        assertIsLargestFit(2500, 2500, size)
    }

    @Test
    fun manySizesAreTheLargestFit() {
        val sizes = listOf(640 to 480, 3000 to 2000, 4000 to 1000, 1080 to 2400, 6000 to 8000, 2576 to 2576)
        for ((w, h) in sizes) assertIsLargestFit(w, h, ImagePreparer.targetSize(w, h))
    }

    @Test
    fun sampleSizeKeepsTheDecodedImageAtLeastAsBigAsTheTarget() {
        // 13 MP to 1659 × 2212: half size (1560 × 2080) would be too small.
        assertEquals(1, ImageMath.sampleSize(3120, 4160, 1659, 2212))
        // 50 MP to 1659 × 2212: half size (3060 × 4080) is still big enough, a quarter is not.
        assertEquals(2, ImageMath.sampleSize(6120, 8160, 1659, 2212))
        assertEquals(4, ImageMath.sampleSize(8000, 8000, 1932, 1932))
        assertEquals(1, ImageMath.sampleSize(800, 600, 800, 600))
    }

    @Test
    fun photoIdIsTheFileNameWithoutJpg() {
        // The repositories save photos as <photoId>.jpg, so the id is the Room row id too.
        assertEquals(
            "0b6f8c1e-3d2a-4f5b-9c7d-1e2f3a4b5c6d",
            ImagePreparer.photoIdOf(File("/data/files/lessons/l1/0b6f8c1e-3d2a-4f5b-9c7d-1e2f3a4b5c6d.jpg")),
        )
        assertEquals("p1", ImagePreparer.photoIdOf(File("photos/s1/p1.jpg")))
    }

    @Test
    fun preparedImageComparesBytesAndHidesThemInToString() {
        val a = PreparedImage("p1", byteArrayOf(1, 2, 3), 10, 20)
        val same = PreparedImage("p1", byteArrayOf(1, 2, 3), 10, 20)
        val otherBytes = PreparedImage("p1", byteArrayOf(1, 2, 4), 10, 20)

        assertEquals(a, same)
        assertEquals(a.hashCode(), same.hashCode())
        assertNotEquals(a, otherBytes)
        assertNotEquals(a, a.copy(photoId = "p2"))
        assertEquals("PreparedImage(photoId=p1, 3 bytes, 10x20)", a.toString())
    }

    /**
     * Checks that [size] fits all limits, keeps the aspect ratio within 1 px, and that 1 px more on the
     * long edge breaks a limit (too many tokens, more than MAX_EDGE, or bigger than the input).
     */
    private fun assertIsLargestFit(w: Int, h: Int, size: Pair<Int, Int>) {
        val (outW, outH) = size
        val label = "${w}x$h -> ${outW}x$outH"
        assertTrue("fits max edge: $label", maxOf(outW, outH) <= ImagePreparer.MAX_EDGE)
        assertTrue("fits tokens: $label", ImagePreparer.visualTokens(outW, outH) <= ImagePreparer.MAX_VISUAL_TOKENS)
        assertTrue("not upscaled: $label", outW <= w && outH <= h)
        assertEquals("same orientation: $label", w >= h, outW >= outH)
        val long = maxOf(w, h)
        val short = minOf(w, h)
        val outLong = maxOf(outW, outH)
        val exactShort = outLong.toDouble() * short / long
        assertTrue("same aspect ratio: $label", kotlin.math.abs(exactShort - minOf(outW, outH)) <= 1.0)

        val biggerLong = outLong + 1
        val biggerShort = Math.round(biggerLong.toDouble() * short / long).toInt()
        val breaksALimit = biggerLong > ImagePreparer.MAX_EDGE ||
            biggerLong > long ||
            ImagePreparer.visualTokens(biggerLong, biggerShort) > ImagePreparer.MAX_VISUAL_TOKENS
        assertTrue("1 px more must break a limit: $label", breaksALimit)
    }
}
