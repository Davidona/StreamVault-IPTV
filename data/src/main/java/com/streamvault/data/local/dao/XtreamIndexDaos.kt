package com.streamvault.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import com.streamvault.data.local.entity.XtreamContentIndexEntity
import com.streamvault.data.local.entity.XtreamIndexJobEntity
import kotlinx.coroutines.flow.Flow

@Dao
abstract class XtreamContentIndexDao {
    @Query(
        """
        SELECT * FROM xtream_content_index
        WHERE provider_id = :providerId AND content_type = :contentType
        ORDER BY name COLLATE NOCASE ASC
        """
    )
    abstract fun observeByProviderAndType(
        providerId: Long,
        contentType: String
    ): Flow<List<XtreamContentIndexEntity>>

    @Query(
        """
        SELECT * FROM xtream_content_index
        WHERE provider_id = :providerId
          AND content_type = :contentType
          AND remote_id = :remoteId
        LIMIT 1
        """
    )
    abstract suspend fun getByRemoteId(
        providerId: Long,
        contentType: String,
        remoteId: String
    ): XtreamContentIndexEntity?

    @Query(
        """
        SELECT * FROM xtream_content_index
        WHERE provider_id = :providerId
          AND content_type = :contentType
          AND remote_id IN (:remoteIds)
        """
    )
    abstract suspend fun getByRemoteIds(
        providerId: Long,
        contentType: String,
        remoteIds: List<String>
    ): List<XtreamContentIndexEntity>

