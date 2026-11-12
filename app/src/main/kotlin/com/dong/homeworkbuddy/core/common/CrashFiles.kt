package com.dong.homeworkbuddy.core.common

import kotlinx.coroutines.CancellationException
import java.io.File
import java.time.Instant
import java.time.format.DateTimeParseException

/**
 * Crash reports without any crash library.
 *
 * - [CrashFileHandler] writes one small file per crash in `filesDir/crash/`, then calls the old
 *   handler (so Android still shows "app stopped" and kills the process).
 * - At the next start, [importCrashFiles] records each file with [ErrorReporter] (kind CRASH) and
 *   deletes it. The record then goes to the server with the next sync.
 * - The file has the exception class name and the time, nothing else. Why: the message and the stack
 *   trace can hold child text (for example a question in an error message).
 *
 * File format (UTF-8, 2 lines): `<exception class name>\n<crash time, ISO-8601 UTC>`.
 */
object CrashFiles {
    const val DIR_NAME = "crash"
    const val PREFIX = "crash-"
    const val SUFFIX = ".txt"

    /** `filesDir/crash`. */
    fun dir(filesDir: File): File = File(filesDir, DIR_NAME)

    /** At most this many characters of a class name. A real name is much shorter. */
    internal const val MAX_NAME_LENGTH = 200

    /** Reads only the start of a file: a crash file is about 100 bytes. */
    internal const val MAX_FILE_CHARS = 1_000

    /** Writes one crash file. Returns the file. Throws on a disk error (the handler catches it). */
    internal fun write(dir: File, error: Throwable, at: Instant, uniqueId: String): File {
        dir.mkdirs()
        val file = File(dir, "$PREFIX${at.toEpochMilli()}-$uniqueId$SUFFIX")
        file.writeText("${error.javaClass.name.take(MAX_NAME_LENGTH)}\n$at\n", Charsets.UTF_8)
        return file
    }
}

/**
 * Writes a crash file, then calls [previous]. Install it once, early in `Application.onCreate`:
 * `CrashFileHandler.install(CrashFiles.dir(filesDir))`.
 *
 * It never throws by itself: a failed write is dropped, and [previous] is always called.
 */
class CrashFileHandler(
    private val dir: File,
    private val previous: Thread.UncaughtExceptionHandler?,
    private val now: () -> Instant = Instant::now,
) : Thread.UncaughtExceptionHandler {
    override fun uncaughtException(thread: Thread, error: Throwable) {
        try {
            // Thread id + nano time: two threads that crash in the same millisecond get two files.
            CrashFiles.write(dir, error, now(), "${thread.id}-${System.nanoTime()}")
        } catch (_: Throwable) {
            // The disk is full or the app is in a bad state. Nothing more we can do safely.
        }
        previous?.uncaughtException(thread, error)
    }

    companion object {
        /** Sets this handler as the default handler. It keeps the old one and calls it after the write. */
        fun install(dir: File): CrashFileHandler {
            val handler = CrashFileHandler(dir, Thread.getDefaultUncaughtExceptionHandler())
            Thread.setDefaultUncaughtExceptionHandler(handler)
            return handler
        }
    }
}

/**
 * Records every crash file in [dir] with [reporter] (kind CRASH, detail "<class name> <time>"), then
 * deletes it. Returns how many files were recorded. Call it once at app start, off the main thread.
 *
 * - A file that cannot be read, or has a wrong format, is recorded as "unknown" and deleted.
 * - When [reporter] throws (it should not), that file stays for the next start, and the import stops.
 * - It never throws (except coroutine cancellation).
 */
suspend fun importCrashFiles(dir: File, reporter: ErrorReporter): Int {
    val files = dir.listFiles { file ->
        file.isFile && file.name.startsWith(CrashFiles.PREFIX) && file.name.endsWith(CrashFiles.SUFFIX)
    }.orEmpty().sortedBy { it.name }
    var recorded = 0
    for (file in files) {
        val detail = crashDetail(file)
        try {
            reporter.record(AppEventKind.CRASH, detail, null)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return recorded
        }
        recorded += 1
        file.delete()
    }
    return recorded
}

/** "<class name> <time>" from a crash file, or "unknown" parts when the file is broken. */
private fun crashDetail(file: File): String {
    val lines = try {
        file.reader(Charsets.UTF_8).use { reader ->
            val buffer = CharArray(CrashFiles.MAX_FILE_CHARS)
            val count = reader.read(buffer).coerceAtLeast(0)
            String(buffer, 0, count).lines()
        }
    } catch (_: Exception) {
        emptyList()
    }
    val name = lines.getOrNull(0)?.trim()?.takeIf(::isClassName)?.take(CrashFiles.MAX_NAME_LENGTH) ?: UNKNOWN
    val time = lines.getOrNull(1)?.trim()?.let(::parseInstant)?.toString() ?: UNKNOWN
    return "$name $time"
}

private const val UNKNOWN = "unknown"

/** Only a Java class name (letters, digits, `.`, `$`, `_`), so a broken file cannot put other text in the event. */
private fun isClassName(text: String): Boolean =
    text.isNotEmpty() && text.all { it.isLetterOrDigit() || it == '.' || it == '$' || it == '_' }

private fun parseInstant(text: String): Instant? = try {
    Instant.parse(text)
} catch (_: DateTimeParseException) {
    null
}
