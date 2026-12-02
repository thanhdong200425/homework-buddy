package com.dong.homeworkbuddy.core.data.dao

import androidx.room3.Dao
import androidx.room3.Insert
import androidx.room3.Query
import androidx.room3.Transaction
import com.dong.homeworkbuddy.core.data.entities.KidAnimal
import com.dong.homeworkbuddy.core.data.entities.KidColor
import com.dong.homeworkbuddy.core.data.entities.ProfileEntity

@Dao
interface ProfileDao {
    // Younger child first. The nickname and the id make the order stable.
    @Query("SELECT * FROM profiles ORDER BY grade ASC, nickname ASC, id ASC")
    suspend fun all(): List<ProfileEntity>

    @Query("SELECT * FROM profiles WHERE id = :id")
    suspend fun byId(id: String): ProfileEntity?

    @Query("SELECT COUNT(*) FROM profiles")
    suspend fun count(): Int

    @Insert
    suspend fun insertAll(profiles: List<ProfileEntity>)

    /** Changes nickname and grade of an existing profile. A missing id changes nothing. */
    @Query("UPDATE profiles SET nickname = :nickname, grade = :grade WHERE id = :id")
    suspend fun update(id: String, nickname: String, grade: Int)

    /** Sets the child's friend and color (server/CONTRACT.md §20). A missing id changes nothing. */
    @Query("UPDATE profiles SET animal = :animal, color = :color WHERE id = :id")
    suspend fun updateLook(id: String, animal: KidAnimal, color: KidColor)

    /**
     * Inserts [profiles] only when the table is empty. Safe to call many times.
     * Why one transaction: the count and the insert cannot be split by another write.
     */
    @Transaction
    suspend fun insertIfEmpty(profiles: List<ProfileEntity>) {
        if (count() == 0) insertAll(profiles)
    }
}
