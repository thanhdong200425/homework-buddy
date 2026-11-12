package com.dong.homeworkbuddy.feature.reward

import com.dong.homeworkbuddy.core.sync.Change
import com.dong.homeworkbuddy.core.sync.ChangeEntry
import com.dong.homeworkbuddy.core.sync.ChangeSink
import java.time.Instant
import java.time.LocalDate

/** Grants of one or more children in memory, in the order of [grants] (the tests add them newest first). */
class FakeRewardRepository : RewardRepository {
    data class Row(val profileId: String, val grant: RewardGrant, val seen: Boolean = false)

    val rows = mutableListOf<Row>()

    /** When not null, every call throws it (a database error). */
    var failure: Exception? = null

    fun add(grant: RewardGrant, profileId: String = KID, seen: Boolean = false) {
        rows += Row(profileId, grant, seen)
    }

    fun grant(id: String): RewardGrant? = rows.firstOrNull { it.grant.id == id }?.grant

    override suspend fun grants(profileId: String): List<RewardGrant> {
        failure?.let { throw it }
        return rows.filter { it.profileId == profileId }.map { it.grant }
    }

    override suspend fun menuInfo(profileId: String): RewardMenuInfo {
        val mine = rows.filter { it.profileId == profileId }
        return RewardMenuInfo(
            unused = mine.count { it.grant.usedAt == null },
            total = mine.size,
            newOnes = mine.filter { !it.seen }.map { it.grant },
        )
    }

    override suspend fun markSeen(grantIds: List<String>) {
        rows.replaceAll { if (it.grant.id in grantIds) it.copy(seen = true) else it }
    }

    /** RewardUsed with the same rule as RoomSyncStore: only a grant that is here and not used yet. */
    fun markUsed(grantId: String, usedAt: Instant) {
        rows.replaceAll { row ->
            if (row.grant.id == grantId && row.grant.usedAt == null) {
                row.copy(grant = row.grant.copy(usedAt = usedAt))
            } else {
                row
            }
        }
    }

    companion object {
        const val KID = "kid-2"

        fun grant(
            id: String,
            emoji: String = "🍦",
            title: String = "Ăn kem",
            streakDays: Int = 3,
            earnedOn: LocalDate = LocalDate.of(2026, 11, 11),
            usedAt: Instant? = null,
        ) = RewardGrant(id, emoji, title, streakDays, earnedOn, usedAt)
    }
}

/** Applies reward changes to [repo], like RoomSyncStore. Records every applied entry. */
class FakeRewardChangeSink(private val repo: FakeRewardRepository) : ChangeSink {
    val applied = mutableListOf<ChangeEntry>()

    override suspend fun apply(entry: ChangeEntry) {
        applied += entry
        when (val change = entry.change) {
            is Change.RewardUsed -> repo.markUsed(change.grantId, Instant.ofEpochMilli(change.usedAt))

            is Change.RewardEarned -> repo.add(
                RewardGrant(
                    change.grantId,
                    change.emoji,
                    change.title,
                    change.streakDays,
                    LocalDate.ofEpochDay(change.earnedOn),
                    usedAt = null,
                ),
                change.profileId,
            )

            else -> Unit
        }
    }
}
