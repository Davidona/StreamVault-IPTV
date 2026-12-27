package com.streamvault.data.local.dao

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.streamvault.data.local.entity.SearchIndexFillEntity
import kotlinx.coroutines.flow.Flow

data class VodLabelNames(
    val genre: String?,
    @ColumnInfo(name = "category_name") val categoryName: String?
)

data class ChannelGroupNames(
    @ColumnInfo(name = "group_title") val groupTitle: String?,
    @ColumnInfo(name = "category_name") val categoryName: String?
)

/**
 * Searches of the folded indexes. `match` comes from `toFoldedFtsQuery` and `folded` from `SearchIndexText.fold`.
 * CROSS JOIN keeps the index as the outer loop. Ranking: whole name, start of name, start of a word, other.
 */
@Dao
interface FoldedSearchDao {
    @Query(
        """
        SELECT c.id FROM channels_search_fts CROSS JOIN channels c ON c.id = channels_search_fts.rowid
        WHERE channels_search_fts MATCH :match
          AND c.provider_id = :providerId
          AND (:categoryId IS NULL OR c.category_id = :categoryId OR EXISTS (
              SELECT 1 FROM channel_category_memberships membership
              WHERE membership.provider_id = :providerId AND membership.category_id = :categoryId AND membership.channel_id = c.id))
        ORDER BY CASE
            WHEN channels_search_fts.search_name = :folded OR instr(channels_search_fts.search_name, :folded || '|') = 1 THEN 0
            WHEN instr(channels_search_fts.search_name, :folded) = 1 THEN 1
            WHEN instr(channels_search_fts.search_name, ' ' || :folded) > 0 THEN 2
            ELSE 3 END, c.name, c.id
        LIMIT :limit
        """
    )
    fun channelIds(providerId: Long, categoryId: Long?, match: String, folded: String, limit: Int): Flow<List<Long>>

    @Query(
        """
        SELECT m.id FROM movies_search_fts CROSS JOIN movies m ON m.id = movies_search_fts.rowid
        WHERE movies_search_fts MATCH :match
          AND m.provider_id = :providerId
          AND (:categoryId IS NULL OR m.category_id = :categoryId)
          AND (:includeProtected OR (m.is_user_protected = 0 AND m.is_adult = 0))
        ORDER BY CASE
            WHEN movies_search_fts.search_name = :folded OR instr(movies_search_fts.search_name, :folded || '|') = 1 THEN 0
            WHEN instr(movies_search_fts.search_name, :folded) = 1 THEN 1
            WHEN instr(movies_search_fts.search_name, ' ' || :folded) > 0 THEN 2
            ELSE 3 END, m.sort_name, m.id
        LIMIT :limit OFFSET :offset
        """
    )
    fun movieIds(
        providerId: Long, categoryId: Long?, match: String, folded: String,
        includeProtected: Boolean, limit: Int, offset: Int
    ): Flow<List<Long>>

    @Query(
        """
        SELECT s.id FROM series_search_fts CROSS JOIN series s ON s.id = series_search_fts.rowid
        WHERE series_search_fts MATCH :match
          AND s.provider_id = :providerId
          AND (:categoryId IS NULL OR s.category_id = :categoryId)
          AND (:includeProtected OR (s.is_user_protected = 0 AND s.is_adult = 0))
        ORDER BY CASE
            WHEN series_search_fts.search_name = :folded OR instr(series_search_fts.search_name, :folded || '|') = 1 THEN 0
            WHEN instr(series_search_fts.search_name, :folded) = 1 THEN 1
            WHEN instr(series_search_fts.search_name, ' ' || :folded) > 0 THEN 2
            ELSE 3 END, s.sort_name, s.id
        LIMIT :limit OFFSET :offset
        """
    )
    fun seriesIds(
        providerId: Long, categoryId: Long?, match: String, folded: String,
        includeProtected: Boolean, limit: Int, offset: Int
    ): Flow<List<Long>>

    // Text inside a word, which a token index cannot find, and genres and categories, which are not in the index.
    // Only used when the index has no match.

