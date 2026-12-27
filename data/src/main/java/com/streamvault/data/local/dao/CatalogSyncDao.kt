package com.streamvault.data.local.dao

import androidx.room.Dao
import androidx.room.ColumnInfo
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.streamvault.data.local.entity.CategoryImportStageEntity
import com.streamvault.data.local.entity.ChannelCategoryImportStageEntity
import com.streamvault.data.local.entity.ChannelImportStageEntity
import com.streamvault.data.local.entity.MovieImportStageEntity
import com.streamvault.data.local.entity.SeriesImportStageEntity

data class ChannelStageCategorySummary(
  val categoryId: Long,
  val name: String,
  val isAdult: Boolean
)

data class M3uChannelStageCursor(
    // The stage table's implicit rowid keeps paged reconciliation in playlist order.
    @ColumnInfo(name = "row_id") val rowId: Long,
    @ColumnInfo(name = "stream_id") val streamId: Long,
    @ColumnInfo(name = "category_id") val categoryId: Long?
)

data class StagedNameRow(@ColumnInfo(name = "row_id") val rowId: Long, val name: String)

/** Category already staged for an M3U stream id; used to keep group copies of one stream. */
data class StagedStreamCategory(
    @ColumnInfo(name = "stream_id") val streamId: Long,
    @ColumnInfo(name = "category_id") val categoryId: Long?
)

