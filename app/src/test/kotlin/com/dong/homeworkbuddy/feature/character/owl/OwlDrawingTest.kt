package com.dong.homeworkbuddy.feature.character.owl

import com.dong.homeworkbuddy.feature.character.Mood
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class OwlDrawingTest {
    private fun drawBounds(pose: OwlPose): BoundsCanvas = BoundsCanvas().also { drawOwl(it, pose) }

    private fun assertInsideBox(pose: OwlPose, what: String) {
        val b = drawBounds(pose)
        val margin = 0.5f
        val inside = b.minX >= margin && b.minY >= margin &&
            b.maxX <= OWL_BOX - margin && b.maxY <= OWL_BOX - margin
        assertTrue("$what: x ${b.minX}..${b.maxX}, y ${b.minY}..${b.maxY}", inside)
    }

    @Test
    fun parseReadsAllCommands() {
        val path = OwlPath.parse("M 0 -1 L 2.5 3 Q 1 2 3 4 C 1 2 3 4 5 6 Z")
        assertEquals(
            listOf(
                PathCommand.MoveTo(0f, -1f),
                PathCommand.LineTo(2.5f, 3f),
                PathCommand.QuadTo(1f, 2f, 3f, 4f),
                PathCommand.CubicTo(1f, 2f, 3f, 4f, 5f, 6f),
                PathCommand.Close,
            ),
            path.commands,
        )
    }

    @Test(expected = IllegalStateException::class)
    fun parseRejectsUnknownCommand() {
        OwlPath.parse("M 0 0 H 10")
    }

    @Test
    fun owlStaysInsideTheBoxInEveryMood() {
        for (mood in Mood.entries) {
            assertInsideBox(OwlPoses.still(mood), "still $mood")
            var t = 0f
            while (t < LOOP_SECONDS) {
                assertInsideBox(OwlPoses.at(mood, t), "$mood at $t s")
                t += 0.01f
            }
        }
    }

    @Test
    fun owlStaysInsideTheBoxWhileBlending() {
        val times = listOf(0f, 0.3f, 0.48f, 1.2f, 3.08f)
        for (from in Mood.entries) {
            for (to in Mood.entries) {
                for (t in times) {
                    for (f in listOf(0.25f, 0.5f, 0.75f)) {
                        val pose = lerp(OwlPoses.at(from, t), OwlPoses.at(to, t), f)
                        assertInsideBox(pose, "$from → $to at $t s, blend $f")
                    }
                }
            }
        }
    }

    @Test
    fun drawingRestoresEverySave() {
        for (mood in Mood.entries) {
            val canvas = BoundsCanvas()
            drawOwl(canvas, OwlPoses.still(mood))
            assertEquals("$mood", 0, canvas.depth)
        }
    }

    @Test
    fun eachMoodDrawsItsExtras() {
        fun colors(mood: Mood) = drawBounds(OwlPoses.still(mood)).colors

        val idle = colors(Mood.IDLE)
        assertFalse(OwlColors.SPARKLE_GOLD in idle)
        assertFalse(OwlColors.DOT in idle)
        assertFalse(OwlColors.HEART in idle)

        assertTrue(OwlColors.SPARKLE_GOLD in colors(Mood.CHEER))
        assertTrue(OwlColors.MOUTH in colors(Mood.CHEER))
        assertEquals(3, colors(Mood.THINK).count { it == OwlColors.DOT })
        assertTrue(OwlColors.HEART in colors(Mood.ENCOURAGE))
        // Happy eyes are arcs: no pupils.
        assertFalse(OwlColors.PUPIL in colors(Mood.HAPPY))
        assertTrue(OwlColors.PUPIL in idle)
    }

    @Test
    fun thinkDotsAreDrawnOneByOne() {
        fun dotCount(t: Float) = drawBounds(OwlPoses.at(Mood.THINK, t)).colors.count { it == OwlColors.DOT }
        assertEquals(0, dotCount(0.05f))
        assertEquals(1, dotCount(0.4f))
        assertEquals(2, dotCount(0.8f))
        assertEquals(3, dotCount(1.3f))
    }

    /**
     * Not a real check: writes `app/build/owl-preview/owl-sheet.svg` with all moods (still poses at two
     * sizes, and frames of each loop). Open it in a browser to look at the owl without a device.
     */
    @Test
    fun writePreviewSheet() {
        val sheet = PreviewSheet()
        sheet.label("Still poses (previews, \"remove animations\")")
        sheet.row(cell = 240f) { Mood.entries.map { it.name to OwlPoses.still(it) } }
        sheet.label("Corner size: 168 px = 96 dp on the tablet")
        sheet.row(cell = 168f) { Mood.entries.map { it.name to OwlPoses.still(it) } }
        val frames = mapOf(
            Mood.IDLE to listOf(0f, 0.8f, 1.6f, 3.08f, 4.0f, 6.4f),
            Mood.HAPPY to listOf(0.05f, 0.32f, 0.55f, 0.77f, 1.0f, 1.6f),
            Mood.CHEER to listOf(0.1f, 0.3f, 0.48f, 0.66f, 0.84f, 1.2f),
            Mood.THINK to listOf(0.05f, 0.4f, 0.8f, 1.3f, 2.1f, 3.08f),
            Mood.ENCOURAGE to listOf(0f, 0.2f, 0.4f, 0.6f, 0.9f, 1.5f),
        )
        for ((mood, times) in frames) {
            sheet.label("$mood frames")
            sheet.row(cell = 200f) { times.map { "${it}s" to OwlPoses.at(mood, it) } }
        }
        val file = File("build/owl-preview/owl-sheet.svg")
        file.parentFile?.mkdirs()
        file.writeText(sheet.svg())
        assertTrue(file.length() > 0)
    }
}

/** A simple SVG page: rows of owls with labels, on the app's cream background. */
private class PreviewSheet {
    private val body = StringBuilder()
    private var y = 16f
    private val width = 1300f

    fun label(text: String) {
        body.append("<text x=\"16\" y=\"${y + 22}\" font-family=\"sans-serif\" font-size=\"20\">$text</text>\n")
        y += 34f
    }

    fun row(cell: Float, items: () -> List<Pair<String, OwlPose>>) {
        var x = 16f
        for ((name, pose) in items()) {
            body.append("<rect x=\"$x\" y=\"$y\" width=\"$cell\" height=\"$cell\" fill=\"none\" stroke=\"#EFE6D8\"/>\n")
            val canvas = SvgCanvas(Affine.translate(x, y) * Affine.scale(cell / OWL_BOX, cell / OWL_BOX))
            drawOwl(canvas, pose)
            body.append(canvas.out)
            body.append(
                "<text x=\"${x + 6}\" y=\"${y + cell - 6}\" font-family=\"sans-serif\" font-size=\"14\" " +
                    "fill=\"#4B5263\">$name</text>\n",
            )
            x += cell + 12f
        }
        y += cell + 16f
    }

    fun svg(): String = "<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"$width\" height=\"$y\" " +
        "viewBox=\"0 0 $width $y\">\n<rect width=\"100%\" height=\"100%\" fill=\"#FFF9F0\"/>\n$body</svg>\n"
}