    /** [groups] are whole group and category names, passed like the labels of [movieIdsLabelled]. */
    @Query(
        """
        SELECT c.id FROM channels c JOIN channels_search_fts ON channels_search_fts.rowid = c.id
        WHERE c.provider_id = :providerId
          AND (:categoryId IS NULL OR c.category_id = :categoryId OR EXISTS (
              SELECT 1 FROM channel_category_memberships membership
              WHERE membership.provider_id = :providerId AND membership.category_id = :categoryId AND membership.channel_id = c.id))
          AND (instr(channels_search_fts.search_name, :folded) > 0
              OR c.group_title IN (SELECT label FROM (SELECT DISTINCT group_title AS label FROM channels WHERE provider_id = :providerId LIMIT -1)
                  WHERE instr(:groups, char(31) || label || char(31)) > 0)
              OR c.category_name IN (SELECT label FROM (SELECT DISTINCT category_name AS label FROM channels WHERE provider_id = :providerId LIMIT -1)
                  WHERE instr(:groups, char(31) || label || char(31)) > 0))
        ORDER BY c.name, c.id LIMIT :limit
        """
    )
    suspend fun channelIdsContaining(providerId: Long, categoryId: Long?, folded: String, groups: String, limit: Int): List<Long>

    @Query("SELECT DISTINCT group_title, category_name FROM channels WHERE provider_id = :providerId")
    suspend fun channelGroupNames(providerId: Long): List<ChannelGroupNames>

    @Query(
        """
        SELECT m.id FROM movies m JOIN movies_search_fts ON movies_search_fts.rowid = m.id
        WHERE m.provider_id = :providerId AND (:categoryId IS NULL OR m.category_id = :categoryId)
          AND (:includeProtected OR (m.is_user_protected = 0 AND m.is_adult = 0)) AND instr(movies_search_fts.search_name, :folded) > 0
        ORDER BY m.sort_name, m.id LIMIT :limit OFFSET :offset
        """
    )
    suspend fun movieIdsContaining(
        providerId: Long, categoryId: Long?, folded: String, includeProtected: Boolean, limit: Int, offset: Int
    ): List<Long>

    @Query("SELECT DISTINCT genre, category_name FROM movies WHERE provider_id = :providerId")
    suspend fun movieLabelNames(providerId: Long): List<VodLabelNames>

    /**
     * [labels] are whole genre and category values, each one between two `char(31)` separators: too many to bind one
     * by one. `LIMIT -1` makes SQLite compare each distinct value once; without it, it does so for every title.
     */
    @Query(
        """
        SELECT m.id FROM movies m
        WHERE m.provider_id = :providerId AND (:categoryId IS NULL OR m.category_id = :categoryId)
          AND (:includeProtected OR (m.is_user_protected = 0 AND m.is_adult = 0))
          AND (m.genre IN (SELECT label FROM (SELECT DISTINCT genre AS label FROM movies WHERE provider_id = :providerId LIMIT -1)
                  WHERE instr(:labels, char(31) || label || char(31)) > 0)
              OR m.category_name IN (SELECT label FROM (SELECT DISTINCT category_name AS label FROM movies WHERE provider_id = :providerId LIMIT -1)
                  WHERE instr(:labels, char(31) || label || char(31)) > 0))
        ORDER BY m.sort_name, m.id LIMIT :limit OFFSET :offset
        """
    )
    suspend fun movieIdsLabelled(
        providerId: Long, categoryId: Long?, labels: String, includeProtected: Boolean, limit: Int, offset: Int
    ): List<Long>

    @Query(
        """
        SELECT s.id FROM series s JOIN series_search_fts ON series_search_fts.rowid = s.id
        WHERE s.provider_id = :providerId AND (:categoryId IS NULL OR s.category_id = :categoryId)
          AND (:includeProtected OR (s.is_user_protected = 0 AND s.is_adult = 0)) AND instr(series_search_fts.search_name, :folded) > 0
        ORDER BY s.sort_name, s.id LIMIT :limit OFFSET :offset
        """
    )
    suspend fun seriesIdsContaining(
        providerId: Long, categoryId: Long?, folded: String, includeProtected: Boolean, limit: Int, offset: Int
    ): List<Long>

    @Query("SELECT DISTINCT genre, category_name FROM series WHERE provider_id = :providerId")
    suspend fun seriesLabelNames(providerId: Long): List<VodLabelNames>

