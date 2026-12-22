package com.streamvault.data.local.dao

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.streamvault.data.local.entity.VodGroupIndexStateEntity
import com.streamvault.data.local.entity.VodGroupMemberEntity

data class VodGroupMemberRow(
    @ColumnInfo(name = "anchor_id") val anchorId: Long,
    @ColumnInfo(name = "content_id") val contentId: Long,
    val confidence: String
)

/**
 * Pages over duplicate groups instead of rows. A group is keyed by its anchor (lowest member id);
 * a title with no group row is keyed by its own id. A group is placed by its best member for the sort, so it appears once.
 *
 * Not annotated with RewriteQueriesToDropUnusedColumns: that wraps the query in a subquery,
 * and SQLite does not promise to keep a subquery's ORDER BY.
 */
@Dao
interface VodGroupIndexDao {
    @Query("SELECT * FROM vod_group_index_state WHERE provider_id = :providerId AND content_type = :contentType")
    suspend fun getState(providerId: Long, contentType: String): VodGroupIndexStateEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertState(state: VodGroupIndexStateEntity)

    @Query("UPDATE vod_group_index_state SET dirty = 1 WHERE provider_id = :providerId AND content_type = :contentType")
    suspend fun markDirty(providerId: Long, contentType: String)

    @Query("UPDATE vod_group_index_state SET built_at = :builtAt WHERE provider_id = :providerId AND content_type = :contentType")
    suspend fun markBuilt(providerId: Long, contentType: String, builtAt: Long)

    @Query("DELETE FROM vod_group_members WHERE provider_id = :providerId AND content_type = :contentType")
    suspend fun deleteMembers(providerId: Long, contentType: String)

    /** Forgets the build state so the next browse rebuilds the index from scratch. */
    @Query("DELETE FROM vod_group_index_state WHERE provider_id = :providerId AND content_type = :contentType")
    suspend fun deleteState(providerId: Long, contentType: String)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertMembers(members: List<VodGroupMemberEntity>)

    @Query(
        """
        SELECT CASE WHEN g.anchor_id IS NOT NULL AND (:includeLikely = 1 OR g.confidence != 'LIKELY')
                    THEN g.anchor_id ELSE m.id END AS anchor_id
        FROM movies m
        LEFT JOIN vod_group_members g ON g.content_type = 'MOVIE' AND g.content_id = m.id
        WHERE m.provider_id = :providerId
          AND (:categoryId IS NULL OR m.category_id = :categoryId)
          AND (:hideProtected = 0 OR (m.is_user_protected = 0 AND m.is_adult = 0))
          AND (:sortBy != 'RATING' OR m.rating > 0)
          AND (m.category_id IS NULL OR m.category_id NOT IN (:hiddenCategoryIds))
        GROUP BY 1
        ORDER BY CASE WHEN :sortBy = 'RATING' THEN MAX(m.rating) END DESC,
                 CASE WHEN :sortBy = 'RELEASE' THEN MAX(COALESCE(m.release_date, '')) END DESC,
                 CASE WHEN :sortBy = 'RELEASE' THEN MAX(COALESCE(m.year, '')) END DESC,
                 CASE WHEN :sortBy IN ('LIBRARY', 'UPDATED', 'RELEASE') THEN MAX(m.added_at) END DESC,
                 MIN(m.sort_name) ASC, MIN(m.id) ASC
        LIMIT :limit OFFSET :offset
        """
    )
    suspend fun getMovieGroupPage(
        providerId: Long,
        categoryId: Long?,
        hideProtected: Boolean,
        sortBy: String,
        hiddenCategoryIds: List<Long>,
        includeLikely: Boolean,
        limit: Int,
        offset: Int
    ): List<Long>

    @Query(
        """
        SELECT COUNT(DISTINCT CASE WHEN g.anchor_id IS NOT NULL AND (:includeLikely = 1 OR g.confidence != 'LIKELY')
                    THEN g.anchor_id ELSE m.id END)
        FROM movies m
        LEFT JOIN vod_group_members g ON g.content_type = 'MOVIE' AND g.content_id = m.id
        WHERE m.provider_id = :providerId
          AND (:categoryId IS NULL OR m.category_id = :categoryId)
          AND (:hideProtected = 0 OR (m.is_user_protected = 0 AND m.is_adult = 0))
          AND (:sortBy != 'RATING' OR m.rating > 0)
          AND (m.category_id IS NULL OR m.category_id NOT IN (:hiddenCategoryIds))
        """
    )
    suspend fun countMovieGroups(
        providerId: Long,
        categoryId: Long?,
        hideProtected: Boolean,
        sortBy: String,
        hiddenCategoryIds: List<Long>,
        includeLikely: Boolean
    ): Int