@Dao
interface CatalogSyncDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertChannelStages(rows: List<ChannelImportStageEntity>)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertM3uChannelStagesIgnoringConflicts(rows: List<ChannelImportStageEntity>): List<Long>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertChannelCategoryStages(rows: List<ChannelCategoryImportStageEntity>)

    @Query(
        """
        DELETE FROM channel_category_import_stage
        WHERE provider_id = :providerId AND session_id = :sessionId
          AND stream_id = :streamId AND category_id = :categoryId
        """
    )
    suspend fun deleteChannelCategoryStage(providerId: Long, sessionId: Long, streamId: Long, categoryId: Long)

    @Query("DELETE FROM channel_category_import_stage WHERE provider_id = :providerId AND session_id = :sessionId")
    suspend fun clearChannelCategoryStages(providerId: Long, sessionId: Long)

    @Query("DELETE FROM channel_category_import_stage WHERE provider_id = :providerId")
    suspend fun clearProviderChannelCategoryStages(providerId: Long)

    @Query("SELECT * FROM channel_category_import_stage WHERE provider_id = :providerId AND session_id = :sessionId")
    suspend fun getChannelCategoryStages(providerId: Long, sessionId: Long): List<ChannelCategoryImportStageEntity>

    @Query("DELETE FROM channel_category_memberships WHERE provider_id = :providerId")
    suspend fun clearChannelCategoryMemberships(providerId: Long)

    /**
     * Rebuilds the secondary memberships of [providerId] from the staged import. Run right after
     * the channel rows are applied so every staged stream id resolves to its channel row.
     */
    @Query(
        """
        INSERT OR IGNORE INTO channel_category_memberships (channel_id, provider_id, category_id)
        SELECT c.id, c.provider_id, s.category_id
        FROM channel_category_import_stage AS s
        JOIN channels AS c ON c.provider_id = s.provider_id AND c.stream_id = s.stream_id
        WHERE s.session_id = :sessionId AND s.provider_id = :providerId
          AND (c.category_id IS NULL OR c.category_id <> s.category_id)
        """
    )
    suspend fun insertChannelCategoryMembershipsFromStage(providerId: Long, sessionId: Long)

    /** Channels that gained a secondary membership in a protected live category become protected. */
    @Query(
        """
        UPDATE channels SET is_user_protected = 1
        WHERE provider_id = :providerId AND is_user_protected = 0
          AND id IN (
              SELECT m.channel_id FROM channel_category_memberships AS m
              JOIN categories AS cat ON cat.provider_id = m.provider_id
                AND cat.category_id = m.category_id AND cat.type = 'LIVE'
              WHERE m.provider_id = :providerId AND cat.is_user_protected = 1
          )
        """
    )
    suspend fun protectChannelsInProtectedSecondaryCategories(providerId: Long)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertMovieStages(rows: List<MovieImportStageEntity>)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertM3uMovieStagesIgnoringConflicts(rows: List<MovieImportStageEntity>): List<Long>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertSeriesStages(rows: List<SeriesImportStageEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertCategoryStages(rows: List<CategoryImportStageEntity>)

    @Query("DELETE FROM channel_import_stage WHERE provider_id = :providerId AND session_id = :sessionId")
    suspend fun clearChannelStages(providerId: Long, sessionId: Long)

    // Keep the first completed category's row when a provider repeats a stream
    // in several categories. Failed attempts never reach this transfer.
    @Query("UPDATE OR IGNORE channel_import_stage SET session_id = :targetSessionId WHERE provider_id = :providerId AND session_id = :sourceSessionId")
    suspend fun moveCompletedChannelStages(providerId: Long, sourceSessionId: Long, targetSessionId: Long): Int

    @Query("DELETE FROM movie_import_stage WHERE provider_id = :providerId AND session_id = :sessionId")
    suspend fun clearMovieStages(providerId: Long, sessionId: Long)

    @Query("DELETE FROM series_import_stage WHERE provider_id = :providerId AND session_id = :sessionId")
    suspend fun clearSeriesStages(providerId: Long, sessionId: Long)

    @Query("DELETE FROM category_import_stage WHERE provider_id = :providerId AND session_id = :sessionId")
    suspend fun clearCategoryStages(providerId: Long, sessionId: Long)

    @Query("DELETE FROM channel_import_stage WHERE provider_id = :providerId")
    suspend fun clearProviderChannelStages(providerId: Long)

    @Query("DELETE FROM movie_import_stage WHERE provider_id = :providerId")
    suspend fun clearProviderMovieStages(providerId: Long)

    @Query("DELETE FROM series_import_stage WHERE provider_id = :providerId")
    suspend fun clearProviderSeriesStages(providerId: Long)

    @Query("DELETE FROM category_import_stage WHERE provider_id = :providerId")
    suspend fun clearProviderCategoryStages(providerId: Long)

    @Query("DELETE FROM category_import_stage WHERE provider_id = :providerId AND type = :type")
    suspend fun clearProviderCategoryStagesOfType(providerId: Long, type: String)

    @Query("SELECT * FROM category_import_stage WHERE provider_id = :providerId AND session_id = :sessionId AND type = :type")
    suspend fun getCategoryStages(providerId: Long, sessionId: Long, type: String): List<CategoryImportStageEntity>

    @Query("SELECT * FROM channel_import_stage WHERE provider_id = :providerId AND session_id = :sessionId")
    suspend fun getChannelStages(providerId: Long, sessionId: Long): List<ChannelImportStageEntity>

    @Query(
        """
        SELECT rowid AS row_id, stream_id, category_id
        FROM channel_import_stage
        WHERE provider_id = :providerId
          AND session_id = :sessionId
          AND (:afterRowId IS NULL OR rowid > :afterRowId)
        ORDER BY rowid
        LIMIT :limit
        """
    )
    suspend fun getM3uChannelStagePage(
        providerId: Long,
        sessionId: Long,
        afterRowId: Long?,
        limit: Int
    ): List<M3uChannelStageCursor>

    @Query(
        """
        SELECT rowid AS row_id, stream_id, category_id
        FROM channel_import_stage
        WHERE provider_id = :providerId
          AND session_id = :sessionId
          AND category_id IN (:categoryIds)
          AND (:afterRowId IS NULL OR rowid > :afterRowId)
        ORDER BY rowid
        LIMIT :limit
        """
    )
    suspend fun getM3uChannelStagePageForCategories(
        providerId: Long,
        sessionId: Long,
        afterRowId: Long?,
        categoryIds: List<Long>,
        limit: Int
    ): List<M3uChannelStageCursor>

    @Query("SELECT * FROM movie_import_stage WHERE provider_id = :providerId AND session_id = :sessionId")
    suspend fun getMovieStages(providerId: Long, sessionId: Long): List<MovieImportStageEntity>

    @Query("SELECT * FROM series_import_stage WHERE provider_id = :providerId AND session_id = :sessionId")
    suspend fun getSeriesStages(providerId: Long, sessionId: Long): List<SeriesImportStageEntity>

    @Query("SELECT COUNT(*) FROM channel_import_stage WHERE provider_id = :providerId AND session_id = :sessionId")
    suspend fun countChannelStages(providerId: Long, sessionId: Long): Int

    @Query("SELECT COUNT(*) FROM movie_import_stage WHERE provider_id = :providerId AND session_id = :sessionId")
    suspend fun countMovieStages(providerId: Long, sessionId: Long): Int

    // Rows staged before the upgrade to database 109 have no search_name. See SyncCatalogStore.fillSearchNames.

    @Query("SELECT rowid AS row_id, name FROM channel_import_stage WHERE session_id = :sessionId AND provider_id = :providerId AND search_name = '' AND rowid > :after ORDER BY rowid LIMIT :limit")
    suspend fun getChannelStagesWithoutSearchName(providerId: Long, sessionId: Long, after: Long, limit: Int): List<StagedNameRow>

    @Query("UPDATE channel_import_stage SET search_name = :searchName WHERE rowid = :rowId")
    suspend fun setChannelStageSearchName(rowId: Long, searchName: String)

    @Query("SELECT rowid AS row_id, name FROM movie_import_stage WHERE session_id = :sessionId AND provider_id = :providerId AND search_name = '' AND rowid > :after ORDER BY rowid LIMIT :limit")
    suspend fun getMovieStagesWithoutSearchName(providerId: Long, sessionId: Long, after: Long, limit: Int): List<StagedNameRow>

    @Query("UPDATE movie_import_stage SET search_name = :searchName WHERE rowid = :rowId")
    suspend fun setMovieStageSearchName(rowId: Long, searchName: String)

    @Query("SELECT rowid AS row_id, name FROM series_import_stage WHERE session_id = :sessionId AND provider_id = :providerId AND search_name = '' AND rowid > :after ORDER BY rowid LIMIT :limit")
    suspend fun getSeriesStagesWithoutSearchName(providerId: Long, sessionId: Long, after: Long, limit: Int): List<StagedNameRow>

    @Query("UPDATE series_import_stage SET search_name = :searchName WHERE rowid = :rowId")
    suspend fun setSeriesStageSearchName(rowId: Long, searchName: String)

    @Query("SELECT stream_id, category_id FROM channel_import_stage WHERE provider_id = :providerId AND session_id = :sessionId AND stream_id IN (:streamIds)")
    suspend fun getStagedChannelCategories(providerId: Long, sessionId: Long, streamIds: List<Long>): List<StagedStreamCategory>

    @Query("SELECT stream_id, category_id FROM movie_import_stage WHERE provider_id = :providerId AND session_id = :sessionId AND stream_id IN (:streamIds)")
    suspend fun getStagedMovieCategories(providerId: Long, sessionId: Long, streamIds: List<Long>): List<StagedStreamCategory>

    @Query("SELECT COUNT(*) FROM series_import_stage WHERE provider_id = :providerId AND session_id = :sessionId")
    suspend fun countSeriesStages(providerId: Long, sessionId: Long): Int

    @Query("SELECT COUNT(*) FROM category_import_stage WHERE provider_id = :providerId AND session_id = :sessionId AND type = :type")
    suspend fun countCategoryStages(providerId: Long, sessionId: Long, type: String): Int

    @Query(
      """
      SELECT
        category_id AS categoryId,
        COALESCE(
          MIN(CASE WHEN category_name IS NOT NULL AND TRIM(category_name) != '' THEN category_name END),
          'Category ' || category_id
        ) AS name,
        MAX(CASE WHEN is_adult THEN 1 ELSE 0 END) AS isAdult
      FROM channel_import_stage
      WHERE provider_id = :providerId
        AND session_id = :sessionId
        AND category_id IS NOT NULL
      GROUP BY category_id
      """
    )
    suspend fun getChannelStageCategorySummaries(
      providerId: Long,
      sessionId: Long
    ): List<ChannelStageCategorySummary>

    @Query(
        """
        UPDATE categories
        SET name = (
                SELECT stage.name
                FROM category_import_stage AS stage
                WHERE stage.session_id = :sessionId
                  AND stage.provider_id = :providerId
                  AND stage.type = :type
                  AND stage.category_id = categories.category_id
            ),
            parent_id = (
                SELECT stage.parent_id
                FROM category_import_stage AS stage
                WHERE stage.session_id = :sessionId
                  AND stage.provider_id = :providerId
                  AND stage.type = :type
                  AND stage.category_id = categories.category_id
            ),
            provider_order = (
                SELECT stage.provider_order
                FROM category_import_stage AS stage
                WHERE stage.session_id = :sessionId
                  AND stage.provider_id = :providerId
                  AND stage.type = :type
                  AND stage.category_id = categories.category_id
            ),
            is_adult = (
                SELECT stage.is_adult
                FROM category_import_stage AS stage
                WHERE stage.session_id = :sessionId
                  AND stage.provider_id = :providerId
                  AND stage.type = :type
                  AND stage.category_id = categories.category_id
            ),
            sync_fingerprint = (
                SELECT stage.sync_fingerprint
                FROM category_import_stage AS stage
                WHERE stage.session_id = :sessionId
                  AND stage.provider_id = :providerId
                  AND stage.type = :type
                  AND stage.category_id = categories.category_id
            )
        WHERE provider_id = :providerId
          AND type = :type
          AND EXISTS (
              SELECT 1
              FROM category_import_stage AS stage
              WHERE stage.session_id = :sessionId
                AND stage.provider_id = :providerId
                AND stage.type = :type
                AND stage.category_id = categories.category_id
                AND categories.sync_fingerprint != stage.sync_fingerprint
          )
        """
    )
    suspend fun updateChangedCategoriesFromStage(providerId: Long, sessionId: Long, type: String)

    @Query(
        """
        INSERT INTO categories (
            category_id,
            name,
            parent_id,
            type,
            provider_id,
            provider_order,
            is_adult,
            is_user_protected,
            sync_fingerprint
        )
        SELECT
            stage.category_id,
            stage.name,
            stage.parent_id,
            stage.type,
            stage.provider_id,
            stage.provider_order,
            stage.is_adult,
            0,
            stage.sync_fingerprint
        FROM category_import_stage AS stage
        WHERE stage.session_id = :sessionId
          AND stage.provider_id = :providerId
          AND stage.type = :type
          AND NOT EXISTS (
              SELECT 1
              FROM categories AS existing
              WHERE existing.provider_id = stage.provider_id
                AND existing.type = stage.type
                AND existing.category_id = stage.category_id
          )
        """
    )
    suspend fun insertMissingCategoriesFromStage(providerId: Long, sessionId: Long, type: String)

    /** A locked category stays when the list leaves it out: deleting it would drop the lock. */
    @Query(
        """
        DELETE FROM categories
        WHERE provider_id = :providerId
          AND type = :type
          AND is_user_protected = 0
          AND NOT EXISTS (
              SELECT 1
              FROM category_import_stage AS stage
              WHERE stage.session_id = :sessionId
                AND stage.provider_id = :providerId
                AND stage.type = :type
                AND stage.category_id = categories.category_id
          )
        """
    )
    suspend fun deleteStaleCategoriesForStage(providerId: Long, sessionId: Long, type: String)

    @Query(
        """
        UPDATE channels
        SET name = (
                SELECT stage.name
                FROM channel_import_stage AS stage
                WHERE stage.session_id = :sessionId
                  AND stage.provider_id = :providerId
                  AND stage.stream_id = channels.stream_id
            ),
            search_name = (
                SELECT stage.search_name
                FROM channel_import_stage AS stage
                WHERE stage.session_id = :sessionId
                  AND stage.provider_id = :providerId
                  AND stage.stream_id = channels.stream_id
            ),
            logo_url = (
                SELECT stage.logo_url
                FROM channel_import_stage AS stage
                WHERE stage.session_id = :sessionId
                  AND stage.provider_id = :providerId
                  AND stage.stream_id = channels.stream_id
            ),
            group_title = (
                SELECT stage.group_title
                FROM channel_import_stage AS stage
                WHERE stage.session_id = :sessionId
                  AND stage.provider_id = :providerId
                  AND stage.stream_id = channels.stream_id
            ),
            category_id = (
                SELECT stage.category_id
                FROM channel_import_stage AS stage
                WHERE stage.session_id = :sessionId
                  AND stage.provider_id = :providerId
                  AND stage.stream_id = channels.stream_id
            ),
            category_name = (
                SELECT stage.category_name
                FROM channel_import_stage AS stage
                WHERE stage.session_id = :sessionId
                  AND stage.provider_id = :providerId
                  AND stage.stream_id = channels.stream_id
            ),
            stream_url = (
                SELECT stage.stream_url
                FROM channel_import_stage AS stage
                WHERE stage.session_id = :sessionId
                  AND stage.provider_id = :providerId
                  AND stage.stream_id = channels.stream_id
            ),
            epg_channel_id = (
                SELECT stage.epg_channel_id
                FROM channel_import_stage AS stage
                WHERE stage.session_id = :sessionId
                  AND stage.provider_id = :providerId
                  AND stage.stream_id = channels.stream_id
            ),
            number = (
                SELECT stage.number
                FROM channel_import_stage AS stage
                WHERE stage.session_id = :sessionId
                  AND stage.provider_id = :providerId
                  AND stage.stream_id = channels.stream_id
            ),
            catch_up_supported = (
                SELECT stage.catch_up_supported
                FROM channel_import_stage AS stage
                WHERE stage.session_id = :sessionId
                  AND stage.provider_id = :providerId
                  AND stage.stream_id = channels.stream_id
            ),
            catch_up_days = (
                SELECT stage.catch_up_days
                FROM channel_import_stage AS stage
                WHERE stage.session_id = :sessionId
                  AND stage.provider_id = :providerId
                  AND stage.stream_id = channels.stream_id
            ),
            catchUpSource = (
                SELECT stage.catchUpSource
                FROM channel_import_stage AS stage
                WHERE stage.session_id = :sessionId
                  AND stage.provider_id = :providerId
                  AND stage.stream_id = channels.stream_id
            ),
            catch_up_type = (
                SELECT stage.catch_up_type
                FROM channel_import_stage AS stage
                WHERE stage.session_id = :sessionId
                  AND stage.provider_id = :providerId
                  AND stage.stream_id = channels.stream_id
            ),
            catch_up_correction_seconds = (
                SELECT stage.catch_up_correction_seconds
                FROM channel_import_stage AS stage
                WHERE stage.session_id = :sessionId
                  AND stage.provider_id = :providerId
                  AND stage.stream_id = channels.stream_id
            ),
            epg_shift_minutes = (
                SELECT stage.epg_shift_minutes
                FROM channel_import_stage AS stage
                WHERE stage.session_id = :sessionId
                  AND stage.provider_id = :providerId
                  AND stage.stream_id = channels.stream_id
            ),
            logical_group_id = (
                SELECT stage.logical_group_id
                FROM channel_import_stage AS stage
                WHERE stage.session_id = :sessionId
                  AND stage.provider_id = :providerId
                  AND stage.stream_id = channels.stream_id
            ),
            error_count = (
                SELECT stage.error_count
                FROM channel_import_stage AS stage
                WHERE stage.session_id = :sessionId
                  AND stage.provider_id = :providerId
                  AND stage.stream_id = channels.stream_id
            ),
            is_adult = (
                SELECT stage.is_adult
                FROM channel_import_stage AS stage
                WHERE stage.session_id = :sessionId
                  AND stage.provider_id = :providerId
                  AND stage.stream_id = channels.stream_id
            ),
            playback_metadata_json = (
                SELECT stage.playback_metadata_json
                FROM channel_import_stage AS stage
                WHERE stage.session_id = :sessionId
                  AND stage.provider_id = :providerId
                  AND stage.stream_id = channels.stream_id
            ),
            sync_fingerprint = (
                SELECT stage.sync_fingerprint
                FROM channel_import_stage AS stage
                WHERE stage.session_id = :sessionId
                  AND stage.provider_id = :providerId
                  AND stage.stream_id = channels.stream_id
            )
        WHERE provider_id = :providerId
          AND EXISTS (
              SELECT 1
              FROM channel_import_stage AS stage
              WHERE stage.session_id = :sessionId
                AND stage.provider_id = :providerId
                AND stage.stream_id = channels.stream_id
                AND channels.sync_fingerprint != stage.sync_fingerprint
          )
          AND channels.stream_id BETWEEN :fromKey AND :toKey
        """
    )
    suspend fun updateChangedChannelsFromStageInRange(providerId: Long, sessionId: Long, fromKey: Long, toKey: Long)

    suspend fun updateChangedChannelsFromStage(providerId: Long, sessionId: Long) =
        updateChangedChannelsFromStageInRange(providerId, sessionId, Long.MIN_VALUE, Long.MAX_VALUE)

    @Query(
        """
        SELECT COUNT(*) FROM channels AS c
        JOIN channel_import_stage AS stage
          ON stage.session_id = :sessionId AND stage.provider_id = c.provider_id AND stage.stream_id = c.stream_id
        WHERE c.provider_id = :providerId
          AND c.stream_id BETWEEN :fromKey AND :toKey
          AND c.sort_order != stage.sort_order
        """
    )
    suspend fun countMovedChannelsInRange(providerId: Long, sessionId: Long, fromKey: Long, toKey: Long): Int

    @Query(
        """
        UPDATE channels
        SET sort_order = (
                SELECT stage.sort_order
                FROM channel_import_stage AS stage
                WHERE stage.session_id = :sessionId
                  AND stage.provider_id = :providerId
                  AND stage.stream_id = channels.stream_id
            )
        WHERE provider_id = :providerId
          AND channels.stream_id BETWEEN :fromKey AND :toKey
          AND EXISTS (
              SELECT 1
              FROM channel_import_stage AS stage
              WHERE stage.session_id = :sessionId
                AND stage.provider_id = :providerId
                AND stage.stream_id = channels.stream_id
                AND channels.sort_order != stage.sort_order
          )
        """
    )
    suspend fun updateChannelSortOrderFromStageInRange(providerId: Long, sessionId: Long, fromKey: Long, toKey: Long)

    /**
     * The position is not part of the sync fingerprint: a moved channel gets only its `sort_order`
     * rewritten. [keepingSearchIndex] stops that write from re-indexing the names for search.
     */
    suspend fun updateChannelPositionsFromStage(
        providerId: Long,
        sessionId: Long,
        fromKey: Long,
        toKey: Long,
        keepingSearchIndex: suspend (suspend () -> Unit) -> Unit
    ) {
        if (countMovedChannelsInRange(providerId, sessionId, fromKey, toKey) == 0) return
        keepingSearchIndex { updateChannelSortOrderFromStageInRange(providerId, sessionId, fromKey, toKey) }
    }

    @Query(
        """
        INSERT INTO channels (
            stream_id,
            name,
            search_name,
            logo_url,
            group_title,
            category_id,
            category_name,
            stream_url,
            epg_channel_id,
            number,
            sort_order,
            catch_up_supported,
            catch_up_days,
            catchUpSource,
            catch_up_type,
            catch_up_correction_seconds,
            epg_shift_minutes,
            logical_group_id,
            error_count,
            provider_id,
            is_adult,
            is_user_protected,
            playback_metadata_json,
            sync_fingerprint
        )
        SELECT
            stage.stream_id,
            stage.name,
            stage.search_name,
            stage.logo_url,
            stage.group_title,
            stage.category_id,
            stage.category_name,
            stage.stream_url,
            stage.epg_channel_id,
            stage.number,
            stage.sort_order,
            stage.catch_up_supported,
            stage.catch_up_days,
            stage.catchUpSource,
            stage.catch_up_type,
            stage.catch_up_correction_seconds,
            stage.epg_shift_minutes,
            stage.logical_group_id,
            stage.error_count,
            stage.provider_id,
            stage.is_adult,
            CASE WHEN EXISTS (
                SELECT 1 FROM categories AS category
                WHERE category.provider_id = stage.provider_id
                  AND category.category_id = stage.category_id
                  AND category.type = 'LIVE'
                  AND category.is_user_protected = 1
            ) OR EXISTS (
                SELECT 1 FROM channel_category_import_stage AS secondary
                JOIN categories AS category
                  ON category.provider_id = secondary.provider_id
                 AND category.category_id = secondary.category_id
                 AND category.type = 'LIVE'
                WHERE secondary.session_id = stage.session_id
                  AND secondary.provider_id = stage.provider_id
                  AND secondary.stream_id = stage.stream_id
                  AND category.is_user_protected = 1
            ) THEN 1 ELSE 0 END,
            stage.playback_metadata_json,
            stage.sync_fingerprint
        FROM channel_import_stage AS stage
        WHERE stage.session_id = :sessionId
          AND stage.provider_id = :providerId
          AND stage.stream_id BETWEEN :fromKey AND :toKey
          AND NOT EXISTS (
              SELECT 1
              FROM channels AS existing
              WHERE existing.provider_id = stage.provider_id
                AND existing.stream_id = stage.stream_id
          )
        """
    )
    suspend fun insertMissingChannelsFromStageInRange(providerId: Long, sessionId: Long, fromKey: Long, toKey: Long)

    suspend fun insertMissingChannelsFromStage(providerId: Long, sessionId: Long) =
        insertMissingChannelsFromStageInRange(providerId, sessionId, Long.MIN_VALUE, Long.MAX_VALUE)

    @Query(
        """
        DELETE FROM channels
        WHERE provider_id = :providerId
          AND channels.stream_id BETWEEN :fromKey AND :toKey
          AND NOT EXISTS (
              SELECT 1
              FROM channel_import_stage AS stage
              WHERE stage.session_id = :sessionId
                AND stage.provider_id = :providerId
                AND stage.stream_id = channels.stream_id
          )
        """
    )
    suspend fun deleteStaleChannelsForStageInRange(providerId: Long, sessionId: Long, fromKey: Long, toKey: Long)

    suspend fun deleteStaleChannelsForStage(providerId: Long, sessionId: Long) =
        deleteStaleChannelsForStageInRange(providerId, sessionId, Long.MIN_VALUE, Long.MAX_VALUE)

    @Query(
        """
        DELETE FROM channels
        WHERE provider_id = :providerId
          AND category_id IN (:categoryIds)
          AND NOT EXISTS (
              SELECT 1
              FROM channel_import_stage AS stage
              WHERE stage.session_id = :sessionId
                AND stage.provider_id = :providerId
                AND stage.stream_id = channels.stream_id
          )
        """
    )
    suspend fun deleteStaleChannelsForStageInCategories(
        providerId: Long,
        sessionId: Long,
        categoryIds: List<Long>
    )

    @Query(
        """
        UPDATE movies
        SET name = (
                SELECT stage.name
                FROM movie_import_stage AS stage
                WHERE stage.session_id = :sessionId
                  AND stage.provider_id = :providerId
                  AND stage.stream_id = movies.stream_id
            ),
            search_name = (
                SELECT stage.search_name
                FROM movie_import_stage AS stage
                WHERE stage.session_id = :sessionId
                  AND stage.provider_id = :providerId
                  AND stage.stream_id = movies.stream_id
            ),
            sort_name = (
                SELECT stage.sort_name
                FROM movie_import_stage AS stage
                WHERE stage.session_id = :sessionId
                  AND stage.provider_id = :providerId
                  AND stage.stream_id = movies.stream_id
            ),
            poster_url = (
                SELECT stage.poster_url
                FROM movie_import_stage AS stage
                WHERE stage.session_id = :sessionId
                  AND stage.provider_id = :providerId
                  AND stage.stream_id = movies.stream_id
            ),
            backdrop_url = (
                SELECT stage.backdrop_url
                FROM movie_import_stage AS stage
                WHERE stage.session_id = :sessionId
                  AND stage.provider_id = :providerId
                  AND stage.stream_id = movies.stream_id
            ),
            category_id = (
                SELECT stage.category_id
                FROM movie_import_stage AS stage
                WHERE stage.session_id = :sessionId
                  AND stage.provider_id = :providerId
                  AND stage.stream_id = movies.stream_id
            ),
            category_name = (
                SELECT stage.category_name
                FROM movie_import_stage AS stage
                WHERE stage.session_id = :sessionId
                  AND stage.provider_id = :providerId
                  AND stage.stream_id = movies.stream_id
            ),
            stream_url = (
                SELECT stage.stream_url
                FROM movie_import_stage AS stage
                WHERE stage.session_id = :sessionId
                  AND stage.provider_id = :providerId
                  AND stage.stream_id = movies.stream_id
            ),
            container_extension = (
                SELECT stage.container_extension
                FROM movie_import_stage AS stage
                WHERE stage.session_id = :sessionId
                  AND stage.provider_id = :providerId
                  AND stage.stream_id = movies.stream_id
            ),
            plot = (
                SELECT stage.plot
                FROM movie_import_stage AS stage
                WHERE stage.session_id = :sessionId
                  AND stage.provider_id = :providerId
                  AND stage.stream_id = movies.stream_id
            ),
            cast = (
                SELECT stage.cast
                FROM movie_import_stage AS stage
                WHERE stage.session_id = :sessionId
                  AND stage.provider_id = :providerId
                  AND stage.stream_id = movies.stream_id
            ),
            director = (
                SELECT stage.director
                FROM movie_import_stage AS stage
                WHERE stage.session_id = :sessionId
                  AND stage.provider_id = :providerId
                  AND stage.stream_id = movies.stream_id
            ),
            genre = (
                SELECT stage.genre
                FROM movie_import_stage AS stage
                WHERE stage.session_id = :sessionId
                  AND stage.provider_id = :providerId
                  AND stage.stream_id = movies.stream_id
            ),
            release_date = (
                SELECT stage.release_date
                FROM movie_import_stage AS stage
                WHERE stage.session_id = :sessionId
                  AND stage.provider_id = :providerId
                  AND stage.stream_id = movies.stream_id
            ),
            duration = (
                SELECT stage.duration
                FROM movie_import_stage AS stage
                WHERE stage.session_id = :sessionId
                  AND stage.provider_id = :providerId
                  AND stage.stream_id = movies.stream_id
            ),
            duration_seconds = (
                SELECT stage.duration_seconds
                FROM movie_import_stage AS stage
                WHERE stage.session_id = :sessionId
                  AND stage.provider_id = :providerId
                  AND stage.stream_id = movies.stream_id
            ),
            rating = (
                SELECT stage.rating
                FROM movie_import_stage AS stage
                WHERE stage.session_id = :sessionId
                  AND stage.provider_id = :providerId
                  AND stage.stream_id = movies.stream_id
            ),
            year = (
                SELECT stage.year
                FROM movie_import_stage AS stage
                WHERE stage.session_id = :sessionId
                  AND stage.provider_id = :providerId
                  AND stage.stream_id = movies.stream_id
            ),
            tmdb_id = (
                SELECT stage.tmdb_id
                FROM movie_import_stage AS stage
                WHERE stage.session_id = :sessionId
                  AND stage.provider_id = :providerId
                  AND stage.stream_id = movies.stream_id
            ),
            youtube_trailer = (
                SELECT stage.youtube_trailer
                FROM movie_import_stage AS stage
                WHERE stage.session_id = :sessionId
                  AND stage.provider_id = :providerId
                  AND stage.stream_id = movies.stream_id
            ),
            is_adult = (
                SELECT stage.is_adult
                FROM movie_import_stage AS stage
                WHERE stage.session_id = :sessionId
                  AND stage.provider_id = :providerId
                  AND stage.stream_id = movies.stream_id
            ),
            playback_metadata_json = (
                SELECT stage.playback_metadata_json
                FROM movie_import_stage AS stage
                WHERE stage.session_id = :sessionId
                  AND stage.provider_id = :providerId
                  AND stage.stream_id = movies.stream_id
            ),
            sync_fingerprint = (
                SELECT stage.sync_fingerprint
                FROM movie_import_stage AS stage
                WHERE stage.session_id = :sessionId
                  AND stage.provider_id = :providerId
                  AND stage.stream_id = movies.stream_id
            )
        WHERE provider_id = :providerId
          AND EXISTS (
              SELECT 1
              FROM movie_import_stage AS stage
              WHERE stage.session_id = :sessionId
                AND stage.provider_id = :providerId
                AND stage.stream_id = movies.stream_id
                AND (movies.sync_fingerprint != stage.sync_fingerprint OR movies.sort_name != stage.sort_name)
          )
          AND movies.stream_id BETWEEN :fromKey AND :toKey
        """
    )
    suspend fun updateChangedMoviesFromStageInRange(providerId: Long, sessionId: Long, fromKey: Long, toKey: Long)

    suspend fun updateChangedMoviesFromStage(providerId: Long, sessionId: Long) =
        updateChangedMoviesFromStageInRange(providerId, sessionId, Long.MIN_VALUE, Long.MAX_VALUE)

    @Query(
        """
        INSERT INTO movies (
            stream_id,
            name,
            search_name,
            sort_name,
            poster_url,
            backdrop_url,
            category_id,
            category_name,
            stream_url,
            container_extension,
            plot,
            cast,
            director,
            genre,
            release_date,
            duration,
            duration_seconds,
            rating,
            year,
            tmdb_id,
            youtube_trailer,
            provider_id,
            watch_progress,
            watch_count,
            last_watched_at,
            is_adult,
            is_user_protected,
            playback_metadata_json,
            sync_fingerprint,
            added_at,
            cache_state,
            detail_hydrated_at,
            remote_stale_at
        )
        SELECT
            stage.stream_id,
            stage.name,
            stage.search_name,
            stage.sort_name,
            stage.poster_url,
            stage.backdrop_url,
            stage.category_id,
            stage.category_name,
            stage.stream_url,
            stage.container_extension,
            stage.plot,
            stage.cast,
            stage.director,
            stage.genre,
            stage.release_date,
            stage.duration,
            stage.duration_seconds,
            stage.rating,
            stage.year,
            stage.tmdb_id,
            stage.youtube_trailer,
            stage.provider_id,
            0,
            0,
            0,
            stage.is_adult,
            CASE WHEN EXISTS (
                SELECT 1 FROM categories AS category
                WHERE category.provider_id = stage.provider_id
                  AND category.category_id = stage.category_id
                  AND category.type IN ('MOVIE', 'VOD')
                  AND category.is_user_protected = 1
            ) THEN 1 ELSE 0 END,
            stage.playback_metadata_json,
            stage.sync_fingerprint,
            stage.added_at,
            'SUMMARY_ONLY',
            0,
            0
        FROM movie_import_stage AS stage
        WHERE stage.session_id = :sessionId
          AND stage.provider_id = :providerId
          AND stage.stream_id BETWEEN :fromKey AND :toKey
          AND NOT EXISTS (
              SELECT 1
              FROM movies AS existing
              WHERE existing.provider_id = stage.provider_id
                AND existing.stream_id = stage.stream_id
          )
        """
    )
    suspend fun insertMissingMoviesFromStageInRange(providerId: Long, sessionId: Long, fromKey: Long, toKey: Long)

    suspend fun insertMissingMoviesFromStage(providerId: Long, sessionId: Long) =
        insertMissingMoviesFromStageInRange(providerId, sessionId, Long.MIN_VALUE, Long.MAX_VALUE)

    @Query(
        """
        DELETE FROM movies
        WHERE provider_id = :providerId
          AND movies.stream_id BETWEEN :fromKey AND :toKey
          AND NOT EXISTS (
              SELECT 1
              FROM movie_import_stage AS stage
              WHERE stage.session_id = :sessionId
                AND stage.provider_id = :providerId
                AND stage.stream_id = movies.stream_id
          )
        """
    )
    suspend fun deleteStaleMoviesForStageInRange(providerId: Long, sessionId: Long, fromKey: Long, toKey: Long)

    suspend fun deleteStaleMoviesForStage(providerId: Long, sessionId: Long) =
        deleteStaleMoviesForStageInRange(providerId, sessionId, Long.MIN_VALUE, Long.MAX_VALUE)

    @Query(
        """
        UPDATE series
        SET name = (
                SELECT stage.name
                FROM series_import_stage AS stage
                WHERE stage.session_id = :sessionId
                  AND stage.provider_id = :providerId
                  AND stage.provider_series_key = COALESCE(NULLIF(series.provider_series_id, ''), CAST(series.series_id AS TEXT))
            ),
            search_name = (
                SELECT stage.search_name
                FROM series_import_stage AS stage
                WHERE stage.session_id = :sessionId
                  AND stage.provider_id = :providerId
                  AND stage.provider_series_key = COALESCE(NULLIF(series.provider_series_id, ''), CAST(series.series_id AS TEXT))
            ),
            sort_name = (
                SELECT stage.sort_name
                FROM series_import_stage AS stage
                WHERE stage.session_id = :sessionId
                  AND stage.provider_id = :providerId
                  AND stage.provider_series_key = COALESCE(NULLIF(series.provider_series_id, ''), CAST(series.series_id AS TEXT))
            ),
            poster_url = (
                SELECT stage.poster_url
                FROM series_import_stage AS stage
                WHERE stage.session_id = :sessionId
                  AND stage.provider_id = :providerId
                  AND stage.provider_series_key = COALESCE(NULLIF(series.provider_series_id, ''), CAST(series.series_id AS TEXT))
            ),
            backdrop_url = (
                SELECT stage.backdrop_url
                FROM series_import_stage AS stage
                WHERE stage.session_id = :sessionId
                  AND stage.provider_id = :providerId
                  AND stage.provider_series_key = COALESCE(NULLIF(series.provider_series_id, ''), CAST(series.series_id AS TEXT))
            ),
            category_id = (
                SELECT stage.category_id
                FROM series_import_stage AS stage
                WHERE stage.session_id = :sessionId
                  AND stage.provider_id = :providerId
                  AND stage.provider_series_key = COALESCE(NULLIF(series.provider_series_id, ''), CAST(series.series_id AS TEXT))
            ),
            category_name = (
                SELECT stage.category_name
                FROM series_import_stage AS stage
                WHERE stage.session_id = :sessionId
                  AND stage.provider_id = :providerId
                  AND stage.provider_series_key = COALESCE(NULLIF(series.provider_series_id, ''), CAST(series.series_id AS TEXT))
            ),
            plot = (
                SELECT stage.plot
                FROM series_import_stage AS stage
                WHERE stage.session_id = :sessionId
                  AND stage.provider_id = :providerId
                  AND stage.provider_series_key = COALESCE(NULLIF(series.provider_series_id, ''), CAST(series.series_id AS TEXT))
            ),
            cast = (
                SELECT stage.cast
                FROM series_import_stage AS stage
                WHERE stage.session_id = :sessionId
                  AND stage.provider_id = :providerId
                  AND stage.provider_series_key = COALESCE(NULLIF(series.provider_series_id, ''), CAST(series.series_id AS TEXT))
            ),
            director = (
                SELECT stage.director
                FROM series_import_stage AS stage
                WHERE stage.session_id = :sessionId
                  AND stage.provider_id = :providerId
                  AND stage.provider_series_key = COALESCE(NULLIF(series.provider_series_id, ''), CAST(series.series_id AS TEXT))
            ),
            genre = (
                SELECT stage.genre
                FROM series_import_stage AS stage
                WHERE stage.session_id = :sessionId
                  AND stage.provider_id = :providerId
                  AND stage.provider_series_key = COALESCE(NULLIF(series.provider_series_id, ''), CAST(series.series_id AS TEXT))
            ),
            release_date = (
                SELECT stage.release_date
                FROM series_import_stage AS stage
                WHERE stage.session_id = :sessionId
                  AND stage.provider_id = :providerId
                  AND stage.provider_series_key = COALESCE(NULLIF(series.provider_series_id, ''), CAST(series.series_id AS TEXT))
            ),
            rating = (
                SELECT stage.rating
                FROM series_import_stage AS stage
                WHERE stage.session_id = :sessionId
                  AND stage.provider_id = :providerId
                  AND stage.provider_series_key = COALESCE(NULLIF(series.provider_series_id, ''), CAST(series.series_id AS TEXT))
            ),
            tmdb_id = (
                SELECT stage.tmdb_id
                FROM series_import_stage AS stage
                WHERE stage.session_id = :sessionId
                  AND stage.provider_id = :providerId
                  AND stage.provider_series_key = COALESCE(NULLIF(series.provider_series_id, ''), CAST(series.series_id AS TEXT))
            ),
            youtube_trailer = (
                SELECT stage.youtube_trailer
                FROM series_import_stage AS stage
                WHERE stage.session_id = :sessionId
                  AND stage.provider_id = :providerId
                  AND stage.provider_series_key = COALESCE(NULLIF(series.provider_series_id, ''), CAST(series.series_id AS TEXT))
            ),
            episode_run_time = (
                SELECT stage.episode_run_time
                FROM series_import_stage AS stage
                WHERE stage.session_id = :sessionId
                  AND stage.provider_id = :providerId
                  AND stage.provider_series_key = COALESCE(NULLIF(series.provider_series_id, ''), CAST(series.series_id AS TEXT))
            ),
            last_modified = (
                SELECT stage.last_modified
                FROM series_import_stage AS stage
                WHERE stage.session_id = :sessionId
                  AND stage.provider_id = :providerId
                  AND stage.provider_series_key = COALESCE(NULLIF(series.provider_series_id, ''), CAST(series.series_id AS TEXT))
            ),
            provider_series_id = (
                SELECT stage.provider_series_id
                FROM series_import_stage AS stage
                WHERE stage.session_id = :sessionId
                  AND stage.provider_id = :providerId
                  AND stage.provider_series_key = COALESCE(NULLIF(series.provider_series_id, ''), CAST(series.series_id AS TEXT))
            ),
            is_adult = (
                SELECT stage.is_adult
                FROM series_import_stage AS stage
                WHERE stage.session_id = :sessionId
                  AND stage.provider_id = :providerId
                  AND stage.provider_series_key = COALESCE(NULLIF(series.provider_series_id, ''), CAST(series.series_id AS TEXT))
            ),
            sync_fingerprint = (
                SELECT stage.sync_fingerprint
                FROM series_import_stage AS stage
                WHERE stage.session_id = :sessionId
                  AND stage.provider_id = :providerId
                  AND stage.provider_series_key = COALESCE(NULLIF(series.provider_series_id, ''), CAST(series.series_id AS TEXT))
            )
        WHERE provider_id = :providerId
          AND EXISTS (
              SELECT 1
              FROM series_import_stage AS stage
              WHERE stage.session_id = :sessionId
                AND stage.provider_id = :providerId
                AND stage.provider_series_key = COALESCE(NULLIF(series.provider_series_id, ''), CAST(series.series_id AS TEXT))
                AND (series.sync_fingerprint != stage.sync_fingerprint OR series.sort_name != stage.sort_name)
          )
          AND series.id BETWEEN :fromKey AND :toKey
        """
    )
    /** Range is over the live row's primary key (`series.id`); the stage key is a text expression. */
    suspend fun updateChangedSeriesFromStageInRange(providerId: Long, sessionId: Long, fromKey: Long, toKey: Long)

    suspend fun updateChangedSeriesFromStage(providerId: Long, sessionId: Long) =
        updateChangedSeriesFromStageInRange(providerId, sessionId, Long.MIN_VALUE, Long.MAX_VALUE)

    @Query(
        """
        INSERT INTO series (
            series_id,
            provider_series_id,
            name,
            search_name,
            sort_name,
            poster_url,
            backdrop_url,
            category_id,
            category_name,
            plot,
            cast,
            director,
            genre,
            release_date,
            rating,
            tmdb_id,
            youtube_trailer,
            episode_run_time,
            last_modified,
            provider_id,
            is_adult,
            is_user_protected,
            sync_fingerprint,
            cache_state,
            detail_hydrated_at,
            remote_stale_at,
            catalog_origin
        )
        SELECT
            stage.series_id,
            stage.provider_series_id,
            stage.name,
            stage.search_name,
            stage.sort_name,
            stage.poster_url,
            stage.backdrop_url,
            stage.category_id,
            stage.category_name,
            stage.plot,
            stage.cast,
            stage.director,
            stage.genre,
            stage.release_date,
            stage.rating,
            stage.tmdb_id,
            stage.youtube_trailer,
            stage.episode_run_time,
            stage.last_modified,
            stage.provider_id,
            stage.is_adult,
            CASE WHEN EXISTS (
                SELECT 1 FROM categories AS category
                WHERE category.provider_id = stage.provider_id
                  AND category.category_id = stage.category_id
                  AND category.type = 'SERIES'
                  AND category.is_user_protected = 1
            ) THEN 1 ELSE 0 END,
            stage.sync_fingerprint,
            'SUMMARY_ONLY',
            0,
            0,
            'NATIVE'
        FROM series_import_stage AS stage
        WHERE stage.session_id = :sessionId
          AND stage.provider_id = :providerId
          AND stage.rowid BETWEEN :fromKey AND :toKey
          -- Not NOT EXISTS: no index matches the key expression, so it would scan the series per staged row.
          AND stage.provider_series_key NOT IN (
              SELECT COALESCE(NULLIF(existing.provider_series_id, ''), CAST(existing.series_id AS TEXT))
              FROM series AS existing
              WHERE existing.provider_id = :providerId
          )
        """
    )
    /** Range is over the stage table's implicit rowid; the stage key is a text expression. */
    suspend fun insertMissingSeriesFromStageInRange(providerId: Long, sessionId: Long, fromKey: Long, toKey: Long)

    suspend fun insertMissingSeriesFromStage(providerId: Long, sessionId: Long) =
        insertMissingSeriesFromStageInRange(providerId, sessionId, Long.MIN_VALUE, Long.MAX_VALUE)

    @Query(
        """
        DELETE FROM series
        WHERE provider_id = :providerId
          AND series.id BETWEEN :fromKey AND :toKey
          AND NOT EXISTS (
              SELECT 1
              FROM series_import_stage AS stage
              WHERE stage.session_id = :sessionId
                AND stage.provider_id = :providerId
                AND stage.provider_series_key = COALESCE(NULLIF(series.provider_series_id, ''), CAST(series.series_id AS TEXT))
          )
        """
    )
    /** Range is over the live row's primary key (`series.id`). */
    suspend fun deleteStaleSeriesForStageInRange(providerId: Long, sessionId: Long, fromKey: Long, toKey: Long)

    suspend fun deleteStaleSeriesForStage(providerId: Long, sessionId: Long) =
        deleteStaleSeriesForStageInRange(providerId, sessionId, Long.MIN_VALUE, Long.MAX_VALUE)

    // ── Batch boundaries (sorted key lists the batched apply splits into ranges) ──

    @Query(
        """
        SELECT stream_id FROM channel_import_stage WHERE session_id = :sessionId AND provider_id = :providerId
        UNION
        SELECT stream_id FROM channels WHERE provider_id = :providerId
        ORDER BY 1
        """
    )
    suspend fun getChannelBatchKeys(providerId: Long, sessionId: Long): List<Long>

    @Query(
        """
        SELECT stream_id FROM movie_import_stage WHERE session_id = :sessionId AND provider_id = :providerId
        UNION
        SELECT stream_id FROM movies WHERE provider_id = :providerId
        ORDER BY 1
        """
    )
    suspend fun getMovieBatchKeys(providerId: Long, sessionId: Long): List<Long>

    @Query("SELECT id FROM series WHERE provider_id = :providerId ORDER BY id")
    suspend fun getSeriesLiveBatchKeys(providerId: Long): List<Long>

    @Query("SELECT rowid FROM series_import_stage WHERE session_id = :sessionId AND provider_id = :providerId ORDER BY rowid")
    suspend fun getSeriesStageBatchKeys(providerId: Long, sessionId: Long): List<Long>

    // ── FTS bulk rebuild (call once after each bulk catalog write, outside the transaction) ──

    @Query("INSERT INTO channels_fts(channels_fts) VALUES('rebuild')")
    suspend fun rebuildChannelFts()

    @Query("INSERT INTO movies_fts(movies_fts) VALUES('rebuild')")
    suspend fun rebuildMovieFts()

    @Query("INSERT INTO series_fts(series_fts) VALUES('rebuild')")
    suspend fun rebuildSeriesFts()
}
