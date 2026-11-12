package com.dong.homeworkbuddy.feature.character.owl

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import java.util.IdentityHashMap
import kotlin.math.min

/**
 * Draws the owl on a Compose [DrawScope]. Keep one instance per owl (in `remember`):
 * it builds each Compose [Path] only once and then reuses it in every frame.
 */
internal class ComposeOwlCanvas : OwlCanvas {
    private val paths = IdentityHashMap<OwlPath, Path>()
    private val strokes = ArrayList<Stroke>()
    private var scope: DrawScope? = null

    /** Draws [pose] in the biggest square that fits, centered. */
    fun draw(drawScope: DrawScope, pose: OwlPose) {
        val width = drawScope.size.width
        val height = drawScope.size.height
        val side = min(width, height)
        if (side <= 0f) return
        scope = drawScope
        drawScope.withTransform({
            translate((width - side) / 2f, (height - side) / 2f)
            scale(side / OWL_BOX, side / OWL_BOX, Offset.Zero)
        }) {
            drawOwl(this@ComposeOwlCanvas, pose)
        }
        scope = null
    }

    private val s: DrawScope get() = checkNotNull(scope) { "Use draw() to draw the owl" }

    override fun save() = s.drawContext.canvas.save()

    override fun restore() = s.drawContext.canvas.restore()

    override fun translate(dx: Float, dy: Float) = s.drawContext.transform.translate(dx, dy)

    override fun rotate(degrees: Float, px: Float, py: Float) = s.drawContext.transform.rotate(degrees, Offset(px, py))

    override fun scale(sx: Float, sy: Float, px: Float, py: Float) =
        s.drawContext.transform.scale(sx, sy, Offset(px, py))

    override fun oval(cx: Float, cy: Float, rx: Float, ry: Float, color: Long, alpha: Float) =
        s.drawOval(Color(color), Offset(cx - rx, cy - ry), Size(2f * rx, 2f * ry), alpha = alpha)

    override fun fill(path: OwlPath, color: Long, alpha: Float) = s.drawPath(composePath(path), Color(color), alpha)

    override fun stroke(path: OwlPath, color: Long, width: Float, alpha: Float) =
        s.drawPath(composePath(path), Color(color), alpha, style = strokeOf(width))

    private fun composePath(path: OwlPath): Path = paths.getOrPut(path) {
        Path().apply {
            for (c in path.commands) {
                when (c) {
                    is PathCommand.MoveTo -> moveTo(c.x, c.y)
                    is PathCommand.LineTo -> lineTo(c.x, c.y)
                    is PathCommand.QuadTo -> quadraticTo(c.x1, c.y1, c.x, c.y)
                    is PathCommand.CubicTo -> cubicTo(c.x1, c.y1, c.x2, c.y2, c.x, c.y)
                    PathCommand.Close -> close()
                }
            }
        }
    }

    // Only a few widths are used, so a short list is enough (and a Float map key would box).
    private fun strokeOf(width: Float): Stroke {
        for (i in strokes.indices) {
            if (strokes[i].width == width) return strokes[i]
        }
        return Stroke(width = width, cap = StrokeCap.Round, join = StrokeJoin.Round).also { strokes += it }
    }
}
