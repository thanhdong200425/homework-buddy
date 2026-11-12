package com.dong.homeworkbuddy.feature.character.owl

/** The owl is drawn in a box of this size. The screen code scales the box to the real square. */
internal const val OWL_BOX = 100f

/**
 * The few drawing calls the owl needs. On screen this is a Compose DrawScope ([ComposeOwlCanvas]).
 * Unit tests use other versions: one checks that the owl stays inside the box, one writes SVG files.
 * Colors are ARGB numbers, for example 0xFFC68D55.
 */
internal interface OwlCanvas {
    fun save()

    fun restore()

    fun translate(dx: Float, dy: Float)

    /** Clockwise, in degrees, around (px, py). */
    fun rotate(degrees: Float, px: Float, py: Float)

    fun scale(sx: Float, sy: Float, px: Float, py: Float)

    fun oval(cx: Float, cy: Float, rx: Float, ry: Float, color: Long, alpha: Float = 1f)

    fun fill(path: OwlPath, color: Long, alpha: Float = 1f)

    /** A line along [path] with round ends and round corners. */
    fun stroke(path: OwlPath, color: Long, width: Float, alpha: Float = 1f)
}

/** Runs [block] with its own transforms, then goes back to the transforms from before. */
internal inline fun OwlCanvas.layer(block: () -> Unit) {
    save()
    block()
    restore()
}

/** One command of an [OwlPath], like in SVG path data. All points are absolute. */
internal sealed interface PathCommand {
    data class MoveTo(val x: Float, val y: Float) : PathCommand

    data class LineTo(val x: Float, val y: Float) : PathCommand

    data class QuadTo(val x1: Float, val y1: Float, val x: Float, val y: Float) : PathCommand

    data class CubicTo(val x1: Float, val y1: Float, val x2: Float, val y2: Float, val x: Float, val y: Float) :
        PathCommand

    data object Close : PathCommand
}

/** A fixed shape, made once. The screen code turns it into a Compose Path once and keeps it. */
internal class OwlPath(val commands: List<PathCommand>) {
    companion object {
        private val TOKEN = Regex("[MLQCZ]|-?(?:[0-9]+(?:\\.[0-9]*)?|\\.[0-9]+)")

        /**
         * Reads simple SVG path data, for example "M 0 0 L 10 0 Q 10 10 0 10 Z".
         * Only absolute M, L, Q, C and Z, and every command needs its letter.
         * The shapes are constants in the code, so a wrong string is a programming error.
         */
        fun parse(data: String): OwlPath {
            val tokens = TOKEN.findAll(data).map { it.value }.toList()
            var i = 0
            fun num(): Float = tokens[i++].toFloat()
            val commands = buildList {
                while (i < tokens.size) {
                    when (val letter = tokens[i++]) {
                        "M" -> add(PathCommand.MoveTo(num(), num()))
                        "L" -> add(PathCommand.LineTo(num(), num()))
                        "Q" -> add(PathCommand.QuadTo(num(), num(), num(), num()))
                        "C" -> add(PathCommand.CubicTo(num(), num(), num(), num(), num(), num()))
                        "Z" -> add(PathCommand.Close)
                        else -> error("Unknown path command '$letter' in: $data")
                    }
                }
            }
            return OwlPath(commands)
        }
    }
}