    @Query(
        """
        SELECT COUNT(*) FROM xtream_content_index
        WHERE provider_id = :providerId
          AND content_type = :contentType
          AND stale_state = 'ACTIVE'
        """
    )
    abstract suspend fun countActiveRows(providerId: Long, contentType: String): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract suspend fun upsert(entity: XtreamContentIndexEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract suspend fun upsertAll(entities: List<XtreamContentIndexEntity>)

    @Query(
        """
        UPDATE xtream_content_index
        SET local_content_id = :localContentId,
            image_url = COALESCE(:imageUrl, image_url),
            detail_hydrated_at = :detailHydratedAt,
            error_state = NULL
        WHERE provider_id = :providerId
          AND content_type = :contentType
          AND remote_id = :remoteId
        """
    )
    abstract suspend fun markDetailHydrated(
        providerId: Long,
        contentType: String,
        remoteId: String,
        localContentId: Long,
        imageUrl: String?,
        detailHydratedAt: Long
    ): Int

    @Query(
        """
        UPDATE xtream_content_index
        SET error_state = :errorState
        WHERE provider_id = :providerId
          AND content_type = :contentType
          AND remote_id = :remoteId
        """
    )
    abstract suspend fun markDetailHydrationError(
        providerId: Long,
        contentType: String,
        remoteId: String,
        errorState: String
    ): Int

    @Query(
        """
        UPDATE xtream_content_index
        SET stale_state = 'STALE_REMOTE',
            error_state = NULL
        WHERE provider_id = :providerId
          AND content_type IN ('MOVIE', 'SERIES')
        """
    )
    abstract suspend fun markVodAndSeriesRowsStaleForRebuild(providerId: Long): Int

    @Query(
        """
        UPDATE xtream_content_index
        SET stale_state = 'STALE_REMOTE',
            error_state = NULL
        WHERE provider_id = :providerId
          AND content_type = :contentType
        """
    )
    abstract suspend fun markRowsStaleForProviderAndType(providerId: Long, contentType: String): Int

    @Query("""
        UPDATE xtream_content_index SET stale_state = 'ACTIVE', error_state = NULL
        WHERE provider_id = :providerId AND content_type = :contentType AND (
            (:contentType = 'MOVIE' AND local_content_id IN
                (SELECT id FROM movies WHERE provider_id = :providerId AND category_id = :categoryId)) OR
            (:contentType = 'SERIES' AND local_content_id IN
                (SELECT id FROM series WHERE provider_id = :providerId AND category_id = :categoryId))
        )
    """)
    abstract suspend fun markCategoryRowsFresh(providerId: Long, contentType: String, categoryId: Long): Int

    @Query("DELETE FROM xtream_content_index WHERE provider_id = :providerId")
    abstract suspend fun deleteByProvider(providerId: Long): Int

    @Query("DELETE FROM xtream_content_index WHERE provider_id = :providerId AND content_type = :contentType")
    abstract suspend fun deleteByProviderAndType(providerId: Long, contentType: String): Int

    @Query("""
        INSERT INTO xtream_content_index (
            provider_id, content_type, remote_id, local_content_id, name,
            category_id, category_name, image_url, container_extension, rating,
            added_at, remote_updated_at, is_adult, indexed_at, detail_hydrated_at,
            stale_state, error_state, sync_fingerprint
        )
        SELECT provider_id, 'LIVE', CAST(stream_id AS TEXT),
            CASE WHEN id > 0 THEN id ELSE NULL END, name,
            category_id, COALESCE(category_name, group_title), logo_url, NULL, 0,
            0, 0, is_adult, :indexedAt, :indexedAt, 'ACTIVE', NULL, sync_fingerprint
        FROM channels WHERE provider_id = :providerId
    """)
    protected abstract suspend fun insertLiveIndexFromChannels(providerId: Long, indexedAt: Long)

    @Query("SELECT COUNT(*) FROM xtream_content_index WHERE provider_id = :providerId AND content_type = 'LIVE'")
    abstract suspend fun countLiveIndex(providerId: Long): Int

    // ---- Short-transaction (batched) primitives, driven by XtreamIndexBatcher ----
    // Each statement below touches at most one batch of rows so it can run as its own short write
    // transaction. Index rows are walked by SQLite rowid (xtream_content_index is a rowid table).

    /**
     * Upper rowid (inclusive) of the next batch of at most [limit] rows of [providerId]/[contentType]
     * with rowid greater than [afterRowId], or null when no rows are left.
     */
    @Query(
        """
        SELECT MAX(rid) FROM (
            SELECT rowid AS rid FROM xtream_content_index
            WHERE provider_id = :providerId AND content_type = :contentType AND rowid > :afterRowId
            ORDER BY rowid LIMIT :limit
        )
        """
    )
    abstract suspend fun nextIndexRowIdBoundary(providerId: Long, contentType: String, afterRowId: Long, limit: Int): Long?

    /** Same as [nextIndexRowIdBoundary] but only over rows not seen in the current snapshot (indexed_at = 0). */
    @Query(
        """
        SELECT MAX(rid) FROM (
            SELECT rowid AS rid FROM xtream_content_index
            WHERE provider_id = :providerId AND content_type = :contentType AND indexed_at = 0 AND rowid > :afterRowId
            ORDER BY rowid LIMIT :limit
        )
        """
    )
    abstract suspend fun nextUnseenRowIdBoundary(providerId: Long, contentType: String, afterRowId: Long, limit: Int): Long?

    @Query(
        """
        UPDATE xtream_content_index SET indexed_at = 0
        WHERE provider_id = :providerId AND content_type = :contentType
          AND rowid > :afterRowId AND rowid <= :toRowId AND indexed_at <> 0
        """
    )
    abstract suspend fun beginSnapshotInRowRange(providerId: Long, contentType: String, afterRowId: Long, toRowId: Long): Int

    @Query(
        """
        UPDATE xtream_content_index SET stale_state = 'STALE_REMOTE', error_state = NULL
        WHERE provider_id = :providerId AND content_type = :contentType
          AND rowid > :afterRowId AND rowid <= :toRowId
        """
    )
    abstract suspend fun markStaleInRowRange(providerId: Long, contentType: String, afterRowId: Long, toRowId: Long): Int

    /** Upper stream_id (inclusive) of the next batch of at most [limit] channels after [afterStreamId]. */
    @Query(
        """
        SELECT MAX(sid) FROM (
            SELECT stream_id AS sid FROM channels
            WHERE provider_id = :providerId AND stream_id > :afterStreamId
            ORDER BY stream_id LIMIT :limit
        )
        """
    )
    abstract suspend fun nextChannelStreamIdBoundary(providerId: Long, afterStreamId: Long, limit: Int): Long?

    /** Same row content as [insertLiveIndexFromChannels], for one stream_id range; replaces an existing row in place. */
    @Query("""
        INSERT OR REPLACE INTO xtream_content_index (
            provider_id, content_type, remote_id, local_content_id, name,
            category_id, category_name, image_url, container_extension, rating,
            added_at, remote_updated_at, is_adult, indexed_at, detail_hydrated_at,
            stale_state, error_state, sync_fingerprint
        )
        SELECT provider_id, 'LIVE', CAST(stream_id AS TEXT),
            CASE WHEN id > 0 THEN id ELSE NULL END, name,
            category_id, COALESCE(category_name, group_title), logo_url, NULL, 0,
            0, 0, is_adult, :indexedAt, :indexedAt, 'ACTIVE', NULL, sync_fingerprint
        FROM channels
        WHERE provider_id = :providerId AND stream_id > :afterStreamId AND stream_id <= :toStreamId
    """)
    abstract suspend fun upsertLiveIndexFromChannelsInRange(providerId: Long, indexedAt: Long, afterStreamId: Long, toStreamId: Long)

    /** Removes LIVE index rows (within a rowid range) whose channel no longer exists. */
    @Query(
        """
        DELETE FROM xtream_content_index
        WHERE provider_id = :providerId AND content_type = 'LIVE'
          AND rowid > :afterRowId AND rowid <= :toRowId
          AND NOT EXISTS (
              SELECT 1 FROM channels c
              WHERE c.provider_id = xtream_content_index.provider_id
                AND c.stream_id = CAST(xtream_content_index.remote_id AS INTEGER)
                AND CAST(c.stream_id AS TEXT) = xtream_content_index.remote_id
          )
        """
    )
    abstract suspend fun deleteLiveIndexMissingChannelInRowRange(providerId: Long, afterRowId: Long, toRowId: Long): Int

    @Query(
        """
        DELETE FROM movies WHERE provider_id = :providerId AND CAST(stream_id AS TEXT) IN (
            SELECT remote_id FROM xtream_content_index
            WHERE provider_id = :providerId AND content_type = 'MOVIE' AND indexed_at = 0
              AND rowid > :afterRowId AND rowid <= :toRowId)
        """
    )
    protected abstract suspend fun deleteUnseenMoviesInRowRange(providerId: Long, afterRowId: Long, toRowId: Long): Int

    @Query(
        """
        DELETE FROM series WHERE provider_id = :providerId
          AND COALESCE(NULLIF(provider_series_id, ''), CAST(series_id AS TEXT)) IN (
            SELECT remote_id FROM xtream_content_index
            WHERE provider_id = :providerId AND content_type = 'SERIES' AND indexed_at = 0
              AND rowid > :afterRowId AND rowid <= :toRowId)
        """
    )
    protected abstract suspend fun deleteUnseenSeriesInRowRange(providerId: Long, afterRowId: Long, toRowId: Long): Int

    @Query(
        """
        DELETE FROM xtream_content_index
        WHERE provider_id = :providerId AND content_type = :contentType AND indexed_at = 0
          AND rowid > :afterRowId AND rowid <= :toRowId
        """
    )
    protected abstract suspend fun deleteUnseenIndexRowsInRowRange(providerId: Long, contentType: String, afterRowId: Long, toRowId: Long): Int

    /**
     * One batch of [pruneCompletedSnapshot]: removes the content rows and then the index rows of the
     * unseen index rows in one rowid range, atomically, so a content row is never deleted while the
     * index row that marks it unseen survives (or the reverse).
     */
    @Transaction
    open suspend fun pruneCompletedSnapshotInRowRange(
        providerId: Long,
        contentType: String,
        afterRowId: Long,
        toRowId: Long
    ): Int {
        val deleted = when (contentType) {
            "MOVIE" -> deleteUnseenMoviesInRowRange(providerId, afterRowId, toRowId)
            "SERIES" -> deleteUnseenSeriesInRowRange(providerId, afterRowId, toRowId)
            else -> error("Unsupported snapshot type")
        }
        deleteUnseenIndexRowsInRowRange(providerId, contentType, afterRowId, toRowId)
        return deleted
    }

    @Transaction
    open suspend fun replaceLiveIndexFromChannels(providerId: Long, indexedAt: Long): Int {
        deleteByProviderAndType(providerId, "LIVE")
        insertLiveIndexFromChannels(providerId, indexedAt)
        return countLiveIndex(providerId)
    }

    @Query(
        """
        DELETE FROM movies
        WHERE provider_id = :providerId
          AND EXISTS (
              SELECT 1
              FROM xtream_content_index
              WHERE xtream_content_index.provider_id = movies.provider_id
                AND xtream_content_index.content_type = 'MOVIE'
                AND xtream_content_index.stale_state = 'STALE_REMOTE'
                AND xtream_content_index.remote_id = CAST(movies.stream_id AS TEXT)
          )
        """
    )
    protected abstract suspend fun pruneStaleMovieRows(providerId: Long): Int

    @Query(
        """
        DELETE FROM series
        WHERE provider_id = :providerId
          AND EXISTS (
              SELECT 1
              FROM xtream_content_index
              WHERE xtream_content_index.provider_id = series.provider_id
                AND xtream_content_index.content_type = 'SERIES'
                AND xtream_content_index.stale_state = 'STALE_REMOTE'
                AND xtream_content_index.remote_id = COALESCE(NULLIF(series.provider_series_id, ''), CAST(series.series_id AS TEXT))
          )
        """
    )
    protected abstract suspend fun pruneStaleSeriesRows(providerId: Long): Int

    @Query(
        """
        DELETE FROM xtream_content_index
        WHERE content_type = 'LIVE'
          AND local_content_id IS NOT NULL
          AND NOT EXISTS (
              SELECT 1
              FROM channels
              WHERE channels.id = xtream_content_index.local_content_id
                AND channels.provider_id = xtream_content_index.provider_id
          )
        """
    )
    protected abstract suspend fun pruneOrphanLiveRows(): Int

    @Query(
        """
        DELETE FROM xtream_content_index
        WHERE content_type = 'MOVIE'
          AND local_content_id IS NOT NULL
          AND NOT EXISTS (
              SELECT 1
              FROM movies
              WHERE movies.id = xtream_content_index.local_content_id
                AND movies.provider_id = xtream_content_index.provider_id
          )
        """
    )
    protected abstract suspend fun pruneOrphanMovieRows(): Int

    @Query(
        """
        DELETE FROM xtream_content_index
        WHERE content_type = 'SERIES'
          AND local_content_id IS NOT NULL
          AND NOT EXISTS (
              SELECT 1
              FROM series
              WHERE series.id = xtream_content_index.local_content_id
                AND series.provider_id = xtream_content_index.provider_id
          )
        """
    )
    protected abstract suspend fun pruneOrphanSeriesRows(): Int

    @Transaction
    open suspend fun pruneOrphanLocalContentRows(): Int =
        pruneOrphanLiveRows() + pruneOrphanMovieRows() + pruneOrphanSeriesRows()

    // Coverage uses indexed_at rather than stale_state so cached search results remain usable.
    @Query("UPDATE xtream_content_index SET indexed_at = 0 WHERE provider_id = :providerId AND content_type = :contentType")
    abstract suspend fun beginSnapshot(providerId: Long, contentType: String): Int

    @Query("DELETE FROM xtream_content_index WHERE provider_id = :providerId AND content_type = :contentType AND indexed_at = 0")
    protected abstract suspend fun deleteUnseenIndexRows(providerId: Long, contentType: String): Int

    @Query("""DELETE FROM movies WHERE provider_id = :providerId AND CAST(stream_id AS TEXT) IN
        (SELECT remote_id FROM xtream_content_index WHERE provider_id = :providerId AND content_type = 'MOVIE' AND indexed_at = 0)""")
    protected abstract suspend fun deleteUnseenMovies(providerId: Long): Int

    @Query("""DELETE FROM series WHERE provider_id = :providerId AND COALESCE(NULLIF(provider_series_id, ''), CAST(series_id AS TEXT)) IN
        (SELECT remote_id FROM xtream_content_index WHERE provider_id = :providerId AND content_type = 'SERIES' AND indexed_at = 0)""")
    protected abstract suspend fun deleteUnseenSeries(providerId: Long): Int

    /** Only a complete successful snapshot may remove remotely deleted content. */
    @Transaction
    open suspend fun pruneCompletedSnapshot(providerId: Long, contentType: String): Int {
        val deleted = when (contentType) {
            "MOVIE" -> deleteUnseenMovies(providerId)
            "SERIES" -> deleteUnseenSeries(providerId)
            else -> error("Unsupported snapshot type")
        }
        deleteUnseenIndexRows(providerId, contentType)
        return deleted
    }

    @Transaction
    open suspend fun pruneStaleLocalContentRows(providerId: Long, contentType: String): Int {
        val deleted = when (contentType) {
            "MOVIE" -> pruneStaleMovieRows(providerId)
            "SERIES" -> pruneStaleSeriesRows(providerId)
            else -> 0
        }
        deleteByProviderAndType(providerId, contentType)
        return deleted
    }
}

@Dao
interface XtreamIndexJobDao {
    @Query("SELECT * FROM xtream_index_jobs ORDER BY provider_id ASC, section ASC")
    fun observeAll(): Flow<List<XtreamIndexJobEntity>>

