package com.dong.homeworkbuddy.feature.reward

import com.dong.homeworkbuddy.core.time.AppClock
import java.time.Instant
import java.time.format.DateTimeFormatter

// Texts of the rewards feature. Pure functions, so unit tests can check them without Compose.
// - Dates use Vietnam time (AppClock.ZONE), never the device zone.

private val DAY = DateTimeFormatter.ofPattern("dd/MM")
private val DAY_IN_VIETNAM = DateTimeFormatter.ofPattern("dd/MM").withZone(AppClock.ZONE)

/** The KidMenu button: "🎁 Phần thưởng (2)". [unused] can be 0 when every reward is used. */
internal fun rewardsButtonText(unused: Int): String = "🎁 Phần thưởng ($unused)"

/** One line of the "new reward" popup: "🍦 Ăn kem (chuỗi 3 ngày)". */
internal fun rewardPopupLine(grant: RewardGrant): String =
    "${grant.emoji} ${grant.title} (chuỗi ${grant.streakDays} ngày)"

/** Under an unused reward: "Nhận ngày 12/11 · chuỗi 3 ngày". earnedOn is already a Vietnam date. */
internal fun rewardEarnedLine(grant: RewardGrant): String =
    "Nhận ngày ${DAY.format(grant.earnedOn)} · chuỗi ${grant.streakDays} ngày"

/** Under a used reward: "Đã dùng ngày 12/11", in Vietnam time. */
internal fun rewardUsedLine(usedAt: Instant): String = "Đã dùng ngày ${DAY_IN_VIETNAM.format(usedAt)}"

/** The text of the confirm dialog. */
internal fun rewardConfirmText(grant: RewardGrant): String =
    "${grant.emoji} ${grant.title}\nDùng rồi thì phần thưởng sẽ hết nhé."

/** The message after a use that worked: "Em đã dùng 🍦 Ăn kem!". */
internal fun rewardUsedMessage(grant: RewardGrant): String = "Em đã dùng ${grant.emoji} ${grant.title}!"

internal object RewardTexts {
    const val POPUP_TITLE = "🎉 Em nhận được phần thưởng!"
    const val POPUP_OPEN = "Xem phần thưởng"
    const val POPUP_CLOSE = "Đóng"

    const val SCREEN_TITLE = "🎁 Phần thưởng của em"
    const val USED_HEADER = "Đã dùng"
    const val EMPTY = "Em chưa có phần thưởng nào."
    const val USE = "Dùng"

    const val CONFIRM_TITLE = "Dùng phần thưởng này?"
    const val CONFIRM_YES = "Dùng"
    const val CONFIRM_LATER = "Để sau"

    const val ALREADY_USED = "Phần thưởng này đã được dùng rồi."
    const val NOT_FOUND = "Không tìm thấy phần thưởng này."
    const val NOT_SENT = "Chưa gửi được, kiểm tra mạng rồi thử lại."
    const val ERROR = "Có lỗi, em thử lại nhé."
}
