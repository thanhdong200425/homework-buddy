package com.dong.homeworkbuddy.feature.character.owl

import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/** A 2D affine transform, like SVG `matrix(a b c d e f)`: x' = a·x + c·y + e, y' = b·x + d·y + f. */
internal data class Affine(val a: Float, val b: Float, val c: Float, val d: Float, val e: Float, val f: Float) {
    operator fun times(o: Affine) = Affine(
        a = a * o.a + c * o.b,
        b = b * o.a + d * o.b,
        c = a * o.c + c * o.d,
        d = b * o.c + d * o.d,
        e = a * o.e + c * o.f + e,
        f = b * o.e + d * o.f + f,
    )

    fun mapX(x: Float, y: Float) = a * x + c * y + e

    fun mapY(x: Float, y: Float) = b * x + d * y + f

    /** How much this transform scales lengths (on average). */
    fun lengthScale(): Float = sqrt(abs(a * d - b * c))

    fun svg(): String = String.format(Locale.US, "matrix(%.4f %.4f %.4f %.4f %.3f %.3f)", a, b, c, d, e, f)

    companion object {
        val IDENTITY = Affine(1f, 0f, 0f, 1f, 0f, 0f)

        fun translate(dx: Float, dy: Float) = Affine(1f, 0f, 0f, 1f, dx, dy)

        fun scale(sx: Float, sy: Float) = Affine(sx, 0f, 0f, sy, 0f, 0f)

        fun rotate(degrees: Float): Affine {
            val r = degrees * PI.toFloat() / 180f
            return Affine(cos(r), sin(r), -sin(r), cos(r), 0f, 0f)
        }
    }
}

/** An [OwlCanvas] that only keeps track of the current transform. */
internal abstract class MatrixCanvas(start: Affine = Affine.IDENTITY) : OwlCanvas {
    protected var matrix = start
    private val stack = ArrayDeque<Affine>()

    override fun save() = stack.addLast(matrix)

    override fun restore() {
        matrix = stack.removeLast()
    }

    override fun translate(dx: Float, dy: Float) {
        matrix *= Affine.translate(dx, dy)
    }

    override fun rotate(degrees: Float, px: Float, py: Float) {
        matrix = matrix * Affine.translate(px, py) * Affine.rotate(degrees) * Affine.translate(-px, -py)
    }

    override fun scale(sx: Float, sy: Float, px: Float, py: Float) {
        matrix = matrix * Affine.translate(px, py) * Affine.scale(sx, sy) * Affine.translate(-px, -py)
    }

    val depth: Int get() = stack.size
}

/** All points of a path, control points too. A curve always stays inside its control points. */
internal fun OwlPath.points(): List<Pair<Float, Float>> = commands.flatMap { c ->
    when (c) {
        is PathCommand.MoveTo -> listOf(c.x to c.y)
        is PathCommand.LineTo -> listOf(c.x to c.y)
        is PathCommand.QuadTo -> listOf(c.x1 to c.y1, c.x to c.y)
        is PathCommand.CubicTo -> listOf(c.x1 to c.y1, c.x2 to c.y2, c.x to c.y)
        PathCommand.Close -> emptyList()
    }
}

/** Finds the box around everything that is drawn and can be seen (alpha above 0.01). */
internal class BoundsCanvas : MatrixCanvas() {
    var minX = Float.MAX_VALUE
        private set
    var minY = Float.MAX_VALUE
        private set
    var maxX = -Float.MAX_VALUE
        private set
    var maxY = -Float.MAX_VALUE
        private set

    /** Colors of everything that was drawn and can be seen. */
    val colors = mutableListOf<Long>()

    private fun add(x: Float, y: Float, pad: Float = 0f) {
        val sx = matrix.mapX(x, y)
        val sy = matrix.mapY(x, y)
        minX = min(minX, sx - pad)
        minY = min(minY, sy - pad)
        maxX = max(maxX, sx + pad)
        maxY = max(maxY, sy + pad)
    }

    override fun oval(cx: Float, cy: Float, rx: Float, ry: Float, color: Long, alpha: Float) {
        if (alpha <= 0.01f || rx <= 0f || ry <= 0f) return
        colors += color
        for (k in 0 until 48) {
            val angle = 2 * PI * k / 48
            add(cx + rx * cos(angle).toFloat(), cy + ry * sin(angle).toFloat())
        }
    }

    override fun fill(path: OwlPath, color: Long, alpha: Float) {
        if (alpha <= 0.01f) return
        colors += color
        path.points().forEach { (x, y) -> add(x, y) }
    }

    override fun stroke(path: OwlPath, color: Long, width: Float, alpha: Float) {
        if (alpha <= 0.01f) return
        colors += color
        val pad = width / 2f * matrix.lengthScale()
        path.points().forEach { (x, y) -> add(x, y, pad) }
    }
}

/** Writes SVG elements, so a person can look at the owl without a device. */
internal class SvgCanvas(start: Affine) : MatrixCanvas(start) {
    val out = StringBuilder()

    override fun oval(cx: Float, cy: Float, rx: Float, ry: Float, color: Long, alpha: Float) {
        if (rx <= 0f || ry <= 0f) return
        out.append(
            String.format(
                Locale.US,
                "<ellipse cx=\"%.3f\" cy=\"%.3f\" rx=\"%.3f\" ry=\"%.3f\" transform=\"%s\" fill=\"%s\" " +
                    "fill-opacity=\"%.3f\"/>\n",
                cx, cy, rx, ry, matrix.svg(), hex(color), opacity(color, alpha),
            ),
        )
    }

    override fun fill(path: OwlPath, color: Long, alpha: Float) {
        out.append(
            "<path d=\"${path.svgData()}\" transform=\"${matrix.svg()}\" fill=\"${hex(color)}\" " +
                "fill-opacity=\"${fmt(opacity(color, alpha))}\"/>\n",
        )
    }

    override fun stroke(path: OwlPath, color: Long, width: Float, alpha: Float) {
        out.append(
            "<path d=\"${path.svgData()}\" transform=\"${matrix.svg()}\" fill=\"none\" stroke=\"${hex(color)}\" " +
                "stroke-width=\"${fmt(width)}\" stroke-linecap=\"round\" stroke-linejoin=\"round\" " +
                "stroke-opacity=\"${fmt(opacity(color, alpha))}\"/>\n",
        )
    }

    private fun hex(color: Long) = String.format(Locale.US, "#%06X", color and 0xFFFFFF)

    private fun opacity(color: Long, alpha: Float) = ((color shr 24) and 0xFF) / 255f * alpha.coerceIn(0f, 1f)
}

private fun fmt(v: Float) = String.format(Locale.US, "%.3f", v)

internal fun OwlPath.svgData(): String = commands.joinToString(" ") { c ->
    when (c) {
        is PathCommand.MoveTo -> "M ${fmt(c.x)} ${fmt(c.y)}"
        is PathCommand.LineTo -> "L ${fmt(c.x)} ${fmt(c.y)}"
        is PathCommand.QuadTo -> "Q ${fmt(c.x1)} ${fmt(c.y1)} ${fmt(c.x)} ${fmt(c.y)}"
        is PathCommand.CubicTo -> "C ${fmt(c.x1)} ${fmt(c.y1)} ${fmt(c.x2)} ${fmt(c.y2)} ${fmt(c.x)} ${fmt(c.y)}"
        PathCommand.Close -> "Z"
    }
}
