package com.dong.homeworkbuddy.core.data.dao

import androidx.room3.Dao
import androidx.room3.Insert
import androidx.room3.OnConflictStrategy
import androidx.room3.Query
import androidx.room3.Transaction
import com.dong.homeworkbuddy.core.data.entities.ReviewVariantEntity

/**
 * The READY review variants (server/CONTRACT.md §18). Only server data writes them, so no trigger runs.
 * - REPLACE is fine here: the table has no sync trigger and no child table.
 */
@Dao
interface ReviewVariantDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(variants: List<ReviewVariantEntity>)

    @Query("DELETE FROM review_variants WHERE itemId = :itemId")
    suspend fun deleteForItem(itemId: String)

    @Query("DELETE FROM review_variants")
    suspend fun deleteAll()

    /**
     * REVIEW_VARIANTS_CHANGED: [variants] are now all READY variants of [itemId].
     * One transaction, so a reader never sees the item with half of its variants.
     */
    @Transaction
    suspend fun replaceForItem(itemId: String, variants: List<ReviewVariantEntity>) {
        deleteForItem(itemId)
        if (variants.isNotEmpty()) insertAll(variants)
    }

    /** The restore list of a pull, or bootstrap: [variants] are now all READY variants. */
    @Transaction
    suspend fun replaceAll(variants: List<ReviewVariantEntity>) {
        deleteAll()
        if (variants.isNotEmpty()) insertAll(variants)
    }

    @Query("SELECT * FROM review_variants WHERE id = :id")
    suspend fun byId(id: String): ReviewVariantEntity?

    @Query("SELECT * FROM review_variants WHERE itemId = :itemId ORDER BY position ASC, id ASC")
    suspend fun forItem(itemId: String): List<ReviewVariantEntity>

    /** The variants of every item of this child, by item and position. */
    @Query(
        """
        SELECT v.* FROM review_variants v JOIN review_items i ON i.id = v.itemId
        WHERE i.profileId = :profileId
        ORDER BY v.itemId ASC, v.position ASC, v.id ASC
        """,
    )
    suspend fun forProfile(profileId: String): List<ReviewVariantEntity>
}
