package com.dong.homeworkbuddy.core.data.dao

import androidx.room3.Dao
import androidx.room3.Insert
import androidx.room3.Query
import com.dong.homeworkbuddy.core.data.entities.LessonPageEntity

/** Page rows of lessons. The files are deleted by RoomLessonRepository, not here. */
@Dao
interface LessonPageDao {
    @Insert
    suspend fun insert(page: LessonPageEntity)

    /**
     * The pages in the order they were saved (page 1 first).
     * Why rowid: SQLite gives each new row a larger rowid, so it keeps the insert order.
     * The random UUID ids have no order.
     */
    @Query("SELECT * FROM lesson_pages WHERE lessonId = :lessonId ORDER BY rowid ASC")
    suspend fun forLesson(lessonId: String): List<LessonPageEntity>

    @Query("DELETE FROM lesson_pages WHERE id = :id")
    suspend fun delete(id: String)

    @Query("DELETE FROM lesson_pages WHERE lessonId = :lessonId")
    suspend fun deleteForLesson(lessonId: String)
}
