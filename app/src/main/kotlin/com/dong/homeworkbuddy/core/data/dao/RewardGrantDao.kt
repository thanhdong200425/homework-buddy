package com.dong.homeworkbuddy.core.data.dao

import androidx.room3.Dao
import androidx.room3.Insert
import androidx.room3.OnConflictStrategy
import androidx.room3.Query
import com.dong.homeworkbuddy.core.data.entities.RewardGrantEntity
import java.time.Instant

@Dao
interface RewardGrantDao {
    /**
     * Inserts a new grant. A grant with the same id stays as it is (a pull can bring the same change again).
     * Returns -1 when the id was already there.
     * - A grant of a profile that is not on the tablet fails with a foreign key error.
     *   OR IGNORE does not cover foreign keys.
     */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIfNew(grant: RewardGrantEntity): Long

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAllIfNew(grants: List<RewardGrantEntity>)

    /** Marks the grant as used. A used grant keeps its first usedAt. Returns the changed row count (0 or 1). */
    @Query("UPDATE reward_grants SET usedAt = :usedAt WHERE id = :id AND usedAt IS NULL")
    suspend fun markUsed(id: String, usedAt: Instant): Int

    /** Newest first. The id makes the order stable when two grants have the same time. */
    @Query("SELECT * FROM reward_grants WHERE profileId = :profileId ORDER BY earnedAt DESC, id ASC")
    suspend fun forProfile(profileId: String): List<RewardGrantEntity>

    @Query("SELECT * FROM reward_grants WHERE id = :id")
    suspend fun byId(id: String): RewardGrantEntity?

    /**
     * The child saw the popup with these grants: no popup again for them. Returns the changed row count.
     * Why ids and not the profile: a grant that a pull brings while the popup is open was not shown, so it
     * must still get its popup.
     */
    @Query("UPDATE reward_grants SET seenByKid = 1 WHERE id IN (:ids) AND seenByKid = 0")
    suspend fun markSeen(ids: List<String>): Int
}