    /**
     * [labels] are whole genre and category values, each one between two `char(31)` separators: too many to bind one
     * by one. `LIMIT -1` makes SQLite compare each distinct value once; without it, it does so for every title.
     */
    @Query(
        """
        SELECT s.id FROM series s
        WHERE s.provider_id = :providerId AND (:categoryId IS NULL OR s.category_id = :categoryId)
          AND (:includeProtected OR (s.is_user_protected = 0 AND s.is_adult = 0))
          AND (s.genre IN (SELECT label FROM (SELECT DISTINCT genre AS label FROM series WHERE provider_id = :providerId LIMIT -1)
                  WHERE instr(:labels, char(31) || label || char(31)) > 0)
              OR s.category_name IN (SELECT label FROM (SELECT DISTINCT category_name AS label FROM series WHERE provider_id = :providerId LIMIT -1)
                  WHERE instr(:labels, char(31) || label || char(31)) > 0))
        ORDER BY s.sort_name, s.id LIMIT :limit OFFSET :offset
        """
    )
    suspend fun seriesIdsLabelled(
        providerId: Long, categoryId: Long?, labels: String, includeProtected: Boolean, limit: Int, offset: Int
    ): List<Long>

    // What decides whether a match may be shown, as search hits without a rank. Order is not kept.

    @Query("SELECT 'LIVE' AS content_type, id AS content_id, name AS title, 0 AS section_rank, 0 AS match_rank, category_id, is_adult, is_user_protected, logical_group_id FROM channels WHERE id IN (:ids)")
    suspend fun channelHits(ids: List<Long>): List<SearchHitEntity>

    @Query("SELECT 'MOVIE' AS content_type, id AS content_id, name AS title, 0 AS section_rank, 0 AS match_rank, category_id, is_adult, is_user_protected, '' AS logical_group_id FROM movies WHERE id IN (:ids)")
    suspend fun movieHits(ids: List<Long>): List<SearchHitEntity>

    @Query("SELECT 'SERIES' AS content_type, id AS content_id, name AS title, 0 AS section_rank, 0 AS match_rank, category_id, is_adult, is_user_protected, '' AS logical_group_id FROM series WHERE id IN (:ids)")
    suspend fun seriesHits(ids: List<Long>): List<SearchHitEntity>
}

data class SearchFillRow(val id: Long, val name: String, @ColumnInfo(name = "is_indexed") val indexed: Boolean)

/** Reads and writes of the folded index fill. See `SearchIndexBuilder`. */
@Dao
interface SearchIndexFillDao {
    @Query("SELECT * FROM search_index_fill WHERE id = 1")
    fun observe(): Flow<SearchIndexFillEntity?>

    @Query("SELECT * FROM search_index_fill WHERE id = 1")
    suspend fun get(): SearchIndexFillEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun save(state: SearchIndexFillEntity)

    @Query("DELETE FROM search_index_fill")
    suspend fun finish()

    @Query("SELECT id, name, EXISTS(SELECT 1 FROM channels_search_fts WHERE rowid = channels.id) AS is_indexed FROM channels WHERE id > :after AND id <= :max ORDER BY id LIMIT :limit")
    suspend fun channelRows(after: Long, max: Long, limit: Int): List<SearchFillRow>

    @Query("SELECT id, name, EXISTS(SELECT 1 FROM movies_search_fts WHERE rowid = movies.id) AS is_indexed FROM movies WHERE id > :after AND id <= :max ORDER BY id LIMIT :limit")
    suspend fun movieRows(after: Long, max: Long, limit: Int): List<SearchFillRow>

    @Query("SELECT id, name, EXISTS(SELECT 1 FROM series_search_fts WHERE rowid = series.id) AS is_indexed FROM series WHERE id > :after AND id <= :max ORDER BY id LIMIT :limit")
    suspend fun seriesRows(after: Long, max: Long, limit: Int): List<SearchFillRow>

    @Query("SELECT COUNT(*) FROM channels WHERE id > :after AND id <= :max")
    suspend fun countChannels(after: Long, max: Long): Long

    @Query("SELECT COUNT(*) FROM movies WHERE id > :after AND id <= :max")
    suspend fun countMovies(after: Long, max: Long): Long

    @Query("SELECT COUNT(*) FROM series WHERE id > :after AND id <= :max")
    suspend fun countSeries(after: Long, max: Long): Long

    @Query("INSERT INTO channels_search_fts(rowid, search_name) VALUES (:id, :key)")
    suspend fun indexChannel(id: Long, key: String)

    @Query("INSERT INTO movies_search_fts(rowid, search_name) VALUES (:id, :key)")
    suspend fun indexMovie(id: Long, key: String)

    @Query("INSERT INTO series_search_fts(rowid, search_name) VALUES (:id, :key)")
    suspend fun indexSeries(id: Long, key: String)
}