    @Query(
        """
        SELECT g.anchor_id, g.content_id, g.confidence
        FROM vod_group_members g
        JOIN movies m ON m.id = g.content_id
        WHERE g.content_type = 'MOVIE' AND g.anchor_id IN (:anchorIds)
          AND (:includeLikely = 1 OR g.confidence != 'LIKELY')
          AND m.provider_id = :providerId
          AND (:categoryId IS NULL OR m.category_id = :categoryId)
          AND (:hideProtected = 0 OR (m.is_user_protected = 0 AND m.is_adult = 0))
          AND (:sortBy != 'RATING' OR m.rating > 0)
          AND (m.category_id IS NULL OR m.category_id NOT IN (:hiddenCategoryIds))
        ORDER BY g.content_id
        """
    )
    suspend fun getMovieGroupMembers(
        providerId: Long,
        categoryId: Long?,
        hideProtected: Boolean,
        sortBy: String,
        hiddenCategoryIds: List<Long>,
        includeLikely: Boolean,
        anchorIds: List<Long>
    ): List<VodGroupMemberRow>

    @Query(
        """
        SELECT CASE WHEN g.anchor_id IS NOT NULL AND (:includeLikely = 1 OR g.confidence != 'LIKELY')
                    THEN g.anchor_id ELSE s.id END AS anchor_id
        FROM series s
        LEFT JOIN vod_group_members g ON g.content_type = 'SERIES' AND g.content_id = s.id
        WHERE s.provider_id = :providerId
          AND (:categoryId IS NULL OR s.category_id = :categoryId)
          AND (:hideProtected = 0 OR (s.is_user_protected = 0 AND s.is_adult = 0))
          AND (:sortBy != 'RATING' OR s.rating > 0)
          AND (s.category_id IS NULL OR s.category_id NOT IN (:hiddenCategoryIds))
        GROUP BY 1
        ORDER BY CASE WHEN :sortBy = 'RATING' THEN MAX(s.rating) END DESC,
                 CASE WHEN :sortBy = 'RELEASE' THEN MAX(COALESCE(s.release_date, '')) END DESC,
                 CASE WHEN :sortBy IN ('LIBRARY', 'UPDATED', 'RELEASE') THEN MAX(s.last_modified) END DESC,
                 MIN(s.sort_name) ASC, MIN(s.id) ASC
        LIMIT :limit OFFSET :offset
        """
    )
    suspend fun getSeriesGroupPage(
        providerId: Long,
        categoryId: Long?,
        hideProtected: Boolean,
        sortBy: String,
        hiddenCategoryIds: List<Long>,
        includeLikely: Boolean,
        limit: Int,
        offset: Int
    ): List<Long>

    @Query(
        """
        SELECT COUNT(DISTINCT CASE WHEN g.anchor_id IS NOT NULL AND (:includeLikely = 1 OR g.confidence != 'LIKELY')
                    THEN g.anchor_id ELSE s.id END)
        FROM series s
        LEFT JOIN vod_group_members g ON g.content_type = 'SERIES' AND g.content_id = s.id
        WHERE s.provider_id = :providerId
          AND (:categoryId IS NULL OR s.category_id = :categoryId)
          AND (:hideProtected = 0 OR (s.is_user_protected = 0 AND s.is_adult = 0))
          AND (:sortBy != 'RATING' OR s.rating > 0)
          AND (s.category_id IS NULL OR s.category_id NOT IN (:hiddenCategoryIds))
        """
    )
    suspend fun countSeriesGroups(
        providerId: Long,
        categoryId: Long?,
        hideProtected: Boolean,
        sortBy: String,
        hiddenCategoryIds: List<Long>,
        includeLikely: Boolean
    ): Int

    @Query(
        """
        SELECT g.anchor_id, g.content_id, g.confidence
        FROM vod_group_members g
        JOIN series s ON s.id = g.content_id
        WHERE g.content_type = 'SERIES' AND g.anchor_id IN (:anchorIds)
          AND (:includeLikely = 1 OR g.confidence != 'LIKELY')
          AND s.provider_id = :providerId
          AND (:categoryId IS NULL OR s.category_id = :categoryId)
          AND (:hideProtected = 0 OR (s.is_user_protected = 0 AND s.is_adult = 0))
          AND (:sortBy != 'RATING' OR s.rating > 0)
          AND (s.category_id IS NULL OR s.category_id NOT IN (:hiddenCategoryIds))
        ORDER BY g.content_id
        """
    )
    suspend fun getSeriesGroupMembers(
        providerId: Long,
        categoryId: Long?,
        hideProtected: Boolean,
        sortBy: String,
        hiddenCategoryIds: List<Long>,
        includeLikely: Boolean,
        anchorIds: List<Long>
    ): List<VodGroupMemberRow>
}