    @Query("SELECT * FROM xtream_index_jobs WHERE provider_id = :providerId ORDER BY section ASC")
    fun observeForProvider(providerId: Long): Flow<List<XtreamIndexJobEntity>>

    @Query("SELECT * FROM xtream_index_jobs WHERE provider_id = :providerId AND section = :section")
    suspend fun get(providerId: Long, section: String): XtreamIndexJobEntity?

    @Query(
        """
        SELECT EXISTS(
            SELECT 1 FROM xtream_index_jobs
            WHERE provider_id = :providerId
              AND section = 'LIVE'
              AND state IN ('QUEUED', 'RUNNING')
        )
        """
    )
    // The guide only needs live channels. Movie and series indexing can take hours on large
    // panels, so it must not hold the guide back.
    suspend fun hasPendingLiveCatalogWork(providerId: Long): Boolean

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: XtreamIndexJobEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(entities: List<XtreamIndexJobEntity>)

    @Query(
        """
        UPDATE xtream_index_jobs
        SET priority_category_id = :categoryId,
            priority_requested_at = :requestedAt,
            state = CASE
                WHEN state IN ('IDLE', 'SUCCESS', 'STALE', 'FAILED_RETRYABLE', 'PARTIAL') THEN 'QUEUED'
                ELSE state
            END,
            updated_at = :requestedAt
        WHERE provider_id = :providerId AND section = :section
        """
    )
    suspend fun requestCategoryPriority(
        providerId: Long,
        section: String,
        categoryId: Long,
        requestedAt: Long
    ): Int

