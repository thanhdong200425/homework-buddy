package com.dong.homeworkbuddy.core.data.entities

import androidx.room3.Entity
import androidx.room3.Index
import androidx.room3.PrimaryKey

/**
 * One READY variant of a review item (server/CONTRACT.md §18): a new question of the same skill.
 * - Only the server makes and approves variants. The tablet keeps only the READY ones (pull, bootstrap).
 * - No sync trigger: the tablet never changes these rows.
 * - No foreign key to review_items. Why: a pull can bring the variants before the item (another change),
 *   and the server already checked the link. A variant without its item is never used (the review
 *   query starts from the items).
 */
@Entity(tableName = "review_variants", indices = [Index(value = ["itemId"])])
data class ReviewVariantEntity(
    // Made by the server.
    @PrimaryKey val id: String,
    // The root review item.
    val itemId: String,
    // 1, 2, 3 in creation order. A smaller one is shown first.
    val position: Int,
    val question: String,
    val answer: String,
    val hint: String,
    val criteria: String,
)
