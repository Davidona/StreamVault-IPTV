package com.streamvault.data.local.dao

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

data class SearchHitEntity(
    @ColumnInfo(name = "content_type") val contentType: String,
    @ColumnInfo(name = "content_id") val contentId: Long,
    @ColumnInfo(name = "title") val title: String,
    @ColumnInfo(name = "section_rank") val sectionRank: Int,
    @ColumnInfo(name = "match_rank") val matchRank: Int,
    @ColumnInfo(name = "category_id") val categoryId: Long? = null,
    @ColumnInfo(name = "is_adult") val isAdult: Boolean = false,
    @ColumnInfo(name = "is_user_protected") val isUserProtected: Boolean = false,
    /** Channels only: the hits that share it are variants of one channel. Empty when the channel has none. */
    @ColumnInfo(name = "logical_group_id") val logicalGroupId: String = ""
)

@Dao
abstract class SearchDao {
    companion object {
        /** SQLite treats a negative LIMIT as "no limit". */
        const val UNBOUNDED_FTS_CANDIDATES = -1

        /**
         * FTS4 cannot filter by provider, so a 1-2 character prefix matches every row of every provider.
         * Short queries cap the raw FTS candidate set (before provider filtering and ranking) at this size.
         */
        const val SHORT_QUERY_FTS_CANDIDATE_CAP = 5000
    }

    /**
     * Number of raw FTS candidates (at most [cap]) for [ftsQuery]. A result equal to [cap] means the
     * capped search of that table was saturated and may have dropped this provider's matches.
     */
    @Query("SELECT COUNT(*) FROM (SELECT rowid FROM channels_fts WHERE channels_fts MATCH :ftsQuery LIMIT :cap)")
    abstract suspend fun countChannelFtsCandidates(ftsQuery: String, cap: Int): Int

    @Query("SELECT COUNT(*) FROM (SELECT rowid FROM movies_fts WHERE movies_fts MATCH :ftsQuery LIMIT :cap)")
    abstract suspend fun countMovieFtsCandidates(ftsQuery: String, cap: Int): Int

    @Query("SELECT COUNT(*) FROM (SELECT rowid FROM series_fts WHERE series_fts MATCH :ftsQuery LIMIT :cap)")
    abstract suspend fun countSeriesFtsCandidates(ftsQuery: String, cap: Int): Int

    /**
     * Literal substring search for queries FTS cannot express, such as "C+" or "E!". It scans the
     * provider's names, so it is only for those.
     */
    @Query(
        """
        SELECT * FROM (
            SELECT 'LIVE' AS content_type, c.id AS content_id, c.name AS title, 0 AS section_rank,
                   CASE
                       WHEN LOWER(c.name) = LOWER(:rawQuery) THEN 0
                       WHEN c.name LIKE :prefixLike ESCAPE '\' THEN 1
                       ELSE 2
                   END AS match_rank,
                   c.category_id AS category_id, c.is_adult AS is_adult,
                   c.is_user_protected AS is_user_protected, c.logical_group_id AS logical_group_id
            FROM channels c
            WHERE c.provider_id = :providerId AND c.name LIKE :containsLike ESCAPE '\'
            ORDER BY match_rank ASC, c.name ASC, c.id ASC
            LIMIT :liveLimit
        )
        UNION ALL
        SELECT * FROM (
            SELECT 'MOVIE' AS content_type, m.id AS content_id, m.name AS title, 1 AS section_rank,
                   CASE
                       WHEN LOWER(m.name) = LOWER(:rawQuery) THEN 0
                       WHEN m.name LIKE :prefixLike ESCAPE '\' THEN 1
                       ELSE 2
                   END AS match_rank,
                   m.category_id AS category_id, m.is_adult AS is_adult,
                   m.is_user_protected AS is_user_protected, '' AS logical_group_id
            FROM movies m
            WHERE m.provider_id = :providerId AND m.name LIKE :containsLike ESCAPE '\'
            ORDER BY match_rank ASC, m.name ASC, m.id ASC
            LIMIT :movieLimit
        )
        UNION ALL
        SELECT * FROM (
            SELECT 'SERIES' AS content_type, s.id AS content_id, s.name AS title, 2 AS section_rank,
                   CASE
                       WHEN LOWER(s.name) = LOWER(:rawQuery) THEN 0
                       WHEN s.name LIKE :prefixLike ESCAPE '\' THEN 1
                       ELSE 2
                   END AS match_rank,
                   s.category_id AS category_id, s.is_adult AS is_adult,
                   s.is_user_protected AS is_user_protected, '' AS logical_group_id
            FROM series s
            WHERE s.provider_id = :providerId AND s.name LIKE :containsLike ESCAPE '\'
            ORDER BY match_rank ASC, s.name ASC, s.id ASC
            LIMIT :seriesLimit
        )
        ORDER BY section_rank ASC, match_rank ASC, title ASC, content_id ASC
        """
    )
    abstract fun searchNameSubstring(
        providerId: Long,
        rawQuery: String,
        prefixLike: String,
        containsLike: String,
        liveLimit: Int,
        movieLimit: Int,
        seriesLimit: Int
    ): Flow<List<SearchHitEntity>>