    /** True while any section of the provider still has index work that a worker should pick up. */
    @Query(
        """
        SELECT EXISTS(
            SELECT 1 FROM xtream_index_jobs
            WHERE provider_id = :providerId
              AND state IN ('QUEUED', 'RUNNING', 'PARTIAL', 'FAILED_RETRYABLE')
        )
        """
    )
    suspend fun hasPendingWork(providerId: Long): Boolean

    /**
     * Marks one section's job DISABLED after the user turned that section off, and clears its
     * progress so a later re-enable starts a fresh crawl instead of resuming a purged one.
     */
    @Query(
        """
        UPDATE xtream_index_jobs
        SET state = 'DISABLED',
            total_categories = 0,
            completed_categories = 0,
            next_category_index = 0,
            failed_categories = 0,
            indexed_rows = 0,
            skipped_malformed_rows = 0,
            deleted_pruned_rows = 0,
            priority_category_id = NULL,
            priority_requested_at = 0,
            last_error = NULL,
            last_attempt_at = 0,
            last_success_at = 0,
            updated_at = :updatedAt
        WHERE provider_id = :providerId AND section = :section
        """
    )
    suspend fun disableSection(providerId: Long, section: String, updatedAt: Long): Int

    @Query("DELETE FROM xtream_index_jobs WHERE provider_id = :providerId")
    suspend fun deleteByProvider(providerId: Long): Int
}
