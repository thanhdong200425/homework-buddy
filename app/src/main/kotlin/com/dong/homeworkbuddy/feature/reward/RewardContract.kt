package com.dong.homeworkbuddy.feature.reward

import java.time.Instant
import java.time.LocalDate

// Streak rewards on the tablet (server/CONTRACT.md §15).
// - The server makes the grants. The tablet gets them by pull and bootstrap. It never makes or pushes them.
// - The tablet does not know the reward list: the child sees a reward only after earning it.
// - Using a reward is the reward.use decision. It needs the network. There is no undo and no expiry.

/** One earned reward. [earnedOn] is a Vietnam date. [usedAt] null = not used yet. */
data class RewardGrant(
    val id: String,
    val emoji: String,
    val title: String,
    val streakDays: Int,
    val earnedOn: LocalDate,
    val usedAt: Instant?,
)

/**
 * For KidMenu.
 * - The "🎁 Phần thưởng (n)" button shows [unused]. It is hidden when [total] = 0.
 * - [newOnes]: grants the child has not seen yet. KidMenu shows a popup for them.
 */
data class RewardMenuInfo(val unused: Int, val total: Int, val newOnes: List<RewardGrant>)

interface RewardRepository {
    /** Every grant of the child, newest first. */
    suspend fun grants(profileId: String): List<RewardGrant>

    suspend fun menuInfo(profileId: String): RewardMenuInfo

    /** The child closed the popup: no popup again for these grants (the ones the popup showed). */
    suspend fun markSeen(grantIds: List<String>)
}

/**
 * The rewards screen.
 * @param unused big cards with a [Dùng] button, newest first.
 * @param used lighter cards below, the last used first.
 * @param confirm the grant of the open "Dùng phần thưởng này?" dialog. Null = no dialog.
 * @param busy true while a reward.use decision is on the way. [Dùng] is disabled then.
 * @param message the result of the last use, for example "Em đã dùng 🍦 Ăn kem!".
 */
data class RewardsUiState(
    val loading: Boolean = true,
    val unused: List<RewardGrant> = emptyList(),
    val used: List<RewardGrant> = emptyList(),
    val confirm: RewardGrant? = null,
    val busy: Boolean = false,
    val message: String? = null,
)

/** What the rewards screen can do. RewardsViewModel implements it; previews use a fake. */
interface RewardsActions {
    /** [Dùng] on a card: opens the dialog. */
    fun onUse(grant: RewardGrant)

    /** [Dùng] in the dialog: sends reward.use. */
    fun onConfirm()

    /** [Để sau] or a tap outside the dialog. */
    fun onCancel()
}
