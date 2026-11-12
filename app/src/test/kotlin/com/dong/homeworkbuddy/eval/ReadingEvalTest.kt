package com.dong.homeworkbuddy.eval

import com.dong.homeworkbuddy.core.ai.AiEffort
import com.dong.homeworkbuddy.core.ai.ClaudeClient
import com.dong.homeworkbuddy.core.ai.HomeworkAi
import com.dong.homeworkbuddy.core.ai.ImageMath
import com.dong.homeworkbuddy.core.ai.InMemoryAiCallLogger
import com.dong.homeworkbuddy.core.ai.PreparedImage
import com.dong.homeworkbuddy.core.ai.PromptSource
import com.dong.homeworkbuddy.core.ai.ReadResult
import com.dong.homeworkbuddy.core.ai.createAnthropicClient
import com.dong.homeworkbuddy.core.common.AppResult
import kotlinx.coroutines.runBlocking
import org.junit.Test
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Base64
import javax.imageio.IIOImage
import javax.imageio.ImageIO
import javax.imageio.ImageWriteParam

/**
 * M0.4: runs the app's real read prompt on test photos with the real Claude API,
 * and writes one result file per photo in the format of `scoring/score.py`.
 *
 * It does nothing without CLAUDE_EVAL_KEY, so normal test runs never call the API.
 *
 * ```
 * CLAUDE_EVAL_KEY=sk-ant-... CLAUDE_EVAL_EFFORT=LOW \
 *   ./gradlew :app:testDebugUnitTest --tests '*ReadingEvalTest' --rerun
 * python3 -I ~/MyApps/homework-checker-test/scoring/score.py \
 *   --labels ~/MyApps/homework-checker-test/dataset/labels.json \
 *   --results ~/MyApps/homework-checker-test/results/app-v1-LOW --name "app v1 LOW"
 * ```
 *
 * Env: CLAUDE_EVAL_IMAGES (a folder, default the dataset folder), CLAUDE_EVAL_OUT (default
 * results/app-v1-<effort>), CLAUDE_EVAL_GRADE (default 4).
 */
class ReadingEvalTest {
    @Test
    fun readAll() {
        val key = System.getenv("CLAUDE_EVAL_KEY")?.takeIf { it.isNotBlank() } ?: return
        val effort = AiEffort.valueOf(System.getenv("CLAUDE_EVAL_EFFORT") ?: "LOW")
        val home = System.getProperty("user.home")
        val testRoot = File(home, "MyApps/homework-checker-test")
        val imageDir = File(System.getenv("CLAUDE_EVAL_IMAGES") ?: File(testRoot, "dataset").path)
        val outDir = File(System.getenv("CLAUDE_EVAL_OUT") ?: File(testRoot, "results/app-v1-${effort.name}").path)
        val grade = (System.getenv("CLAUDE_EVAL_GRADE") ?: "4").toInt()
        outDir.mkdirs()

        val logger = InMemoryAiCallLogger()
        val client = createAnthropicClient(key)
        val ai = HomeworkAi(
            ai = ClaudeClient(client, logger),
            prompts = PromptSource { File("src/main/assets/prompts/$it.md").readText() },
            readEffort = effort,
        )
        val images = imageDir.listFiles { f -> f.extension.lowercase() in setOf("jpg", "jpeg", "png") }
            .orEmpty().sortedBy { it.name }

        runBlocking {
            for (file in images) {
                val result = ai.read(taskImages = emptyList(), answerImages = listOf(prepare(file)), grade = grade)
                File(outDir, file.nameWithoutExtension + ".txt").writeText(toScoreFormat(result))
                val log = logger.records.last()
                println(
                    "${file.name}: ${result::class.simpleName}, in ${log.inputTokens}, out ${log.outputTokens}, ${log.durationMs} ms",
                )
            }
        }
        val records = logger.records
        println(
            "TOTAL ${records.size} calls, cost ${records.sumOf { it.costMicroUsd }} micro-USD, " +
                "output tokens ${records.sumOf { it.outputTokens }}",
        )
        client.close()
    }

    /** "CHỮ:" = everything the child wrote (answer lines; the passage too, for plain text photos). */
    private fun toScoreFormat(result: AppResult<ReadResult>): String = when (result) {
        is AppResult.Error -> "CHỮ:\n\nCHỖ KHÔNG CHẮC:\n- lỗi: ${result.error}\n"

        is AppResult.Ok -> {
            val read = result.value
            val lines = buildList {
                if (read.passageText.isNotBlank()) add(read.passageText)
                read.questions.forEach { addAll(it.answerLines) }
            }
            val unsure = read.questions.flatMap { it.unsure }
            "CHỮ:\n" + lines.joinToString("\n") + "\n\nCHỖ KHÔNG CHẮC:\n" +
                (if (unsure.isEmpty()) "- không có" else unsure.joinToString("\n") { "- $it" }) + "\n"
        }
    }

    /** JVM version of ImagePreparer.prepare: same size rule, JPEG quality 85. No EXIF rotation. */
    private fun prepare(file: File): PreparedImage {
        val source = ImageIO.read(file) ?: error("Cannot read ${file.name}")
        val (w, h) = ImageMath.targetSize(source.width, source.height)
        val scaled = BufferedImage(w, h, BufferedImage.TYPE_INT_RGB)
        scaled.createGraphics().apply {
            setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR)
            drawImage(source, 0, 0, w, h, null)
            dispose()
        }
        val bytes = ByteArrayOutputStream().use { out ->
            val writer = ImageIO.getImageWritersByFormatName("jpg").next()
            ImageIO.createImageOutputStream(out).use { ios ->
                writer.output = ios
                val params = writer.defaultWriteParam.apply {
                    compressionMode = ImageWriteParam.MODE_EXPLICIT
                    compressionQuality = 0.85f
                }
                writer.write(null, IIOImage(scaled, null, null), params)
                writer.dispose()
            }
            out.toByteArray()
        }
        return PreparedImage(Base64.getEncoder().encodeToString(bytes), w, h)
    }
}
