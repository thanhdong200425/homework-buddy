package com.dong.homeworkbuddy.core.ai

import com.dong.homeworkbuddy.core.common.ErrorReporter
import com.dong.homeworkbuddy.core.common.RecordingErrorReporter
import com.dong.homeworkbuddy.core.remote.Backend
import com.dong.homeworkbuddy.core.remote.FakeBackend
import com.dong.homeworkbuddy.core.remote.FakePhotoUploads
import com.dong.homeworkbuddy.core.remote.PhotoUploads
import com.dong.homeworkbuddy.core.time.AppClock
import com.dong.homeworkbuddy.core.time.FixedAppClock
import java.time.Instant

/**
 * A [HomeworkAi] with fakes, for ViewModel tests. Queue answers on the [FakeBackend]:
 * `backend.enqueue(readJson)` or `backend.enqueue(AppError.Network)`, and check `backend.requests`.
 */
fun testHomeworkAi(
    backend: Backend = FakeBackend(),
    uploads: PhotoUploads = FakePhotoUploads(),
    logger: AiCallLogger = InMemoryAiCallLogger(),
    reporter: ErrorReporter = RecordingErrorReporter(),
    clock: AppClock = FixedAppClock(Instant.parse("2026-11-12T03:00:00Z")),
    newTaskId: () -> String = { "00000000-0000-4000-8000-000000000001" },
): HomeworkAi = HomeworkAi(backend, uploads, logger, reporter, clock, newTaskId)

/** A small fake photo for tests. [photoId] is what the server gets. */
fun testImage(photoId: String = "p1", bytes: ByteArray = byteArrayOf(1, 2, 3)): PreparedImage =
    PreparedImage(photoId = photoId, jpeg = bytes, width = 10, height = 10)
