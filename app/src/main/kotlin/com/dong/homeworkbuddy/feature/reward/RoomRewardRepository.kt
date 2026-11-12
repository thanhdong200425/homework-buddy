package com.dong.homeworkbuddy.feature.reward

import com.dong.homeworkbuddy.core.data.AppDatabase
import com.dong.homeworkbuddy.core.data.entities.RewardGrantEntity

/**
 * [RewardRepository] with Room (table reward_grants).
 * - Only reads, plus seenByKid. The grants themselves come from server changes (RoomSyncStore).
 * - reward_grants has no sync triggers, so markSeen queues nothing for the server.
 */
class RoomRewardRepository(db: AppDatabase) : RewardRepository {
    private val dao = db.rewardGrantDao()

    override suspend fun grants(profileId: String): List<RewardGrant> = dao.forProfile(profileId).map { it.toGrant() }

    override suspend fun menuInfo(profileId: String): RewardMenuInfo {
        val all = dao.forProfile(profileId)
        return RewardMenuInfo(
            unused = all.count { it.usedAt == null },
            total = all.size,
            // Oldest first and the smaller streak first, so the popup reads in the order they were earned.
            newOnes = all.filter { !it.seenByKid }
                .sortedWith(compareBy({ it.earnedAt }, { it.streakDays }, { it.id }))
                .map { it.toGrant() },
        )
    }

    override suspend fun markSeen(grantIds: List<String>) {
        if (grantIds.isNotEmpty()) dao.markSeen(grantIds)
    }
}

private fun RewardGrantEntity.toGrant() = RewardGrant(
    id = id,
    emoji = emoji,
    title = title,
    streakDays = streakDays,
    earnedOn = earnedOn,
    usedAt = usedAt,
)
