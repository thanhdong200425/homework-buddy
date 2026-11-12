package com.dong.homeworkbuddy.core.ai

/**
 * A photo that is ready to upload: resized JPEG bytes.
 * [photoId] is the file name without ".jpg": the id of the `photos` or `lesson_pages` row,
 * and the R2 key on the server (`photos/<photoId>.jpg`).
 */
data class PreparedImage(val photoId: String, val jpeg: ByteArray, val width: Int, val height: Int) {
    // A data class compares arrays by reference. Compare the bytes instead, so two images with the
    // same content are equal (tests and fakes rely on this).
    override fun equals(other: Any?): Boolean = other is PreparedImage &&
        photoId == other.photoId &&
        width == other.width &&
        height == other.height &&
        jpeg.contentEquals(other.jpeg)

    override fun hashCode(): Int {
        var result = photoId.hashCode()
        result = 31 * result + jpeg.contentHashCode()
        result = 31 * result + width
        result = 31 * result + height
        return result
    }

    /** No bytes in the text: a log line must never hold a whole photo. */
    override fun toString(): String = "PreparedImage(photoId=$photoId, ${jpeg.size} bytes, ${width}x$height)"
}

/** What an AI call is for. Used in the AI log and for the cost screen. */
enum class AiCallKind { READ, READ_SINGLE, GRADE, EXTRACT_LESSON, GRADE_REVIEW, TEST }
