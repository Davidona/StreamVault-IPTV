package com.streamvault.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.streamvault.data.local.entity.CombinedVodGroupMemberEntity
import com.streamvault.data.local.entity.CombinedVodGroupStateEntity

/**
 * Pages over a combined source's duplicate groups across its providers, as [VodGroupIndexDao] does for one provider.
 * A group is keyed by its anchor (lowest member id); a title with no group row is keyed by its own id.
 *
 * Hidden categories are `providerId:categoryId` keys, because two providers can use the same category id.
 * Not annotated with RewriteQueriesToDropUnusedColumns, for the reason given on [VodGroupIndexDao].
 */
@Dao
interface CombinedVodGroupDao {
    @Query("SELECT * FROM combined_vod_group_state WHERE profile_id = :profileId AND content_type = :contentType")
    suspend fun getState(profileId: Long, contentType: String): CombinedVodGroupStateEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertState(state: CombinedVodGroupStateEntity)

    @Query("UPDATE combined_vod_group_state SET dirty = 1 WHERE profile_id = :profileId AND content_type = :contentType")
    suspend fun markDirty(profileId: Long, contentType: String)

    @Query("UPDATE combined_vod_group_state SET built_at = :builtAt WHERE profile_id = :profileId AND content_type = :contentType")
    suspend fun markBuilt(profileId: Long, contentType: String, builtAt: Long)

    /** [contentId] and the titles stored in its group; empty when it is in none. */
    @Query(
        """
        SELECT content_id FROM combined_vod_group_members
        WHERE profile_id = :profileId AND content_type = :contentType
          AND (:includeLikely = 1 OR confidence != 'LIKELY')
          AND anchor_id IN (SELECT anchor_id FROM combined_vod_group_members
                            WHERE profile_id = :profileId AND content_type = :contentType AND content_id = :contentId)
        ORDER BY content_id
        """
    )
    suspend fun getGroupContentIds(
        profileId: Long,
        contentType: String,
        contentId: Long,
        includeLikely: Boolean
    ): List<Long>

    @Query("DELETE FROM combined_vod_group_members WHERE profile_id = :profileId AND content_type = :contentType")
    suspend fun deleteMembers(profileId: Long, contentType: String)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertMembers(members: List<CombinedVodGroupMemberEntity>)

