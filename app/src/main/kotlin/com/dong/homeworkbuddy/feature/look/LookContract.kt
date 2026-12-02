package com.dong.homeworkbuddy.feature.look

import com.dong.homeworkbuddy.core.data.entities.KidAnimal
import com.dong.homeworkbuddy.core.data.entities.KidColor

// The friend picker: the child picks one of the 12 zodiac animals and a color (server/CONTRACT.md §20).

/**
 * @param loading true until the child's current look is read.
 * @param nickname the child's nickname, for the screen reader and the fallback avatar.
 * @param animal the friend picked on screen. Null until the child taps one ("Xong!" is off then).
 * @param color the color picked on screen. Starts with the saved color, or BLUE.
 * @param busy true while the profile.look decision is on the way.
 * @param message the last error, for example "Chưa lưu được…". Null = no message.
 */
data class LookUiState(
    val loading: Boolean = true,
    val nickname: String = "",
    val animal: KidAnimal? = null,
    val color: KidColor = KidColor.BLUE,
    val busy: Boolean = false,
    val message: String? = null,
) {
    val canSave: Boolean get() = !loading && !busy && animal != null
}

interface LookActions {
    fun onPickAnimal(animal: KidAnimal)

    fun onPickColor(color: KidColor)

    /** "Xong!": sends the decision. */
    fun onSave()
}

sealed interface LookEvent {
    /** The server saved the look and the tablet applied it: close the picker. */
    data object Saved : LookEvent
}

object LookTexts {
    const val TITLE = "Em thích bạn nào nhất?"
    const val SUBTITLE = "Bạn ấy sẽ đi học cùng em mỗi ngày"
    const val COLOR_LABEL = "Màu của em:"
    const val SAVE = "Xong!"

    /** No answer from the server (CONTRACT.md §20.4). */
    const val NOT_SENT = "Chưa lưu được. Em nhờ anh/chị kiểm tra Wi-Fi nhé."
    const val ERROR = "Có lỗi rồi. Em nhờ anh/chị xem giúp nhé."
}