    @Query(
        """
        SELECT * FROM (
            SELECT 'LIVE' AS content_type,
                   c.id AS content_id,
                   c.name AS title,
                   0 AS section_rank,
                   CASE
                       WHEN LOWER(c.name) = LOWER(:rawQuery) THEN 0
                       WHEN LOWER(c.name) LIKE LOWER(:prefixLike) ESCAPE '\' THEN 1
                       ELSE 2
                   END AS match_rank,
                   c.category_id AS category_id,
                   c.is_adult AS is_adult,
                   c.is_user_protected AS is_user_protected, c.logical_group_id AS logical_group_id
            FROM channels c
            WHERE c.provider_id = :providerId
              AND c.id IN (SELECT rowid FROM channels_fts WHERE channels_fts MATCH :ftsQuery LIMIT :ftsCandidateCap)
            ORDER BY match_rank ASC, c.name ASC, c.id ASC
            LIMIT :limitPerSection
        )
        UNION ALL
        SELECT * FROM (
            SELECT 'MOVIE' AS content_type,
                   m.id AS content_id,
                   m.name AS title,
                   1 AS section_rank,
                   CASE
                       WHEN LOWER(m.name) = LOWER(:rawQuery) THEN 0
                       WHEN LOWER(m.name) LIKE LOWER(:prefixLike) ESCAPE '\' THEN 1
                       ELSE 2
                   END AS match_rank,
                   m.category_id AS category_id,
                   m.is_adult AS is_adult,
                   m.is_user_protected AS is_user_protected, '' AS logical_group_id
            FROM movies m
            WHERE m.provider_id = :providerId
              AND m.id IN (SELECT rowid FROM movies_fts WHERE movies_fts MATCH :ftsQuery LIMIT :ftsCandidateCap)
            ORDER BY match_rank ASC, m.name ASC, m.id ASC
            LIMIT :vodLimitPerSection
        )
        UNION ALL
        SELECT * FROM (
            SELECT 'SERIES' AS content_type,
                   s.id AS content_id,
                   s.name AS title,
                   2 AS section_rank,
                   CASE
                       WHEN LOWER(s.name) = LOWER(:rawQuery) THEN 0
                       WHEN LOWER(s.name) LIKE LOWER(:prefixLike) ESCAPE '\' THEN 1
                       ELSE 2
                   END AS match_rank,
                   s.category_id AS category_id,
                   s.is_adult AS is_adult,
                   s.is_user_protected AS is_user_protected, '' AS logical_group_id
            FROM series s
            WHERE s.provider_id = :providerId
              AND s.id IN (SELECT rowid FROM series_fts WHERE series_fts MATCH :ftsQuery LIMIT :ftsCandidateCap)
            ORDER BY match_rank ASC, s.name ASC, s.id ASC
            LIMIT :vodLimitPerSection
        )
        ORDER BY section_rank ASC, match_rank ASC, title ASC, content_id ASC
        """
    )
    abstract fun searchAll(
        providerId: Long,
        ftsQuery: String,
        rawQuery: String,
        prefixLike: String,
        limitPerSection: Int,
        vodLimitPerSection: Int = limitPerSection,
        ftsCandidateCap: Int = SearchDao.UNBOUNDED_FTS_CANDIDATES
    ): Flow<List<SearchHitEntity>>

