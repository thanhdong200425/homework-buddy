package com.dong.homeworkbuddy.core.data.entities

import androidx.room3.Entity
import androidx.room3.PrimaryKey

/** One child on the shared tablet. Only a nickname, never a real name (see CLAUDE.md). */
@Entity(tableName = "profiles")
data class ProfileEntity(
    // UUID made on the tablet.
    @PrimaryKey val id: String,
    val nickname: String,
    // School grade: 2 or 4 for now.
    val grade: Int,
    // The child's friend and color (server/CONTRACT.md §20). Null until the child picks them.
    val animal: KidAnimal? = null,
    val color: KidColor? = null,
)