    @Query(
        """
        SELECT CASE WHEN g.anchor_id IS NOT NULL AND (:includeLikely = 1 OR g.confidence != 'LIKELY')
                    THEN g.anchor_id ELSE m.id END AS anchor_id
        FROM movies m
        LEFT JOIN combined_vod_group_members g
            ON g.profile_id = :profileId AND g.content_type = 'MOVIE' AND g.content_id = m.id
        WHERE m.provider_id IN (:providerIds)
          AND (:hideProtected = 0 OR (m.is_user_protected = 0 AND m.is_adult = 0))
          AND (m.category_id IS NULL OR (m.provider_id || ':' || m.category_id) NOT IN (:hiddenCategoryKeys))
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
        profileId: Long,
        providerIds: List<Long>,
        hideProtected: Boolean,
        sortBy: String,
        hiddenCategoryKeys: List<String>,
        includeLikely: Boolean,
        limit: Int,
        offset: Int
    ): List<Long>

    @Query(
        """
        SELECT COUNT(DISTINCT CASE WHEN g.anchor_id IS NOT NULL AND (:includeLikely = 1 OR g.confidence != 'LIKELY')
                    THEN g.anchor_id ELSE m.id END)
        FROM movies m
        LEFT JOIN combined_vod_group_members g
            ON g.profile_id = :profileId AND g.content_type = 'MOVIE' AND g.content_id = m.id
        WHERE m.provider_id IN (:providerIds)
          AND (:hideProtected = 0 OR (m.is_user_protected = 0 AND m.is_adult = 0))
          AND (m.category_id IS NULL OR (m.provider_id || ':' || m.category_id) NOT IN (:hiddenCategoryKeys))
        """
    )
    suspend fun countMovieGroups(
        profileId: Long,
        providerIds: List<Long>,
        hideProtected: Boolean,
        hiddenCategoryKeys: List<String>,
        includeLikely: Boolean
    ): Int

    @Query(
        """
        SELECT g.anchor_id, g.content_id, g.confidence
        FROM combined_vod_group_members g
        JOIN movies m ON m.id = g.content_id
        WHERE g.profile_id = :profileId AND g.content_type = 'MOVIE' AND g.anchor_id IN (:anchorIds)
          AND (:includeLikely = 1 OR g.confidence != 'LIKELY')
          AND m.provider_id IN (:providerIds)
          AND (:hideProtected = 0 OR (m.is_user_protected = 0 AND m.is_adult = 0))
          AND (m.category_id IS NULL OR (m.provider_id || ':' || m.category_id) NOT IN (:hiddenCategoryKeys))
        ORDER BY g.content_id
        """
    )
    suspend fun getMovieGroupMembers(
        profileId: Long,
        providerIds: List<Long>,
        hideProtected: Boolean,
        hiddenCategoryKeys: List<String>,
        includeLikely: Boolean,
        anchorIds: List<Long>
    ): List<VodGroupMemberRow>

    @Query(
        """
        SELECT CASE WHEN g.anchor_id IS NOT NULL AND (:includeLikely = 1 OR g.confidence != 'LIKELY')
                    THEN g.anchor_id ELSE s.id END AS anchor_id
        FROM series s
        LEFT JOIN combined_vod_group_members g
            ON g.profile_id = :profileId AND g.content_type = 'SERIES' AND g.content_id = s.id
        WHERE s.provider_id IN (:providerIds)
          AND (:hideProtected = 0 OR (s.is_user_protected = 0 AND s.is_adult = 0))
          AND (s.category_id IS NULL OR (s.provider_id || ':' || s.category_id) NOT IN (:hiddenCategoryKeys))
        GROUP BY 1
        ORDER BY CASE WHEN :sortBy = 'RATING' THEN MAX(s.rating) END DESC,
                 CASE WHEN :sortBy = 'RELEASE' THEN MAX(COALESCE(s.release_date, '')) END DESC,
                 CASE WHEN :sortBy IN ('LIBRARY', 'UPDATED', 'RELEASE') THEN MAX(s.last_modified) END DESC,
                 MIN(s.sort_name) ASC, MIN(s.id) ASC
        LIMIT :limit OFFSET :offset
        """
    )
    suspend fun getSeriesGroupPage(
        profileId: Long,
        providerIds: List<Long>,
        hideProtected: Boolean,
        sortBy: String,
        hiddenCategoryKeys: List<String>,
        includeLikely: Boolean,
        limit: Int,
        offset: Int
    ): List<Long>

    @Query(
        """
        SELECT COUNT(DISTINCT CASE WHEN g.anchor_id IS NOT NULL AND (:includeLikely = 1 OR g.confidence != 'LIKELY')
                    THEN g.anchor_id ELSE s.id END)
        FROM series s
        LEFT JOIN combined_vod_group_members g
            ON g.profile_id = :profileId AND g.content_type = 'SERIES' AND g.content_id = s.id
        WHERE s.provider_id IN (:providerIds)
          AND (:hideProtected = 0 OR (s.is_user_protected = 0 AND s.is_adult = 0))
          AND (s.category_id IS NULL OR (s.provider_id || ':' || s.category_id) NOT IN (:hiddenCategoryKeys))
        """
    )
    suspend fun countSeriesGroups(
        profileId: Long,
        providerIds: List<Long>,
        hideProtected: Boolean,
        hiddenCategoryKeys: List<String>,
        includeLikely: Boolean
    ): Int

    @Query(
        """
        SELECT g.anchor_id, g.content_id, g.confidence
        FROM combined_vod_group_members g
        JOIN series s ON s.id = g.content_id
        WHERE g.profile_id = :profileId AND g.content_type = 'SERIES' AND g.anchor_id IN (:anchorIds)
          AND (:includeLikely = 1 OR g.confidence != 'LIKELY')
          AND s.provider_id IN (:providerIds)
          AND (:hideProtected = 0 OR (s.is_user_protected = 0 AND s.is_adult = 0))
          AND (s.category_id IS NULL OR (s.provider_id || ':' || s.category_id) NOT IN (:hiddenCategoryKeys))
        ORDER BY g.content_id
        """
    )
    suspend fun getSeriesGroupMembers(
        profileId: Long,
        providerIds: List<Long>,
        hideProtected: Boolean,
        hiddenCategoryKeys: List<String>,
        includeLikely: Boolean,
        anchorIds: List<Long>
    ): List<VodGroupMemberRow>
}