    @Query(
        """
        SELECT 'LIVE' AS content_type,
               c.id AS content_id,
               c.name AS title,
               0 AS section_rank,
               CASE
                   WHEN LOWER(c.name) = LOWER(:rawQuery) THEN 0
                   WHEN LOWER(c.name) LIKE LOWER(:prefixLike) ESCAPE '\' THEN 1
                   ELSE 2
               END AS match_rank,
               c.category_id AS category_id,
               c.is_adult AS is_adult,
               c.is_user_protected AS is_user_protected, c.logical_group_id AS logical_group_id
        FROM channels c
        WHERE c.provider_id = :providerId
          AND c.id IN (SELECT rowid FROM channels_fts WHERE channels_fts MATCH :ftsQuery LIMIT :ftsCandidateCap)
        ORDER BY match_rank ASC, c.name ASC, c.id ASC
        LIMIT :limitPerSection
        """
    )
    abstract fun searchLive(
        providerId: Long,
        ftsQuery: String,
        rawQuery: String,
        prefixLike: String,
        limitPerSection: Int,
        ftsCandidateCap: Int = SearchDao.UNBOUNDED_FTS_CANDIDATES
    ): Flow<List<SearchHitEntity>>

    @Query(
        """
        SELECT 'MOVIE' AS content_type,
               m.id AS content_id,
               m.name AS title,
               1 AS section_rank,
               CASE
                   WHEN LOWER(m.name) = LOWER(:rawQuery) THEN 0
                   WHEN LOWER(m.name) LIKE LOWER(:prefixLike) ESCAPE '\' THEN 1
                   ELSE 2
               END AS match_rank,
               m.category_id AS category_id,
               m.is_adult AS is_adult,
               m.is_user_protected AS is_user_protected, '' AS logical_group_id
        FROM movies m
        WHERE m.provider_id = :providerId
          AND m.id IN (SELECT rowid FROM movies_fts WHERE movies_fts MATCH :ftsQuery LIMIT :ftsCandidateCap)
        ORDER BY match_rank ASC, m.name ASC, m.id ASC
        LIMIT :limitPerSection
        """
    )
    abstract fun searchMovies(
        providerId: Long,
        ftsQuery: String,
        rawQuery: String,
        prefixLike: String,
        limitPerSection: Int,
        ftsCandidateCap: Int = SearchDao.UNBOUNDED_FTS_CANDIDATES
    ): Flow<List<SearchHitEntity>>

    @Query(
        """
        SELECT 'SERIES' AS content_type,
               s.id AS content_id,
               s.name AS title,
               2 AS section_rank,
               CASE
                   WHEN LOWER(s.name) = LOWER(:rawQuery) THEN 0
                   WHEN LOWER(s.name) LIKE LOWER(:prefixLike) ESCAPE '\' THEN 1
                   ELSE 2
               END AS match_rank,
               s.category_id AS category_id,
               s.is_adult AS is_adult,
               s.is_user_protected AS is_user_protected, '' AS logical_group_id
        FROM series s
        WHERE s.provider_id = :providerId
          AND s.id IN (SELECT rowid FROM series_fts WHERE series_fts MATCH :ftsQuery LIMIT :ftsCandidateCap)
        ORDER BY match_rank ASC, s.name ASC, s.id ASC
        LIMIT :limitPerSection
        """
    )
    abstract fun searchSeries(
        providerId: Long,
        ftsQuery: String,
        rawQuery: String,
        prefixLike: String,
        limitPerSection: Int,
        ftsCandidateCap: Int = SearchDao.UNBOUNDED_FTS_CANDIDATES
    ): Flow<List<SearchHitEntity>>
}
