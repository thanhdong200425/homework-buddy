package com.dong.homeworkbuddy.core.ai

/** A photo that is ready to send to Claude: resized JPEG bytes as base64. */
data class PreparedImage(val base64: String, val width: Int, val height: Int)

/** What an AI call is for. Used in the AI log and for the cost screen. */
enum class AiCallKind { READ, READ_SINGLE, GRADE, EXTRACT_LESSON, GRADE_REVIEW, TEST }
