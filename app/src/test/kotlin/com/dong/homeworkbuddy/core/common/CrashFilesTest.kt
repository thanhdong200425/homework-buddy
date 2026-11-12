package com.dong.homeworkbuddy.core.common

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.Instant

class CrashFilesTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val at = Instant.parse("2026-11-12T03:04:05Z")
    private val previousCalls = mutableListOf<Pair<Thread, Throwable>>()
    private val previous = Thread.UncaughtExceptionHandler { thread, error -> previousCalls += thread to error }
    private val reporter = RecordingErrorReporter()

    private fun crashDir(): File = CrashFiles.dir(temp.root)

    private fun crashFiles(): List<File> = crashDir().listFiles().orEmpty().sortedBy { it.name }

    @Test
    fun handlerWritesClassNameAndTimeOnlyThenCallsThePreviousHandler() {
        val handler = CrashFileHandler(crashDir(), previous, now = { at })
        val error = IllegalStateException("Bé Na viết: 27 + 18 = 35")

        handler.uncaughtException(Thread.currentThread(), error)

        val file = crashFiles().single()
        assertTrue(file.name, file.name.startsWith("crash-${at.toEpochMilli()}-") && file.name.endsWith(".txt"))
        assertEquals("java.lang.IllegalStateException\n2026-11-12T03:04:05Z\n", file.readText())
        assertEquals(listOf(Thread.currentThread() to error), previousCalls)
    }

    @Test
    fun twoCrashesInTheSameMillisecondMakeTwoFiles() {
        val handler = CrashFileHandler(crashDir(), previous, now = { at })

        handler.uncaughtException(Thread.currentThread(), IllegalStateException())
        handler.uncaughtException(Thread.currentThread(), IllegalArgumentException())

        assertEquals(2, crashFiles().size)
    }

    @Test
    fun handlerCallsThePreviousHandlerWhenTheWriteFails() {
        // A file where the folder should be: mkdirs and the write fail.
        val blocked = temp.newFile("crash")
        val handler = CrashFileHandler(blocked, previous, now = { at })
        val error = OutOfMemoryError()

        handler.uncaughtException(Thread.currentThread(), error)

        assertSame(error, previousCalls.single().second)
    }

    @Test
    fun handlerWithoutPreviousHandlerDoesNotThrow() {
        CrashFileHandler(crashDir(), previous = null, now = { at }).uncaughtException(Thread.currentThread(), Error())

        assertEquals(1, crashFiles().size)
    }

    @Test
    fun installKeepsTheOldDefaultHandler() {
        val old = Thread.getDefaultUncaughtExceptionHandler()
        try {
            Thread.setDefaultUncaughtExceptionHandler(previous)

            val installed = CrashFileHandler.install(crashDir())

            assertSame(installed, Thread.getDefaultUncaughtExceptionHandler())
            installed.uncaughtException(Thread.currentThread(), IllegalStateException())
            assertEquals(1, previousCalls.size)
            assertEquals(1, crashFiles().size)
        } finally {
            Thread.setDefaultUncaughtExceptionHandler(old)
        }
    }

    @Test
    fun importRecordsEachCrashAndDeletesTheFiles() = runTest {
        val handler = CrashFileHandler(crashDir(), previous, now = { at })
        handler.uncaughtException(Thread.currentThread(), IllegalStateException("child text"))
        handler.uncaughtException(Thread.currentThread(), NullPointerException())

        val count = importCrashFiles(crashDir(), reporter)

        assertEquals(2, count)
        assertEquals(
            setOf(
                RecordingErrorReporter.Event(
                    AppEventKind.CRASH,
                    "java.lang.IllegalStateException 2026-11-12T03:04:05Z",
                    null,
                ),
                RecordingErrorReporter.Event(
                    AppEventKind.CRASH,
                    "java.lang.NullPointerException 2026-11-12T03:04:05Z",
                    null,
                ),
            ),
            reporter.events.toSet(),
        )
        assertTrue(crashFiles().isEmpty())
    }

    @Test
    fun brokenFileIsRecordedAsUnknownAndDeleted() = runTest {
        crashDir().mkdirs()
        File(crashDir(), "crash-1-x.txt").writeText("Bé Na: 27 + 18\nyesterday\n")
        File(crashDir(), "crash-2-x.txt").writeText("")

        val count = importCrashFiles(crashDir(), reporter)

        assertEquals(2, count)
        assertEquals(listOf("unknown unknown", "unknown unknown"), reporter.events.map { it.detail })
        assertTrue(crashFiles().isEmpty())
    }

    @Test
    fun otherFilesAreNotTouched() = runTest {
        crashDir().mkdirs()
        val other = File(crashDir(), "notes.txt").apply { writeText("x") }

        assertEquals(0, importCrashFiles(crashDir(), reporter))

        assertTrue(other.exists())
        assertTrue(reporter.events.isEmpty())
    }

    @Test
    fun fileStaysWhenTheReporterThrows() = runTest {
        CrashFileHandler(crashDir(), previous, now = { at }).uncaughtException(Thread.currentThread(), Error())
        reporter.error = IllegalStateException("database is closed")

        assertEquals(0, importCrashFiles(crashDir(), reporter))

        assertEquals(1, crashFiles().size)
    }

    @Test
    fun missingFolderImportsNothing() = runTest {
        assertEquals(0, importCrashFiles(File(temp.root, "nothing-here"), reporter))
        assertFalse(File(temp.root, "nothing-here").exists())
    }
}
