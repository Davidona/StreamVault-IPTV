package com.streamvault.data.local.dao

import androidx.room.*
import androidx.sqlite.db.SupportSQLiteQuery
import com.streamvault.data.epg.mergeWithCurrentPins
import com.streamvault.data.local.entity.*
import com.streamvault.data.sync.isReusedRemoteId
import com.streamvault.domain.model.ProviderStatus
import com.streamvault.domain.model.ProviderType
import kotlinx.coroutines.flow.Flow

/** Id, name and stored sort key of a catalog row, used to re-key legacy `sort_name` values. */
data class SortKeyRekeyRow(
    val id: Long,
    val name: String,
    @ColumnInfo(name = "sort_name") val sortName: String
)

/** What matching a restored item by name or URL needs, without loading whole catalog rows. */
data class CatalogNameEntry(
    val id: Long,
    val name: String,
    val streamUrl: String? = null,
    val seriesId: Long? = null
)

data class RemoteIdMapping(
    @ColumnInfo(name = "id") val id: Long,
    @ColumnInfo(name = "remote_id") val remoteId: Long
)

data class ChannelLogicalGroupRow(
    @ColumnInfo(name = "id") val id: Long,
    @ColumnInfo(name = "logical_group_id") val logicalGroupId: String
)

data class SeriesRemoteIdMapping(
    @ColumnInfo(name = "id") val id: Long,
    @ColumnInfo(name = "remote_id") val remoteId: String
)

data class TmdbIdMapping(
    @ColumnInfo(name = "tmdb_id") val tmdbId: Long
)

@Dao
abstract class ProviderDao {
    @Query("SELECT * FROM providers ORDER BY created_at DESC")
    abstract fun getAll(): Flow<List<ProviderEntity>>

    @Query("SELECT * FROM providers ORDER BY created_at DESC")
    abstract suspend fun getAllSync(): List<ProviderEntity>

    @Query("SELECT * FROM providers WHERE is_active = 1 LIMIT 1")
    abstract fun getActive(): Flow<ProviderEntity?>

    @Query("SELECT * FROM providers WHERE id = :id")
    abstract suspend fun getById(id: Long): ProviderEntity?

    @Query("SELECT * FROM providers WHERE id = :id")
    abstract fun getByIdSync(id: Long): ProviderEntity?

    @Query("SELECT * FROM providers WHERE id IN (:ids)")
    abstract suspend fun getByIds(ids: List<Long>): List<ProviderEntity>

    @Query("SELECT * FROM providers WHERE type = :type")
    abstract fun getByTypeSync(type: ProviderType): List<ProviderEntity>

    // ABORT, not REPLACE: a REPLACE conflict deletes the old parent row first and would cascade-delete
    // every channel, movie, series, favorite and history row of that provider.
    @Insert(onConflict = OnConflictStrategy.ABORT)
    protected abstract suspend fun insertDirect(provider: ProviderEntity): Long

    @Update
    protected abstract suspend fun updateDirect(provider: ProviderEntity)

    @Query("DELETE FROM providers WHERE id = :id")
    abstract suspend fun delete(id: Long)

    /**
     * User-edit write: only the editable column. `is_active`, `status` and `last_synced_at` are
     * owned by sync and activation, so a stale edit copy must never overwrite them.
     */
    @Query("UPDATE providers SET name = :name WHERE id = :id")
    abstract suspend fun updateName(id: Long, name: String)

    @Query("UPDATE providers SET is_active = 0")
    abstract suspend fun deactivateAll()

    @Query("UPDATE providers SET is_active = 1 WHERE id = :id")
    abstract suspend fun activate(id: Long)

    @Query("UPDATE providers SET last_synced_at = :timestamp WHERE id = :id")
    abstract suspend fun updateSyncTime(id: Long, timestamp: Long)

    /**
     * Targeted status writes for sync workers. They touch only the named columns so a long sync
     * never overwrites a concurrent rename/URL edit with a stale full-row copy.
     */
    @Query("UPDATE providers SET status = :status WHERE id = :id")
    abstract suspend fun updateStatus(id: Long, status: ProviderStatus)

    @Query("UPDATE providers SET status = :status, last_synced_at = :lastSyncedAt WHERE id = :id")
    abstract suspend fun updateStatusAndSyncTime(id: Long, status: ProviderStatus, lastSyncedAt: Long)

    @Query("UPDATE providers SET status = :status, is_active = 0 WHERE id = :id")
    abstract suspend fun updateStatusAndDeactivate(id: Long, status: ProviderStatus)

    @Query(
        "UPDATE providers SET status = :status, last_synced_at = :lastSyncedAt, is_active = 0 WHERE id = :id"
    )
    abstract suspend fun updateStatusAndSyncTimeAndDeactivate(
        id: Long,
        status: ProviderStatus,
        lastSyncedAt: Long
    )

    @Transaction
    open suspend fun insert(provider: ProviderEntity): Long {
        if (provider.isActive) {
            deactivateAll()
        }
        return insertDirect(provider)
    }

    @Transaction
    open suspend fun update(provider: ProviderEntity) {
        if (provider.isActive) {
            deactivateAll()
        }
        updateDirect(provider)
    }

    /** Atomically deactivates all providers then activates the given one. */
    @Transaction
    open suspend fun setActive(id: Long) {
        deactivateAll()
        activate(id)
    }
}

/** Minimal projection read by the normalized channel search fallback (not a Room entity). */
data class ChannelSearchCandidate(
    val id: Long,
    val name: String,
    @ColumnInfo(name = "group_title") val groupTitle: String? = null,
    @ColumnInfo(name = "category_name") val categoryName: String? = null
)

/** Minimal projections read by the normalized movie/series search fallback (not Room entities). */
data class MovieSearchCandidate(
    val id: Long,
    val name: String,
    val genre: String? = null,
    @ColumnInfo(name = "category_name") val categoryName: String? = null,
    val year: String? = null
)

data class SeriesSearchCandidate(
    val id: Long,
    val name: String,
    val genre: String? = null,
    @ColumnInfo(name = "category_name") val categoryName: String? = null
)

@Dao
abstract class ChannelDao {
    @Query("SELECT EXISTS(SELECT 1 FROM channel_epg_mappings WHERE provider_id = :providerId AND provider_channel_id = :channelId AND source_type = 'EXTERNAL')")
    abstract suspend fun hasExternalGuide(providerId: Long, channelId: Long): Boolean

    @Query("SELECT id FROM channels WHERE provider_id = :providerId AND epg_channel_id = :epgChannelId ORDER BY number ASC, sort_order ASC, id ASC LIMIT 1")
    abstract suspend fun findIdByEpgChannelId(providerId: Long, epgChannelId: String): Long?

    @Query("SELECT id FROM channels WHERE provider_id = :providerId AND (is_adult = 1 OR is_user_protected = 1)")
    abstract fun observeProtectedIds(providerId: Long): Flow<List<Long>>

    @Query(
        """
        SELECT id, name, stream_url, category_id, number, sort_order, provider_id,
               is_adult, is_user_protected, logical_group_id, error_count, group_title, epg_channel_id, stream_id
        FROM channels
        WHERE provider_id = :providerId
        ORDER BY number ASC, sort_order ASC, id ASC
        """
    )
    abstract suspend fun getPickerRows(providerId: Long): List<ChannelPickerRow>

    /** [getPickerRows], emitted again when the channels table changes. */
    @Query(
        """
        SELECT id, name, stream_url, category_id, number, sort_order, provider_id,
               is_adult, is_user_protected, logical_group_id, error_count, group_title, epg_channel_id, stream_id
        FROM channels
        WHERE provider_id = :providerId
        ORDER BY number ASC, sort_order ASC, id ASC
        """
    )
    abstract fun observePickerRows(providerId: Long): Flow<List<ChannelPickerRow>>

    @Query(
        """
        SELECT id, name, stream_url, category_id, number, sort_order, provider_id,
               is_adult, is_user_protected, logical_group_id, error_count, group_title, epg_channel_id, stream_id
        FROM channels
        WHERE provider_id = :providerId AND id IN (SELECT id FROM channels WHERE provider_id = :providerId AND category_id = :categoryId UNION ALL SELECT channel_id FROM channel_category_memberships WHERE provider_id = :providerId AND category_id = :categoryId)
        ORDER BY number ASC, sort_order ASC, id ASC
        """
    )
    abstract suspend fun getPickerRowsByCategory(providerId: Long, categoryId: Long): List<ChannelPickerRow>

    @Query(
        """
        SELECT c.id, c.stream_id, c.name, c.logo_url, c.group_title, c.category_id, c.category_name, c.stream_url,
               c.epg_channel_id, c.number, c.sort_order, c.catch_up_supported, c.catch_up_days, c.catchUpSource,
               c.catch_up_type, c.catch_up_correction_seconds, c.epg_shift_minutes,
               c.provider_id,
               (SELECT guide_source_policy FROM provider_configs WHERE provider_id = c.provider_id) AS guide_source_policy,
               (SELECT channel_logo_source_policy FROM provider_configs WHERE provider_id = c.provider_id) AS channel_logo_source_policy,
               ec.icon_url AS epg_icon_url,
               c.is_adult, c.is_user_protected, c.logical_group_id, c.error_count
        FROM channels c
        JOIN providers p ON p.id = c.provider_id
        LEFT JOIN channel_epg_mappings cem ON cem.provider_channel_id = c.id AND cem.provider_id = c.provider_id
        LEFT JOIN epg_channels ec ON ec.epg_source_id = cem.epg_source_id AND ec.xmltv_channel_id = cem.xmltv_channel_id
        WHERE c.provider_id = :providerId
        ORDER BY c.number ASC, c.sort_order ASC, c.id ASC
        """
    )
    abstract fun getByProvider(providerId: Long): Flow<List<ChannelBrowseEntity>>

    @Query(
        """
        SELECT c.id, c.stream_id, c.name, c.logo_url, c.group_title, c.category_id, c.category_name, c.stream_url,
               c.epg_channel_id, c.number, c.sort_order, c.catch_up_supported, c.catch_up_days, c.catchUpSource,
               c.catch_up_type, c.catch_up_correction_seconds, c.epg_shift_minutes,
               c.provider_id,
               (SELECT guide_source_policy FROM provider_configs WHERE provider_id = c.provider_id) AS guide_source_policy,
               (SELECT channel_logo_source_policy FROM provider_configs WHERE provider_id = c.provider_id) AS channel_logo_source_policy,
               ec.icon_url AS epg_icon_url,
               c.is_adult, c.is_user_protected, c.logical_group_id, c.error_count
        FROM channels c
        JOIN providers p ON p.id = c.provider_id
        LEFT JOIN channel_epg_mappings cem ON cem.provider_channel_id = c.id AND cem.provider_id = c.provider_id
        LEFT JOIN epg_channels ec ON ec.epg_source_id = cem.epg_source_id AND ec.xmltv_channel_id = cem.xmltv_channel_id
        WHERE c.provider_id = :providerId AND c.error_count = 0
        ORDER BY c.number ASC, c.sort_order ASC, c.id ASC
        """
    )
    abstract fun getByProviderWithoutErrors(providerId: Long): Flow<List<ChannelBrowseEntity>>

    @Query(
        """
        SELECT c.id, c.stream_id, c.name, c.logo_url, c.group_title, c.category_id, c.category_name, c.stream_url,
               c.epg_channel_id, c.number, c.sort_order, c.catch_up_supported, c.catch_up_days, c.catchUpSource,
               c.catch_up_type, c.catch_up_correction_seconds, c.epg_shift_minutes,
               c.provider_id,
               (SELECT guide_source_policy FROM provider_configs WHERE provider_id = c.provider_id) AS guide_source_policy,
               (SELECT channel_logo_source_policy FROM provider_configs WHERE provider_id = c.provider_id) AS channel_logo_source_policy,
               ec.icon_url AS epg_icon_url,
               c.is_adult, c.is_user_protected, c.logical_group_id, c.error_count
        FROM channels c
        JOIN providers p ON p.id = c.provider_id
        LEFT JOIN channel_epg_mappings cem ON cem.provider_channel_id = c.id AND cem.provider_id = c.provider_id
        LEFT JOIN epg_channels ec ON ec.epg_source_id = cem.epg_source_id AND ec.xmltv_channel_id = cem.xmltv_channel_id
        WHERE c.provider_id = :providerId AND c.error_count = 0
        ORDER BY c.number ASC, c.sort_order ASC, c.id ASC
        LIMIT :limit
        """
    )
    abstract fun getByProviderWithoutErrorsBrowsePage(providerId: Long, limit: Int): Flow<List<ChannelBrowseEntity>>

    @Query(
        """
        SELECT c.id, c.stream_id, c.name, c.logo_url, c.group_title, c.category_id, c.category_name, c.stream_url,
               c.epg_channel_id, c.number, c.sort_order, c.catch_up_supported, c.catch_up_days, c.catchUpSource,
               c.catch_up_type, c.catch_up_correction_seconds, c.epg_shift_minutes,
               c.provider_id,
               (SELECT guide_source_policy FROM provider_configs WHERE provider_id = c.provider_id) AS guide_source_policy,
               (SELECT channel_logo_source_policy FROM provider_configs WHERE provider_id = c.provider_id) AS channel_logo_source_policy,
               ec.icon_url AS epg_icon_url,
               c.is_adult, c.is_user_protected, c.logical_group_id, c.error_count
        FROM channels c
        JOIN providers p ON p.id = c.provider_id
        LEFT JOIN channel_epg_mappings cem ON cem.provider_channel_id = c.id AND cem.provider_id = c.provider_id
        LEFT JOIN epg_channels ec ON ec.epg_source_id = cem.epg_source_id AND ec.xmltv_channel_id = cem.xmltv_channel_id
        WHERE c.provider_id = :providerId
        ORDER BY c.number ASC, c.sort_order ASC, c.id ASC
        LIMIT :limit
        """
    )
    abstract fun getByProviderBrowsePage(providerId: Long, limit: Int): Flow<List<ChannelBrowseEntity>>

    @Query(
        """
        SELECT c.id, c.stream_id, c.name, c.logo_url, c.group_title, c.category_id, c.category_name, c.stream_url,
               c.epg_channel_id, c.number, c.sort_order, c.catch_up_supported, c.catch_up_days, c.catchUpSource,
               c.catch_up_type, c.catch_up_correction_seconds, c.epg_shift_minutes,
               c.provider_id,
               (SELECT guide_source_policy FROM provider_configs WHERE provider_id = c.provider_id) AS guide_source_policy,
               (SELECT channel_logo_source_policy FROM provider_configs WHERE provider_id = c.provider_id) AS channel_logo_source_policy,
               ec.icon_url AS epg_icon_url,
               c.is_adult, c.is_user_protected, c.logical_group_id, c.error_count
        FROM channels c
        JOIN providers p ON p.id = c.provider_id
        LEFT JOIN channel_epg_mappings cem ON cem.provider_channel_id = c.id AND cem.provider_id = c.provider_id
        LEFT JOIN epg_channels ec ON ec.epg_source_id = cem.epg_source_id AND ec.xmltv_channel_id = cem.xmltv_channel_id
        WHERE c.provider_id = :providerId AND c.id IN (SELECT id FROM channels WHERE provider_id = :providerId AND category_id = :categoryId UNION ALL SELECT channel_id FROM channel_category_memberships WHERE provider_id = :providerId AND category_id = :categoryId)
        ORDER BY c.number ASC, c.sort_order ASC, c.id ASC
        LIMIT :limit
        """
    )
    abstract fun getByCategoryBrowsePage(providerId: Long, categoryId: Long, limit: Int): Flow<List<ChannelBrowseEntity>>

    @Query("SELECT * FROM channels WHERE provider_id = :providerId ORDER BY number ASC, sort_order ASC, id ASC LIMIT :limit OFFSET :offset")
    abstract fun getByProviderPage(providerId: Long, limit: Int, offset: Int): Flow<List<ChannelEntity>>

    @Query(
        """
        SELECT c.id, c.stream_id, c.name, c.logo_url, c.group_title, c.category_id, c.category_name, c.stream_url,
               c.epg_channel_id, c.number, c.sort_order, c.catch_up_supported, c.catch_up_days, c.catchUpSource,
               c.catch_up_type, c.catch_up_correction_seconds, c.epg_shift_minutes,
               c.provider_id,
               (SELECT guide_source_policy FROM provider_configs WHERE provider_id = c.provider_id) AS guide_source_policy,
               (SELECT channel_logo_source_policy FROM provider_configs WHERE provider_id = c.provider_id) AS channel_logo_source_policy,
               ec.icon_url AS epg_icon_url,
               c.is_adult, c.is_user_protected, c.logical_group_id, c.error_count
        FROM channels c
        JOIN providers p ON p.id = c.provider_id
        LEFT JOIN channel_epg_mappings cem ON cem.provider_channel_id = c.id AND cem.provider_id = c.provider_id
        LEFT JOIN epg_channels ec ON ec.epg_source_id = cem.epg_source_id AND ec.xmltv_channel_id = cem.xmltv_channel_id
        WHERE c.provider_id = :providerId AND c.id IN (SELECT id FROM channels WHERE provider_id = :providerId AND category_id = :categoryId UNION ALL SELECT channel_id FROM channel_category_memberships WHERE provider_id = :providerId AND category_id = :categoryId)
        ORDER BY c.number ASC, c.sort_order ASC, c.id ASC
        """
    )
    abstract fun getByCategory(providerId: Long, categoryId: Long): Flow<List<ChannelBrowseEntity>>

    @Query(
        """
        SELECT c.id, c.stream_id, c.name, c.logo_url, c.group_title, c.category_id, c.category_name, c.stream_url,
               c.epg_channel_id, c.number, c.sort_order, c.catch_up_supported, c.catch_up_days, c.catchUpSource,
               c.catch_up_type, c.catch_up_correction_seconds, c.epg_shift_minutes,
               c.provider_id,
               (SELECT guide_source_policy FROM provider_configs WHERE provider_id = c.provider_id) AS guide_source_policy,
               (SELECT channel_logo_source_policy FROM provider_configs WHERE provider_id = c.provider_id) AS channel_logo_source_policy,
               ec.icon_url AS epg_icon_url,
               c.is_adult, c.is_user_protected, c.logical_group_id, c.error_count
        FROM channels c
        JOIN providers p ON p.id = c.provider_id
        LEFT JOIN channel_epg_mappings cem ON cem.provider_channel_id = c.id AND cem.provider_id = c.provider_id
        LEFT JOIN epg_channels ec ON ec.epg_source_id = cem.epg_source_id AND ec.xmltv_channel_id = cem.xmltv_channel_id
        WHERE c.provider_id = :providerId AND c.id IN (SELECT id FROM channels WHERE provider_id = :providerId AND category_id = :categoryId UNION ALL SELECT channel_id FROM channel_category_memberships WHERE provider_id = :providerId AND category_id = :categoryId) AND c.error_count = 0
        ORDER BY c.number ASC, c.sort_order ASC, c.id ASC
        """
    )
    abstract fun getByCategoryWithoutErrors(providerId: Long, categoryId: Long): Flow<List<ChannelBrowseEntity>>

    @Query(
        """
        SELECT c.id, c.stream_id, c.name, c.logo_url, c.group_title, c.category_id, c.category_name, c.stream_url,
               c.epg_channel_id, c.number, c.sort_order, c.catch_up_supported, c.catch_up_days, c.catchUpSource,
               c.catch_up_type, c.catch_up_correction_seconds, c.epg_shift_minutes,
               c.provider_id,
               (SELECT guide_source_policy FROM provider_configs WHERE provider_id = c.provider_id) AS guide_source_policy,
               (SELECT channel_logo_source_policy FROM provider_configs WHERE provider_id = c.provider_id) AS channel_logo_source_policy,
               ec.icon_url AS epg_icon_url,
               c.is_adult, c.is_user_protected, c.logical_group_id, c.error_count
        FROM channels c
        JOIN providers p ON p.id = c.provider_id
        LEFT JOIN channel_epg_mappings cem ON cem.provider_channel_id = c.id AND cem.provider_id = c.provider_id
        LEFT JOIN epg_channels ec ON ec.epg_source_id = cem.epg_source_id AND ec.xmltv_channel_id = cem.xmltv_channel_id
        WHERE c.provider_id = :providerId AND c.id IN (SELECT id FROM channels WHERE provider_id = :providerId AND category_id = :categoryId UNION ALL SELECT channel_id FROM channel_category_memberships WHERE provider_id = :providerId AND category_id = :categoryId) AND c.error_count = 0
        ORDER BY c.number ASC, c.sort_order ASC, c.id ASC
        LIMIT :limit
        """
    )
    abstract fun getByCategoryWithoutErrorsBrowsePage(
        providerId: Long,
        categoryId: Long,
        limit: Int
    ): Flow<List<ChannelBrowseEntity>>

    @Query(
        """
        SELECT c.id, c.stream_id, c.name, c.logo_url, c.group_title, c.category_id, c.category_name, c.stream_url,
               c.epg_channel_id, c.number, c.sort_order, c.catch_up_supported, c.catch_up_days, c.catchUpSource,
               c.catch_up_type, c.catch_up_correction_seconds, c.epg_shift_minutes,
               c.provider_id,
               (SELECT guide_source_policy FROM provider_configs WHERE provider_id = c.provider_id) AS guide_source_policy,
               (SELECT channel_logo_source_policy FROM provider_configs WHERE provider_id = c.provider_id) AS channel_logo_source_policy,
               ec.icon_url AS epg_icon_url,
               c.is_adult, c.is_user_protected, c.logical_group_id, c.error_count
        FROM channels c
        JOIN providers p ON p.id = c.provider_id
        LEFT JOIN channel_epg_mappings cem ON cem.provider_channel_id = c.id AND cem.provider_id = c.provider_id
        LEFT JOIN epg_channels ec ON ec.epg_source_id = cem.epg_source_id AND ec.xmltv_channel_id = cem.xmltv_channel_id
        WHERE c.provider_id = :providerId
        ORDER BY c.number ASC, c.sort_order ASC, c.id ASC
        LIMIT :limit OFFSET :offset
        """
    )
    abstract suspend fun getByProviderBrowsePageOffset(providerId: Long, limit: Int, offset: Int): List<ChannelBrowseEntity>

    /** The rows that follow one in the order of [getByProvider]. */
    @Query(
        """
        SELECT c.id, c.stream_id, c.name, c.logo_url, c.group_title, c.category_id, c.category_name, c.stream_url,
               c.epg_channel_id, c.number, c.sort_order, c.catch_up_supported, c.catch_up_days, c.catchUpSource,
               c.catch_up_type, c.catch_up_correction_seconds, c.epg_shift_minutes,
               c.provider_id,
               (SELECT guide_source_policy FROM provider_configs WHERE provider_id = c.provider_id) AS guide_source_policy,
               (SELECT channel_logo_source_policy FROM provider_configs WHERE provider_id = c.provider_id) AS channel_logo_source_policy,
               ec.icon_url AS epg_icon_url,
               c.is_adult, c.is_user_protected, c.logical_group_id, c.error_count
        FROM channels c
        JOIN providers p ON p.id = c.provider_id
        LEFT JOIN channel_epg_mappings cem ON cem.provider_channel_id = c.id AND cem.provider_id = c.provider_id
        LEFT JOIN epg_channels ec ON ec.epg_source_id = cem.epg_source_id AND ec.xmltv_channel_id = cem.xmltv_channel_id
        WHERE c.provider_id = :providerId
          AND (c.number > :number OR (c.number = :number AND (c.sort_order > :sortOrder OR (c.sort_order = :sortOrder AND c.id > :id))))
        ORDER BY c.number ASC, c.sort_order ASC, c.id ASC
        LIMIT :limit
        """
    )
    abstract suspend fun getByProviderBrowseAfter(providerId: Long, number: Int, sortOrder: Int, id: Long, limit: Int): List<ChannelBrowseEntity>

    /** The rows that precede one in the order of [getByProvider], nearest first. */
    @Query(
        """
        SELECT c.id, c.stream_id, c.name, c.logo_url, c.group_title, c.category_id, c.category_name, c.stream_url,
               c.epg_channel_id, c.number, c.sort_order, c.catch_up_supported, c.catch_up_days, c.catchUpSource,
               c.catch_up_type, c.catch_up_correction_seconds, c.epg_shift_minutes,
               c.provider_id,
               (SELECT guide_source_policy FROM provider_configs WHERE provider_id = c.provider_id) AS guide_source_policy,
               (SELECT channel_logo_source_policy FROM provider_configs WHERE provider_id = c.provider_id) AS channel_logo_source_policy,
               ec.icon_url AS epg_icon_url,
               c.is_adult, c.is_user_protected, c.logical_group_id, c.error_count
        FROM channels c
        JOIN providers p ON p.id = c.provider_id
        LEFT JOIN channel_epg_mappings cem ON cem.provider_channel_id = c.id AND cem.provider_id = c.provider_id
        LEFT JOIN epg_channels ec ON ec.epg_source_id = cem.epg_source_id AND ec.xmltv_channel_id = cem.xmltv_channel_id
        WHERE c.provider_id = :providerId
          AND (c.number < :number OR (c.number = :number AND (c.sort_order < :sortOrder OR (c.sort_order = :sortOrder AND c.id < :id))))
        ORDER BY c.number DESC, c.sort_order DESC, c.id DESC
        LIMIT :limit
        """
    )
    abstract suspend fun getByProviderBrowseBefore(providerId: Long, number: Int, sortOrder: Int, id: Long, limit: Int): List<ChannelBrowseEntity>

    /** Cheap keyset page (primary key order, no joins) used by the normalized search fallback. */
    @Query(
        """
        SELECT id, name, group_title, category_name
        FROM channels
        WHERE provider_id = :providerId AND id > :lastId
        ORDER BY id ASC
        LIMIT :limit
        """
    )
    abstract suspend fun getSearchCandidatesByProviderAfter(providerId: Long, lastId: Long, limit: Int): List<ChannelSearchCandidate>

    @Query(
        """
        SELECT id, name, group_title, category_name
        FROM channels
        WHERE provider_id = :providerId AND id IN (SELECT id FROM channels WHERE provider_id = :providerId AND category_id = :categoryId UNION ALL SELECT channel_id FROM channel_category_memberships WHERE provider_id = :providerId AND category_id = :categoryId) AND id > :lastId
        ORDER BY id ASC
        LIMIT :limit
        """
    )
    abstract suspend fun getSearchCandidatesByCategoryAfter(
        providerId: Long,
        categoryId: Long,
        lastId: Long,
        limit: Int
    ): List<ChannelSearchCandidate>

    @Query(
        """
        SELECT c.id, c.stream_id, c.name, c.logo_url, c.group_title, c.category_id, c.category_name, c.stream_url,
               c.epg_channel_id, c.number, c.sort_order, c.catch_up_supported, c.catch_up_days, c.catchUpSource,
               c.catch_up_type, c.catch_up_correction_seconds, c.epg_shift_minutes,
               c.provider_id,
               (SELECT guide_source_policy FROM provider_configs WHERE provider_id = c.provider_id) AS guide_source_policy,
               (SELECT channel_logo_source_policy FROM provider_configs WHERE provider_id = c.provider_id) AS channel_logo_source_policy,
               ec.icon_url AS epg_icon_url,
               c.is_adult, c.is_user_protected, c.logical_group_id, c.error_count
        FROM channels c
        JOIN providers p ON p.id = c.provider_id
        LEFT JOIN channel_epg_mappings cem ON cem.provider_channel_id = c.id AND cem.provider_id = c.provider_id
        LEFT JOIN epg_channels ec ON ec.epg_source_id = cem.epg_source_id AND ec.xmltv_channel_id = cem.xmltv_channel_id
        WHERE c.provider_id = :providerId AND c.id IN (:ids)
        """
    )
    abstract suspend fun getBrowseByIds(providerId: Long, ids: List<Long>): List<ChannelBrowseEntity>

    @Query(
        """
        SELECT c.id, c.stream_id, c.name, c.logo_url, c.group_title, c.category_id, c.category_name, c.stream_url,
               c.epg_channel_id, c.number, c.sort_order, c.catch_up_supported, c.catch_up_days, c.catchUpSource,
               c.catch_up_type, c.catch_up_correction_seconds, c.epg_shift_minutes,
               c.provider_id,
               (SELECT guide_source_policy FROM provider_configs WHERE provider_id = c.provider_id) AS guide_source_policy,
               (SELECT channel_logo_source_policy FROM provider_configs WHERE provider_id = c.provider_id) AS channel_logo_source_policy,
               ec.icon_url AS epg_icon_url,
               c.is_adult, c.is_user_protected, c.logical_group_id, c.error_count
        FROM channels c
        JOIN providers p ON p.id = c.provider_id
        LEFT JOIN channel_epg_mappings cem ON cem.provider_channel_id = c.id AND cem.provider_id = c.provider_id
        LEFT JOIN epg_channels ec ON ec.epg_source_id = cem.epg_source_id AND ec.xmltv_channel_id = cem.xmltv_channel_id
        WHERE c.provider_id = :providerId AND c.error_count = 0
        ORDER BY c.number ASC, c.sort_order ASC, c.id ASC
        LIMIT :limit OFFSET :offset
        """
    )
    abstract suspend fun getByProviderWithoutErrorsBrowsePageOffset(providerId: Long, limit: Int, offset: Int): List<ChannelBrowseEntity>

    @Query(
        """
        SELECT c.id, c.stream_id, c.name, c.logo_url, c.group_title, c.category_id, c.category_name, c.stream_url,
               c.epg_channel_id, c.number, c.sort_order, c.catch_up_supported, c.catch_up_days, c.catchUpSource,
               c.catch_up_type, c.catch_up_correction_seconds, c.epg_shift_minutes,
               c.provider_id,
               (SELECT guide_source_policy FROM provider_configs WHERE provider_id = c.provider_id) AS guide_source_policy,
               (SELECT channel_logo_source_policy FROM provider_configs WHERE provider_id = c.provider_id) AS channel_logo_source_policy,
               ec.icon_url AS epg_icon_url,
               c.is_adult, c.is_user_protected, c.logical_group_id, c.error_count
        FROM channels c
        JOIN providers p ON p.id = c.provider_id
        LEFT JOIN channel_epg_mappings cem ON cem.provider_channel_id = c.id AND cem.provider_id = c.provider_id
        LEFT JOIN epg_channels ec ON ec.epg_source_id = cem.epg_source_id AND ec.xmltv_channel_id = cem.xmltv_channel_id
        WHERE c.provider_id = :providerId AND c.id IN (SELECT id FROM channels WHERE provider_id = :providerId AND category_id = :categoryId UNION ALL SELECT channel_id FROM channel_category_memberships WHERE provider_id = :providerId AND category_id = :categoryId)
        ORDER BY c.number ASC, c.sort_order ASC, c.id ASC
        LIMIT :limit OFFSET :offset
        """
    )
    abstract suspend fun getByCategoryBrowsePageOffset(providerId: Long, categoryId: Long, limit: Int, offset: Int): List<ChannelBrowseEntity>

    @Query(
        """
        SELECT c.id, c.stream_id, c.name, c.logo_url, c.group_title, c.category_id, c.category_name, c.stream_url,
               c.epg_channel_id, c.number, c.sort_order, c.catch_up_supported, c.catch_up_days, c.catchUpSource,
               c.catch_up_type, c.catch_up_correction_seconds, c.epg_shift_minutes,
               c.provider_id,
               (SELECT guide_source_policy FROM provider_configs WHERE provider_id = c.provider_id) AS guide_source_policy,
               (SELECT channel_logo_source_policy FROM provider_configs WHERE provider_id = c.provider_id) AS channel_logo_source_policy,
               ec.icon_url AS epg_icon_url,
               c.is_adult, c.is_user_protected, c.logical_group_id, c.error_count
        FROM channels c
        JOIN providers p ON p.id = c.provider_id
        LEFT JOIN channel_epg_mappings cem ON cem.provider_channel_id = c.id AND cem.provider_id = c.provider_id
        LEFT JOIN epg_channels ec ON ec.epg_source_id = cem.epg_source_id AND ec.xmltv_channel_id = cem.xmltv_channel_id
        WHERE c.provider_id = :providerId AND c.id IN (SELECT id FROM channels WHERE provider_id = :providerId AND category_id = :categoryId UNION ALL SELECT channel_id FROM channel_category_memberships WHERE provider_id = :providerId AND category_id = :categoryId) AND c.error_count = 0
        ORDER BY c.number ASC, c.sort_order ASC, c.id ASC
        LIMIT :limit OFFSET :offset
        """
    )
    abstract suspend fun getByCategoryWithoutErrorsBrowsePageOffset(providerId: Long, categoryId: Long, limit: Int, offset: Int): List<ChannelBrowseEntity>

    @Query("SELECT * FROM channels WHERE provider_id = :providerId AND id IN (SELECT id FROM channels WHERE provider_id = :providerId AND category_id = :categoryId UNION ALL SELECT channel_id FROM channel_category_memberships WHERE provider_id = :providerId AND category_id = :categoryId) ORDER BY number ASC, sort_order ASC, id ASC LIMIT :limit OFFSET :offset")
    abstract fun getByCategoryPage(providerId: Long, categoryId: Long, limit: Int, offset: Int): Flow<List<ChannelEntity>>

    /** Literal substring search, for names FTS cannot express, such as "C+" or "E!". */
    @Query(
        """
        SELECT c.id, c.stream_id, c.name, c.logo_url, c.group_title, c.category_id, c.category_name, c.stream_url,
               c.epg_channel_id, c.number, c.sort_order, c.catch_up_supported, c.catch_up_days, c.catchUpSource,
               c.catch_up_type, c.catch_up_correction_seconds, c.epg_shift_minutes,
               c.provider_id,
               (SELECT guide_source_policy FROM provider_configs WHERE provider_id = c.provider_id) AS guide_source_policy,
               (SELECT channel_logo_source_policy FROM provider_configs WHERE provider_id = c.provider_id) AS channel_logo_source_policy,
               ec.icon_url AS epg_icon_url,
               c.is_adult, c.is_user_protected, c.logical_group_id, c.error_count
        FROM channels c
        JOIN providers p ON p.id = c.provider_id
        LEFT JOIN channel_epg_mappings cem ON cem.provider_channel_id = c.id AND cem.provider_id = c.provider_id
        LEFT JOIN epg_channels ec ON ec.epg_source_id = cem.epg_source_id AND ec.xmltv_channel_id = cem.xmltv_channel_id
        WHERE c.provider_id = :providerId
          AND (:categoryId IS NULL OR c.id IN (SELECT id FROM channels WHERE provider_id = :providerId AND category_id = :categoryId UNION ALL SELECT channel_id FROM channel_category_memberships WHERE provider_id = :providerId AND category_id = :categoryId))
          AND c.name LIKE :containsLike ESCAPE '\'
        ORDER BY
          CASE
            WHEN LOWER(c.name) = LOWER(:rawQuery) THEN 0
            WHEN c.name LIKE :prefixLike ESCAPE '\' THEN 1
            ELSE 2
          END ASC,
          c.name ASC, c.id ASC
        LIMIT :limit
        """
    )
    abstract fun searchByName(
        providerId: Long,
        categoryId: Long?,
        rawQuery: String,
        prefixLike: String,
        containsLike: String,
        limit: Int
    ): Flow<List<ChannelBrowseEntity>>

    @Query(
        """
        SELECT c.id, c.stream_id, c.name, c.logo_url, c.group_title, c.category_id, c.category_name, c.stream_url,
               c.epg_channel_id, c.number, c.sort_order, c.catch_up_supported, c.catch_up_days, c.catchUpSource,
               c.catch_up_type, c.catch_up_correction_seconds, c.epg_shift_minutes,
               c.provider_id,
               (SELECT guide_source_policy FROM provider_configs WHERE provider_id = c.provider_id) AS guide_source_policy,
               (SELECT channel_logo_source_policy FROM provider_configs WHERE provider_id = c.provider_id) AS channel_logo_source_policy,
               ec.icon_url AS epg_icon_url,
               c.is_adult, c.is_user_protected, c.logical_group_id, c.error_count
        FROM channels c
        JOIN providers p ON p.id = c.provider_id
        JOIN channels_fts ON c.id = channels_fts.rowid
        LEFT JOIN channel_epg_mappings cem ON cem.provider_channel_id = c.id AND cem.provider_id = c.provider_id
        LEFT JOIN epg_channels ec ON ec.epg_source_id = cem.epg_source_id AND ec.xmltv_channel_id = cem.xmltv_channel_id
        WHERE c.provider_id = :providerId
          AND channels_fts MATCH :query
        ORDER BY c.name ASC, c.id ASC
        LIMIT :limit
        """
    )
    abstract fun search(providerId: Long, query: String, limit: Int): Flow<List<ChannelBrowseEntity>>

    @Query(
        """
        SELECT c.id, c.stream_id, c.name, c.logo_url, c.group_title, c.category_id, c.category_name, c.stream_url,
               c.epg_channel_id, c.number, c.sort_order, c.catch_up_supported, c.catch_up_days, c.catchUpSource,
               c.catch_up_type, c.catch_up_correction_seconds, c.epg_shift_minutes,
               c.provider_id,
               (SELECT guide_source_policy FROM provider_configs WHERE provider_id = c.provider_id) AS guide_source_policy,
               (SELECT channel_logo_source_policy FROM provider_configs WHERE provider_id = c.provider_id) AS channel_logo_source_policy,
               ec.icon_url AS epg_icon_url,
               c.is_adult, c.is_user_protected, c.logical_group_id, c.error_count
        FROM channels c
        JOIN providers p ON p.id = c.provider_id
        LEFT JOIN channel_epg_mappings cem ON cem.provider_channel_id = c.id AND cem.provider_id = c.provider_id
        LEFT JOIN epg_channels ec ON ec.epg_source_id = cem.epg_source_id AND ec.xmltv_channel_id = cem.xmltv_channel_id
        WHERE c.provider_id = :providerId
          AND (
              LOWER(c.name) LIKE LOWER(:queryLike) ESCAPE '\'
              OR LOWER(COALESCE(c.group_title, '')) LIKE LOWER(:queryLike) ESCAPE '\'
              OR LOWER(COALESCE(c.category_name, '')) LIKE LOWER(:queryLike) ESCAPE '\'
          )
        ORDER BY c.name ASC, c.id ASC
        LIMIT :limit
        """
    )
    abstract fun searchFallback(providerId: Long, queryLike: String, limit: Int): Flow<List<ChannelBrowseEntity>>

    @Query(
        """
        SELECT c.id, c.stream_id, c.name, c.logo_url, c.group_title, c.category_id, c.category_name, c.stream_url,
               c.epg_channel_id, c.number, c.sort_order, c.catch_up_supported, c.catch_up_days, c.catchUpSource,
               c.catch_up_type, c.catch_up_correction_seconds, c.epg_shift_minutes,
               c.provider_id,
               (SELECT guide_source_policy FROM provider_configs WHERE provider_id = c.provider_id) AS guide_source_policy,
               (SELECT channel_logo_source_policy FROM provider_configs WHERE provider_id = c.provider_id) AS channel_logo_source_policy,
               ec.icon_url AS epg_icon_url,
               c.is_adult, c.is_user_protected, c.logical_group_id, c.error_count
        FROM channels c
        JOIN providers p ON p.id = c.provider_id
        JOIN channels_fts ON c.id = channels_fts.rowid
        LEFT JOIN channel_epg_mappings cem ON cem.provider_channel_id = c.id AND cem.provider_id = c.provider_id
        LEFT JOIN epg_channels ec ON ec.epg_source_id = cem.epg_source_id AND ec.xmltv_channel_id = cem.xmltv_channel_id
        WHERE c.provider_id = :providerId
          AND c.id IN (SELECT id FROM channels WHERE provider_id = :providerId AND category_id = :categoryId UNION ALL SELECT channel_id FROM channel_category_memberships WHERE provider_id = :providerId AND category_id = :categoryId)
          AND channels_fts MATCH :query
        ORDER BY c.name ASC, c.id ASC
        LIMIT :limit
        """
    )
    abstract fun searchByCategory(providerId: Long, categoryId: Long, query: String, limit: Int): Flow<List<ChannelBrowseEntity>>

    @Query(
        """
        SELECT c.id, c.stream_id, c.name, c.logo_url, c.group_title, c.category_id, c.category_name, c.stream_url,
               c.epg_channel_id, c.number, c.sort_order, c.catch_up_supported, c.catch_up_days, c.catchUpSource,
               c.catch_up_type, c.catch_up_correction_seconds, c.epg_shift_minutes,
               c.provider_id,
               (SELECT guide_source_policy FROM provider_configs WHERE provider_id = c.provider_id) AS guide_source_policy,
               (SELECT channel_logo_source_policy FROM provider_configs WHERE provider_id = c.provider_id) AS channel_logo_source_policy,
               ec.icon_url AS epg_icon_url,
               c.is_adult, c.is_user_protected, c.logical_group_id, c.error_count
        FROM channels c
        JOIN providers p ON p.id = c.provider_id
        LEFT JOIN channel_epg_mappings cem ON cem.provider_channel_id = c.id AND cem.provider_id = c.provider_id
        LEFT JOIN epg_channels ec ON ec.epg_source_id = cem.epg_source_id AND ec.xmltv_channel_id = cem.xmltv_channel_id
        WHERE c.provider_id = :providerId
          AND c.id IN (SELECT id FROM channels WHERE provider_id = :providerId AND category_id = :categoryId UNION ALL SELECT channel_id FROM channel_category_memberships WHERE provider_id = :providerId AND category_id = :categoryId)
          AND (
              LOWER(c.name) LIKE LOWER(:queryLike) ESCAPE '\'
              OR LOWER(COALESCE(c.group_title, '')) LIKE LOWER(:queryLike) ESCAPE '\'
              OR LOWER(COALESCE(c.category_name, '')) LIKE LOWER(:queryLike) ESCAPE '\'
          )
        ORDER BY c.name ASC, c.id ASC
        LIMIT :limit
        """
    )
    abstract fun searchByCategoryFallback(providerId: Long, categoryId: Long, queryLike: String, limit: Int): Flow<List<ChannelBrowseEntity>>

    @Query("SELECT * FROM channels WHERE id = :id")
    abstract suspend fun getById(id: Long): ChannelEntity?

    /** At most 900 [ids] a call: old SQLite binds no more than 999 values. */
    @Query("SELECT id, logical_group_id FROM channels WHERE id IN (:ids) AND +provider_id = :providerId")
    abstract suspend fun getLogicalGroupsByIds(providerId: Long, ids: List<Long>): List<ChannelLogicalGroupRow>

    /** At most 900 [logicalGroupIds] a call. The `+` keeps SQLite on the logical group index. */
    @Query("SELECT id, logical_group_id FROM channels WHERE logical_group_id IN (:logicalGroupIds) AND +provider_id = :providerId")
    abstract suspend fun getRowsByLogicalGroups(providerId: Long, logicalGroupIds: List<String>): List<ChannelLogicalGroupRow>

    @Query("SELECT COALESCE(MAX(id), 0) FROM channels")
    abstract suspend fun getMaxId(): Long

    /**
     * Inserts the channel, or updates the existing row of the same (provider, stream) in place, and
     * returns that row's id. In-place update (not REPLACE) so Room's search-index triggers fire and
     * the channel's category memberships are not cascade-deleted.
     */
    @Transaction
    open suspend fun insert(channel: ChannelEntity): Long {
        val resolved = resolveExistingRowIds(
            listOf(channel), { it.providerId }, { it.streamId }, { it.id }, { e, id -> e.copy(id = id) },
            ::getIdMappingsForStreamIds
        ).single()
        val rowId = upsertChannel(resolved)
        return if (rowId == -1L) resolved.id else rowId
    }

    @Upsert
    abstract suspend fun upsertChannel(channel: ChannelEntity): Long

    @Upsert
    abstract suspend fun upsertChannels(channels: List<ChannelEntity>)

    @Query("SELECT id, stream_id AS remote_id FROM channels WHERE provider_id = :providerId AND stream_id IN (:streamIds)")
    abstract suspend fun getIdMappingsForStreamIds(providerId: Long, streamIds: List<Long>): List<RemoteIdMapping>

    @Query("SELECT * FROM channels WHERE provider_id = :providerId AND stream_id = :streamId LIMIT 1")
    abstract suspend fun getByStreamId(providerId: Long, streamId: Long): ChannelEntity?

    @Query(
        """
        SELECT c.id, c.stream_id, c.name, c.logo_url, c.group_title, c.category_id, c.category_name, c.stream_url,
               c.epg_channel_id, c.number, c.sort_order, c.catch_up_supported, c.catch_up_days, c.catchUpSource,
               c.catch_up_type, c.catch_up_correction_seconds, c.epg_shift_minutes,
               c.provider_id,
               (SELECT guide_source_policy FROM provider_configs WHERE provider_id = c.provider_id) AS guide_source_policy,
               (SELECT channel_logo_source_policy FROM provider_configs WHERE provider_id = c.provider_id) AS channel_logo_source_policy,
               ec.icon_url AS epg_icon_url,
               c.is_adult, c.is_user_protected, c.logical_group_id, c.error_count
        FROM channels c
        JOIN providers p ON p.id = c.provider_id
        LEFT JOIN channel_epg_mappings cem ON cem.provider_channel_id = c.id AND cem.provider_id = c.provider_id
        LEFT JOIN epg_channels ec ON ec.epg_source_id = cem.epg_source_id AND ec.xmltv_channel_id = cem.xmltv_channel_id
        WHERE c.id = :id
        LIMIT 1
        """
    )
    abstract suspend fun getBrowseById(id: Long): ChannelBrowseEntity?

    @Query(
        """
        SELECT id, stream_id, epg_channel_id, epg_shift_minutes
        FROM channels
        WHERE id IN (:ids)
        """
    )
    abstract suspend fun getGuideLookupsByIds(ids: List<Long>): List<ChannelGuideLookupEntity>

    /** Channels of the provider that carry a per-channel guide offset; every other channel has none. */
    @Query("SELECT id, epg_shift_minutes FROM channels WHERE provider_id = :providerId AND epg_shift_minutes != 0")
    abstract suspend fun getNonZeroEpgShifts(providerId: Long): List<ChannelEpgShiftEntity>

    /** Offsets of the given channels (internal ids), including zero. */
    @Query("SELECT id, epg_shift_minutes FROM channels WHERE id IN (:ids)")
    abstract suspend fun getEpgShiftsByIds(ids: List<Long>): List<ChannelEpgShiftEntity>

    @Query(
        """
        SELECT name, stream_id, epg_channel_id
        FROM channels
        WHERE provider_id = :providerId
        ORDER BY number ASC, sort_order ASC, id ASC
        """
    )
    abstract suspend fun getGuideSyncEntriesByProvider(providerId: Long): List<ChannelGuideSyncEntity>

    @Query("SELECT * FROM channels WHERE provider_id = :providerId")
    abstract suspend fun getByProviderSync(providerId: Long): List<ChannelEntity>

    @Query("SELECT id, name, stream_url AS streamUrl, NULL AS seriesId FROM channels WHERE provider_id = :providerId")
    abstract suspend fun getNameEntriesByProvider(providerId: Long): List<CatalogNameEntry>

    @Query("SELECT DISTINCT category_id FROM channels WHERE provider_id = :providerId AND category_id IS NOT NULL")
    abstract suspend fun getCategoryIdsInUse(providerId: Long): List<Long>

    @Query("SELECT * FROM channels WHERE provider_id = :providerId AND category_id IS NULL")
    abstract suspend fun getUncategorizedByProviderSync(providerId: Long): List<ChannelEntity>

    /** At most 900 [categoryIds] a call: old SQLite binds no more than 999 values. */
    @Query("SELECT * FROM channels WHERE provider_id = :providerId AND category_id IN (:categoryIds)")
    abstract suspend fun getByCategoryIdsSync(providerId: Long, categoryIds: List<Long>): List<ChannelEntity>

    @Query("SELECT * FROM channels WHERE provider_id = :providerId AND is_user_protected = 1")
    abstract suspend fun getProtectedByProviderSync(providerId: Long): List<ChannelEntity>

    @Query("SELECT * FROM channels WHERE provider_id = :providerId AND id IN (SELECT id FROM channels WHERE provider_id = :providerId AND category_id = :categoryId UNION ALL SELECT channel_id FROM channel_category_memberships WHERE provider_id = :providerId AND category_id = :categoryId)")
    abstract suspend fun getByCategorySync(providerId: Long, categoryId: Long): List<ChannelEntity>

    /** Secondary (non-primary) category memberships of the provider's channels. */
    @Query("SELECT * FROM channel_category_memberships WHERE provider_id = :providerId")
    abstract suspend fun getSecondaryMembershipsSync(providerId: Long): List<ChannelCategoryMembershipEntity>

    /** Insert or update in place per (provider, stream); see [insert]. */
    @Transaction
    open suspend fun insertAll(channels: List<ChannelEntity>) {
        if (channels.isEmpty()) return
        upsertChannels(
            resolveExistingRowIds(
                channels, { it.providerId }, { it.streamId }, { it.id }, { e, id -> e.copy(id = id) },
                ::getIdMappingsForStreamIds
            )
        )
    }

    @Update
    abstract suspend fun updateAll(channels: List<ChannelEntity>)

    @Query("SELECT id, stream_id AS remote_id FROM channels WHERE provider_id = :providerId")
    abstract suspend fun getIdMappings(providerId: Long): List<RemoteIdMapping>

    @Query("SELECT COUNT(*) FROM channels WHERE provider_id = :providerId")
    abstract suspend fun countByProvider(providerId: Long): Int

    @Query("SELECT COUNT(*) FROM channels WHERE provider_id = :providerId AND category_id IN (:categoryIds)")
    abstract suspend fun countByProviderAndCategories(providerId: Long, categoryIds: List<Long>): Int

    @Query("DELETE FROM channels WHERE provider_id = :providerId")
    abstract suspend fun deleteByProvider(providerId: Long)

    /** Deletes at most [limit] rows of [providerId]; callers loop so no single statement is huge. */
    @Query("DELETE FROM channels WHERE id IN (SELECT id FROM channels WHERE provider_id = :providerId LIMIT :limit)")
    abstract suspend fun deleteByProviderChunk(providerId: Long, limit: Int): Int

    @Query("DELETE FROM channels WHERE id IN (:ids)")
    abstract suspend fun deleteByIds(ids: List<Long>)

    @Query("DELETE FROM channels WHERE id = :id")
    abstract suspend fun deleteById(id: Long)

    @Transaction
    open suspend fun replaceAll(providerId: Long, channels: List<ChannelEntity>) {
        val existingByRemoteId = getIdMappings(providerId).associate { it.remoteId to it.id }
        val remapped = channels
            .distinctBy { it.streamId }
            .map { entity -> entity.copy(id = existingByRemoteId[entity.streamId] ?: 0L) }
        deleteByProvider(providerId)
        insertAll(remapped)
    }

    @Query(
        """
        SELECT c.id, c.stream_id, c.name, c.logo_url, c.group_title, c.category_id, c.category_name, c.stream_url,
               c.epg_channel_id, c.number, c.sort_order, c.catch_up_supported, c.catch_up_days, c.catchUpSource,
               c.catch_up_type, c.catch_up_correction_seconds, c.epg_shift_minutes,
               c.provider_id,
               (SELECT guide_source_policy FROM provider_configs WHERE provider_id = c.provider_id) AS guide_source_policy,
               (SELECT channel_logo_source_policy FROM provider_configs WHERE provider_id = c.provider_id) AS channel_logo_source_policy,
               ec.icon_url AS epg_icon_url,
               c.is_adult, c.is_user_protected, c.logical_group_id, c.error_count
        FROM channels c
        JOIN providers p ON p.id = c.provider_id
        LEFT JOIN channel_epg_mappings cem ON cem.provider_channel_id = c.id AND cem.provider_id = c.provider_id
        LEFT JOIN epg_channels ec ON ec.epg_source_id = cem.epg_source_id AND ec.xmltv_channel_id = cem.xmltv_channel_id
        WHERE c.id IN (:ids)
        """
    )
    abstract fun getByIds(ids: List<Long>): Flow<List<ChannelBrowseEntity>>

    @Query(
        """
        SELECT c.id, c.stream_id, c.name, c.logo_url, c.group_title, c.category_id, c.category_name, c.stream_url,
               c.epg_channel_id, c.number, c.sort_order, c.catch_up_supported, c.catch_up_days, c.catchUpSource,
               c.catch_up_type, c.catch_up_correction_seconds, c.epg_shift_minutes,
               c.provider_id,
               (SELECT guide_source_policy FROM provider_configs WHERE provider_id = c.provider_id) AS guide_source_policy,
               (SELECT channel_logo_source_policy FROM provider_configs WHERE provider_id = c.provider_id) AS channel_logo_source_policy,
               ec.icon_url AS epg_icon_url,
               c.is_adult, c.is_user_protected, c.logical_group_id, c.error_count
        FROM channels c
        JOIN providers p ON p.id = c.provider_id
        LEFT JOIN channel_epg_mappings cem ON cem.provider_channel_id = c.id AND cem.provider_id = c.provider_id
        LEFT JOIN epg_channels ec ON ec.epg_source_id = cem.epg_source_id AND ec.xmltv_channel_id = cem.xmltv_channel_id
        WHERE c.logical_group_id IN (:logicalGroupIds)
        ORDER BY c.provider_id ASC, c.number ASC, c.sort_order ASC, c.name ASC
        """
    )
    abstract fun getByLogicalGroupIds(logicalGroupIds: List<String>): Flow<List<ChannelBrowseEntity>>

    @Query(
        """
        SELECT c.id, c.stream_id, c.name, c.logo_url, c.group_title, c.category_id, c.category_name, c.stream_url,
               c.epg_channel_id, c.number, c.sort_order, c.catch_up_supported, c.catch_up_days, c.catchUpSource,
               c.catch_up_type, c.catch_up_correction_seconds, c.epg_shift_minutes,
               c.provider_id,
               (SELECT guide_source_policy FROM provider_configs WHERE provider_id = c.provider_id) AS guide_source_policy,
               (SELECT channel_logo_source_policy FROM provider_configs WHERE provider_id = c.provider_id) AS channel_logo_source_policy,
               ec.icon_url AS epg_icon_url,
               c.is_adult, c.is_user_protected, c.logical_group_id, c.error_count
        FROM channels c
        JOIN providers p ON p.id = c.provider_id
        LEFT JOIN channel_epg_mappings cem ON cem.provider_channel_id = c.id AND cem.provider_id = c.provider_id
        LEFT JOIN epg_channels ec ON ec.epg_source_id = cem.epg_source_id AND ec.xmltv_channel_id = cem.xmltv_channel_id
        WHERE c.provider_id = :providerId AND c.logical_group_id = :logicalGroupId
        ORDER BY c.number ASC, c.sort_order ASC, c.name ASC
        """
    )
    abstract suspend fun getByLogicalGroupId(providerId: Long, logicalGroupId: String): List<ChannelBrowseEntity>

    // Category counts include secondary memberships (a channel listed under several M3U groups).
    @Query(
        """
        SELECT category_id, COUNT(*) as item_count, SUM(is_primary) AS primary_count
        FROM (
            SELECT category_id, id, name, logical_group_id, 1 AS is_primary
            FROM channels
            WHERE provider_id = :providerId
            UNION ALL
            SELECT m.category_id, c.id, c.name, c.logical_group_id, 0 AS is_primary
            FROM channel_category_memberships AS m
            JOIN channels AS c ON c.id = m.channel_id
            WHERE m.provider_id = :providerId
        ) AS channels
        WHERE category_id IS NOT NULL
        GROUP BY category_id
        """
    )
    abstract fun getRawCategoryCounts(providerId: Long): Flow<List<LiveCategoryCount>>

    @Query(
        """
        SELECT category_id, COUNT(*) as item_count, SUM(is_primary) AS primary_count
        FROM (
            SELECT category_id, id, name, logical_group_id, 1 AS is_primary
            FROM channels
            WHERE provider_id = :providerId
            UNION ALL
            SELECT m.category_id, c.id, c.name, c.logical_group_id, 0 AS is_primary
            FROM channel_category_memberships AS m
            JOIN channels AS c ON c.id = m.channel_id
            WHERE m.provider_id = :providerId
        ) AS channels
        WHERE category_id IS NOT NULL
          AND NOT (TRIM(name) LIKE '##%' AND TRIM(name) LIKE '%##')
        GROUP BY category_id
        """
    )
    abstract fun getCategoryCounts(providerId: Long): Flow<List<LiveCategoryCount>>

    @Query(
        """
        SELECT
            category_id,
            COUNT(
                DISTINCT CASE
                    WHEN logical_group_id IS NOT NULL AND logical_group_id != '' THEN logical_group_id
                    ELSE CAST(id AS TEXT)
                END
            ) AS item_count,
            COUNT(
                DISTINCT CASE
                    WHEN is_primary = 0 THEN NULL
                    WHEN logical_group_id IS NOT NULL AND logical_group_id != '' THEN logical_group_id
                    ELSE CAST(id AS TEXT)
                END
            ) AS primary_count
        FROM (
            SELECT category_id, id, name, logical_group_id, 1 AS is_primary
            FROM channels
            WHERE provider_id = :providerId
            UNION ALL
            SELECT m.category_id, c.id, c.name, c.logical_group_id, 0 AS is_primary
            FROM channel_category_memberships AS m
            JOIN channels AS c ON c.id = m.channel_id
            WHERE m.provider_id = :providerId
        ) AS channels
        WHERE category_id IS NOT NULL
        GROUP BY category_id
        """
    )
    abstract fun getRawGroupedCategoryCounts(providerId: Long): Flow<List<LiveCategoryCount>>

    @Query(
        """
        SELECT
            category_id,
            COUNT(
                DISTINCT CASE
                    WHEN logical_group_id IS NOT NULL AND logical_group_id != '' THEN logical_group_id
                    ELSE CAST(id AS TEXT)
                END
            ) AS item_count,
            COUNT(
                DISTINCT CASE
                    WHEN is_primary = 0 THEN NULL
                    WHEN logical_group_id IS NOT NULL AND logical_group_id != '' THEN logical_group_id
                    ELSE CAST(id AS TEXT)
                END
            ) AS primary_count
        FROM (
            SELECT category_id, id, name, logical_group_id, 1 AS is_primary
            FROM channels
            WHERE provider_id = :providerId
            UNION ALL
            SELECT m.category_id, c.id, c.name, c.logical_group_id, 0 AS is_primary
            FROM channel_category_memberships AS m
            JOIN channels AS c ON c.id = m.channel_id
            WHERE m.provider_id = :providerId
        ) AS channels
        WHERE category_id IS NOT NULL
          AND NOT (TRIM(name) LIKE '##%' AND TRIM(name) LIKE '%##')
        GROUP BY category_id
        """
    )
    abstract fun getGroupedCategoryCounts(providerId: Long): Flow<List<LiveCategoryCount>>

    @Query("SELECT COUNT(*) FROM channels WHERE provider_id = :providerId")
    abstract fun getRawCount(providerId: Long): Flow<Int>

    @Query(
        """
        SELECT COUNT(*)
        FROM channels
        WHERE provider_id = :providerId
          AND NOT (TRIM(name) LIKE '##%' AND TRIM(name) LIKE '%##')
        """
    )
    abstract fun getCount(providerId: Long): Flow<Int>

    @Query("SELECT COALESCE(MAX(catch_up_days), 0) FROM channels WHERE catch_up_supported = 1")
    abstract suspend fun getMaxCatchUpDaysAcrossAllProviders(): Int

    // A channel is protected when any of its categories (primary or secondary) is protected, so
    // unprotecting one category keeps a channel protected while another of its categories still is.
    @Query(
        """
        UPDATE channels
        SET is_user_protected = CASE
            WHEN :isProtected = 1 THEN 1
            WHEN EXISTS (
                SELECT 1 FROM categories AS cat
                WHERE cat.provider_id = :providerId AND cat.type = 'LIVE' AND cat.is_user_protected = 1
                  AND cat.category_id <> :categoryId
                  AND (
                      cat.category_id = channels.category_id
                      OR cat.category_id IN (
                          SELECT m.category_id FROM channel_category_memberships AS m WHERE m.channel_id = channels.id
                      )
                  )
            ) THEN 1
            ELSE 0
        END
        WHERE provider_id = :providerId
          AND id IN (
              SELECT id FROM channels WHERE provider_id = :providerId AND category_id = :categoryId
              UNION ALL
              SELECT channel_id FROM channel_category_memberships
              WHERE provider_id = :providerId AND category_id = :categoryId
          )
        """
    )
    abstract suspend fun updateProtectionStatus(providerId: Long, categoryId: Long, isProtected: Boolean)

    @Query("UPDATE channels SET is_user_protected = :isProtected WHERE id = :id AND provider_id = :providerId")
    abstract suspend fun updateItemProtection(id: Long, providerId: Long, isProtected: Boolean): Int

    @Query("UPDATE channels SET is_user_protected = 0 WHERE provider_id = :providerId AND category_id IN (:categoryIds)")
    abstract suspend fun clearProtectionForCategories(providerId: Long, categoryIds: List<Long>)

    @Query("UPDATE channels SET is_user_protected = 0 WHERE provider_id = :providerId")
    abstract suspend fun clearItemProtectionByProvider(providerId: Long)

    /** Locks the channels that sit in a locked category. Never removes a lock. */
    @Query("UPDATE channels SET is_user_protected = 1 WHERE provider_id = :providerId AND is_user_protected = 0 AND category_id IN (SELECT category_id FROM categories WHERE provider_id = :providerId AND type = 'LIVE' AND is_user_protected = 1)")
    abstract suspend fun protectItemsInProtectedCategories(providerId: Long)

    @Query(
        """
        UPDATE channels
        SET is_user_protected = CASE
            WHEN category_id IN (
                SELECT category_id FROM categories WHERE provider_id = :providerId AND type = 'LIVE' AND is_user_protected = 1
            ) OR id IN (
                SELECT m.channel_id FROM channel_category_memberships AS m
                WHERE m.provider_id = :providerId AND m.category_id IN (
                    SELECT category_id FROM categories WHERE provider_id = :providerId AND type = 'LIVE' AND is_user_protected = 1
                )
            ) THEN 1 ELSE 0 END
        WHERE provider_id = :providerId
        """
    )
    abstract suspend fun resetProtectionToCategoryState(providerId: Long)

    @Query("UPDATE channels SET error_count = error_count + 1 WHERE id = :id")
    abstract suspend fun incrementErrorCount(id: Long)

    @Query("UPDATE channels SET error_count = 0 WHERE id = :id")
    abstract suspend fun resetErrorCount(id: Long)

    @Query("""
        UPDATE channels SET logo_url = (
            SELECT ec.icon_url
            FROM channel_epg_mappings cem
            JOIN epg_channels ec ON ec.epg_source_id = cem.epg_source_id
                AND ec.xmltv_channel_id = cem.xmltv_channel_id
            WHERE cem.provider_channel_id = channels.id
                AND cem.provider_id = :providerId
                AND ec.icon_url IS NOT NULL AND ec.icon_url != ''
            LIMIT 1
        )
        WHERE provider_id = :providerId AND (logo_url IS NULL OR logo_url = '')
    """)
    abstract suspend fun backfillEpgIcons(providerId: Long)
}

@Dao
interface ChannelPreferenceDao {
    @Query("SELECT * FROM channel_preferences")
    suspend fun getAllSync(): List<ChannelPreferenceEntity>

    @Query("DELETE FROM channel_preferences WHERE provider_id = :providerId")
    suspend fun deleteByProvider(providerId: Long)

    @Query("SELECT * FROM channel_preferences WHERE channel_id = :channelId LIMIT 1")
    suspend fun getByChannelId(channelId: Long): ChannelPreferenceEntity?

    @Query("SELECT provider_id FROM channels WHERE id = :channelId LIMIT 1")
    suspend fun getChannelProviderId(channelId: Long): Long?

    /** Copies `stream_id`/name of the bound channel into the row; keeps stored values for an orphan. */
    @Query(UserContentKeySql.REFRESH_CHANNEL_PREFERENCE_KEYS)
    suspend fun refreshRemoteKeys(channelId: Long)

    @Query("SELECT aspect_ratio FROM channel_preferences WHERE channel_id = :channelId LIMIT 1")
    fun observeAspectRatio(channelId: Long): Flow<String?>

    @Query("SELECT audio_video_offset_ms FROM channel_preferences WHERE channel_id = :channelId LIMIT 1")
    fun observeAudioVideoOffset(channelId: Long): Flow<Int?>

    /** Raw REPLACE; use [upsert], which keeps the stored identity and refreshes it. */
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertReplacing(preference: ChannelPreferenceEntity)

    @Transaction
    suspend fun upsert(preference: ChannelPreferenceEntity) {
        val existing = getByChannelId(preference.channelId)
        upsertReplacing(
            preference.copy(
                remoteContentId = preference.remoteContentId ?: existing?.remoteContentId,
                matchTitle = preference.matchTitle ?: existing?.matchTitle,
                catalogMissingSince = preference.catalogMissingSince ?: existing?.catalogMissingSince
            )
        )
        refreshRemoteKeys(preference.channelId)
    }

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIgnore(preference: ChannelPreferenceEntity): Long

    @Query("UPDATE channel_preferences SET aspect_ratio = :aspectRatio, updated_at = :updatedAt WHERE channel_id = :channelId")
    suspend fun updateAspectRatio(channelId: Long, aspectRatio: String?, updatedAt: Long): Int

    @Query("UPDATE channel_preferences SET audio_video_offset_ms = :offsetMs, updated_at = :updatedAt WHERE channel_id = :channelId")
    suspend fun updateAudioVideoOffset(channelId: Long, offsetMs: Int?, updatedAt: Long): Int

    /**
     * The owning provider is read from the channel row. A preference for a channel that does not
     * exist is not stored (before v95 the channel FK rejected it with an exception).
     */
    @Transaction
    suspend fun setAspectRatio(channelId: Long, aspectRatio: String) {
        val updatedAt = System.currentTimeMillis()
        if (updateAspectRatio(channelId, aspectRatio, updatedAt) == 0) {
            val providerId = getChannelProviderId(channelId) ?: return
            val inserted = insertIgnore(
                ChannelPreferenceEntity(
                    providerId = providerId,
                    channelId = channelId,
                    aspectRatio = aspectRatio,
                    updatedAt = updatedAt
                )
            )
            if (inserted == -1L) {
                updateAspectRatio(channelId, aspectRatio, updatedAt)
            }
        }
        refreshRemoteKeys(channelId)
    }

    @Transaction
    suspend fun setAudioVideoOffset(channelId: Long, offsetMs: Int?) {
        val updatedAt = System.currentTimeMillis()
        if (updateAudioVideoOffset(channelId, offsetMs, updatedAt) == 0) {
            val providerId = getChannelProviderId(channelId) ?: return
            val inserted = insertIgnore(
                ChannelPreferenceEntity(
                    providerId = providerId,
                    channelId = channelId,
                    audioVideoOffsetMs = offsetMs,
                    updatedAt = updatedAt
                )
            )
            if (inserted == -1L) {
                updateAudioVideoOffset(channelId, offsetMs, updatedAt)
            }
        }
        refreshRemoteKeys(channelId)
    }

    @Query("DELETE FROM channel_preferences")
    suspend fun deleteAll()
}

data class SavedPlaybackQualityLimitRow(
    @Embedded val preference: PlaybackQualityPreferenceEntity,
    @ColumnInfo(name = "provider_name") val providerName: String,
    @ColumnInfo(name = "content_name") val contentName: String?
)

@Dao
interface PlaybackQualityPreferenceDao {
    /** Saved limits with the names to show for them. Keys are provider ids, never local row ids. */
    @Query(
        """
        SELECT q.*, p.name AS provider_name,
            CASE q.scope_type
                WHEN 'live_remote_channel' THEN (
                    SELECT c.name FROM channels c
                    WHERE c.provider_id = q.provider_id AND c.stream_id = CAST(q.scope_key AS INTEGER) LIMIT 1
                )
                WHEN 'live_channel_group' THEN (
                    SELECT c.name FROM channels c
                    WHERE c.provider_id = q.provider_id
                        AND c.logical_group_id IN (q.provider_id || '_' || q.scope_key, q.scope_key) LIMIT 1
                )
                WHEN 'movie' THEN (
                    SELECT m.name FROM movies m
                    WHERE m.provider_id = q.provider_id AND m.stream_id = CAST(q.scope_key AS INTEGER) LIMIT 1
                )
                WHEN 'series' THEN (
                    SELECT s.name FROM series s
                    WHERE s.provider_id = q.provider_id
                        AND (s.provider_series_id = q.scope_key OR s.series_id = CAST(q.scope_key AS INTEGER)) LIMIT 1
                )
            END AS content_name
        FROM playback_quality_preferences q
        JOIN providers p ON p.id = q.provider_id
        ORDER BY p.name, q.scope_type, content_name
        """
    )
    fun observeSavedLimits(): Flow<List<SavedPlaybackQualityLimitRow>>

    @Query("SELECT * FROM playback_quality_preferences WHERE provider_id = :providerId AND scope_type = :scopeType AND scope_key = :scopeKey LIMIT 1")
    fun observe(providerId: Long, scopeType: String, scopeKey: String): Flow<PlaybackQualityPreferenceEntity?>

    @Query("SELECT * FROM playback_quality_preferences ORDER BY provider_id, scope_type, scope_key")
    suspend fun getAllSync(): List<PlaybackQualityPreferenceEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(preference: PlaybackQualityPreferenceEntity)

    @Query("DELETE FROM playback_quality_preferences WHERE provider_id = :providerId AND scope_type = :scopeType AND scope_key = :scopeKey")
    suspend fun delete(providerId: Long, scopeType: String, scopeKey: String)

    @Query("DELETE FROM playback_quality_preferences WHERE provider_id = :providerId")
    suspend fun deleteByProvider(providerId: Long)

    @Query("DELETE FROM playback_quality_preferences")
    suspend fun deleteAll()
}

@Dao
interface PlaybackCompatibilityDao {
    @Query(
        """
        SELECT * FROM playback_compatibility_records
        WHERE device_fingerprint = :deviceFingerprint
          AND stream_type = :streamType
          AND video_mime_type = :videoMimeType
          AND resolution_bucket = :resolutionBucket
        ORDER BY failure_count DESC, last_failed_at DESC
        """
    )
    suspend fun getKnownBadCandidates(
        deviceFingerprint: String,
        streamType: String,
        videoMimeType: String,
        resolutionBucket: String
    ): List<PlaybackCompatibilityRecordEntity>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertCompatibilityRecordIgnore(record: PlaybackCompatibilityRecordEntity): Long

    @Query(
        """
        UPDATE playback_compatibility_records
        SET device_model = :deviceModel,
            android_sdk = :androidSdk,
            failure_type = :failureType,
            last_failed_at = :failedAt,
            failure_count = failure_count + 1
        WHERE device_fingerprint = :deviceFingerprint
          AND stream_type = :streamType
          AND video_mime_type = :videoMimeType
          AND resolution_bucket = :resolutionBucket
          AND decoder_name = :decoderName
          AND surface_type = :surfaceType
        """
    )
    suspend fun updateFailureRecord(
        deviceFingerprint: String,
        deviceModel: String,
        androidSdk: Int,
        streamType: String,
        videoMimeType: String,
        resolutionBucket: String,
        decoderName: String,
        surfaceType: String,
        failureType: String,
        failedAt: Long
    ): Int

    @Transaction
    suspend fun recordFailure(
        deviceFingerprint: String,
        deviceModel: String,
        androidSdk: Int,
        streamType: String,
        videoMimeType: String,
        resolutionBucket: String,
        decoderName: String,
        surfaceType: String,
        failureType: String,
        failedAt: Long
    ) {
        val updated = updateFailureRecord(
            deviceFingerprint = deviceFingerprint,
            deviceModel = deviceModel,
            androidSdk = androidSdk,
            streamType = streamType,
            videoMimeType = videoMimeType,
            resolutionBucket = resolutionBucket,
            decoderName = decoderName,
            surfaceType = surfaceType,
            failureType = failureType,
            failedAt = failedAt
        )
        if (updated > 0) return

        val inserted = insertCompatibilityRecordIgnore(
            PlaybackCompatibilityRecordEntity(
                deviceFingerprint = deviceFingerprint,
                deviceModel = deviceModel,
                androidSdk = androidSdk,
                streamType = streamType,
                videoMimeType = videoMimeType,
                resolutionBucket = resolutionBucket,
                decoderName = decoderName,
                surfaceType = surfaceType,
                failureType = failureType,
                lastFailedAt = failedAt,
                failureCount = 1
            )
        )
        if (inserted == -1L) {
            updateFailureRecord(
                deviceFingerprint = deviceFingerprint,
                deviceModel = deviceModel,
                androidSdk = androidSdk,
                streamType = streamType,
                videoMimeType = videoMimeType,
                resolutionBucket = resolutionBucket,
                decoderName = decoderName,
                surfaceType = surfaceType,
                failureType = failureType,
                failedAt = failedAt
            )
        }
    }

    @Query(
        """
        UPDATE playback_compatibility_records
        SET device_model = :deviceModel,
            android_sdk = :androidSdk,
            last_succeeded_at = :succeededAt,
            success_count = success_count + 1
        WHERE device_fingerprint = :deviceFingerprint
          AND stream_type = :streamType
          AND video_mime_type = :videoMimeType
          AND resolution_bucket = :resolutionBucket
          AND decoder_name = :decoderName
          AND surface_type = :surfaceType
        """
    )
    suspend fun updateSuccessRecord(
        deviceFingerprint: String,
        deviceModel: String,
        androidSdk: Int,
        streamType: String,
        videoMimeType: String,
        resolutionBucket: String,
        decoderName: String,
        surfaceType: String,
        succeededAt: Long
    ): Int

    @Transaction
    suspend fun recordSuccess(
        deviceFingerprint: String,
        deviceModel: String,
        androidSdk: Int,
        streamType: String,
        videoMimeType: String,
        resolutionBucket: String,
        decoderName: String,
        surfaceType: String,
        succeededAt: Long
    ) {
        val updated = updateSuccessRecord(
            deviceFingerprint = deviceFingerprint,
            deviceModel = deviceModel,
            androidSdk = androidSdk,
            streamType = streamType,
            videoMimeType = videoMimeType,
            resolutionBucket = resolutionBucket,
            decoderName = decoderName,
            surfaceType = surfaceType,
            succeededAt = succeededAt
        )
        if (updated > 0) return

        val inserted = insertCompatibilityRecordIgnore(
            PlaybackCompatibilityRecordEntity(
                deviceFingerprint = deviceFingerprint,
                deviceModel = deviceModel,
                androidSdk = androidSdk,
                streamType = streamType,
                videoMimeType = videoMimeType,
                resolutionBucket = resolutionBucket,
                decoderName = decoderName,
                surfaceType = surfaceType,
                lastSucceededAt = succeededAt,
                successCount = 1
            )
        )
        if (inserted == -1L) {
            updateSuccessRecord(
                deviceFingerprint = deviceFingerprint,
                deviceModel = deviceModel,
                androidSdk = androidSdk,
                streamType = streamType,
                videoMimeType = videoMimeType,
                resolutionBucket = resolutionBucket,
                decoderName = decoderName,
                surfaceType = surfaceType,
                succeededAt = succeededAt
            )
        }
    }

    @Query("DELETE FROM playback_compatibility_records WHERE last_failed_at < :olderThanMs AND last_succeeded_at < :olderThanMs")
    suspend fun deleteOlderThan(olderThanMs: Long): Int

    @Query(
        """
        DELETE FROM playback_compatibility_records
        WHERE id NOT IN (
            SELECT id FROM playback_compatibility_records
            ORDER BY MAX(last_failed_at, last_succeeded_at) DESC
            LIMIT :maxRecords
        )
        """
    )
    suspend fun keepMostRecent(maxRecords: Int): Int
}

@Dao
interface TmdbIdentityDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(identities: List<TmdbIdentityEntity>)

    @Query(
        """
        DELETE FROM tmdb_identity
        WHERE content_type = 'MOVIE'
          AND NOT EXISTS (
              SELECT 1 FROM movies
              WHERE movies.tmdb_id = tmdb_identity.tmdb_id
          )
        """
    )
    suspend fun pruneOrphanedMovieIdentities()

    @Query(
        """
        DELETE FROM tmdb_identity
        WHERE content_type = 'SERIES'
          AND NOT EXISTS (
              SELECT 1 FROM series
              WHERE series.tmdb_id = tmdb_identity.tmdb_id
          )
        """
    )
    suspend fun pruneOrphanedSeriesIdentities()
}

@Dao
@RewriteQueriesToDropUnusedColumns
interface MovieDao : UserContentBindingQueries {
    /** Statements come from [MovieLibraryQuery]. */
    @RawQuery
    suspend fun getLibraryRows(query: SupportSQLiteQuery): List<MovieBrowseEntity>

    /** As [getLibraryRows], read again when the table changes; for hidden-category lists too long to bind. */
    @RawQuery(observedEntities = [MovieEntity::class])
    fun observeLibraryRows(query: SupportSQLiteQuery): Flow<List<MovieBrowseEntity>>

    @RawQuery
    suspend fun countLibraryRows(query: SupportSQLiteQuery): Int

    @RawQuery
    suspend fun getLibraryGroupingRows(query: SupportSQLiteQuery): List<VodGroupingRow>

    /**
     * Rows whose `sort_name` may still hold the migration 98->99 ASCII-only `lower(name)` backfill: only
     * names with a non-printable-ASCII character or edge spaces can differ from `catalogSortKey(name)`.
     * Keyset page by id.
     */
    @Query(
        "SELECT id, name, sort_name FROM movies WHERE id > :lastId " +
            "AND (name GLOB '*[^ -~]*' OR name <> TRIM(name)) ORDER BY id ASC LIMIT :limit"
    )
    suspend fun getSortKeyRekeyCandidates(lastId: Long, limit: Int): List<SortKeyRekeyRow>

    @Query("UPDATE movies SET sort_name = :sortName WHERE id = :id AND sort_name <> :sortName")
    suspend fun updateSortName(id: Long, sortName: String): Int

    @Query(
        """
        SELECT id, name, category_id, tmdb_id, release_date, year, duration_seconds, NULL AS episode_run_time
        FROM movies
        WHERE provider_id = :providerId
          AND (:categoryId IS NULL OR category_id = :categoryId)
          AND (:hideProtected = 0 OR (is_user_protected = 0 AND is_adult = 0))
        ORDER BY CASE WHEN :sortBy = 'RATING' THEN rating END DESC,
                 CASE WHEN :sortBy = 'RELEASE' THEN COALESCE(release_date, '') END DESC,
                 CASE WHEN :sortBy = 'RELEASE' THEN COALESCE(year, '') END DESC,
                 CASE WHEN :sortBy IN ('LIBRARY', 'UPDATED', 'RELEASE') THEN added_at END DESC,
                 sort_name ASC, id ASC
        """
    )
    suspend fun getGroupingRows(
        providerId: Long, categoryId: Long?, hideProtected: Boolean, sortBy: String
    ): List<VodGroupingRow>

    @Query("SELECT * FROM movies WHERE id IN (:ids) AND provider_id > 0")
    suspend fun getByIdsSync(ids: List<Long>): List<MovieEntity>
    @Query("SELECT * FROM movies WHERE tmdb_id IN (:ids) AND provider_id > 0")
    suspend fun getByTmdbIdsSync(ids: List<Long>): List<MovieEntity>
    @Query("SELECT * FROM movies WHERE provider_id = :providerId AND tmdb_id IN (:ids)")
    suspend fun getByProviderTmdbIdsSync(providerId: Long, ids: List<Long>): List<MovieEntity>
    @Query("SELECT * FROM movies WHERE provider_id = :providerId AND sort_name = :sortName LIMIT 20")
    suspend fun getByProviderSortNameSync(providerId: Long, sortName: String): List<MovieEntity>
    /** A bounded pool for the featured card; [orderBy] is a FeaturedPoolOrder name. */
    @Query(
        """
        SELECT * FROM movies
        WHERE provider_id = :providerId
          AND (:excludeAdult = 0 OR (is_user_protected = 0 AND is_adult = 0))
          AND (category_id IS NULL OR category_id NOT IN (:excludedCategoryIds))
        ORDER BY CASE WHEN :orderBy = 'NEWEST' THEN added_at END DESC,
                 CASE WHEN :orderBy = 'LATEST_RELEASE' THEN (CASE WHEN release_date GLOB '[0-9][0-9][0-9][0-9]*' THEN release_date ELSE COALESCE(year, '') END) END DESC,
                 CASE WHEN :orderBy = 'SAMPLE' THEN (id * :sampleMultiplier) % 1000003 END,
                 id DESC
        LIMIT :limit
        """
    )
    fun getFeaturedPool(
        providerId: Long,
        orderBy: String,
        excludedCategoryIds: List<Long>,
        excludeAdult: Boolean,
        sampleMultiplier: Long,
        limit: Int
    ): Flow<List<MovieBrowseEntity>>

    @Query("SELECT * FROM movies WHERE provider_id = :providerId ORDER BY added_at DESC, name ASC, id ASC")
    fun getByProvider(providerId: Long): Flow<List<MovieBrowseEntity>>

    /** SQL-level parental filter — avoids loading protected items into memory. */
    @Query("SELECT * FROM movies WHERE provider_id = :providerId AND is_user_protected = 0 AND is_adult = 0 ORDER BY added_at DESC, name ASC, id ASC")
    fun getByProviderUnprotected(providerId: Long): Flow<List<MovieBrowseEntity>>

    @Query("SELECT id, name, genre, category_name, year FROM movies WHERE provider_id = :providerId AND id > :lastId ORDER BY id ASC LIMIT :limit")
    suspend fun getSearchCandidatesByProviderAfter(providerId: Long, lastId: Long, limit: Int): List<MovieSearchCandidate>

    @Query("SELECT id, name, genre, category_name, year FROM movies WHERE provider_id = :providerId AND category_id = :categoryId AND id > :lastId ORDER BY id ASC LIMIT :limit")
    suspend fun getSearchCandidatesByCategoryAfter(providerId: Long, categoryId: Long, lastId: Long, limit: Int): List<MovieSearchCandidate>

    @Query("SELECT * FROM movies WHERE provider_id = :providerId AND id IN (:ids)")
    suspend fun getBrowseByIds(providerId: Long, ids: List<Long>): List<MovieBrowseEntity>

    @Query("SELECT * FROM movies WHERE provider_id = :providerId ORDER BY added_at DESC, name ASC, id ASC LIMIT :limit OFFSET :offset")
    fun getByProviderPage(providerId: Long, limit: Int, offset: Int): Flow<List<MovieBrowseEntity>>

    @Query("SELECT * FROM movies WHERE provider_id = :providerId ORDER BY sort_name ASC, id ASC LIMIT :limit")
    suspend fun getByProviderCursorPage(providerId: Long, limit: Int): List<MovieBrowseEntity>

    @Query(
        """
        SELECT * FROM movies
        WHERE provider_id = :providerId
          AND (sort_name > COALESCE((SELECT prev.sort_name FROM movies AS prev WHERE prev.id = :lastId), :lastSortName) OR (sort_name = COALESCE((SELECT prev.sort_name FROM movies AS prev WHERE prev.id = :lastId), :lastSortName) AND id > :lastId))
        ORDER BY sort_name ASC, id ASC
        LIMIT :limit
        """
    )
    suspend fun getByProviderCursorPageAfter(providerId: Long, lastSortName: String, lastId: Long, limit: Int): List<MovieBrowseEntity>

    @Query(
        """
        SELECT movies.* FROM movies
        WHERE movies.provider_id = :providerId
          AND EXISTS (
              SELECT 1 FROM favorites
              WHERE favorites.content_type = 'MOVIE'
                                AND favorites.provider_id = movies.provider_id
                AND favorites.group_id IS NULL
                AND favorites.content_id = movies.id
          )
        ORDER BY movies.sort_name ASC, movies.id ASC
        LIMIT :limit OFFSET :offset
        """
    )
    fun getFavoritesByProviderPage(providerId: Long, limit: Int, offset: Int): Flow<List<MovieBrowseEntity>>

    @Query(
        """
        SELECT COUNT(*)
        FROM movies
        WHERE provider_id = :providerId
          AND EXISTS (
              SELECT 1 FROM favorites
              WHERE favorites.content_type = 'MOVIE'
                                AND favorites.provider_id = movies.provider_id
                AND favorites.group_id IS NULL
                AND favorites.content_id = movies.id
          )
        """
    )
    fun getFavoriteCountByProvider(providerId: Long): Flow<Int>

    @Query(
        """
        SELECT movies.* FROM movies
        WHERE movies.provider_id = :providerId
          AND EXISTS (
              SELECT 1 FROM playback_history
              WHERE playback_history.provider_id = movies.provider_id
                AND playback_history.content_type = 'MOVIE'
                AND playback_history.content_id = movies.id
                AND playback_history.resume_position_ms > 0
                AND playback_history.watched_status NOT IN ('COMPLETED_AUTO', 'COMPLETED_MANUAL')
                AND (
                    playback_history.total_duration_ms <= 0
                    OR playback_history.resume_position_ms < CAST(playback_history.total_duration_ms * 0.95 AS INTEGER)
                )
          )
        ORDER BY movies.sort_name ASC, movies.id ASC
        LIMIT :limit OFFSET :offset
        """
    )
    fun getInProgressByProviderPage(providerId: Long, limit: Int, offset: Int): Flow<List<MovieBrowseEntity>>

    @Query(
        """
        SELECT COUNT(*)
        FROM movies
        WHERE provider_id = :providerId
          AND EXISTS (
              SELECT 1 FROM playback_history
              WHERE playback_history.provider_id = movies.provider_id
                AND playback_history.content_type = 'MOVIE'
                AND playback_history.content_id = movies.id
                AND playback_history.resume_position_ms > 0
                AND playback_history.watched_status NOT IN ('COMPLETED_AUTO', 'COMPLETED_MANUAL')
                AND (
                    playback_history.total_duration_ms <= 0
                    OR playback_history.resume_position_ms < CAST(playback_history.total_duration_ms * 0.95 AS INTEGER)
                )
          )
        """
    )
    fun getInProgressCountByProvider(providerId: Long): Flow<Int>

    @Query(
        """
        SELECT movies.* FROM movies
        WHERE movies.provider_id = :providerId
          AND NOT EXISTS (
              SELECT 1 FROM playback_history
              WHERE playback_history.provider_id = movies.provider_id
                AND playback_history.content_type = 'MOVIE'
                AND playback_history.content_id = movies.id
                AND playback_history.resume_position_ms > 0
          )
        ORDER BY movies.sort_name ASC, movies.id ASC
        LIMIT :limit OFFSET :offset
        """
    )
    fun getUnwatchedByProviderPage(providerId: Long, limit: Int, offset: Int): Flow<List<MovieBrowseEntity>>

    @Query(
        """
        SELECT COUNT(*)
        FROM movies
        WHERE movies.provider_id = :providerId
          AND NOT EXISTS (
              SELECT 1 FROM playback_history
              WHERE playback_history.provider_id = movies.provider_id
                AND playback_history.content_type = 'MOVIE'
                AND playback_history.content_id = movies.id
                AND playback_history.resume_position_ms > 0
          )
        """
    )
    fun getUnwatchedCountByProvider(providerId: Long): Flow<Int>

    // Recent Activity (LibrarySortBy.WATCH_COUNT): last watched first, never watched last.
    @Query(
        """
        SELECT movies.* FROM movies
        WHERE movies.provider_id = :providerId
        ORDER BY COALESCE(movies.last_watched_at, 0) DESC, movies.name ASC, movies.id ASC
        LIMIT :limit OFFSET :offset
        """
    )
    fun getByRecentActivityProviderPage(providerId: Long, limit: Int, offset: Int): Flow<List<MovieBrowseEntity>>

    @Query(
        """
        SELECT movies.* FROM movies
        WHERE movies.provider_id = :providerId
        ORDER BY COALESCE(movies.last_watched_at, 0) DESC, movies.name ASC, movies.id ASC
        LIMIT :limit
        """
    )
    suspend fun getByRecentActivityProviderCursorPage(providerId: Long, limit: Int): List<MovieBrowseEntity>

    @Query(
        """
        SELECT movies.* FROM movies
        WHERE movies.provider_id = :providerId
          AND (
              COALESCE(movies.last_watched_at, 0) < :lastWatchedAt
              OR (
                  COALESCE(movies.last_watched_at, 0) = :lastWatchedAt
                  AND (movies.name > :lastName OR (movies.name = :lastName AND movies.id > :lastId))
              )
          )
        ORDER BY COALESCE(movies.last_watched_at, 0) DESC, movies.name ASC, movies.id ASC
        LIMIT :limit
        """
    )
    suspend fun getByRecentActivityProviderCursorPageAfter(
        providerId: Long,
        lastWatchedAt: Long,
        lastName: String,
        lastId: Long,
        limit: Int
    ): List<MovieBrowseEntity>

    @Query("SELECT * FROM movies WHERE provider_id = :providerId AND category_id = :categoryId ORDER BY added_at DESC, name ASC, id ASC")
    fun getByCategory(providerId: Long, categoryId: Long): Flow<List<MovieBrowseEntity>>

    @Query("SELECT * FROM movies WHERE provider_id = :providerId AND category_id = :categoryId ORDER BY sort_name ASC, id ASC LIMIT :limit")
    suspend fun getByCategoryCursorPage(providerId: Long, categoryId: Long, limit: Int): List<MovieBrowseEntity>

    @Query(
        """
        SELECT * FROM movies
        WHERE provider_id = :providerId
          AND category_id = :categoryId
          AND (sort_name > COALESCE((SELECT prev.sort_name FROM movies AS prev WHERE prev.id = :lastId), :lastSortName) OR (sort_name = COALESCE((SELECT prev.sort_name FROM movies AS prev WHERE prev.id = :lastId), :lastSortName) AND id > :lastId))
        ORDER BY sort_name ASC, id ASC
        LIMIT :limit
        """
    )
    suspend fun getByCategoryCursorPageAfter(
        providerId: Long,
        categoryId: Long,
        lastSortName: String,
        lastId: Long,
        limit: Int
    ): List<MovieBrowseEntity>

    @Query(
        """
        SELECT movies.* FROM movies
        WHERE movies.provider_id = :providerId
          AND movies.category_id = :categoryId
          AND EXISTS (
              SELECT 1 FROM favorites
              WHERE favorites.content_type = 'MOVIE'
                                AND favorites.provider_id = movies.provider_id
                AND favorites.group_id IS NULL
                AND favorites.content_id = movies.id
          )
        ORDER BY movies.sort_name ASC, movies.id ASC
        LIMIT :limit OFFSET :offset
        """
    )
    fun getFavoritesByCategoryPage(providerId: Long, categoryId: Long, limit: Int, offset: Int): Flow<List<MovieBrowseEntity>>

    @Query(
        """
        SELECT COUNT(*)
        FROM movies
        WHERE provider_id = :providerId
          AND category_id = :categoryId
          AND EXISTS (
              SELECT 1 FROM favorites
              WHERE favorites.content_type = 'MOVIE'
                                AND favorites.provider_id = movies.provider_id
                AND favorites.group_id IS NULL
                AND favorites.content_id = movies.id
          )
        """
    )
    fun getFavoriteCountByCategory(providerId: Long, categoryId: Long): Flow<Int>

    @Query(
        """
        SELECT movies.* FROM movies
        WHERE movies.provider_id = :providerId
          AND movies.category_id = :categoryId
          AND EXISTS (
              SELECT 1 FROM playback_history
              WHERE playback_history.provider_id = movies.provider_id
                AND playback_history.content_type = 'MOVIE'
                AND playback_history.content_id = movies.id
                AND playback_history.resume_position_ms > 0
                AND playback_history.watched_status NOT IN ('COMPLETED_AUTO', 'COMPLETED_MANUAL')
                AND (
                    playback_history.total_duration_ms <= 0
                    OR playback_history.resume_position_ms < CAST(playback_history.total_duration_ms * 0.95 AS INTEGER)
                )
          )
        ORDER BY movies.sort_name ASC, movies.id ASC
        LIMIT :limit OFFSET :offset
        """
    )
    fun getInProgressByCategoryPage(providerId: Long, categoryId: Long, limit: Int, offset: Int): Flow<List<MovieBrowseEntity>>

    @Query(
        """
        SELECT COUNT(*)
        FROM movies
        WHERE provider_id = :providerId
          AND category_id = :categoryId
          AND EXISTS (
              SELECT 1 FROM playback_history
              WHERE playback_history.provider_id = movies.provider_id
                AND playback_history.content_type = 'MOVIE'
                AND playback_history.content_id = movies.id
                AND playback_history.resume_position_ms > 0
                AND playback_history.watched_status NOT IN ('COMPLETED_AUTO', 'COMPLETED_MANUAL')
                AND (
                    playback_history.total_duration_ms <= 0
                    OR playback_history.resume_position_ms < CAST(playback_history.total_duration_ms * 0.95 AS INTEGER)
                )
          )
        """
    )
    fun getInProgressCountByCategory(providerId: Long, categoryId: Long): Flow<Int>

    @Query(
        """
        SELECT movies.* FROM movies
        WHERE movies.provider_id = :providerId
          AND movies.category_id = :categoryId
          AND NOT EXISTS (
              SELECT 1 FROM playback_history
              WHERE playback_history.provider_id = movies.provider_id
                AND playback_history.content_type = 'MOVIE'
                AND playback_history.content_id = movies.id
                AND playback_history.resume_position_ms > 0
          )
        ORDER BY movies.sort_name ASC, movies.id ASC
        LIMIT :limit OFFSET :offset
        """
    )
    fun getUnwatchedByCategoryPage(providerId: Long, categoryId: Long, limit: Int, offset: Int): Flow<List<MovieBrowseEntity>>

    @Query(
        """
        SELECT COUNT(*)
        FROM movies
        WHERE movies.provider_id = :providerId
          AND movies.category_id = :categoryId
          AND NOT EXISTS (
              SELECT 1 FROM playback_history
              WHERE playback_history.provider_id = movies.provider_id
                AND playback_history.content_type = 'MOVIE'
                AND playback_history.content_id = movies.id
                AND playback_history.resume_position_ms > 0
          )
        """
    )
    fun getUnwatchedCountByCategory(providerId: Long, categoryId: Long): Flow<Int>

    @Query(
        """
        SELECT movies.* FROM movies
        WHERE movies.provider_id = :providerId
          AND movies.category_id = :categoryId
        ORDER BY COALESCE(movies.last_watched_at, 0) DESC, movies.name ASC, movies.id ASC
        LIMIT :limit OFFSET :offset
        """
    )
    fun getByRecentActivityCategoryPage(providerId: Long, categoryId: Long, limit: Int, offset: Int): Flow<List<MovieBrowseEntity>>

    @Query(
        """
        SELECT movies.* FROM movies
        WHERE movies.provider_id = :providerId
          AND movies.category_id = :categoryId
        ORDER BY COALESCE(movies.last_watched_at, 0) DESC, movies.name ASC, movies.id ASC
        LIMIT :limit
        """
    )
    suspend fun getByRecentActivityCategoryCursorPage(providerId: Long, categoryId: Long, limit: Int): List<MovieBrowseEntity>

    @Query(
        """
        SELECT movies.* FROM movies
        WHERE movies.provider_id = :providerId
          AND movies.category_id = :categoryId
          AND (
              COALESCE(movies.last_watched_at, 0) < :lastWatchedAt
              OR (
                  COALESCE(movies.last_watched_at, 0) = :lastWatchedAt
                  AND (movies.name > :lastName OR (movies.name = :lastName AND movies.id > :lastId))
              )
          )
        ORDER BY COALESCE(movies.last_watched_at, 0) DESC, movies.name ASC, movies.id ASC
        LIMIT :limit
        """
    )
    suspend fun getByRecentActivityCategoryCursorPageAfter(
        providerId: Long,
        categoryId: Long,
        lastWatchedAt: Long,
        lastName: String,
        lastId: Long,
        limit: Int
    ): List<MovieBrowseEntity>

    /** SQL-level parental filter per category. */
    @Query("SELECT * FROM movies WHERE provider_id = :providerId AND category_id = :categoryId AND is_user_protected = 0 AND is_adult = 0 ORDER BY added_at DESC, name ASC, id ASC")
    fun getByCategoryUnprotected(providerId: Long, categoryId: Long): Flow<List<MovieBrowseEntity>>

    @Query("SELECT * FROM movies WHERE provider_id = :providerId AND category_id = :categoryId ORDER BY added_at DESC, name ASC, id ASC LIMIT :limit OFFSET :offset")
    fun getByCategoryPage(providerId: Long, categoryId: Long, limit: Int, offset: Int): Flow<List<MovieBrowseEntity>>

    @Query("SELECT * FROM movies WHERE provider_id = :providerId AND category_id = :categoryId ORDER BY added_at DESC, name ASC, id ASC LIMIT :limit")
    fun getByCategoryPreview(providerId: Long, categoryId: Long, limit: Int): Flow<List<MovieBrowseEntity>>

    @Query("SELECT * FROM movies WHERE provider_id = :providerId AND category_id = :categoryId AND is_user_protected = 0 AND is_adult = 0 ORDER BY added_at DESC, name ASC, id ASC LIMIT :limit")
    fun getByCategoryPreviewUnprotected(providerId: Long, categoryId: Long, limit: Int): Flow<List<MovieBrowseEntity>>

    @Query("SELECT * FROM movies WHERE provider_id = :providerId AND rating > 0 ORDER BY rating DESC, name ASC LIMIT :limit")
    fun getTopRatedPreview(providerId: Long, limit: Int): Flow<List<MovieBrowseEntity>>

    @Query("SELECT * FROM movies WHERE provider_id = :providerId AND rating > 0 AND is_user_protected = 0 AND is_adult = 0 ORDER BY rating DESC, name ASC LIMIT :limit")
    fun getTopRatedPreviewUnprotected(providerId: Long, limit: Int): Flow<List<MovieBrowseEntity>>

    @Query(
        """
        SELECT * FROM movies
        WHERE provider_id = :providerId
          AND rating > 0
          AND (category_id IS NULL OR category_id NOT IN (:hiddenCategoryIds))
        ORDER BY rating DESC, name ASC
        LIMIT :limit
        """
    )
    fun getTopRatedPreviewExcludingHiddenCategories(
        providerId: Long,
        hiddenCategoryIds: List<Long>,
        limit: Int
    ): Flow<List<MovieBrowseEntity>>

    @Query(
        """
        SELECT * FROM movies
        WHERE provider_id = :providerId
          AND rating > 0
          AND (category_id IS NULL OR category_id NOT IN (:hiddenCategoryIds))
          AND is_user_protected = 0 AND is_adult = 0
        ORDER BY rating DESC, name ASC
        LIMIT :limit
        """
    )
    fun getTopRatedPreviewExcludingHiddenCategoriesUnprotected(
        providerId: Long,
        hiddenCategoryIds: List<Long>,
        limit: Int
    ): Flow<List<MovieBrowseEntity>>

    @Query("SELECT COUNT(*) FROM movies WHERE provider_id = :providerId AND rating > 0")
    fun getTopRatedCountByProvider(providerId: Long): Flow<Int>

    // The cursor pages below serve the rating sort, so unrated titles are included and come last.
    @Query("SELECT * FROM movies WHERE provider_id = :providerId ORDER BY rating DESC, name ASC, id ASC LIMIT :limit")
    suspend fun getTopRatedCursorPage(providerId: Long, limit: Int): List<MovieBrowseEntity>

    @Query(
        """
        SELECT * FROM movies
        WHERE provider_id = :providerId
          AND (
              rating < :lastRating
              OR (rating = :lastRating AND (name > :lastName OR (name = :lastName AND id > :lastId)))
          )
        ORDER BY rating DESC, name ASC, id ASC
        LIMIT :limit
        """
    )
    suspend fun getTopRatedCursorPageAfter(
        providerId: Long,
        lastRating: Float,
        lastName: String,
        lastId: Long,
        limit: Int
    ): List<MovieBrowseEntity>

    @Query("SELECT * FROM movies WHERE provider_id = :providerId AND category_id = :categoryId AND rating > 0 ORDER BY rating DESC, name ASC LIMIT :limit")
    fun getTopRatedByCategoryPreview(providerId: Long, categoryId: Long, limit: Int): Flow<List<MovieBrowseEntity>>

    @Query("SELECT COUNT(*) FROM movies WHERE provider_id = :providerId AND category_id = :categoryId AND rating > 0")
    fun getTopRatedCountByCategory(providerId: Long, categoryId: Long): Flow<Int>

    @Query("SELECT * FROM movies WHERE provider_id = :providerId AND category_id = :categoryId ORDER BY rating DESC, name ASC, id ASC LIMIT :limit")
    suspend fun getTopRatedByCategoryCursorPage(providerId: Long, categoryId: Long, limit: Int): List<MovieBrowseEntity>

    @Query(
        """
        SELECT * FROM movies
        WHERE provider_id = :providerId
          AND category_id = :categoryId
          AND (
              rating < :lastRating
              OR (rating = :lastRating AND (name > :lastName OR (name = :lastName AND id > :lastId)))
          )
        ORDER BY rating DESC, name ASC, id ASC
        LIMIT :limit
        """
    )
    suspend fun getTopRatedByCategoryCursorPageAfter(
        providerId: Long,
        categoryId: Long,
        lastRating: Float,
        lastName: String,
        lastId: Long,
        limit: Int
    ): List<MovieBrowseEntity>

    @Query("SELECT * FROM movies WHERE provider_id = :providerId AND added_at > 0 ORDER BY added_at DESC, name ASC, id ASC LIMIT :limit")
    fun getFreshPreview(providerId: Long, limit: Int): Flow<List<MovieBrowseEntity>>

    @Query("SELECT * FROM movies WHERE provider_id = :providerId AND added_at > 0 AND is_user_protected = 0 AND is_adult = 0 ORDER BY added_at DESC, name ASC, id ASC LIMIT :limit")
    fun getFreshPreviewUnprotected(providerId: Long, limit: Int): Flow<List<MovieBrowseEntity>>

    @Query(
        """
        SELECT * FROM movies
        WHERE provider_id = :providerId
          AND added_at > 0
          AND (category_id IS NULL OR category_id NOT IN (:hiddenCategoryIds))
        ORDER BY added_at DESC, name ASC, id ASC
        LIMIT :limit
        """
    )
    fun getFreshPreviewExcludingHiddenCategories(
        providerId: Long,
        hiddenCategoryIds: List<Long>,
        limit: Int
    ): Flow<List<MovieBrowseEntity>>

    @Query(
        """
        SELECT * FROM movies
        WHERE provider_id = :providerId
          AND added_at > 0
          AND (category_id IS NULL OR category_id NOT IN (:hiddenCategoryIds))
          AND is_user_protected = 0 AND is_adult = 0
        ORDER BY added_at DESC, name ASC, id ASC
        LIMIT :limit
        """
    )
    fun getFreshPreviewExcludingHiddenCategoriesUnprotected(
        providerId: Long,
        hiddenCategoryIds: List<Long>,
        limit: Int
    ): Flow<List<MovieBrowseEntity>>

        @Query(
            """
            SELECT * FROM movies
            WHERE provider_id = :providerId
            ORDER BY
                CASE WHEN COALESCE(release_date, '') != '' THEN 1 ELSE 0 END DESC,
                release_date DESC,
                CASE WHEN COALESCE(year, '') != '' THEN 1 ELSE 0 END DESC,
                year DESC,
                added_at DESC,
                name ASC,
                id ASC
            LIMIT :limit
            """
        )
        fun getReleasedPreview(providerId: Long, limit: Int): Flow<List<MovieBrowseEntity>>

    @Query(
        """
        SELECT COUNT(*) FROM movies
        WHERE provider_id = :providerId
          AND (
                            added_at > 0
          )
        """
    )
    fun getFreshCountByProvider(providerId: Long): Flow<Int>

        @Query("SELECT * FROM movies WHERE provider_id = :providerId ORDER BY added_at DESC, name ASC, id ASC LIMIT :limit")
    suspend fun getFreshCursorPage(providerId: Long, limit: Int): List<MovieBrowseEntity>

    @Query(
        """
        SELECT * FROM movies
        WHERE provider_id = :providerId
          AND (
              added_at < :lastAddedAt
              OR (
                  added_at = :lastAddedAt
                  AND (name > :lastName OR (name = :lastName AND id > :lastId))
              )
          )
        ORDER BY added_at DESC, name ASC, id ASC
        LIMIT :limit
        """
    )
    suspend fun getFreshCursorPageAfter(
        providerId: Long,
        lastAddedAt: Long,
        lastName: String,
        lastId: Long,
        limit: Int
    ): List<MovieBrowseEntity>

    @Query("SELECT * FROM movies WHERE provider_id = :providerId AND category_id = :categoryId AND added_at > 0 ORDER BY added_at DESC, name ASC, id ASC LIMIT :limit")
    fun getFreshByCategoryPreview(providerId: Long, categoryId: Long, limit: Int): Flow<List<MovieBrowseEntity>>

        @Query(
            """
            SELECT * FROM movies
            WHERE provider_id = :providerId
              AND category_id = :categoryId
            ORDER BY
                CASE WHEN COALESCE(release_date, '') != '' THEN 1 ELSE 0 END DESC,
                release_date DESC,
                CASE WHEN COALESCE(year, '') != '' THEN 1 ELSE 0 END DESC,
                year DESC,
                added_at DESC,
                name ASC,
                id ASC
            LIMIT :limit
            """
        )
        fun getReleasedByCategoryPreview(providerId: Long, categoryId: Long, limit: Int): Flow<List<MovieBrowseEntity>>

    @Query(
        """
        SELECT COUNT(*) FROM movies
        WHERE provider_id = :providerId
          AND category_id = :categoryId
          AND (
                            added_at > 0
          )
        """
    )
    fun getFreshCountByCategory(providerId: Long, categoryId: Long): Flow<Int>

        @Query("SELECT * FROM movies WHERE provider_id = :providerId AND category_id = :categoryId ORDER BY added_at DESC, name ASC, id ASC LIMIT :limit")
    suspend fun getFreshByCategoryCursorPage(providerId: Long, categoryId: Long, limit: Int): List<MovieBrowseEntity>

    @Query(
        """
        SELECT * FROM movies
        WHERE provider_id = :providerId
          AND category_id = :categoryId
          AND (
              added_at < :lastAddedAt
              OR (
                  added_at = :lastAddedAt
                  AND (name > :lastName OR (name = :lastName AND id > :lastId))
              )
          )
        ORDER BY added_at DESC, name ASC, id ASC
        LIMIT :limit
        """
    )
    suspend fun getFreshByCategoryCursorPageAfter(
        providerId: Long,
        categoryId: Long,
        lastAddedAt: Long,
        lastName: String,
        lastId: Long,
        limit: Int
    ): List<MovieBrowseEntity>

    @Query(
        """
        SELECT m.* FROM movies m
        JOIN movies_fts ON m.id = movies_fts.rowid
        WHERE m.provider_id = :providerId
          AND movies_fts MATCH :query
          AND (:includeProtected != 0 OR (m.is_user_protected = 0 AND m.is_adult = 0))
        ORDER BY
          CASE
            WHEN LOWER(m.name) = LOWER(:rawQuery) THEN 0
            WHEN LOWER(m.name) LIKE LOWER(:prefixLike) ESCAPE '\' THEN 1
            ELSE 2
          END ASC,
          m.sort_name ASC,
          m.id ASC
        LIMIT :limit OFFSET :offset
        """
    )
    suspend fun searchPage(
        providerId: Long,
        query: String,
        rawQuery: String,
        prefixLike: String,
        includeProtected: Int,
        limit: Int,
        offset: Int
    ): List<MovieBrowseEntity>

    @Query(
        """
        SELECT m.* FROM movies m
        JOIN movies_fts ON m.id = movies_fts.rowid
        WHERE m.provider_id = :providerId
          AND m.category_id = :categoryId
          AND movies_fts MATCH :query
          AND (:includeProtected != 0 OR (m.is_user_protected = 0 AND m.is_adult = 0))
        ORDER BY
          CASE
            WHEN LOWER(m.name) = LOWER(:rawQuery) THEN 0
            WHEN LOWER(m.name) LIKE LOWER(:prefixLike) ESCAPE '\' THEN 1
            ELSE 2
          END ASC,
          m.sort_name ASC,
          m.id ASC
        LIMIT :limit OFFSET :offset
        """
    )
    suspend fun searchByCategoryPage(
        providerId: Long,
        categoryId: Long,
        query: String,
        rawQuery: String,
        prefixLike: String,
        includeProtected: Int,
        limit: Int,
        offset: Int
    ): List<MovieBrowseEntity>

    /** Literal substring search, for names FTS cannot express, such as "C+" or "E!". */
    @Query(
        """
        SELECT m.* FROM movies m
        WHERE m.provider_id = :providerId
          AND (:categoryId IS NULL OR m.category_id = :categoryId)
          AND m.name LIKE :containsLike ESCAPE '\'
        ORDER BY
          CASE
            WHEN LOWER(m.name) = LOWER(:rawQuery) THEN 0
            WHEN m.name LIKE :prefixLike ESCAPE '\' THEN 1
            ELSE 2
          END ASC,
          m.sort_name ASC,
          m.id ASC
        LIMIT :limit
        """
    )
    fun searchByName(
        providerId: Long,
        categoryId: Long?,
        rawQuery: String,
        prefixLike: String,
        containsLike: String,
        limit: Int
    ): Flow<List<MovieBrowseEntity>>

    @Query(
        """
        SELECT m.* FROM movies m
        JOIN movies_fts ON m.id = movies_fts.rowid
        WHERE m.provider_id = :providerId
          AND movies_fts MATCH :query
        ORDER BY m.sort_name ASC, m.id ASC
        LIMIT :limit
        """
    )
    fun search(providerId: Long, query: String, limit: Int): Flow<List<MovieBrowseEntity>>

    @Query(
        """
        SELECT m.* FROM movies m
        WHERE m.provider_id = :providerId
          AND (
              LOWER(m.name) LIKE LOWER(:queryLike) ESCAPE '\'
              OR LOWER(COALESCE(m.genre, '')) LIKE LOWER(:queryLike) ESCAPE '\'
              OR LOWER(COALESCE(m.category_name, '')) LIKE LOWER(:queryLike) ESCAPE '\'
              OR LOWER(COALESCE(m.year, '')) LIKE LOWER(:queryLike) ESCAPE '\'
          )
        ORDER BY m.sort_name ASC, m.id ASC
        LIMIT :limit
        """
    )
    fun searchFallback(providerId: Long, queryLike: String, limit: Int): Flow<List<MovieBrowseEntity>>

    @Query(
        """
        SELECT m.* FROM movies m
        JOIN movies_fts ON m.id = movies_fts.rowid
        WHERE m.provider_id = :providerId
          AND m.category_id = :categoryId
          AND movies_fts MATCH :query
        ORDER BY m.sort_name ASC, m.id ASC
        LIMIT :limit
        """
    )
    fun searchByCategory(providerId: Long, categoryId: Long, query: String, limit: Int): Flow<List<MovieBrowseEntity>>

    @Query(
        """
        SELECT m.* FROM movies m
        WHERE m.provider_id = :providerId
          AND m.category_id = :categoryId
          AND (
              LOWER(m.name) LIKE LOWER(:queryLike) ESCAPE '\'
              OR LOWER(COALESCE(m.genre, '')) LIKE LOWER(:queryLike) ESCAPE '\'
              OR LOWER(COALESCE(m.category_name, '')) LIKE LOWER(:queryLike) ESCAPE '\'
              OR LOWER(COALESCE(m.year, '')) LIKE LOWER(:queryLike) ESCAPE '\'
          )
        ORDER BY m.sort_name ASC, m.id ASC
        LIMIT :limit
        """
    )
    fun searchByCategoryFallback(providerId: Long, categoryId: Long, queryLike: String, limit: Int): Flow<List<MovieBrowseEntity>>

    @Query("SELECT * FROM movies WHERE id = :id")
    suspend fun getById(id: Long): MovieEntity?

    /**
     * Inserts the movie, or updates the existing row of the same (provider, stream) in place, and
     * returns that row's id. In-place update (not REPLACE) so Room's search-index triggers fire.
     */
    @Transaction
    suspend fun insert(movie: MovieEntity): Long {
        val resolved = resolveExistingRowIds(
            listOf(movie), { it.providerId }, { it.streamId }, { it.id }, { e, id -> e.copy(id = id) },
            ::getIdMappingsForStreamIds
        ).single()
        val rowId = upsertMovie(resolved)
        return if (rowId == -1L) resolved.id else rowId
    }

    @Upsert
    suspend fun upsertMovie(movie: MovieEntity): Long

    @Upsert
    suspend fun upsertMovies(movies: List<MovieEntity>)

    @Query("SELECT id, stream_id AS remote_id FROM movies WHERE provider_id = :providerId AND stream_id IN (:streamIds)")
    suspend fun getIdMappingsForStreamIds(providerId: Long, streamIds: List<Long>): List<RemoteIdMapping>

    @Query("SELECT * FROM movies WHERE provider_id = :providerId")
    suspend fun getByProviderSync(providerId: Long): List<MovieEntity>

    @Query("SELECT id, name, stream_url AS streamUrl, NULL AS seriesId FROM movies WHERE provider_id = :providerId")
    suspend fun getNameEntriesByProvider(providerId: Long): List<CatalogNameEntry>

    @Query("SELECT * FROM movies WHERE provider_id = :providerId AND is_user_protected = 1")
    suspend fun getProtectedByProviderSync(providerId: Long): List<MovieEntity>

    @Query("SELECT * FROM movies WHERE provider_id = :providerId AND tmdb_id = :tmdbId")
    suspend fun getByProviderAndTmdbIdSync(providerId: Long, tmdbId: Long): List<MovieEntity>

    @Query("SELECT * FROM movies WHERE provider_id = :providerId AND year = :year")
    suspend fun getByProviderAndYearSync(providerId: Long, year: String): List<MovieEntity>

    @Query("SELECT * FROM movies WHERE provider_id = :providerId AND release_date LIKE :yearPrefix")
    suspend fun getByProviderAndReleaseYearPrefixSync(providerId: Long, yearPrefix: String): List<MovieEntity>

    @Query("SELECT tmdb_id FROM movies WHERE provider_id = :providerId AND tmdb_id IS NOT NULL")
    suspend fun getTmdbIdsByProvider(providerId: Long): List<TmdbIdMapping>

    @Query("SELECT * FROM movies WHERE id IN (:ids)")
    fun getByIds(ids: List<Long>): Flow<List<MovieBrowseEntity>>

    @Query("SELECT * FROM movies WHERE provider_id = :providerId AND stream_id = :streamId")
    suspend fun getByStreamId(providerId: Long, streamId: Long): MovieEntity?

    @Query("SELECT * FROM movies WHERE provider_id = :providerId AND stream_id IN (:streamIds)")
    suspend fun getByStreamIds(providerId: Long, streamIds: List<Long>): List<MovieEntity>

    @Query("SELECT * FROM movies WHERE provider_id = :providerId AND stream_id IN (:streamIds)")
    fun observeByStreamIds(providerId: Long, streamIds: List<Long>): Flow<List<MovieEntity>>

    /** Insert or update in place per (provider, stream); see [insert]. */
    @Transaction
    suspend fun insertAll(movies: List<MovieEntity>) {
        if (movies.isEmpty()) return
        upsertMovies(
            resolveExistingRowIds(
                movies, { it.providerId }, { it.streamId }, { it.id }, { e, id -> e.copy(id = id) },
                ::getIdMappingsForStreamIds
            )
        )
    }

    @Query("SELECT id, stream_id AS remote_id FROM movies WHERE provider_id = :providerId")
    suspend fun getIdMappings(providerId: Long): List<RemoteIdMapping>

    @Query("SELECT id, stream_id AS remote_id FROM movies WHERE provider_id = :providerId AND category_id = :categoryId")
    suspend fun getIdMappingsByCategory(providerId: Long, categoryId: Long): List<RemoteIdMapping>

    @Update
    suspend fun update(movie: MovieEntity)

    @Update
    suspend fun updateAll(movies: List<MovieEntity>)

    @Query(
        """
        UPDATE movies
        SET watch_progress = COALESCE((
            SELECT resume_position_ms FROM playback_history
            WHERE playback_history.content_id = movies.id
              AND playback_history.content_type = 'MOVIE'
              AND playback_history.provider_id = movies.provider_id
        ), 0),
            watch_count = COALESCE((
                SELECT watch_count FROM playback_history
                WHERE playback_history.content_id = movies.id
                  AND playback_history.content_type = 'MOVIE'
                  AND playback_history.provider_id = movies.provider_id
            ), 0),
            last_watched_at = COALESCE((
                SELECT last_watched_at FROM playback_history
                WHERE playback_history.content_id = movies.id
                  AND playback_history.content_type = 'MOVIE'
                  AND playback_history.provider_id = movies.provider_id
            ), 0)
        WHERE id = :id AND provider_id = :providerId
        """
    )
    suspend fun syncWatchProgressFromHistory(id: Long, providerId: Long)

    @Query(
        """
        UPDATE movies
        SET watch_progress = COALESCE((
            SELECT resume_position_ms FROM playback_history
            WHERE playback_history.content_id = movies.id
              AND playback_history.content_type = 'MOVIE'
              AND playback_history.provider_id = movies.provider_id
        ), 0),
            watch_count = COALESCE((
                SELECT watch_count FROM playback_history
                WHERE playback_history.content_id = movies.id
                  AND playback_history.content_type = 'MOVIE'
                  AND playback_history.provider_id = movies.provider_id
            ), 0),
            last_watched_at = COALESCE((
                SELECT last_watched_at FROM playback_history
                WHERE playback_history.content_id = movies.id
                  AND playback_history.content_type = 'MOVIE'
                  AND playback_history.provider_id = movies.provider_id
            ), 0)
        WHERE provider_id = :providerId
        """
    )
    suspend fun syncWatchProgressFromHistoryByProvider(providerId: Long)

    @Query(
        """
        UPDATE movies
        SET watch_progress = COALESCE((
            SELECT resume_position_ms FROM playback_history
            WHERE playback_history.content_id = movies.id
              AND playback_history.content_type = 'MOVIE'
              AND playback_history.provider_id = movies.provider_id
        ), 0),
            watch_count = COALESCE((
                SELECT watch_count FROM playback_history
                WHERE playback_history.content_id = movies.id
                  AND playback_history.content_type = 'MOVIE'
                  AND playback_history.provider_id = movies.provider_id
            ), 0),
            last_watched_at = COALESCE((
                SELECT last_watched_at FROM playback_history
                WHERE playback_history.content_id = movies.id
                  AND playback_history.content_type = 'MOVIE'
                  AND playback_history.provider_id = movies.provider_id
            ), 0)
        """
    )
    suspend fun syncAllWatchProgressFromHistory()

    @Query("UPDATE movies SET watch_progress = 0, watch_count = 0, last_watched_at = 0")
    suspend fun resetAllWatchProgress()

    @Query("SELECT COUNT(*) FROM movies WHERE provider_id = :providerId")
    suspend fun countByProvider(providerId: Long): Int

    @Query("DELETE FROM movies WHERE provider_id = :providerId")
    suspend fun deleteByProvider(providerId: Long)

    /** Deletes at most [limit] rows of [providerId]; callers loop so no single statement is huge. */
    @Query("DELETE FROM movies WHERE id IN (SELECT id FROM movies WHERE provider_id = :providerId LIMIT :limit)")
    suspend fun deleteByProviderChunk(providerId: Long, limit: Int): Int

    @Query("DELETE FROM movies WHERE provider_id = :providerId AND category_id = :categoryId")
    suspend fun deleteByProviderAndCategory(providerId: Long, categoryId: Long)

    @Query("DELETE FROM movies WHERE id IN (:ids)")
    suspend fun deleteByIds(ids: List<Long>)

    @Query("DELETE FROM movies WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("""
        UPDATE movies 
        SET watch_progress = (
            SELECT resume_position_ms FROM playback_history 
            WHERE playback_history.content_id = movies.id 
            AND playback_history.content_type = 'MOVIE'
            AND playback_history.provider_id = :providerId
        ),
            watch_count = COALESCE((
                SELECT watch_count FROM playback_history
                WHERE playback_history.content_id = movies.id
                AND playback_history.content_type = 'MOVIE'
                AND playback_history.provider_id = :providerId
            ), 0),
            last_watched_at = COALESCE((
                SELECT last_watched_at FROM playback_history
                WHERE playback_history.content_id = movies.id
                AND playback_history.content_type = 'MOVIE'
                AND playback_history.provider_id = :providerId
            ), 0)
        WHERE provider_id = :providerId AND EXISTS (
            SELECT 1 FROM playback_history 
            WHERE playback_history.content_id = movies.id
            AND playback_history.content_type = 'MOVIE' 
            AND playback_history.provider_id = :providerId
        )
    """)
    suspend fun restoreWatchProgress(providerId: Long)

    @Transaction
    suspend fun replaceAll(providerId: Long, movies: List<MovieEntity>) {
        // Rows this write inserts get ids above the floor; only they are fallback candidates.
        val bindingFloor = captureUserContentBindingFloor(providerId, ContentTypeNames.MOVIE_TYPES)
        val existingByRemoteId = getIdMappings(providerId).associate { it.remoteId to it.id }
        val remapped = movies
            .distinctBy { it.streamId }
            .map { entity -> entity.copy(id = existingByRemoteId[entity.streamId] ?: 0L) }
        deleteByProvider(providerId)
        insertAll(remapped)
        bindUserContentAfterCatalogWrite(providerId, ContentTypeNames.MOVIE_TYPES, System.currentTimeMillis(), bindingFloor)
        restoreWatchProgress(providerId)
    }

    @Transaction
    suspend fun replaceCategory(providerId: Long, categoryId: Long, movies: List<MovieEntity>) {
        // Rows this write inserts get ids above the floor; only they are fallback candidates.
        val bindingFloor = captureUserContentBindingFloor(providerId, ContentTypeNames.MOVIE_TYPES)
        val existingMappings = getIdMappingsByCategory(providerId, categoryId)
        val existingByRemoteId = existingMappings.associate { it.remoteId to it.id }
        val remapped = movies
            .distinctBy { it.streamId }
            .map { entity -> entity.copy(id = existingByRemoteId[entity.streamId] ?: 0L) }

        if (remapped.isEmpty()) {
            deleteByProviderAndCategory(providerId, categoryId)
        } else {
            insertAll(remapped)
            // A NOT IN (:remoteIds) delete would exceed SQLite's 999-variable limit for large
            // categories, so delete the stale ids (already loaded above) in bounded chunks.
            val keptRemoteIds = remapped.mapTo(HashSet()) { it.streamId }
            // Use every mapping (not the map) so duplicate rows sharing a stale remote id are all deleted.
            val staleIds = existingMappings.filter { it.remoteId !in keptRemoteIds }.map { it.id }
            chunkedExecute(staleIds) { deleteByIds(it) }
        }
        bindUserContentAfterCatalogWrite(providerId, ContentTypeNames.MOVIE_TYPES, System.currentTimeMillis(), bindingFloor)

        restoreWatchProgress(providerId)
    }

    @Transaction
    suspend fun upsertCategoryPage(providerId: Long, movies: List<MovieEntity>) {
        if (movies.isEmpty()) return
        // Rows this write inserts get ids above the floor; only they are fallback candidates.
        val bindingFloor = captureUserContentBindingFloor(providerId, ContentTypeNames.MOVIE_TYPES)
        val existingByRemoteId = getIdMappings(providerId).associate { it.remoteId to it.id }
        // The provider knows nothing about locks: keep the stored ones.
        val protectedIds = getProtectedItemIds(providerId).toSet()
        val remapped = movies
            .distinctBy { it.streamId }
            .map { entity ->
                val id = existingByRemoteId[entity.streamId] ?: 0L
                entity.copy(id = id, isUserProtected = entity.isUserProtected || id in protectedIds)
            }
        insertAll(remapped)
        protectItemsInProtectedCategories(providerId)
        bindUserContentAfterCatalogWrite(providerId, ContentTypeNames.MOVIE_TYPES, System.currentTimeMillis(), bindingFloor)
        restoreWatchProgress(providerId)
    }

    @Query("SELECT category_id, COUNT(*) as item_count FROM movies WHERE provider_id = :providerId AND category_id IS NOT NULL GROUP BY category_id")
    fun getCategoryCounts(providerId: Long): Flow<List<CategoryCount>>

    @Query("SELECT category_id, COUNT(*) as item_count FROM movies WHERE provider_id = :providerId AND category_id IS NOT NULL AND is_user_protected = 0 AND is_adult = 0 GROUP BY category_id")
    fun getCategoryCountsUnprotected(providerId: Long): Flow<List<CategoryCount>>

    @Query("SELECT COUNT(*) FROM movies WHERE provider_id = :providerId")
    fun getCount(providerId: Long): Flow<Int>

    @Query("SELECT COUNT(*) FROM movies WHERE provider_id = :providerId AND is_user_protected = 0 AND is_adult = 0")
    fun getCountUnprotected(providerId: Long): Flow<Int>

    @Query("SELECT COUNT(*) FROM movies WHERE provider_id = :providerId AND category_id = :categoryId")
    fun getCountByCategory(providerId: Long, categoryId: Long): Flow<Int>

    @Query("UPDATE movies SET is_user_protected = :isProtected WHERE provider_id = :providerId AND category_id = :categoryId")
    suspend fun updateProtectionStatus(providerId: Long, categoryId: Long, isProtected: Boolean)

    @Query("UPDATE movies SET is_user_protected = :isProtected WHERE id = :id AND provider_id = :providerId")
    suspend fun updateItemProtection(id: Long, providerId: Long, isProtected: Boolean): Int

    @Query("UPDATE movies SET is_user_protected = 0 WHERE provider_id = :providerId AND category_id IN (:categoryIds)")
    suspend fun clearProtectionForCategories(providerId: Long, categoryIds: List<Long>)

    @Query("UPDATE movies SET is_user_protected = 0 WHERE provider_id = :providerId")
    suspend fun clearItemProtectionByProvider(providerId: Long)

    @Query("SELECT id FROM movies WHERE provider_id = :providerId AND is_user_protected = 1")
    suspend fun getProtectedItemIds(providerId: Long): List<Long>

    /** Locks the titles that sit in a locked category. Never removes a lock. */
    @Query("UPDATE movies SET is_user_protected = 1 WHERE provider_id = :providerId AND is_user_protected = 0 AND category_id IN (SELECT category_id FROM categories WHERE provider_id = :providerId AND type IN ('MOVIE', 'VOD') AND is_user_protected = 1)")
    suspend fun protectItemsInProtectedCategories(providerId: Long)

    @Query("UPDATE movies SET is_user_protected = CASE WHEN category_id IN (SELECT category_id FROM categories WHERE provider_id = :providerId AND type IN ('MOVIE', 'VOD') AND is_user_protected = 1) THEN 1 ELSE 0 END WHERE provider_id = :providerId")
    suspend fun resetProtectionToCategoryState(providerId: Long)
}

@Dao
@RewriteQueriesToDropUnusedColumns
interface SeriesDao : UserContentBindingQueries {
    /** Statements come from [SeriesLibraryQuery]. */
    @RawQuery
    suspend fun getLibraryRows(query: SupportSQLiteQuery): List<SeriesBrowseEntity>

    /** As [getLibraryRows], read again when the table changes; for hidden-category lists too long to bind. */
    @RawQuery(observedEntities = [SeriesEntity::class])
    fun observeLibraryRows(query: SupportSQLiteQuery): Flow<List<SeriesBrowseEntity>>

    @RawQuery
    suspend fun countLibraryRows(query: SupportSQLiteQuery): Int

    @RawQuery
    suspend fun getLibraryGroupingRows(query: SupportSQLiteQuery): List<VodGroupingRow>

    /**
     * Rows whose `sort_name` may still hold the migration 98->99 ASCII-only `lower(name)` backfill: only
     * names with a non-printable-ASCII character or edge spaces can differ from `catalogSortKey(name)`.
     * Keyset page by id.
     */
    @Query(
        "SELECT id, name, sort_name FROM series WHERE id > :lastId " +
            "AND (name GLOB '*[^ -~]*' OR name <> TRIM(name)) ORDER BY id ASC LIMIT :limit"
    )
    suspend fun getSortKeyRekeyCandidates(lastId: Long, limit: Int): List<SortKeyRekeyRow>

    @Query("UPDATE series SET sort_name = :sortName WHERE id = :id AND sort_name <> :sortName")
    suspend fun updateSortName(id: Long, sortName: String): Int

    @Query(
        """
        SELECT id, name, category_id, tmdb_id, release_date, NULL AS year, 0 AS duration_seconds, episode_run_time
        FROM series
        WHERE provider_id = :providerId
          AND (:categoryId IS NULL OR category_id = :categoryId)
          AND (:hideProtected = 0 OR (is_user_protected = 0 AND is_adult = 0))
        ORDER BY CASE WHEN :sortBy = 'RATING' THEN rating END DESC,
                 CASE WHEN :sortBy = 'RELEASE' THEN COALESCE(release_date, '') END DESC,
                 CASE WHEN :sortBy IN ('LIBRARY', 'UPDATED', 'RELEASE') THEN last_modified END DESC,
                 sort_name ASC, id ASC
        """
    )
    suspend fun getGroupingRows(
        providerId: Long, categoryId: Long?, hideProtected: Boolean, sortBy: String
    ): List<VodGroupingRow>

    @Query("SELECT * FROM series WHERE id IN (:ids) AND provider_id > 0")
    suspend fun getByIdsSync(ids: List<Long>): List<SeriesEntity>
    @Query("SELECT * FROM series WHERE tmdb_id IN (:ids) AND provider_id > 0")
    suspend fun getByTmdbIdsSync(ids: List<Long>): List<SeriesEntity>
    @Query("SELECT * FROM series WHERE provider_id = :providerId AND tmdb_id IN (:ids)")
    suspend fun getByProviderTmdbIdsSync(providerId: Long, ids: List<Long>): List<SeriesEntity>
    @Query("SELECT * FROM series WHERE provider_id = :providerId AND sort_name = :sortName LIMIT 20")
    suspend fun getByProviderSortNameSync(providerId: Long, sortName: String): List<SeriesEntity>
    /** A bounded pool for the featured card; [orderBy] is a FeaturedPoolOrder name. */
    @Query(
        """
        SELECT * FROM series
        WHERE provider_id = :providerId
          AND (:excludeAdult = 0 OR (is_user_protected = 0 AND is_adult = 0))
          AND (category_id IS NULL OR category_id NOT IN (:excludedCategoryIds))
        ORDER BY CASE WHEN :orderBy = 'NEWEST' THEN last_modified END DESC,
                 CASE WHEN :orderBy = 'LATEST_RELEASE' THEN release_date END DESC,
                 CASE WHEN :orderBy = 'SAMPLE' THEN (id * :sampleMultiplier) % 1000003 END,
                 id DESC
        LIMIT :limit
        """
    )
    fun getFeaturedPool(
        providerId: Long,
        orderBy: String,
        excludedCategoryIds: List<Long>,
        excludeAdult: Boolean,
        sampleMultiplier: Long,
        limit: Int
    ): Flow<List<SeriesBrowseEntity>>

    @Query("SELECT * FROM series WHERE provider_id = :providerId ORDER BY last_modified DESC, name ASC, id ASC")
    fun getByProvider(providerId: Long): Flow<List<SeriesBrowseEntity>>

    @Query("SELECT id, name, genre, category_name FROM series WHERE provider_id = :providerId AND id > :lastId ORDER BY id ASC LIMIT :limit")
    suspend fun getSearchCandidatesByProviderAfter(providerId: Long, lastId: Long, limit: Int): List<SeriesSearchCandidate>

    @Query("SELECT id, name, genre, category_name FROM series WHERE provider_id = :providerId AND category_id = :categoryId AND id > :lastId ORDER BY id ASC LIMIT :limit")
    suspend fun getSearchCandidatesByCategoryAfter(providerId: Long, categoryId: Long, lastId: Long, limit: Int): List<SeriesSearchCandidate>

    @Query("SELECT * FROM series WHERE provider_id = :providerId AND id IN (:ids)")
    suspend fun getBrowseByIds(providerId: Long, ids: List<Long>): List<SeriesBrowseEntity>

    @Query("SELECT * FROM series WHERE provider_id = :providerId ORDER BY last_modified DESC, name ASC, id ASC LIMIT :limit OFFSET :offset")
    fun getByProviderPage(providerId: Long, limit: Int, offset: Int): Flow<List<SeriesBrowseEntity>>

    @Query("SELECT * FROM series WHERE provider_id = :providerId ORDER BY sort_name ASC, id ASC LIMIT :limit")
    suspend fun getByProviderCursorPage(providerId: Long, limit: Int): List<SeriesBrowseEntity>

    @Query(
        """
        SELECT * FROM series
        WHERE provider_id = :providerId
          AND (sort_name > COALESCE((SELECT prev.sort_name FROM series AS prev WHERE prev.id = :lastId), :lastSortName) OR (sort_name = COALESCE((SELECT prev.sort_name FROM series AS prev WHERE prev.id = :lastId), :lastSortName) AND id > :lastId))
        ORDER BY sort_name ASC, id ASC
        LIMIT :limit
        """
    )
    suspend fun getByProviderCursorPageAfter(providerId: Long, lastSortName: String, lastId: Long, limit: Int): List<SeriesBrowseEntity>

    @Query(
        """
        SELECT series.* FROM series
        WHERE series.provider_id = :providerId
          AND EXISTS (
              SELECT 1 FROM favorites
              WHERE favorites.content_type = 'SERIES'
                                AND favorites.provider_id = series.provider_id
                AND favorites.group_id IS NULL
                AND favorites.content_id = series.id
          )
        ORDER BY series.sort_name ASC, series.id ASC
        LIMIT :limit OFFSET :offset
        """
    )
    fun getFavoritesByProviderPage(providerId: Long, limit: Int, offset: Int): Flow<List<SeriesBrowseEntity>>

    @Query(
        """
        SELECT COUNT(*)
        FROM series
        WHERE provider_id = :providerId
          AND EXISTS (
              SELECT 1 FROM favorites
              WHERE favorites.content_type = 'SERIES'
                                AND favorites.provider_id = series.provider_id
                AND favorites.group_id IS NULL
                AND favorites.content_id = series.id
          )
        """
    )
    fun getFavoriteCountByProvider(providerId: Long): Flow<Int>

    @Query(
        """
        SELECT series.* FROM series
        WHERE series.provider_id = :providerId
          AND EXISTS (
              SELECT 1 FROM playback_history
              WHERE playback_history.provider_id = series.provider_id
                AND playback_history.resume_position_ms > 0
                AND playback_history.watched_status NOT IN ('COMPLETED_AUTO', 'COMPLETED_MANUAL')
                AND (
                    playback_history.total_duration_ms <= 0
                    OR playback_history.resume_position_ms < CAST(playback_history.total_duration_ms * 0.95 AS INTEGER)
                )
                AND (
                    (playback_history.content_type = 'SERIES' AND playback_history.content_id = series.id)
                    OR (
                        playback_history.content_type = 'SERIES_EPISODE'
                        AND EXISTS (
                            SELECT 1 FROM episodes
                            WHERE episodes.id = playback_history.content_id
                              AND episodes.series_id = series.id
                        )
                    )
                )
          )
        ORDER BY series.sort_name ASC, series.id ASC
        LIMIT :limit OFFSET :offset
        """
    )
    fun getInProgressByProviderPage(providerId: Long, limit: Int, offset: Int): Flow<List<SeriesBrowseEntity>>

    @Query(
        """
        SELECT COUNT(*)
        FROM series
        WHERE provider_id = :providerId
          AND EXISTS (
              SELECT 1 FROM playback_history
              WHERE playback_history.provider_id = series.provider_id
                AND playback_history.resume_position_ms > 0
                AND playback_history.watched_status NOT IN ('COMPLETED_AUTO', 'COMPLETED_MANUAL')
                AND (
                    playback_history.total_duration_ms <= 0
                    OR playback_history.resume_position_ms < CAST(playback_history.total_duration_ms * 0.95 AS INTEGER)
                )
                AND (
                    (playback_history.content_type = 'SERIES' AND playback_history.content_id = series.id)
                    OR (
                        playback_history.content_type = 'SERIES_EPISODE'
                        AND EXISTS (
                            SELECT 1 FROM episodes
                            WHERE episodes.id = playback_history.content_id
                              AND episodes.series_id = series.id
                        )
                    )
                )
          )
        """
    )
    fun getInProgressCountByProvider(providerId: Long): Flow<Int>

    @Query(
        """
        SELECT series.* FROM series
        WHERE series.provider_id = :providerId
          AND (
              NOT EXISTS (
                  SELECT 1 FROM episodes
                  WHERE episodes.series_id = series.id
                    AND episodes.provider_id = series.provider_id
              )
              OR EXISTS (
                  SELECT 1 FROM episodes e
                  WHERE e.series_id = series.id
                    AND e.provider_id = series.provider_id
                    AND NOT EXISTS (
                        SELECT 1 FROM playback_history ph
                        WHERE ph.content_id = e.id
                          AND ph.content_type = 'SERIES_EPISODE'
                          AND ph.provider_id = series.provider_id
                          AND ph.total_duration_ms > 0
                          AND ph.resume_position_ms >= CAST(ph.total_duration_ms * 0.95 AS INTEGER)
                    )
              )
          )
        ORDER BY series.sort_name ASC, series.id ASC
        LIMIT :limit OFFSET :offset
        """
    )
    fun getUnwatchedByProviderPage(providerId: Long, limit: Int, offset: Int): Flow<List<SeriesBrowseEntity>>

    @Query(
        """
        SELECT COUNT(*)
        FROM series
        WHERE provider_id = :providerId
          AND (
              NOT EXISTS (
                  SELECT 1 FROM episodes
                  WHERE episodes.series_id = series.id
                    AND episodes.provider_id = :providerId
              )
              OR EXISTS (
                  SELECT 1 FROM episodes e
                  WHERE e.series_id = series.id
                    AND e.provider_id = :providerId
                    AND NOT EXISTS (
                        SELECT 1 FROM playback_history ph
                        WHERE ph.content_id = e.id
                          AND ph.content_type = 'SERIES_EPISODE'
                          AND ph.provider_id = :providerId
                          AND ph.total_duration_ms > 0
                          AND ph.resume_position_ms >= CAST(ph.total_duration_ms * 0.95 AS INTEGER)
                    )
              )
          )
        """
    )
    fun getUnwatchedCountByProvider(providerId: Long): Flow<Int>

    @Query(
        """
        SELECT series.* FROM series
        WHERE series.provider_id = :providerId
        ORDER BY COALESCE((
            SELECT MAX(playback_history.last_watched_at)
            FROM playback_history
            WHERE playback_history.provider_id = series.provider_id
              AND (
                  (playback_history.content_type = 'SERIES' AND playback_history.content_id = series.id)
                  OR (
                      playback_history.content_type = 'SERIES_EPISODE'
                      AND EXISTS (
                          SELECT 1 FROM episodes
                          WHERE episodes.id = playback_history.content_id
                            AND episodes.series_id = series.id
                      )
                  )
              )
        ), 0) DESC, series.name ASC, series.id ASC
        LIMIT :limit OFFSET :offset
        """
    )
    fun getByRecentActivityProviderPage(providerId: Long, limit: Int, offset: Int): Flow<List<SeriesBrowseEntity>>

    @Query(
        """
        SELECT series.* FROM series
        WHERE series.provider_id = :providerId
        ORDER BY COALESCE((
            SELECT MAX(playback_history.last_watched_at)
            FROM playback_history
            WHERE playback_history.provider_id = series.provider_id
              AND (
                  (playback_history.content_type = 'SERIES' AND playback_history.content_id = series.id)
                  OR (
                      playback_history.content_type = 'SERIES_EPISODE'
                      AND EXISTS (
                          SELECT 1 FROM episodes
                          WHERE episodes.id = playback_history.content_id
                            AND episodes.series_id = series.id
                      )
                  )
              )
        ), 0) DESC, series.name ASC, series.id ASC
        LIMIT :limit
        """
    )
    suspend fun getByRecentActivityProviderCursorPage(providerId: Long, limit: Int): List<SeriesBrowseEntity>

    @Query(
        """
        SELECT series.* FROM series
        WHERE series.provider_id = :providerId
          AND (
              COALESCE((
                  SELECT MAX(playback_history.last_watched_at)
                  FROM playback_history
                  WHERE playback_history.provider_id = series.provider_id
                    AND (
                        (playback_history.content_type = 'SERIES' AND playback_history.content_id = series.id)
                        OR (
                            playback_history.content_type = 'SERIES_EPISODE'
                            AND EXISTS (
                                SELECT 1 FROM episodes
                                WHERE episodes.id = playback_history.content_id
                                  AND episodes.series_id = series.id
                            )
                        )
                    )
              ), 0) < :lastWatchedAt
              OR (
                  COALESCE((
                      SELECT MAX(playback_history.last_watched_at)
                      FROM playback_history
                      WHERE playback_history.provider_id = series.provider_id
                        AND (
                            (playback_history.content_type = 'SERIES' AND playback_history.content_id = series.id)
                            OR (
                                playback_history.content_type = 'SERIES_EPISODE'
                                AND EXISTS (
                                    SELECT 1 FROM episodes
                                    WHERE episodes.id = playback_history.content_id
                                      AND episodes.series_id = series.id
                                )
                            )
                        )
                  ), 0) = :lastWatchedAt
                  AND (series.name > :lastName OR (series.name = :lastName AND series.id > :lastId))
              )
          )
        ORDER BY COALESCE((
            SELECT MAX(playback_history.last_watched_at)
            FROM playback_history
            WHERE playback_history.provider_id = series.provider_id
              AND (
                  (playback_history.content_type = 'SERIES' AND playback_history.content_id = series.id)
                  OR (
                      playback_history.content_type = 'SERIES_EPISODE'
                      AND EXISTS (
                          SELECT 1 FROM episodes
                          WHERE episodes.id = playback_history.content_id
                            AND episodes.series_id = series.id
                      )
                  )
              )
        ), 0) DESC, series.name ASC, series.id ASC
        LIMIT :limit
        """
    )
    suspend fun getByRecentActivityProviderCursorPageAfter(
        providerId: Long,
        lastWatchedAt: Long,
        lastName: String,
        lastId: Long,
        limit: Int
    ): List<SeriesBrowseEntity>

    @Query("SELECT * FROM series WHERE provider_id = :providerId AND category_id = :categoryId ORDER BY last_modified DESC, name ASC, id ASC")
    fun getByCategory(providerId: Long, categoryId: Long): Flow<List<SeriesBrowseEntity>>

    @Query(
        """
        SELECT series.* FROM series
        WHERE series.provider_id = :providerId
          AND series.category_id = :categoryId
          AND EXISTS (
              SELECT 1 FROM favorites
              WHERE favorites.content_type = 'SERIES'
                                AND favorites.provider_id = series.provider_id
                AND favorites.group_id IS NULL
                AND favorites.content_id = series.id
          )
        ORDER BY series.sort_name ASC, series.id ASC
        LIMIT :limit OFFSET :offset
        """
    )
    fun getFavoritesByCategoryPage(providerId: Long, categoryId: Long, limit: Int, offset: Int): Flow<List<SeriesBrowseEntity>>

    @Query(
        """
        SELECT COUNT(*)
        FROM series
        WHERE provider_id = :providerId
          AND category_id = :categoryId
          AND EXISTS (
              SELECT 1 FROM favorites
              WHERE favorites.content_type = 'SERIES'
                                AND favorites.provider_id = series.provider_id
                AND favorites.group_id IS NULL
                AND favorites.content_id = series.id
          )
        """
    )
    fun getFavoriteCountByCategory(providerId: Long, categoryId: Long): Flow<Int>

    @Query(
        """
        SELECT series.* FROM series
        WHERE series.provider_id = :providerId
          AND series.category_id = :categoryId
          AND EXISTS (
              SELECT 1 FROM playback_history
              WHERE playback_history.provider_id = series.provider_id
                AND playback_history.resume_position_ms > 0
                AND playback_history.watched_status NOT IN ('COMPLETED_AUTO', 'COMPLETED_MANUAL')
                AND (
                    playback_history.total_duration_ms <= 0
                    OR playback_history.resume_position_ms < CAST(playback_history.total_duration_ms * 0.95 AS INTEGER)
                )
                AND (
                    (playback_history.content_type = 'SERIES' AND playback_history.content_id = series.id)
                    OR (
                        playback_history.content_type = 'SERIES_EPISODE'
                        AND EXISTS (
                            SELECT 1 FROM episodes
                            WHERE episodes.id = playback_history.content_id
                              AND episodes.series_id = series.id
                        )
                    )
                )
          )
        ORDER BY series.sort_name ASC, series.id ASC
        LIMIT :limit OFFSET :offset
        """
    )
    fun getInProgressByCategoryPage(providerId: Long, categoryId: Long, limit: Int, offset: Int): Flow<List<SeriesBrowseEntity>>

    @Query(
        """
        SELECT COUNT(*)
        FROM series
        WHERE provider_id = :providerId
          AND category_id = :categoryId
          AND EXISTS (
              SELECT 1 FROM playback_history
              WHERE playback_history.provider_id = series.provider_id
                AND playback_history.resume_position_ms > 0
                AND playback_history.watched_status NOT IN ('COMPLETED_AUTO', 'COMPLETED_MANUAL')
                AND (
                    playback_history.total_duration_ms <= 0
                    OR playback_history.resume_position_ms < CAST(playback_history.total_duration_ms * 0.95 AS INTEGER)
                )
                AND (
                    (playback_history.content_type = 'SERIES' AND playback_history.content_id = series.id)
                    OR (
                        playback_history.content_type = 'SERIES_EPISODE'
                        AND EXISTS (
                            SELECT 1 FROM episodes
                            WHERE episodes.id = playback_history.content_id
                              AND episodes.series_id = series.id
                        )
                    )
                )
          )
        """
    )
    fun getInProgressCountByCategory(providerId: Long, categoryId: Long): Flow<Int>

    @Query(
        """
        SELECT series.* FROM series
        WHERE series.provider_id = :providerId
          AND series.category_id = :categoryId
          AND (
              NOT EXISTS (
                  SELECT 1 FROM episodes
                  WHERE episodes.series_id = series.id
                    AND episodes.provider_id = series.provider_id
              )
              OR EXISTS (
                  SELECT 1 FROM episodes e
                  WHERE e.series_id = series.id
                    AND e.provider_id = series.provider_id
                    AND NOT EXISTS (
                        SELECT 1 FROM playback_history ph
                        WHERE ph.content_id = e.id
                          AND ph.content_type = 'SERIES_EPISODE'
                          AND ph.provider_id = series.provider_id
                          AND ph.total_duration_ms > 0
                          AND ph.resume_position_ms >= CAST(ph.total_duration_ms * 0.95 AS INTEGER)
                    )
              )
          )
        ORDER BY series.sort_name ASC, series.id ASC
        LIMIT :limit OFFSET :offset
        """
    )
    fun getUnwatchedByCategoryPage(providerId: Long, categoryId: Long, limit: Int, offset: Int): Flow<List<SeriesBrowseEntity>>

    @Query(
        """
        SELECT COUNT(*)
        FROM series
        WHERE provider_id = :providerId
          AND category_id = :categoryId
          AND (
              NOT EXISTS (
                  SELECT 1 FROM episodes
                  WHERE episodes.series_id = series.id
                    AND episodes.provider_id = :providerId
              )
              OR EXISTS (
                  SELECT 1 FROM episodes e
                  WHERE e.series_id = series.id
                    AND e.provider_id = :providerId
                    AND NOT EXISTS (
                        SELECT 1 FROM playback_history ph
                        WHERE ph.content_id = e.id
                          AND ph.content_type = 'SERIES_EPISODE'
                          AND ph.provider_id = :providerId
                          AND ph.total_duration_ms > 0
                          AND ph.resume_position_ms >= CAST(ph.total_duration_ms * 0.95 AS INTEGER)
                    )
              )
          )
        """
    )
    fun getUnwatchedCountByCategory(providerId: Long, categoryId: Long): Flow<Int>

    @Query(
        """
        SELECT series.* FROM series
        WHERE series.provider_id = :providerId
          AND series.category_id = :categoryId
        ORDER BY COALESCE((
            SELECT MAX(playback_history.last_watched_at)
            FROM playback_history
            WHERE playback_history.provider_id = series.provider_id
              AND (
                  (playback_history.content_type = 'SERIES' AND playback_history.content_id = series.id)
                  OR (
                      playback_history.content_type = 'SERIES_EPISODE'
                      AND EXISTS (
                          SELECT 1 FROM episodes
                          WHERE episodes.id = playback_history.content_id
                            AND episodes.series_id = series.id
                      )
                  )
              )
        ), 0) DESC, series.name ASC, series.id ASC
        LIMIT :limit OFFSET :offset
        """
    )
    fun getByRecentActivityCategoryPage(providerId: Long, categoryId: Long, limit: Int, offset: Int): Flow<List<SeriesBrowseEntity>>

    @Query("SELECT * FROM series WHERE provider_id = :providerId AND category_id = :categoryId ORDER BY last_modified DESC, name ASC, id ASC LIMIT :limit OFFSET :offset")
    fun getByCategoryPage(providerId: Long, categoryId: Long, limit: Int, offset: Int): Flow<List<SeriesBrowseEntity>>

    @Query("SELECT * FROM series WHERE provider_id = :providerId AND category_id = :categoryId ORDER BY sort_name ASC, id ASC LIMIT :limit")
    suspend fun getByCategoryCursorPage(providerId: Long, categoryId: Long, limit: Int): List<SeriesBrowseEntity>

    @Query(
        """
        SELECT * FROM series
        WHERE provider_id = :providerId
          AND category_id = :categoryId
          AND (sort_name > COALESCE((SELECT prev.sort_name FROM series AS prev WHERE prev.id = :lastId), :lastSortName) OR (sort_name = COALESCE((SELECT prev.sort_name FROM series AS prev WHERE prev.id = :lastId), :lastSortName) AND id > :lastId))
        ORDER BY sort_name ASC, id ASC
        LIMIT :limit
        """
    )
    suspend fun getByCategoryCursorPageAfter(
        providerId: Long,
        categoryId: Long,
        lastSortName: String,
        lastId: Long,
        limit: Int
    ): List<SeriesBrowseEntity>

    @Query("SELECT * FROM series WHERE provider_id = :providerId AND category_id = :categoryId ORDER BY last_modified DESC, name ASC, id ASC LIMIT :limit")
    fun getByCategoryPreview(providerId: Long, categoryId: Long, limit: Int): Flow<List<SeriesBrowseEntity>>

    @Query("SELECT * FROM series WHERE provider_id = :providerId AND category_id = :categoryId AND is_user_protected = 0 AND is_adult = 0 ORDER BY last_modified DESC, name ASC, id ASC LIMIT :limit")
    fun getByCategoryPreviewUnprotected(providerId: Long, categoryId: Long, limit: Int): Flow<List<SeriesBrowseEntity>>

    @Query("SELECT * FROM series WHERE provider_id = :providerId ORDER BY rating DESC, name ASC LIMIT :limit")
    fun getTopRatedPreview(providerId: Long, limit: Int): Flow<List<SeriesBrowseEntity>>

    @Query("SELECT * FROM series WHERE provider_id = :providerId AND is_user_protected = 0 AND is_adult = 0 ORDER BY rating DESC, name ASC LIMIT :limit")
    fun getTopRatedPreviewUnprotected(providerId: Long, limit: Int): Flow<List<SeriesBrowseEntity>>

    @Query(
        """
        SELECT * FROM series
        WHERE provider_id = :providerId
          AND (category_id IS NULL OR category_id NOT IN (:hiddenCategoryIds))
        ORDER BY rating DESC, name ASC
        LIMIT :limit
        """
    )
    fun getTopRatedPreviewExcludingHiddenCategories(
        providerId: Long,
        hiddenCategoryIds: List<Long>,
        limit: Int
    ): Flow<List<SeriesBrowseEntity>>

    @Query(
        """
        SELECT * FROM series
        WHERE provider_id = :providerId
          AND (category_id IS NULL OR category_id NOT IN (:hiddenCategoryIds))
          AND is_user_protected = 0 AND is_adult = 0
        ORDER BY rating DESC, name ASC
        LIMIT :limit
        """
    )
    fun getTopRatedPreviewExcludingHiddenCategoriesUnprotected(
        providerId: Long,
        hiddenCategoryIds: List<Long>,
        limit: Int
    ): Flow<List<SeriesBrowseEntity>>

    @Query("SELECT COUNT(*) FROM series WHERE provider_id = :providerId AND rating > 0")
    fun getTopRatedCountByProvider(providerId: Long): Flow<Int>

    @Query("SELECT * FROM series WHERE provider_id = :providerId ORDER BY rating DESC, name ASC, id ASC LIMIT :limit")
    suspend fun getTopRatedCursorPage(providerId: Long, limit: Int): List<SeriesBrowseEntity>

    @Query(
        """
        SELECT * FROM series
        WHERE provider_id = :providerId
          AND (
              rating < :lastRating
              OR (rating = :lastRating AND (name > :lastName OR (name = :lastName AND id > :lastId)))
          )
        ORDER BY rating DESC, name ASC, id ASC
        LIMIT :limit
        """
    )
    suspend fun getTopRatedCursorPageAfter(
        providerId: Long,
        lastRating: Float,
        lastName: String,
        lastId: Long,
        limit: Int
    ): List<SeriesBrowseEntity>

    @Query("SELECT * FROM series WHERE provider_id = :providerId AND category_id = :categoryId ORDER BY rating DESC, name ASC LIMIT :limit")
    fun getTopRatedByCategoryPreview(providerId: Long, categoryId: Long, limit: Int): Flow<List<SeriesBrowseEntity>>

    @Query("SELECT COUNT(*) FROM series WHERE provider_id = :providerId AND category_id = :categoryId AND rating > 0")
    fun getTopRatedCountByCategory(providerId: Long, categoryId: Long): Flow<Int>

    @Query("SELECT * FROM series WHERE provider_id = :providerId AND category_id = :categoryId ORDER BY rating DESC, name ASC, id ASC LIMIT :limit")
    suspend fun getTopRatedByCategoryCursorPage(providerId: Long, categoryId: Long, limit: Int): List<SeriesBrowseEntity>

    @Query(
        """
        SELECT * FROM series
        WHERE provider_id = :providerId
          AND category_id = :categoryId
          AND (
              rating < :lastRating
              OR (rating = :lastRating AND (name > :lastName OR (name = :lastName AND id > :lastId)))
          )
        ORDER BY rating DESC, name ASC, id ASC
        LIMIT :limit
        """
    )
    suspend fun getTopRatedByCategoryCursorPageAfter(
        providerId: Long,
        categoryId: Long,
        lastRating: Float,
        lastName: String,
        lastId: Long,
        limit: Int
    ): List<SeriesBrowseEntity>

    @Query("SELECT * FROM series WHERE provider_id = :providerId AND last_modified > 0 ORDER BY last_modified DESC, name ASC LIMIT :limit")
    fun getFreshPreview(providerId: Long, limit: Int): Flow<List<SeriesBrowseEntity>>

    @Query("SELECT * FROM series WHERE provider_id = :providerId AND last_modified > 0 AND is_user_protected = 0 AND is_adult = 0 ORDER BY last_modified DESC, name ASC LIMIT :limit")
    fun getFreshPreviewUnprotected(providerId: Long, limit: Int): Flow<List<SeriesBrowseEntity>>

    @Query(
        """
        SELECT * FROM series
        WHERE provider_id = :providerId
          AND last_modified > 0
          AND (category_id IS NULL OR category_id NOT IN (:hiddenCategoryIds))
        ORDER BY last_modified DESC, name ASC
        LIMIT :limit
        """
    )
    fun getFreshPreviewExcludingHiddenCategories(
        providerId: Long,
        hiddenCategoryIds: List<Long>,
        limit: Int
    ): Flow<List<SeriesBrowseEntity>>

    @Query(
        """
        SELECT * FROM series
        WHERE provider_id = :providerId
          AND last_modified > 0
          AND (category_id IS NULL OR category_id NOT IN (:hiddenCategoryIds))
          AND is_user_protected = 0 AND is_adult = 0
        ORDER BY last_modified DESC, name ASC
        LIMIT :limit
        """
    )
    fun getFreshPreviewExcludingHiddenCategoriesUnprotected(
        providerId: Long,
        hiddenCategoryIds: List<Long>,
        limit: Int
    ): Flow<List<SeriesBrowseEntity>>

    @Query(
        """
        SELECT * FROM series
        WHERE provider_id = :providerId
        ORDER BY
            CASE WHEN COALESCE(release_date, '') != '' THEN 1 ELSE 0 END DESC,
            release_date DESC,
            last_modified DESC,
            name ASC,
            id ASC
        LIMIT :limit
        """
    )
    fun getReleasedPreview(providerId: Long, limit: Int): Flow<List<SeriesBrowseEntity>>

    @Query(
        """
        SELECT COUNT(*) FROM series
                WHERE provider_id = :providerId
                    AND last_modified > 0
        """
    )
    fun getFreshCountByProvider(providerId: Long): Flow<Int>

        @Query("SELECT * FROM series WHERE provider_id = :providerId ORDER BY last_modified DESC, name ASC, id ASC LIMIT :limit")
    suspend fun getFreshCursorPage(providerId: Long, limit: Int): List<SeriesBrowseEntity>

    @Query(
        """
        SELECT * FROM series
        WHERE provider_id = :providerId
          AND (
              last_modified < :lastModified
              OR (last_modified = :lastModified AND (name > :lastName OR (name = :lastName AND id > :lastId)))
          )
        ORDER BY last_modified DESC, name ASC, id ASC
        LIMIT :limit
        """
    )
    suspend fun getFreshCursorPageAfter(
        providerId: Long,
        lastModified: Long,
        lastName: String,
        lastId: Long,
        limit: Int
    ): List<SeriesBrowseEntity>

    @Query("SELECT * FROM series WHERE provider_id = :providerId AND category_id = :categoryId AND last_modified > 0 ORDER BY last_modified DESC, name ASC LIMIT :limit")
    fun getFreshByCategoryPreview(providerId: Long, categoryId: Long, limit: Int): Flow<List<SeriesBrowseEntity>>

    @Query(
        """
        SELECT * FROM series
        WHERE provider_id = :providerId
          AND category_id = :categoryId
        ORDER BY
            CASE WHEN COALESCE(release_date, '') != '' THEN 1 ELSE 0 END DESC,
            release_date DESC,
            last_modified DESC,
            name ASC,
            id ASC
        LIMIT :limit
        """
    )
    fun getReleasedByCategoryPreview(providerId: Long, categoryId: Long, limit: Int): Flow<List<SeriesBrowseEntity>>

    @Query(
        """
        SELECT COUNT(*) FROM series
                WHERE provider_id = :providerId
                    AND category_id = :categoryId
                    AND last_modified > 0
        """
    )
    fun getFreshCountByCategory(providerId: Long, categoryId: Long): Flow<Int>

        @Query("SELECT * FROM series WHERE provider_id = :providerId AND category_id = :categoryId ORDER BY last_modified DESC, name ASC, id ASC LIMIT :limit")
    suspend fun getFreshByCategoryCursorPage(providerId: Long, categoryId: Long, limit: Int): List<SeriesBrowseEntity>

    @Query(
        """
        SELECT * FROM series
        WHERE provider_id = :providerId
          AND category_id = :categoryId
          AND (
              last_modified < :lastModified
              OR (last_modified = :lastModified AND (name > :lastName OR (name = :lastName AND id > :lastId)))
          )
        ORDER BY last_modified DESC, name ASC, id ASC
        LIMIT :limit
        """
    )
    suspend fun getFreshByCategoryCursorPageAfter(
        providerId: Long,
        categoryId: Long,
        lastModified: Long,
        lastName: String,
        lastId: Long,
        limit: Int
    ): List<SeriesBrowseEntity>

    @Query(
        """
        SELECT s.* FROM series s
        JOIN series_fts ON s.id = series_fts.rowid
        WHERE s.provider_id = :providerId
          AND series_fts MATCH :query
          AND (:includeProtected != 0 OR (s.is_user_protected = 0 AND s.is_adult = 0))
        ORDER BY
          CASE
            WHEN LOWER(s.name) = LOWER(:rawQuery) THEN 0
            WHEN LOWER(s.name) LIKE LOWER(:prefixLike) ESCAPE '\' THEN 1
            ELSE 2
          END ASC,
          s.sort_name ASC,
          s.id ASC
        LIMIT :limit OFFSET :offset
        """
    )
    suspend fun searchPage(
        providerId: Long,
        query: String,
        rawQuery: String,
        prefixLike: String,
        includeProtected: Int,
        limit: Int,
        offset: Int
    ): List<SeriesBrowseEntity>

    @Query(
        """
        SELECT s.* FROM series s
        JOIN series_fts ON s.id = series_fts.rowid
        WHERE s.provider_id = :providerId
          AND s.category_id = :categoryId
          AND series_fts MATCH :query
          AND (:includeProtected != 0 OR (s.is_user_protected = 0 AND s.is_adult = 0))
        ORDER BY
          CASE
            WHEN LOWER(s.name) = LOWER(:rawQuery) THEN 0
            WHEN LOWER(s.name) LIKE LOWER(:prefixLike) ESCAPE '\' THEN 1
            ELSE 2
          END ASC,
          s.sort_name ASC,
          s.id ASC
        LIMIT :limit OFFSET :offset
        """
    )
    suspend fun searchByCategoryPage(
        providerId: Long,
        categoryId: Long,
        query: String,
        rawQuery: String,
        prefixLike: String,
        includeProtected: Int,
        limit: Int,
        offset: Int
    ): List<SeriesBrowseEntity>

    /** Literal substring search, for names FTS cannot express, such as "C+" or "E!". */
    @Query(
        """
        SELECT s.* FROM series s
        WHERE s.provider_id = :providerId
          AND (:categoryId IS NULL OR s.category_id = :categoryId)
          AND s.name LIKE :containsLike ESCAPE '\'
        ORDER BY
          CASE
            WHEN LOWER(s.name) = LOWER(:rawQuery) THEN 0
            WHEN s.name LIKE :prefixLike ESCAPE '\' THEN 1
            ELSE 2
          END ASC,
          s.sort_name ASC,
          s.id ASC
        LIMIT :limit
        """
    )
    fun searchByName(
        providerId: Long,
        categoryId: Long?,
        rawQuery: String,
        prefixLike: String,
        containsLike: String,
        limit: Int
    ): Flow<List<SeriesBrowseEntity>>

    @Query(
        """
        SELECT s.* FROM series s
        JOIN series_fts ON s.id = series_fts.rowid
        WHERE s.provider_id = :providerId
          AND series_fts MATCH :query
        ORDER BY s.sort_name ASC, s.id ASC
        LIMIT :limit
        """
    )
    fun search(providerId: Long, query: String, limit: Int): Flow<List<SeriesBrowseEntity>>

    @Query(
        """
        SELECT s.* FROM series s
        WHERE s.provider_id = :providerId
          AND (
              LOWER(s.name) LIKE LOWER(:queryLike) ESCAPE '\'
              OR LOWER(COALESCE(s.genre, '')) LIKE LOWER(:queryLike) ESCAPE '\'
              OR LOWER(COALESCE(s.category_name, '')) LIKE LOWER(:queryLike) ESCAPE '\'
          )
        ORDER BY s.sort_name ASC, s.id ASC
        LIMIT :limit
        """
    )
    fun searchFallback(providerId: Long, queryLike: String, limit: Int): Flow<List<SeriesBrowseEntity>>

    @Query(
        """
        SELECT s.* FROM series s
        JOIN series_fts ON s.id = series_fts.rowid
        WHERE s.provider_id = :providerId
          AND s.category_id = :categoryId
          AND series_fts MATCH :query
        ORDER BY s.sort_name ASC, s.id ASC
        LIMIT :limit
        """
    )
    fun searchByCategory(providerId: Long, categoryId: Long, query: String, limit: Int): Flow<List<SeriesBrowseEntity>>

    @Query(
        """
        SELECT s.* FROM series s
        WHERE s.provider_id = :providerId
          AND s.category_id = :categoryId
          AND (
              LOWER(s.name) LIKE LOWER(:queryLike) ESCAPE '\'
              OR LOWER(COALESCE(s.genre, '')) LIKE LOWER(:queryLike) ESCAPE '\'
              OR LOWER(COALESCE(s.category_name, '')) LIKE LOWER(:queryLike) ESCAPE '\'
          )
        ORDER BY s.sort_name ASC, s.id ASC
        LIMIT :limit
        """
    )
    fun searchByCategoryFallback(providerId: Long, categoryId: Long, queryLike: String, limit: Int): Flow<List<SeriesBrowseEntity>>

    @Query("SELECT * FROM series WHERE id = :id")
    suspend fun getById(id: Long): SeriesEntity?

    // ABORT, not REPLACE: REPLACE would delete the conflicting series and cascade-delete its episodes.
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(series: SeriesEntity): Long

    @Query("SELECT * FROM series WHERE provider_id = :providerId")
    suspend fun getByProviderSync(providerId: Long): List<SeriesEntity>

    @Query("SELECT id, name, NULL AS streamUrl, NULL AS seriesId FROM series WHERE provider_id = :providerId")
    suspend fun getNameEntriesByProvider(providerId: Long): List<CatalogNameEntry>

    @Query("SELECT * FROM series WHERE provider_id = :providerId AND is_user_protected = 1")
    suspend fun getProtectedByProviderSync(providerId: Long): List<SeriesEntity>

    @Query("SELECT * FROM series WHERE provider_id = :providerId AND tmdb_id = :tmdbId")
    suspend fun getByProviderAndTmdbIdSync(providerId: Long, tmdbId: Long): List<SeriesEntity>

    @Query("SELECT * FROM series WHERE provider_id = :providerId AND release_date LIKE :yearPrefix")
    suspend fun getByProviderAndReleaseYearPrefixSync(providerId: Long, yearPrefix: String): List<SeriesEntity>

    @Query("SELECT tmdb_id FROM series WHERE provider_id = :providerId AND tmdb_id IS NOT NULL")
    suspend fun getTmdbIdsByProvider(providerId: Long): List<TmdbIdMapping>

    @Query("SELECT * FROM series WHERE id IN (:ids)")
    fun getByIds(ids: List<Long>): Flow<List<SeriesBrowseEntity>>

    @Query("SELECT * FROM series WHERE provider_id = :providerId AND series_id = :seriesId LIMIT 1")
    suspend fun getBySeriesId(providerId: Long, seriesId: Long): SeriesEntity?

    @Query("SELECT * FROM series WHERE provider_id = :providerId AND series_id IN (:seriesIds)")
    suspend fun getBySeriesIds(providerId: Long, seriesIds: List<Long>): List<SeriesEntity>

    @Query("SELECT COUNT(*) FROM series WHERE provider_id = :providerId AND category_id = :categoryId AND catalog_origin = :origin")
    suspend fun countByCategoryAndOrigin(
        providerId: Long,
        categoryId: Long,
        origin: com.streamvault.domain.model.SeriesCatalogOrigin
    ): Int

    @Query("SELECT * FROM series WHERE provider_id = :providerId AND series_id IN (:seriesIds)")
    fun observeBySeriesIds(providerId: Long, seriesIds: List<Long>): Flow<List<SeriesEntity>>

    @Query("SELECT * FROM series WHERE provider_id = :providerId AND provider_series_id = :providerSeriesId LIMIT 1")
    suspend fun getByProviderSeriesId(providerId: Long, providerSeriesId: String): SeriesEntity?

    // REPLACE deletes the existing parent row before inserting it again. Because
    // episodes reference series with ON DELETE CASCADE, a catalog-page refresh
    // could silently erase already-hydrated episodes. UPSERT updates matched
    // primary keys in place and keeps those children intact.
    @Upsert
    suspend fun insertAll(series: List<SeriesEntity>)

    @Update
    suspend fun update(series: SeriesEntity)

    @Update
    suspend fun updateAll(series: List<SeriesEntity>)

    @Query(
        """
        SELECT id, COALESCE(NULLIF(provider_series_id, ''), CAST(series_id AS TEXT)) AS remote_id
        FROM series
        WHERE provider_id = :providerId
        """
    )
    suspend fun getIdMappings(providerId: Long): List<SeriesRemoteIdMapping>

    @Query(
        """
        SELECT id, COALESCE(NULLIF(provider_series_id, ''), CAST(series_id AS TEXT)) AS remote_id
        FROM series
        WHERE provider_id = :providerId AND category_id = :categoryId
        """
    )
    suspend fun getIdMappingsByCategory(providerId: Long, categoryId: Long): List<SeriesRemoteIdMapping>

    @Query("SELECT COUNT(*) FROM series WHERE provider_id = :providerId")
    suspend fun countByProvider(providerId: Long): Int

    @Query("DELETE FROM series WHERE provider_id = :providerId")
    suspend fun deleteByProvider(providerId: Long)

    /** Deletes at most [limit] rows of [providerId]; callers loop so no single statement is huge. */
    @Query("DELETE FROM series WHERE id IN (SELECT id FROM series WHERE provider_id = :providerId LIMIT :limit)")
    suspend fun deleteByProviderChunk(providerId: Long, limit: Int): Int

    @Query("DELETE FROM series WHERE provider_id = :providerId AND category_id = :categoryId")
    suspend fun deleteByProviderAndCategory(providerId: Long, categoryId: Long)

    @Query("DELETE FROM series WHERE id IN (:ids)")
    suspend fun deleteByIds(ids: List<Long>)

    @Query("DELETE FROM series WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Transaction
    suspend fun replaceAll(providerId: Long, series: List<SeriesEntity>) {
        // Rows this write inserts get ids above the floor; only they are fallback candidates.
        val bindingFloor = captureUserContentBindingFloor(providerId, ContentTypeNames.SERIES_TYPES)
        val existingByRemoteId = getIdMappings(providerId).associate { it.remoteId to it.id }
        fun SeriesEntity.remoteKey(): String = providerSeriesId?.takeIf { it.isNotBlank() } ?: seriesId.toString()
        val remapped = series
            .distinctBy { it.remoteKey() }
            .map { entity -> entity.copy(id = existingByRemoteId[entity.remoteKey()] ?: 0L) }
        deleteByProvider(providerId)
        insertAll(remapped)
        bindUserContentAfterCatalogWrite(providerId, ContentTypeNames.SERIES_TYPES, System.currentTimeMillis(), bindingFloor)
    }

    @Transaction
    suspend fun replaceCategory(providerId: Long, categoryId: Long, series: List<SeriesEntity>) {
        // Rows this write inserts get ids above the floor; only they are fallback candidates.
        val bindingFloor = captureUserContentBindingFloor(providerId, ContentTypeNames.SERIES_TYPES)
        val existingMappings = getIdMappingsByCategory(providerId, categoryId)
        val existingByRemoteId = existingMappings.associate { it.remoteId to it.id }
        fun SeriesEntity.remoteKey(): String = providerSeriesId?.takeIf { it.isNotBlank() } ?: seriesId.toString()
        val remapped = series
            .distinctBy { it.remoteKey() }
            .map { entity -> entity.copy(id = existingByRemoteId[entity.remoteKey()] ?: 0L) }

        if (remapped.isEmpty()) {
            deleteByProviderAndCategory(providerId, categoryId)
        } else {
            insertAll(remapped)
            // See MovieDao.replaceCategory: avoid an unbounded NOT IN list.
            val keptRemoteIds = remapped.mapTo(HashSet()) { it.remoteKey() }
            // Use every mapping (not the map) so duplicate rows sharing a stale remote id are all deleted.
            val staleIds = existingMappings.filter { it.remoteId !in keptRemoteIds }.map { it.id }
            chunkedExecute(staleIds) { deleteByIds(it) }
        }
        bindUserContentAfterCatalogWrite(providerId, ContentTypeNames.SERIES_TYPES, System.currentTimeMillis(), bindingFloor)
    }

    @Transaction
    suspend fun upsertCategoryPage(providerId: Long, series: List<SeriesEntity>) {
        if (series.isEmpty()) return
        // Rows this write inserts get ids above the floor; only they are fallback candidates.
        val bindingFloor = captureUserContentBindingFloor(providerId, ContentTypeNames.SERIES_TYPES)
        val existing = getByProviderSync(providerId)
        val existingByRemoteId = existing.associateBy {
            it.providerSeriesId?.takeIf(String::isNotBlank) ?: it.seriesId.toString()
        }
        fun SeriesEntity.remoteKey(): String = providerSeriesId?.takeIf { it.isNotBlank() } ?: seriesId.toString()
        val remapped = series
            .distinctBy { it.remoteKey() }
            .map { incoming ->
                val current = existingByRemoteId[incoming.remoteKey()]
                when {
                    current == null -> incoming
                    current.catalogOrigin == com.streamvault.domain.model.SeriesCatalogOrigin.NATIVE &&
                        incoming.catalogOrigin == com.streamvault.domain.model.SeriesCatalogOrigin.VOD_DERIVED ->
                        current.copy(
                            episodePlaybackTemplateUrl = current.episodePlaybackTemplateUrl
                                ?: incoming.episodePlaybackTemplateUrl
                        )
                    else -> {
                        // Another show under the same id: none of the stored details belong to it.
                        val reused = isReusedRemoteId(current.name, current.tmdbId, incoming.name, incoming.tmdbId)
                        val preserveDetails = !reused && current.cacheState == "DETAIL_HYDRATED" &&
                            current.detailHydratedAt > 0L
                        incoming.copy(
                            id = current.id,
                            backdropUrl = if (preserveDetails) current.backdropUrl else incoming.backdropUrl,
                            plot = if (preserveDetails) current.plot else incoming.plot,
                            cast = if (preserveDetails) current.cast else incoming.cast,
                            director = if (preserveDetails) current.director else incoming.director,
                            releaseDate = if (preserveDetails) current.releaseDate else incoming.releaseDate,
                            tmdbId = incoming.tmdbId ?: current.tmdbId.takeUnless { reused },
                            youtubeTrailer = incoming.youtubeTrailer ?: current.youtubeTrailer.takeUnless { reused },
                            episodeRunTime = if (preserveDetails) current.episodeRunTime else incoming.episodeRunTime,
                            isUserProtected = current.isUserProtected,
                            cacheState = if (preserveDetails) current.cacheState else incoming.cacheState,
                            detailHydratedAt = if (preserveDetails) current.detailHydratedAt else incoming.detailHydratedAt,
                            remoteStaleAt = if (preserveDetails) current.remoteStaleAt else incoming.remoteStaleAt,
                            episodePlaybackTemplateUrl = incoming.episodePlaybackTemplateUrl
                                ?: current.episodePlaybackTemplateUrl.takeUnless { reused }
                        )
                    }
                }
            }
        insertAll(remapped)
        protectItemsInProtectedCategories(providerId)
        bindUserContentAfterCatalogWrite(providerId, ContentTypeNames.SERIES_TYPES, System.currentTimeMillis(), bindingFloor)
    }

    @Query("SELECT category_id, COUNT(*) as item_count FROM series WHERE provider_id = :providerId AND category_id IS NOT NULL GROUP BY category_id")
    fun getCategoryCounts(providerId: Long): Flow<List<CategoryCount>>

    @Query("SELECT category_id, COUNT(*) as item_count FROM series WHERE provider_id = :providerId AND category_id IS NOT NULL AND is_user_protected = 0 AND is_adult = 0 GROUP BY category_id")
    fun getCategoryCountsUnprotected(providerId: Long): Flow<List<CategoryCount>>

    @Query("SELECT COUNT(*) FROM series WHERE provider_id = :providerId")
    fun getCount(providerId: Long): Flow<Int>

    @Query("SELECT COUNT(*) FROM series WHERE provider_id = :providerId AND is_user_protected = 0 AND is_adult = 0")
    fun getCountUnprotected(providerId: Long): Flow<Int>

    @Query("SELECT COUNT(*) FROM series WHERE provider_id = :providerId AND category_id = :categoryId")
    fun getCountByCategory(providerId: Long, categoryId: Long): Flow<Int>

    @Query("UPDATE series SET is_user_protected = :isProtected WHERE provider_id = :providerId AND category_id = :categoryId")
    suspend fun updateProtectionStatus(providerId: Long, categoryId: Long, isProtected: Boolean)

    @Query("UPDATE series SET is_user_protected = :isProtected WHERE id = :id AND provider_id = :providerId")
    suspend fun updateItemProtection(id: Long, providerId: Long, isProtected: Boolean): Int

    @Query("UPDATE series SET is_user_protected = 0 WHERE provider_id = :providerId AND category_id IN (:categoryIds)")
    suspend fun clearProtectionForCategories(providerId: Long, categoryIds: List<Long>)

    @Query("UPDATE series SET is_user_protected = 0 WHERE provider_id = :providerId")
    suspend fun clearItemProtectionByProvider(providerId: Long)

    /** Locks the titles that sit in a locked category. Never removes a lock. */
    @Query("UPDATE series SET is_user_protected = 1 WHERE provider_id = :providerId AND is_user_protected = 0 AND category_id IN (SELECT category_id FROM categories WHERE provider_id = :providerId AND type IN ('SERIES', 'VOD') AND is_user_protected = 1)")
    suspend fun protectItemsInProtectedCategories(providerId: Long)

    @Query("UPDATE series SET is_user_protected = CASE WHEN category_id IN (SELECT category_id FROM categories WHERE provider_id = :providerId AND type IN ('SERIES', 'VOD') AND is_user_protected = 1) THEN 1 ELSE 0 END WHERE provider_id = :providerId")
    suspend fun resetProtectionToCategoryState(providerId: Long)
}


@Dao
@RewriteQueriesToDropUnusedColumns
interface EpisodeDao : UserContentBindingQueries {
    @Query("UPDATE episodes SET is_user_protected = :isProtected WHERE id = :id AND provider_id = :providerId")
    suspend fun updateItemProtection(id: Long, providerId: Long, isProtected: Boolean): Int

    @Query("UPDATE episodes SET is_user_protected = 0 WHERE provider_id = :providerId")
    suspend fun clearItemProtectionByProvider(providerId: Long)

    @Query("UPDATE episodes SET is_user_protected = CASE WHEN series_id IN (SELECT id FROM series WHERE provider_id = :providerId AND is_user_protected = 1) THEN 1 ELSE 0 END WHERE provider_id = :providerId")
    suspend fun resetProtectionToCategoryState(providerId: Long)

    @Query("SELECT * FROM episodes WHERE series_id = :seriesId ORDER BY season_number ASC, episode_number ASC")
    fun getBySeries(seriesId: Long): Flow<List<EpisodeBrowseEntity>>

    @Query("SELECT * FROM episodes WHERE series_id = :seriesId ORDER BY season_number ASC, episode_number ASC")
    suspend fun getBySeriesSync(seriesId: Long): List<EpisodeBrowseEntity>

    @Query("SELECT * FROM episodes WHERE series_id = :seriesId ORDER BY season_number ASC, episode_number ASC")
    suspend fun getEntitiesBySeriesSync(seriesId: Long): List<EpisodeEntity>

    @Query("SELECT * FROM episodes WHERE id = :id")
    suspend fun getById(id: Long): EpisodeEntity?

    /** Episode ids are only unique per series; prefer [getByProviderSeriesAndEpisodeId] when the series is known. */
    @Query("SELECT * FROM episodes WHERE provider_id = :providerId AND episode_id = :episodeId LIMIT 1")
    suspend fun getByProviderAndEpisodeId(providerId: Long, episodeId: Long): EpisodeEntity?

    @Query("SELECT * FROM episodes WHERE provider_id = :providerId AND episode_id = :episodeId")
    suspend fun getAllByProviderAndEpisodeId(providerId: Long, episodeId: Long): List<EpisodeEntity>

    @Query("SELECT * FROM episodes WHERE provider_id = :providerId")
    suspend fun getByProviderSync(providerId: Long): List<EpisodeEntity>

    @Query(
        "SELECT id, title AS name, stream_url AS streamUrl, series_id AS seriesId " +
            "FROM episodes WHERE provider_id = :providerId"
    )
    suspend fun getNameEntriesByProvider(providerId: Long): List<CatalogNameEntry>

    @Query("SELECT * FROM episodes WHERE provider_id = :providerId AND is_user_protected = 1")
    suspend fun getProtectedByProviderSync(providerId: Long): List<EpisodeEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(episode: EpisodeEntity): Long

    @Query(
        "SELECT * FROM episodes WHERE provider_id = :providerId AND series_id = :seriesId AND episode_id = :episodeId LIMIT 1"
    )
    suspend fun getByProviderSeriesAndEpisodeId(providerId: Long, seriesId: Long, episodeId: Long): EpisodeEntity?

    @Query(
        """
        SELECT COUNT(*)
        FROM episodes
        LEFT JOIN playback_history
            ON playback_history.content_id = episodes.id
           AND playback_history.content_type = 'SERIES_EPISODE'
           AND playback_history.provider_id = episodes.provider_id
        WHERE episodes.provider_id = :providerId
          AND episodes.series_id = :seriesId
          AND COALESCE(playback_history.watched_status, 'IN_PROGRESS') = 'IN_PROGRESS'
          AND (
              COALESCE(playback_history.total_duration_ms, episodes.duration_seconds * 1000) <= 0
              OR COALESCE(playback_history.resume_position_ms, episodes.watch_progress) < CAST(
                  COALESCE(playback_history.total_duration_ms, episodes.duration_seconds * 1000) * :completionThreshold
                  AS INTEGER
              )
          )
        """
    )
    fun getUnwatchedCount(providerId: Long, seriesId: Long, completionThreshold: Float): Flow<Int>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(episodes: List<EpisodeEntity>)

    @Query("SELECT id, episode_id AS remote_id FROM episodes WHERE provider_id = :providerId AND series_id = :seriesId")
    suspend fun getIdMappings(providerId: Long, seriesId: Long): List<RemoteIdMapping>

    @Query("SELECT episode_id FROM episodes WHERE provider_id = :providerId AND series_id = :seriesId AND is_user_protected = 1")
    suspend fun getProtectedRemoteIds(providerId: Long, seriesId: Long): List<Long>

    @Query(
        """
        UPDATE episodes
        SET watch_progress = COALESCE((
            SELECT resume_position_ms FROM playback_history
            WHERE playback_history.content_id = episodes.id
              AND playback_history.content_type = 'SERIES_EPISODE'
              AND playback_history.provider_id = episodes.provider_id
        ), 0),
            last_watched_at = COALESCE((
                SELECT last_watched_at FROM playback_history
                WHERE playback_history.content_id = episodes.id
                  AND playback_history.content_type = 'SERIES_EPISODE'
                  AND playback_history.provider_id = episodes.provider_id
            ), 0)
        WHERE id = :id AND provider_id = :providerId
        """
    )
    suspend fun syncWatchProgressFromHistory(id: Long, providerId: Long)

    @Query(
        """
        UPDATE episodes
        SET watch_progress = COALESCE((
            SELECT resume_position_ms FROM playback_history
            WHERE playback_history.content_id = episodes.id
              AND playback_history.content_type = 'SERIES_EPISODE'
              AND playback_history.provider_id = episodes.provider_id
        ), 0),
            last_watched_at = COALESCE((
                SELECT last_watched_at FROM playback_history
                WHERE playback_history.content_id = episodes.id
                  AND playback_history.content_type = 'SERIES_EPISODE'
                  AND playback_history.provider_id = episodes.provider_id
            ), 0)
        WHERE provider_id = :providerId
        """
    )
    suspend fun syncWatchProgressFromHistoryByProvider(providerId: Long)

    @Query(
        """
        UPDATE episodes
        SET watch_progress = COALESCE((
            SELECT resume_position_ms FROM playback_history
            WHERE playback_history.content_id = episodes.id
              AND playback_history.content_type = 'SERIES_EPISODE'
              AND playback_history.provider_id = episodes.provider_id
        ), 0),
            last_watched_at = COALESCE((
                SELECT last_watched_at FROM playback_history
                WHERE playback_history.content_id = episodes.id
                  AND playback_history.content_type = 'SERIES_EPISODE'
                  AND playback_history.provider_id = episodes.provider_id
            ), 0)
        """
    )
    suspend fun syncAllWatchProgressFromHistory()

    @Query("UPDATE episodes SET watch_progress = 0, last_watched_at = 0")
    suspend fun resetAllWatchProgress()

    @Query("DELETE FROM episodes WHERE series_id = :seriesId")
    suspend fun deleteBySeries(seriesId: Long)

    @Query("DELETE FROM episodes WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM episodes WHERE series_id NOT IN (SELECT id FROM series)")
    suspend fun deleteOrphans(): Int

    @Query("""
        UPDATE episodes 
        SET watch_progress = (
            SELECT resume_position_ms FROM playback_history 
            WHERE playback_history.content_id = episodes.id 
            AND playback_history.content_type = 'SERIES_EPISODE'
            AND playback_history.provider_id = episodes.provider_id
        )
        WHERE series_id = :seriesId AND EXISTS (
            SELECT 1 FROM playback_history 
            WHERE playback_history.content_id = episodes.id
            AND playback_history.content_type = 'SERIES_EPISODE' 
            AND playback_history.provider_id = episodes.provider_id
        )
    """)
    suspend fun restoreWatchProgress(seriesId: Long)

    @Transaction
    suspend fun replaceAll(seriesId: Long, providerId: Long, episodes: List<EpisodeEntity>) {
        // Rows this write inserts get ids above the floor; only they are fallback candidates.
        val bindingFloor = captureUserContentBindingFloor(providerId, ContentTypeNames.EPISODE_TYPES)
        val existingByRemoteId = getIdMappings(providerId, seriesId).associate { it.remoteId to it.id }
        // User-owned protection must survive a remote refresh of the episode list.
        val protectedRemoteIds = getProtectedRemoteIds(providerId, seriesId).toHashSet()
        val remapped = episodes
            .distinctBy { it.episodeId }
            .map { entity ->
                entity.copy(
                    id = existingByRemoteId[entity.episodeId] ?: 0L,
                    isUserProtected = entity.isUserProtected || entity.episodeId in protectedRemoteIds
                )
            }
        deleteBySeries(seriesId)
        insertAll(remapped)
        restoreWatchProgress(seriesId)
        // New episode rows (or a re-added series) get their history and favorites back.
        bindUserContentAfterCatalogWrite(providerId, ContentTypeNames.EPISODE_TYPES, System.currentTimeMillis(), bindingFloor)
    }
}

@Dao
interface CategoryDao {
    @Query("SELECT * FROM categories WHERE provider_id = :providerId AND type = :type ORDER BY provider_order ASC, id ASC")
    fun getByProviderAndType(providerId: Long, type: String): Flow<List<CategoryEntity>>

    @Query("SELECT * FROM categories WHERE provider_id = :providerId AND type = :type ORDER BY provider_order ASC, id ASC")
    suspend fun getByProviderAndTypeSync(providerId: Long, type: String): List<CategoryEntity>

    @Query("SELECT * FROM categories WHERE provider_id = :providerId AND type = :type AND category_id = :categoryId LIMIT 1")
    suspend fun getByProviderTypeAndCategoryId(providerId: Long, type: String, categoryId: Long): CategoryEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(categories: List<CategoryEntity>)

    @Update
    suspend fun updateAll(categories: List<CategoryEntity>)

    @Query("DELETE FROM categories WHERE provider_id = :providerId AND type = :type")
    suspend fun deleteByProviderAndType(providerId: Long, type: String)

    @Query("DELETE FROM categories WHERE provider_id = :providerId AND type = :type AND is_user_protected = 0")
    suspend fun deleteUnlockedByProviderAndType(providerId: Long, type: String)

    @Query("DELETE FROM categories WHERE id IN (:ids)")
    suspend fun deleteByIds(ids: List<Long>)

    @Transaction
    suspend fun replaceAll(providerId: Long, type: String, categories: List<CategoryEntity>) {
        deleteByProviderAndType(providerId, type)
        insertAll(categories)
    }

    @Query("UPDATE categories SET is_user_protected = :isProtected WHERE provider_id = :providerId AND category_id = :categoryId AND type = :type")
    suspend fun updateProtectionStatus(providerId: Long, categoryId: Long, type: String, isProtected: Boolean)

    /** Repairs a layout/type mismatch without forcing a catalog re-download. */
    @Query("UPDATE categories SET type = :toType WHERE provider_id = :providerId AND type = :fromType")
    suspend fun retargetType(providerId: Long, fromType: String, toType: String): Int
}

@Dao
@RewriteQueriesToDropUnusedColumns
interface ProgramDao {
    @Query(
        """
        SELECT
            id,
            provider_id,
            channel_id,
            title,
            CASE
                WHEN LENGTH(description) > 600 THEN SUBSTR(description, 1, 600) || '...'
                ELSE description
            END AS description,
            start_time,
            end_time,
            lang,
                        rating,
                        image_url,
                        genre,
                        category,
            has_archive
        FROM programs
        WHERE provider_id = :providerId
          AND channel_id = :channelId
          AND end_time > :startTime
          AND start_time < :endTime
        ORDER BY start_time ASC
        """
    )
    fun getForChannel(providerId: Long, channelId: String, startTime: Long, endTime: Long): Flow<List<ProgramBrowseEntity>>

    @Query(
        """
        SELECT
            id,
            provider_id,
            channel_id,
            title,
            CASE
                WHEN LENGTH(description) > 600 THEN SUBSTR(description, 1, 600) || '...'
                ELSE description
            END AS description,
            start_time,
            end_time,
            lang,
                        rating,
                        image_url,
                        genre,
                        category,
            has_archive
        FROM programs
        WHERE provider_id = :providerId
          AND channel_id IN (:channelIds)
          AND end_time > :startTime
          AND start_time < :endTime
        ORDER BY channel_id ASC, start_time ASC
        """
    )
    fun getForChannels(providerId: Long, channelIds: List<String>, startTime: Long, endTime: Long): Flow<List<ProgramBrowseEntity>>

    @Query(
        """
        SELECT
            programs.id,
            programs.provider_id,
            programs.channel_id,
            programs.title,
            CASE
                WHEN LENGTH(programs.description) > 600 THEN SUBSTR(programs.description, 1, 600) || '...'
                ELSE programs.description
            END AS description,
            programs.start_time,
            programs.end_time,
            programs.lang,
            programs.rating,
            programs.image_url,
            programs.genre,
            programs.category,
            programs.has_archive
        FROM programs
        INNER JOIN channels
            ON channels.provider_id = programs.provider_id
           AND (
               channels.epg_channel_id = programs.channel_id
               OR CAST(channels.stream_id AS TEXT) = programs.channel_id
           )
        WHERE programs.provider_id = :providerId
          AND channels.id IN (
              SELECT id FROM channels WHERE provider_id = :providerId AND category_id = :categoryId
              UNION ALL
              SELECT channel_id FROM channel_category_memberships
              WHERE provider_id = :providerId AND category_id = :categoryId
          )
          AND programs.end_time > :startTime
          AND programs.start_time < :endTime
        ORDER BY channels.number ASC, channels.sort_order ASC, programs.channel_id ASC, programs.start_time ASC
        """
    )
    fun getForCategory(providerId: Long, categoryId: Long, startTime: Long, endTime: Long): Flow<List<ProgramBrowseEntity>>

    @Query(
        """
        SELECT
            programs.id,
            programs.provider_id,
            programs.channel_id,
            programs.title,
            CASE
                WHEN LENGTH(programs.description) > 600 THEN SUBSTR(programs.description, 1, 600) || '...'
                ELSE programs.description
            END AS description,
            programs.start_time,
            programs.end_time,
            programs.lang,
                        programs.rating,
                        programs.image_url,
                        programs.genre,
                        programs.category,
            programs.has_archive
        FROM programs
        WHERE programs.provider_id = :providerId
          AND programs.end_time > :startTime
          AND programs.start_time < :endTime
          AND (
              programs.title GLOB :queryPattern
              OR programs.description GLOB :queryPattern
              OR (:foldedPattern IS NOT NULL
                  AND (programs.title GLOB :foldedPattern OR programs.description GLOB :foldedPattern))
          )
          AND (
              :categoryId IS NULL
              OR EXISTS (
                  SELECT 1 FROM channels
                  WHERE channels.provider_id = programs.provider_id
                    AND (
                        channels.epg_channel_id = programs.channel_id
                        OR CAST(channels.stream_id AS TEXT) = programs.channel_id
                    )
                    AND channels.id IN (
                      SELECT id FROM channels WHERE provider_id = :providerId AND category_id = :categoryId
                      UNION ALL
                      SELECT channel_id FROM channel_category_memberships
                      WHERE provider_id = :providerId AND category_id = :categoryId
                  )
              )
          )
        ORDER BY programs.start_time ASC, programs.channel_id ASC
        LIMIT :limit
        """
    )
    fun searchPrograms(
        providerId: Long,
        queryPattern: String,
        foldedPattern: String?,
        startTime: Long,
        endTime: Long,
        categoryId: Long?,
        limit: Int
    ): Flow<List<ProgramBrowseEntity>>

    @Query(
        """
        SELECT
            id,
            provider_id,
            channel_id,
            title,
            CASE
                WHEN LENGTH(description) > 600 THEN SUBSTR(description, 1, 600) || '...'
                ELSE description
            END AS description,
            start_time,
            end_time,
            lang,
                        rating,
                        image_url,
                        genre,
                        category,
            has_archive
        FROM programs
        WHERE provider_id = :providerId
          AND channel_id = :channelId
          AND start_time <= :now
          AND end_time > :now
        ORDER BY start_time DESC, end_time ASC, id ASC
        LIMIT 1
        """
    )
    fun getNowPlaying(providerId: Long, channelId: String, now: Long): Flow<ProgramBrowseEntity?>

    @Query(
        """
        SELECT
            id,
            provider_id,
            channel_id,
            title,
            CASE
                WHEN LENGTH(description) > 600 THEN SUBSTR(description, 1, 600) || '...'
                ELSE description
            END AS description,
            start_time,
            end_time,
            lang,
                        rating,
                        image_url,
                        genre,
                        category,
            has_archive
        FROM programs
        WHERE provider_id = :providerId
          AND channel_id IN (:channelIds)
          AND start_time <= :now
          AND end_time > :now
        ORDER BY channel_id ASC, start_time DESC, end_time ASC, id ASC
        """
    )
    fun getNowPlayingForChannels(providerId: Long, channelIds: List<String>, now: Long): Flow<List<ProgramBrowseEntity>>

    @Query(
        """
        SELECT
            id,
            provider_id,
            channel_id,
            title,
            CASE
                WHEN LENGTH(description) > 600 THEN SUBSTR(description, 1, 600) || '...'
                ELSE description
            END AS description,
            start_time,
            end_time,
            lang,
                        rating,
                        image_url,
                        genre,
                        category,
            has_archive
        FROM programs
        WHERE provider_id = :providerId
          AND channel_id IN (:channelIds)
          AND start_time <= :now
          AND end_time > :now
        ORDER BY channel_id ASC, start_time DESC, end_time ASC, id ASC
        """
    )
    suspend fun getNowPlayingForChannelsSync(providerId: Long, channelIds: List<String>, now: Long): List<ProgramBrowseEntity>

    @Query(
        """
        SELECT
            id,
            provider_id,
            channel_id,
            title,
            CASE
                WHEN LENGTH(description) > 600 THEN SUBSTR(description, 1, 600) || '...'
                ELSE description
            END AS description,
            start_time,
            end_time,
            lang,
                        rating,
                        image_url,
                        genre,
                        category,
            has_archive
        FROM programs
        WHERE provider_id = :providerId
          AND channel_id IN (:channelIds)
          AND end_time > :startTime
          AND start_time < :endTime
        ORDER BY channel_id ASC, start_time ASC
        """
    )
    suspend fun getForChannelsSync(providerId: Long, channelIds: List<String>, startTime: Long, endTime: Long): List<ProgramBrowseEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(programs: List<ProgramEntity>)

        @Query(
                """
                SELECT DISTINCT channel_id
                FROM programs
                WHERE provider_id = :providerId
                    AND channel_id IN (:channelIds)
                """
        )
        suspend fun getChannelIdsWithPrograms(providerId: Long, channelIds: List<String>): List<String>

    /** Channels of [channelIds] that still have a programme ending after [now]. */
    @Query(
        "SELECT DISTINCT channel_id FROM programs WHERE provider_id = :providerId " +
            "AND channel_id IN (:channelIds) AND end_time > :now"
    )
    suspend fun getChannelIdsWithProgramsEndingAfter(providerId: Long, channelIds: List<String>, now: Long): List<String>

    @Query("SELECT EXISTS(SELECT 1 FROM programs WHERE provider_id = :providerId AND end_time > :now)")
    suspend fun hasProgramsEndingAfter(providerId: Long, now: Long): Boolean

    @Query("SELECT COUNT(*) FROM programs WHERE provider_id = :providerId")
    suspend fun countByProvider(providerId: Long): Int

    @Query("SELECT COUNT(*) FROM programs WHERE provider_id = :providerId")
    fun observeCountByProvider(providerId: Long): kotlinx.coroutines.flow.Flow<Int>

    @Query("DELETE FROM programs WHERE end_time < :beforeTime")
    suspend fun deleteOld(beforeTime: Long): Int

    /** Ids of every provider row; retention walks them one at a time to use the (provider_id, end_time, ...) index. */
    @Query("SELECT id FROM providers")
    suspend fun getAllProviderIds(): List<Long>

    /**
     * Every distinct provider_id present in programs, including negative staging ids of crashed
     * imports and ids of deleted providers (programs has no provider FK). Retention uses this so
     * those rows expire too.
     */
    @Query("SELECT DISTINCT provider_id FROM programs")
    suspend fun getAllProgramProviderIds(): List<Long>

    /** Deletes at most [limit] expired rows of [providerId]; callers loop until it returns less than [limit]. */
    @Query(
        "DELETE FROM programs WHERE id IN (" +
            "SELECT id FROM programs WHERE provider_id = :providerId AND end_time < :beforeTime LIMIT :limit)"
    )
    suspend fun deleteOldForProviderChunk(providerId: Long, beforeTime: Long, limit: Int): Int

    @Query("DELETE FROM programs WHERE provider_id = :providerId")
    suspend fun deleteByProvider(providerId: Long)

    /** Deletes at most [limit] rows of [providerId]; callers loop so no single statement is huge. */
    @Query("DELETE FROM programs WHERE id IN (SELECT id FROM programs WHERE provider_id = :providerId LIMIT :limit)")
    suspend fun deleteByProviderChunk(providerId: Long, limit: Int): Int

    @Query("SELECT DISTINCT channel_id FROM programs WHERE provider_id = :providerId")
    suspend fun getChannelIdsForProvider(providerId: Long): List<String>

    @Query("DELETE FROM programs WHERE provider_id = :providerId AND channel_id IN (:channelIds)")
    suspend fun deleteForChannels(providerId: Long, channelIds: List<String>): Int

    /** The time range each of [channelIds] has programmes for. */
    @Query(
        "SELECT channel_id, MIN(start_time) AS start_time, MAX(end_time) AS end_time FROM programs " +
            "WHERE provider_id = :providerId AND channel_id IN (:channelIds) GROUP BY channel_id"
    )
    suspend fun getChannelSpans(providerId: Long, channelIds: List<String>): List<GuideChannelSpan>

    /** Deletes the channel's rows overlapping the range; rows entirely before or after it stay. */
    @Query(
        "DELETE FROM programs WHERE provider_id = :providerId AND channel_id = :channelId " +
            "AND end_time > :startTime AND start_time < :endTime"
    )
    suspend fun deleteForChannelOverlapping(providerId: Long, channelId: String, startTime: Long, endTime: Long): Int

    /** Moves the staged rows of [channelIds] from [sourceProviderId] to [targetProviderId]. */
    @Query(
        "UPDATE programs SET provider_id = :targetProviderId " +
            "WHERE provider_id = :sourceProviderId AND channel_id IN (:channelIds)"
    )
    suspend fun moveChannelsToProvider(sourceProviderId: Long, targetProviderId: Long, channelIds: List<String>): Int

    @Query("DELETE FROM programs WHERE provider_id = :providerId AND channel_id = :channelId")
    suspend fun deleteForChannel(providerId: Long, channelId: String)

    /** Deletes the channel's rows ending after [after] and no later than [upTo]; older history stays. */
    @Query(
        "DELETE FROM programs WHERE provider_id = :providerId AND channel_id = :channelId " +
            "AND end_time > :after AND end_time <= :upTo"
    )
    suspend fun deleteForChannelEndingWithin(providerId: Long, channelId: String, after: Long, upTo: Long)
}

data class FavoriteGroupConstraint(
    @ColumnInfo(name = "provider_id") val providerId: Long,
    @ColumnInfo(name = "content_type") val contentType: String
)

@Dao
abstract class FavoriteDao {
    @Query("SELECT * FROM favorites WHERE provider_id = :providerId AND content_type = :contentType AND ((:groupId IS NULL AND group_id IS NULL) OR group_id = :groupId) ORDER BY position ASC, id ASC")
    abstract suspend fun getPartitionSnapshot(providerId: Long, contentType: String, groupId: Long?): List<FavoriteEntity>

    @Query("SELECT * FROM favorites WHERE provider_id = :providerId AND group_id IS NULL ORDER BY position ASC")
    abstract fun getAllGlobal(providerId: Long): Flow<List<FavoriteEntity>>

    @Query("SELECT * FROM favorites WHERE provider_id IN (:providerIds) AND group_id IS NULL ORDER BY provider_id ASC, position ASC")
    abstract fun getAllGlobalByProviders(providerIds: List<Long>): Flow<List<FavoriteEntity>>

    @Query("SELECT * FROM favorites WHERE provider_id = :providerId AND content_type = :contentType AND group_id IS NULL ORDER BY position ASC")
    abstract fun getGlobalByType(providerId: Long, contentType: String): Flow<List<FavoriteEntity>>

    @Query("SELECT * FROM favorites WHERE provider_id IN (:providerIds) AND content_type = :contentType AND group_id IS NULL ORDER BY provider_id ASC, position ASC")
    abstract fun getGlobalByTypeForProviders(providerIds: List<Long>, contentType: String): Flow<List<FavoriteEntity>>

    @Query("SELECT * FROM favorites WHERE provider_id = :providerId AND content_type = :contentType ORDER BY position ASC")
    abstract fun getAllByType(providerId: Long, contentType: String): Flow<List<FavoriteEntity>>

    @Query("SELECT * FROM favorites WHERE provider_id IN (:providerIds) AND content_type = :contentType ORDER BY provider_id ASC, position ASC")
    abstract fun getAllByTypeForProviders(providerIds: List<Long>, contentType: String): Flow<List<FavoriteEntity>>

    @Query(
        """
        SELECT f.*
        FROM favorites AS f
        INNER JOIN virtual_groups AS g
            ON g.id = f.group_id
           AND g.provider_id = f.provider_id
           AND g.content_type = f.content_type
        WHERE g.id = :groupId
        ORDER BY f.position ASC
        """
    )
    abstract fun getByGroup(groupId: Long): Flow<List<FavoriteEntity>>

    @Query("SELECT * FROM favorites WHERE provider_id = :providerId AND content_id = :contentId AND content_type = :contentType AND (:groupId IS NULL AND group_id IS NULL OR group_id = :groupId) LIMIT 1")
    abstract suspend fun get(providerId: Long, contentId: Long, contentType: String, groupId: Long?): FavoriteEntity?

    @Query("SELECT COUNT(*) FROM favorites WHERE provider_id = :providerId AND group_id IS NULL AND content_type = :contentType")
    abstract fun getGlobalFavoriteCount(providerId: Long, contentType: String): Flow<Int>

    @Query("SELECT group_id as category_id, COUNT(*) as item_count FROM favorites WHERE provider_id = :providerId AND group_id IS NOT NULL AND content_type = :contentType GROUP BY group_id")
    abstract fun getGroupFavoriteCounts(providerId: Long, contentType: String): Flow<List<CategoryCount>>

    @Query("SELECT group_id as category_id, COUNT(*) as item_count FROM favorites WHERE provider_id IN (:providerIds) AND group_id IS NOT NULL AND content_type = :contentType GROUP BY group_id")
    abstract fun getGroupFavoriteCountsForProviders(providerIds: List<Long>, contentType: String): Flow<List<CategoryCount>>

    @Query("SELECT group_id FROM favorites WHERE provider_id = :providerId AND content_id = :contentId AND content_type = :contentType AND group_id IS NOT NULL")
    abstract suspend fun getGroupMemberships(providerId: Long, contentId: Long, contentType: String): List<Long>

    @Query("SELECT MAX(position) FROM favorites WHERE provider_id = :providerId AND (:groupId IS NULL AND group_id IS NULL OR group_id = :groupId)")
    abstract suspend fun getMaxPosition(providerId: Long, groupId: Long?): Int?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    protected abstract suspend fun insertDirect(favorite: FavoriteEntity)

    @Update
    protected abstract suspend fun updateAllDirect(favorites: List<FavoriteEntity>)

    /** Copies the stable key and hints of the bound catalog row; keeps stored values for an orphan. */
    @Query(UserContentKeySql.REFRESH_FAVORITE_KEYS)
    abstract suspend fun refreshRemoteKeys(providerId: Long, contentId: Long, contentType: String)

    /**
     * Full-row update that keeps the stored identity columns: callers pass entities rebuilt from
     * the domain model, which carries neither the parent key, the match hints nor `catalog_missing_since`.
     */
    @Transaction
    open suspend fun updateAll(favorites: List<FavoriteEntity>) {
        updateAllDirect(favorites.map { favorite -> getById(favorite.id)?.let(favorite::keepingIdentityOf) ?: favorite })
    }

    @Query("DELETE FROM favorites WHERE provider_id = :providerId AND content_id = :contentId AND content_type = :contentType AND (:groupId IS NULL AND group_id IS NULL OR group_id = :groupId)")
    abstract suspend fun delete(providerId: Long, contentId: Long, contentType: String, groupId: Long?)

    @Query("SELECT COUNT(*) FROM favorites WHERE provider_id = :providerId AND content_id = :contentId AND content_type = :contentType")
    abstract suspend fun countByContent(providerId: Long, contentId: Long, contentType: String): Int

    @Query("SELECT COUNT(*) FROM favorites WHERE provider_id = :providerId AND content_id = :contentId AND content_type = :contentType AND group_key = 0")
    abstract suspend fun countGlobalByContent(providerId: Long, contentId: Long, contentType: String): Int

    @Query("DELETE FROM favorites WHERE provider_id = :providerId AND content_id = :contentId AND content_type = :contentType")
    abstract suspend fun deleteByContent(providerId: Long, contentId: Long, contentType: String)

    @Query("DELETE FROM favorites WHERE provider_id = :providerId AND content_type = :contentType")
    abstract suspend fun deleteByProviderAndType(providerId: Long, contentType: String)

    @Query("DELETE FROM favorites WHERE provider_id = :providerId AND content_type = :contentType AND group_id IS NULL")
    abstract suspend fun deleteGlobalByProviderAndType(providerId: Long, contentType: String)

    /** Group members must be removed explicitly: deleting the group only nulls `group_id`, not `group_key`. */
    @Query("DELETE FROM favorites WHERE provider_id = :providerId AND content_type = :contentType AND group_id IS NOT NULL")
    abstract suspend fun deleteGroupedByProviderAndType(providerId: Long, contentType: String)

    /**
     * [migrateContent] folds every row of a content item into the global partition (`group_key = 0`).
     * Delete the rows that would collide there first: grouped rows when a global row exists, otherwise
     * every grouped row except the oldest one.
     */
    @Query(
        """
        DELETE FROM favorites
        WHERE provider_id = :providerId AND content_id = :contentId AND content_type = :contentType
          AND group_key != 0
          AND (
            EXISTS (
                SELECT 1 FROM favorites AS g
                WHERE g.provider_id = :providerId AND g.content_id = :contentId
                  AND g.content_type = :contentType AND g.group_key = 0
            )
            OR id != (
                SELECT MIN(m.id) FROM favorites AS m
                WHERE m.provider_id = :providerId AND m.content_id = :contentId
                  AND m.content_type = :contentType AND m.group_key != 0
            )
          )
        """
    )
    abstract suspend fun deleteRowsCollidingOnContentMigration(providerId: Long, contentId: Long, contentType: String)

    @Query(
        "UPDATE favorites SET content_id = :newContentId, content_type = :newContentType, " +
            "group_id = NULL, group_key = 0, remote_content_id = NULL, parent_remote_content_id = NULL, " +
            "match_title = NULL, match_url = NULL WHERE provider_id = :providerId " +
            "AND content_id = :oldContentId AND content_type = :oldContentType"
    )
    protected abstract suspend fun migrateContentDirect(
        providerId: Long,
        oldContentId: Long,
        oldContentType: String,
        newContentId: Long,
        newContentType: String
    )

    /** Re-points the rows at the reclassified item and re-keys them from it. */
    @Transaction
    open suspend fun migrateContent(
        providerId: Long,
        oldContentId: Long,
        oldContentType: String,
        newContentId: Long,
        newContentType: String
    ) {
        migrateContentDirect(providerId, oldContentId, oldContentType, newContentId, newContentType)
        refreshRemoteKeys(providerId, newContentId, newContentType)
    }

    @Query("SELECT * FROM favorites WHERE id = :favoriteId LIMIT 1")
    protected abstract suspend fun getById(favoriteId: Long): FavoriteEntity?

    @Query("SELECT provider_id, content_type FROM virtual_groups WHERE id = :groupId LIMIT 1")
    protected abstract suspend fun getGroupConstraint(groupId: Long): FavoriteGroupConstraint?

    @Query("UPDATE favorites SET group_id = :groupId, group_key = COALESCE(:groupId, 0) WHERE id = :favoriteId")
    protected abstract suspend fun updateGroupDirect(favoriteId: Long, groupId: Long?)

    @Transaction
    open suspend fun insert(favorite: FavoriteEntity) {
        validateGroupAssignment(
            providerId = favorite.providerId,
            contentType = favorite.contentType.name,
            groupId = favorite.groupId
        )
        // REPLACE deletes a conflicting row first: carry its identity over, then refresh it from
        // the catalog row (this covers every caller, restore included).
        val existing = get(favorite.providerId, favorite.contentId, favorite.contentType.name, favorite.groupId)
        insertDirect(existing?.let(favorite::keepingIdentityOf) ?: favorite)
        refreshRemoteKeys(favorite.providerId, favorite.contentId, favorite.contentType.name)
    }

    @Transaction
    open suspend fun updateGroup(favoriteId: Long, groupId: Long?) {
        if (groupId == null) {
            updateGroupDirect(favoriteId, null)
            return
        }

        val favorite = getById(favoriteId)
            ?: throw IllegalArgumentException("Favorite $favoriteId does not exist")

        validateGroupAssignment(
            providerId = favorite.providerId,
            contentType = favorite.contentType.name,
            groupId = groupId
        )
        updateGroupDirect(favoriteId, groupId)
    }

    private suspend fun validateGroupAssignment(providerId: Long, contentType: String, groupId: Long?) {
        val targetGroupId = groupId ?: return
        val group = getGroupConstraint(targetGroupId)
            ?: throw IllegalArgumentException("Favorite group $targetGroupId does not exist")

        require(group.providerId == providerId) {
            "Favorite group $targetGroupId belongs to provider ${group.providerId}, not $providerId"
        }
        require(group.contentType == contentType) {
            "Favorite group $targetGroupId accepts ${group.contentType}, not $contentType"
        }
    }
}

@Dao
interface VirtualGroupDao {
    @Query("SELECT * FROM virtual_groups WHERE provider_id = :providerId AND content_type = :contentType ORDER BY position ASC")
    fun getByType(providerId: Long, contentType: String): Flow<List<VirtualGroupEntity>>

    /** One-shot read that sees uncommitted writes of the surrounding transaction. */
    @Query("SELECT * FROM virtual_groups WHERE provider_id = :providerId AND content_type = :contentType ORDER BY position ASC")
    suspend fun getByTypeSync(providerId: Long, contentType: String): List<VirtualGroupEntity>

    @Query("SELECT * FROM virtual_groups WHERE provider_id IN (:providerIds) AND content_type = :contentType ORDER BY provider_id ASC, position ASC")
    fun getByTypeForProviders(providerIds: List<Long>, contentType: String): Flow<List<VirtualGroupEntity>>

    @Query("SELECT * FROM virtual_groups WHERE id = :id")
    suspend fun getById(id: Long): VirtualGroupEntity?

    @Query("SELECT MAX(position) FROM virtual_groups WHERE provider_id = :providerId AND content_type = :contentType")
    suspend fun getMaxPosition(providerId: Long, contentType: String): Int?

    // ABORT, not REPLACE: REPLACE would delete the old group and null favorites.group_id for its members.
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(group: VirtualGroupEntity): Long

    @Query("UPDATE virtual_groups SET name = :name WHERE id = :id")
    suspend fun rename(id: Long, name: String)

    @Query("UPDATE virtual_groups SET identity_key = :identityKey WHERE id = :id")
    suspend fun updateIdentityKey(id: Long, identityKey: String)

    @Query("DELETE FROM virtual_groups WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("DELETE FROM virtual_groups WHERE provider_id = :providerId AND content_type = :contentType")
    suspend fun deleteByProviderAndType(providerId: Long, contentType: String)
}

@Dao
@RewriteQueriesToDropUnusedColumns
interface PlaybackHistoryDao {
    /** Series of [seriesIds] with a series or episode entry stopped part way, as the library's In progress filter. */
    @Query(
        """
        SELECT h.content_id FROM playback_history h
        WHERE h.content_type = 'SERIES' AND h.content_id IN (:seriesIds) AND h.resume_position_ms > 0
          AND h.watched_status NOT IN ('COMPLETED_AUTO', 'COMPLETED_MANUAL')
          AND (h.total_duration_ms <= 0 OR h.resume_position_ms < CAST(h.total_duration_ms * 0.95 AS INTEGER))
        UNION
        SELECT e.series_id FROM episodes e
        JOIN playback_history h ON h.content_id = e.id AND h.content_type = 'SERIES_EPISODE' AND h.provider_id = e.provider_id
        WHERE e.series_id IN (:seriesIds) AND h.resume_position_ms > 0
          AND h.watched_status NOT IN ('COMPLETED_AUTO', 'COMPLETED_MANUAL')
          AND (h.total_duration_ms <= 0 OR h.resume_position_ms < CAST(h.total_duration_ms * 0.95 AS INTEGER))
        """
    )
    suspend fun getInProgressSeriesIds(seriesIds: List<Long>): List<Long>

    /** Series of [seriesIds] that have episodes and no unfinished one. */
    @Query(
        """
        SELECT e.series_id FROM episodes e
        WHERE e.series_id IN (:seriesIds)
        GROUP BY e.series_id
        HAVING COUNT(*) = SUM(CASE WHEN EXISTS (
            SELECT 1 FROM playback_history h
            WHERE h.content_id = e.id AND h.content_type = 'SERIES_EPISODE' AND h.provider_id = e.provider_id
              AND (h.watched_status IN ('COMPLETED_AUTO', 'COMPLETED_MANUAL')
                OR (h.total_duration_ms > 0 AND h.resume_position_ms >= CAST(h.total_duration_ms * 0.95 AS INTEGER)))
        ) THEN 1 ELSE 0 END)
        """
    )
    suspend fun getFullyWatchedSeriesIds(seriesIds: List<Long>): List<Long>

    @Query(
        """
        SELECT content_id FROM playback_history
        WHERE content_type = 'MOVIE'
          AND (watched_status IN ('COMPLETED_AUTO', 'COMPLETED_MANUAL')
            OR (total_duration_ms > 0 AND resume_position_ms >= CAST(total_duration_ms * 0.95 AS INTEGER)))
        """
    )
    fun observeWatchedMovieIds(): Flow<List<Long>>

    /** Every series by the rule of [getFullyWatchedSeriesIds]. Only series with history are counted. */
    @Query(
        """
        SELECT e.series_id FROM episodes e
        WHERE e.series_id IN (
            SELECT started.series_id FROM playback_history played
            JOIN episodes started ON started.id = played.content_id AND started.provider_id = played.provider_id
            WHERE played.content_type = 'SERIES_EPISODE'
        )
        GROUP BY e.series_id
        HAVING COUNT(*) = SUM(CASE WHEN EXISTS (
            SELECT 1 FROM playback_history h
            WHERE h.content_id = e.id AND h.content_type = 'SERIES_EPISODE' AND h.provider_id = e.provider_id
              AND (h.watched_status IN ('COMPLETED_AUTO', 'COMPLETED_MANUAL')
                OR (h.total_duration_ms > 0 AND h.resume_position_ms >= CAST(h.total_duration_ms * 0.95 AS INTEGER)))
        ) THEN 1 ELSE 0 END)
        """
    )
    fun observeFullyWatchedSeriesIds(): Flow<List<Long>>

    // The recent lists (Continue Watching, recent history) hide orphans: rows whose catalog item
    // is gone stay stored for the binder's grace period but cannot be opened. An episode stays
    // visible while its series exists, since the series page reloads the episode list.
    @Query("SELECT * FROM playback_history WHERE ${UserContentBindingSql.HISTORY_RESOLVABLE} ORDER BY last_watched_at DESC, content_id DESC, content_type DESC, provider_id DESC LIMIT :limit")
    fun getRecentlyWatched(limit: Int = 100): Flow<List<PlaybackHistoryLiteEntity>>

    @Query("SELECT * FROM playback_history WHERE ${UserContentBindingSql.HISTORY_RESOLVABLE} ORDER BY last_watched_at DESC, content_id DESC, content_type DESC, provider_id DESC LIMIT :limit OFFSET :offset")
    fun getRecentlyWatchedPage(limit: Int, offset: Int): Flow<List<PlaybackHistoryLiteEntity>>

    @Query("SELECT * FROM playback_history WHERE provider_id = :providerId AND ${UserContentBindingSql.HISTORY_RESOLVABLE} ORDER BY last_watched_at DESC LIMIT :limit")
    fun getRecentlyWatchedByProvider(providerId: Long, limit: Int = 100): Flow<List<PlaybackHistoryLiteEntity>>

    @Query("SELECT * FROM playback_history WHERE provider_id = :providerId AND content_type = 'LIVE' AND ${UserContentBindingSql.HISTORY_RESOLVABLE} ORDER BY last_watched_at DESC LIMIT :limit")
    fun getRecentlyWatchedLiveByProvider(providerId: Long, limit: Int): Flow<List<PlaybackHistoryLiteEntity>>

    @Query("SELECT * FROM playback_history WHERE provider_id IN (:providerIds) AND ${UserContentBindingSql.HISTORY_RESOLVABLE} ORDER BY last_watched_at DESC LIMIT :limit")
    fun getRecentlyWatchedByProviders(providerIds: Set<Long>, limit: Int = 100): Flow<List<PlaybackHistoryLiteEntity>>

    // Continue-watching prefilter: no LIVE rows and no clearly finished movie (>= 96%, slightly looser
    // than the 95% completion rule so the exact check stays in the use case). Finished episodes stay:
    // the use case needs a series' latest episode, finished or not, so an older unfinished one can't
    // take the series' card.
    @Query("SELECT * FROM playback_history WHERE provider_id IN (:providerIds) AND content_type != 'LIVE' AND NOT (content_type = 'MOVIE' AND resume_position_ms > 0 AND total_duration_ms > 0 AND resume_position_ms * 100 >= total_duration_ms * 96) AND ${UserContentBindingSql.HISTORY_RESOLVABLE} ORDER BY last_watched_at DESC, content_id DESC, content_type DESC, provider_id DESC LIMIT :limit")
    fun getContinueWatchingCandidates(providerIds: Set<Long>, limit: Int): Flow<List<PlaybackHistoryLiteEntity>>

    @Query("SELECT * FROM playback_history WHERE provider_id = :providerId ORDER BY last_watched_at DESC")
    fun getByProvider(providerId: Long): Flow<List<PlaybackHistoryLiteEntity>>

    @Query("SELECT * FROM playback_history ORDER BY last_watched_at DESC")
    suspend fun getAllSync(): List<PlaybackHistoryEntity>

    /** Movie and episode rows that carry a provider key, newest first: what watch progress sync shares. */
    @Query(
        "SELECT * FROM playback_history WHERE content_type IN ('MOVIE', 'SERIES_EPISODE') " +
            "AND remote_content_id IS NOT NULL AND remote_content_id != '' " +
            "ORDER BY last_watched_at DESC, id DESC LIMIT :limit"
    )
    suspend fun getSyncable(limit: Int): List<PlaybackHistoryEntity>

    /** As [getSyncable], for titles stopped part way only. */
    @Query(
        "SELECT * FROM playback_history WHERE content_type IN ('MOVIE', 'SERIES_EPISODE') " +
            "AND remote_content_id IS NOT NULL AND remote_content_id != '' " +
            "AND watched_status = 'IN_PROGRESS' AND resume_position_ms > 0 " +
            "ORDER BY last_watched_at DESC, id DESC LIMIT :limit"
    )
    suspend fun getSyncableUnfinished(limit: Int): List<PlaybackHistoryEntity>

    @Query("SELECT * FROM playback_history WHERE content_id = :contentId AND content_type = :contentType AND provider_id = :providerId")
    suspend fun get(contentId: Long, contentType: String, providerId: Long): PlaybackHistoryEntity?

    @Query(
        """
        SELECT ph.* FROM playback_history ph
        JOIN movies current_movie
          ON current_movie.id = :contentId
         AND current_movie.provider_id = :providerId
        JOIN tmdb_identity identity
          ON identity.tmdb_id = current_movie.tmdb_id
         AND identity.content_type = 'MOVIE'
        JOIN movies candidate_movie
          ON candidate_movie.tmdb_id = identity.tmdb_id
        WHERE current_movie.tmdb_id IS NOT NULL
          AND ph.content_type = 'MOVIE'
          AND ph.provider_id = candidate_movie.provider_id
          AND ph.content_id = candidate_movie.id
        ORDER BY ph.last_watched_at DESC
        LIMIT 1
        """
    )
    suspend fun getLatestMovieHistoryBySharedTmdb(contentId: Long, providerId: Long): PlaybackHistoryEntity?

    @Query(
        """
        SELECT ph.* FROM playback_history ph
        JOIN series current_series
          ON current_series.id = :seriesId
         AND current_series.provider_id = :providerId
        JOIN tmdb_identity identity
          ON identity.tmdb_id = current_series.tmdb_id
         AND identity.content_type = 'SERIES'
        JOIN series candidate_series
          ON candidate_series.tmdb_id = identity.tmdb_id
        WHERE current_series.tmdb_id IS NOT NULL
          AND (
              (ph.content_type = 'SERIES' AND ph.content_id = candidate_series.id)
              OR (
                  ph.content_type = 'SERIES_EPISODE'
                  AND ph.series_id = candidate_series.id
              )
          )
          AND ph.provider_id = candidate_series.provider_id
        ORDER BY ph.last_watched_at DESC
        LIMIT 1
        """
    )
    suspend fun getLatestSeriesHistoryBySharedTmdb(seriesId: Long, providerId: Long): PlaybackHistoryEntity?

    @Query(
        """
        SELECT * FROM playback_history
        WHERE content_type = 'SERIES_EPISODE'
          AND provider_id = :providerId
          AND series_id = :seriesId
          AND season_number = :seasonNumber
          AND episode_number = :episodeNumber
        ORDER BY last_watched_at DESC
        LIMIT 1
        """
    )
    suspend fun getLatestEpisodeHistoryByCoordinates(
        providerId: Long,
        seriesId: Long,
        seasonNumber: Int,
        episodeNumber: Int
    ): PlaybackHistoryEntity?

    @Query(
        """
        SELECT * FROM playback_history
        WHERE content_type = 'SERIES_EPISODE'
          AND provider_id = :providerId
          AND (series_id IS NULL OR series_id IN (:seriesIds))
        """
    )
    suspend fun getEpisodeHistoryForSeriesIds(providerId: Long, seriesIds: List<Long>): List<PlaybackHistoryEntity>

    /** Raw REPLACE; use [insertOrUpdate], which keeps the stored identity and refreshes it. */
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertOrUpdateReplacing(history: PlaybackHistoryEntity)

    /** Copies the stable key of the bound catalog row; keeps stored values for an orphan. */
    @Query(UserContentKeySql.REFRESH_HISTORY_KEYS)
    suspend fun refreshRemoteKeys(contentId: Long, contentType: String, providerId: Long)

    /**
     * REPLACE deletes the old row, so null identity columns of [history] (a progress save built
     * from the player, not from the stored row) would wipe the stored key. Keep the stored values
     * for those, then refresh from the catalog row while it exists.
     */
    @Transaction
    suspend fun insertOrUpdate(history: PlaybackHistoryEntity) {
        val existing = get(history.contentId, history.contentType.name, history.providerId)
        insertOrUpdateReplacing(existing?.let(history::keepingIdentityOf) ?: history)
        refreshRemoteKeys(history.contentId, history.contentType.name, history.providerId)
    }

    @Query("DELETE FROM playback_history WHERE content_id = :contentId AND content_type = :contentType AND provider_id = :providerId")
    suspend fun delete(contentId: Long, contentType: String, providerId: Long)

    @Query(
        "UPDATE playback_history SET content_id = :newContentId, content_type = :newContentType, " +
            "series_id = :newSeriesId, season_number = :seasonNumber, episode_number = :episodeNumber, " +
            "remote_content_id = NULL, parent_remote_content_id = NULL " +
            "WHERE content_id = :oldContentId AND content_type = :oldContentType AND provider_id = :providerId"
    )
    suspend fun migrateContentDirect(
        oldContentId: Long,
        oldContentType: String,
        newContentId: Long,
        newContentType: String,
        providerId: Long,
        newSeriesId: Long?,
        seasonNumber: Int?,
        episodeNumber: Int?
    )

    /** Re-points the row at the reclassified item and re-keys it from that item. */
    @Transaction
    suspend fun migrateContent(
        oldContentId: Long,
        oldContentType: String,
        newContentId: Long,
        newContentType: String,
        providerId: Long,
        newSeriesId: Long? = null,
        seasonNumber: Int? = null,
        episodeNumber: Int? = null
    ) {
        migrateContentDirect(
            oldContentId, oldContentType, newContentId, newContentType, providerId,
            newSeriesId, seasonNumber, episodeNumber
        )
        refreshRemoteKeys(newContentId, newContentType, providerId)
    }

    @Query("DELETE FROM playback_history")
    suspend fun deleteAll()

    @Query("DELETE FROM playback_history WHERE provider_id = :providerId")
    suspend fun deleteByProvider(providerId: Long)

    @Query("DELETE FROM playback_history WHERE provider_id = :providerId AND content_type = :contentType")
    suspend fun deleteByProviderAndType(providerId: Long, contentType: String)
}

@Dao
interface PlaybackHistoryRemovalDao {
    /** Replaces an older record of the same removal (the unique key is provider, type, item, parent). */
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(removal: PlaybackHistoryRemovalEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(removals: List<PlaybackHistoryRemovalEntity>)

    /** Time of the removal already recorded for this title, or null. [parentRemoteContentId] is "" without a parent. */
    @Query(
        "SELECT removed_at FROM playback_history_removals WHERE provider_id = :providerId " +
            "AND content_type = :contentType AND remote_content_id = :remoteContentId " +
            "AND parent_remote_content_id = :parentRemoteContentId LIMIT 1"
    )
    suspend fun removedAt(
        providerId: Long,
        contentType: String,
        remoteContentId: String,
        parentRemoteContentId: String
    ): Long?

    @Query("SELECT * FROM playback_history_removals WHERE removed_at >= :sinceMs ORDER BY removed_at DESC, id DESC")
    suspend fun getSince(sinceMs: Long): List<PlaybackHistoryRemovalEntity>

    @Query("DELETE FROM playback_history_removals WHERE removed_at < :beforeMs")
    suspend fun pruneBefore(beforeMs: Long)
}

@Dao
interface SearchHistoryDao {
    @Query("SELECT * FROM search_history ORDER BY used_at DESC")
    suspend fun getAllSync(): List<SearchHistoryEntity>

    @Query("SELECT * FROM search_history WHERE query = :query AND content_scope = :contentScope AND provider_id = :providerId LIMIT 1")
    suspend fun get(query: String, contentScope: String, providerId: Long): SearchHistoryEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: SearchHistoryEntity): Long

    @Query(
        """
        SELECT * FROM search_history
        WHERE content_scope = :contentScope
          AND provider_id = :providerId
        ORDER BY used_at DESC
        LIMIT :limit
        """
    )
    fun observeRecent(contentScope: String, providerId: Long, limit: Int): Flow<List<SearchHistoryEntity>>

    @Query(
        """
        SELECT * FROM search_history
        WHERE content_scope IN (:contentScopes)
          AND provider_id = :providerId
        ORDER BY used_at DESC
        LIMIT :limit
        """
    )
    fun observeRecentInScopes(contentScopes: List<String>, providerId: Long, limit: Int): Flow<List<SearchHistoryEntity>>

    @Query("DELETE FROM search_history WHERE content_scope IN (:contentScopes) AND provider_id = :providerId")
    suspend fun deleteByScopes(contentScopes: List<String>, providerId: Long)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIgnore(entity: SearchHistoryEntity): Long

    @Query(
        """
        UPDATE search_history
        SET used_at = :usedAt,
            use_count = use_count + 1
        WHERE query = :query
          AND content_scope = :contentScope
          AND provider_id = :providerId
        """
    )
    suspend fun incrementUseCount(query: String, contentScope: String, providerId: Long, usedAt: Long): Int

    @Transaction
    suspend fun record(query: String, contentScope: String, providerId: Long, usedAt: Long) {
        val updated = incrementUseCount(query, contentScope, providerId, usedAt)
        if (updated > 0) return

        val inserted = insertIgnore(
            SearchHistoryEntity(
                query = query,
                contentScope = contentScope,
                providerId = providerId,
                usedAt = usedAt,
                useCount = 1
            )
        )
        if (inserted == -1L) {
            incrementUseCount(query, contentScope, providerId, usedAt)
        }
    }

    @Query("DELETE FROM search_history WHERE content_scope = :contentScope AND provider_id = :providerId")
    suspend fun deleteByScope(contentScope: String, providerId: Long)

    @Query("DELETE FROM search_history WHERE provider_id = :providerId")
    suspend fun deleteByProvider(providerId: Long)

    @Query("DELETE FROM search_history WHERE used_at < :minUsedAt")
    suspend fun pruneOlderThan(minUsedAt: Long)

    @Query("DELETE FROM search_history")
    suspend fun deleteAll()
}

@Dao
interface SyncMetadataDao {
    @Query("SELECT * FROM sync_metadata WHERE provider_id = :providerId")
    fun get(providerId: Long): Flow<SyncMetadataEntity?>

    @Query("SELECT * FROM sync_metadata WHERE provider_id = :providerId")
    suspend fun getSync(providerId: Long): SyncMetadataEntity?

    /**
     * Writes [metadata] but keeps the stored `m3u_identity_version`: the domain model does not carry
     * it, so a REPLACE from `SyncMetadata.toEntity()` would otherwise reset a re-keyed provider to 1
     * and re-run the M3U re-key on every sync. Only M3uIdentityRekeyer moves the version.
     */
    @Transaction
    suspend fun insertOrUpdate(metadata: SyncMetadataEntity) {
        val storedVersion = getStoredM3uIdentityVersion(metadata.providerId)
        replace(if (storedVersion != null) metadata.copy(m3uIdentityVersion = storedVersion) else metadata)
    }

    @Query("SELECT m3u_identity_version FROM sync_metadata WHERE provider_id = :providerId")
    suspend fun getStoredM3uIdentityVersion(providerId: Long): Int?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun replace(metadata: SyncMetadataEntity)

    @Query("DELETE FROM sync_metadata WHERE provider_id = :providerId")
    suspend fun delete(providerId: Long)
}

@Dao
interface MovieCategoryHydrationDao {
    @Query("SELECT * FROM movie_category_hydration WHERE provider_id = :providerId AND category_id = :categoryId")
    suspend fun get(providerId: Long, categoryId: Long): MovieCategoryHydrationEntity?

    @Query("SELECT * FROM movie_category_hydration WHERE provider_id = :providerId AND category_id = :categoryId")
    fun observe(providerId: Long, categoryId: Long): Flow<MovieCategoryHydrationEntity?>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(metadata: MovieCategoryHydrationEntity)

    @Query("DELETE FROM movie_category_hydration WHERE provider_id = :providerId AND category_id = :categoryId")
    suspend fun delete(providerId: Long, categoryId: Long)

    @Query("DELETE FROM movie_category_hydration WHERE provider_id = :providerId")
    suspend fun deleteByProvider(providerId: Long)
}

@Dao
interface SeriesCategoryHydrationDao {
    @Query("SELECT * FROM series_category_hydration WHERE provider_id = :providerId AND category_id = :categoryId")
    suspend fun get(providerId: Long, categoryId: Long): SeriesCategoryHydrationEntity?

    @Query("SELECT * FROM series_category_hydration WHERE provider_id = :providerId AND category_id = :categoryId")
    fun observe(providerId: Long, categoryId: Long): Flow<SeriesCategoryHydrationEntity?>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(metadata: SeriesCategoryHydrationEntity)

    @Query("DELETE FROM series_category_hydration WHERE provider_id = :providerId AND category_id = :categoryId")
    suspend fun delete(providerId: Long, categoryId: Long)

    @Query("DELETE FROM series_category_hydration WHERE provider_id = :providerId")
    suspend fun deleteByProvider(providerId: Long)
}

@Dao
interface VodCategoryHydrationDao {
    @Query("SELECT * FROM vod_category_hydration WHERE provider_id = :providerId AND category_id = :categoryId")
    suspend fun get(providerId: Long, categoryId: Long): VodCategoryHydrationEntity?

    @Query("SELECT * FROM vod_category_hydration WHERE provider_id = :providerId AND category_id = :categoryId")
    fun observe(providerId: Long, categoryId: Long): Flow<VodCategoryHydrationEntity?>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(metadata: VodCategoryHydrationEntity)

    @Query("DELETE FROM vod_category_hydration WHERE provider_id = :providerId")
    suspend fun deleteByProvider(providerId: Long)
}

@Dao
abstract class VodCatalogEntryDao {
    @Query("SELECT * FROM vod_catalog_entries WHERE provider_id = :providerId AND category_id = :categoryId ORDER BY raw_page ASC, raw_index ASC")
    abstract fun observeByCategory(providerId: Long, categoryId: Long): Flow<List<VodCatalogEntryEntity>>

    @Query("SELECT COUNT(*) FROM vod_catalog_entries WHERE provider_id = :providerId AND category_id = :categoryId")
    abstract suspend fun countByCategory(providerId: Long, categoryId: Long): Int

    @Query("DELETE FROM vod_catalog_entries WHERE provider_id = :providerId AND category_id = :categoryId AND raw_page = :page")
    abstract suspend fun deletePage(providerId: Long, categoryId: Long, page: Int)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract suspend fun insertAll(entries: List<VodCatalogEntryEntity>)

    @Transaction
    open suspend fun replacePage(providerId: Long, categoryId: Long, page: Int, entries: List<VodCatalogEntryEntity>) {
        deletePage(providerId, categoryId, page)
        if (entries.isNotEmpty()) insertAll(entries)
    }

    @Query("DELETE FROM vod_catalog_entries WHERE provider_id = :providerId AND category_id = :categoryId")
    abstract suspend fun deleteByCategory(providerId: Long, categoryId: Long)

    @Query("DELETE FROM vod_catalog_entries WHERE provider_id = :providerId")
    abstract suspend fun deleteByProvider(providerId: Long)
}

// ── EPG Source DAOs ────────────────────────────────────────────────

@Dao
interface EpgSourceDao {
    @Query("SELECT * FROM epg_sources WHERE id > 0 ORDER BY priority ASC, name ASC")
    fun getAll(): Flow<List<EpgSourceEntity>>

    @Query("SELECT * FROM epg_sources WHERE id > 0 ORDER BY priority ASC, name ASC")
    suspend fun getAllSync(): List<EpgSourceEntity>

    @Query("SELECT * FROM epg_sources WHERE id = :id")
    suspend fun getById(id: Long): EpgSourceEntity?

    @Query("SELECT * FROM epg_sources WHERE url = :url LIMIT 1")
    suspend fun getByUrl(url: String): EpgSourceEntity?

    @Query("SELECT * FROM epg_sources WHERE id > 0 AND enabled = 1 ORDER BY priority ASC, name ASC")
    suspend fun getEnabled(): List<EpgSourceEntity>

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(source: EpgSourceEntity): Long

    @Update
    suspend fun update(source: EpgSourceEntity)

    @Query("DELETE FROM epg_sources WHERE id = :id")
    suspend fun delete(id: Long)

    /** Ids of every source row, including negative staging ids. */
    @Query("SELECT id FROM epg_sources")
    suspend fun getAllIdsIncludingStaging(): List<Long>

    /** Leftover staging sources (negative ids) from a refresh that never finished. */
    @Query("SELECT id FROM epg_sources WHERE id < 0")
    suspend fun getStagingSourceIds(): List<Long>

    /**
     * PLAYLIST-origin sources created before [createdBefore] that no provider is assigned to and no
     * hand-picked match, in use or set aside, points at.
     */
    @Query("""
        SELECT id FROM epg_sources
        WHERE id > 0 AND origin = 'PLAYLIST' AND created_at < :createdBefore
          AND id NOT IN (SELECT epg_source_id FROM provider_epg_sources)
          AND NOT EXISTS (
              SELECT 1 FROM channel_epg_mappings m
              WHERE (m.is_manual_override = 1 AND m.epg_source_id = epg_sources.id)
                 OR (m.is_manual_override = 0 AND m.source LIKE 'pin:' || epg_sources.id || ':%')
          )
    """)
    suspend fun getUnreferencedPlaylistSourceIds(createdBefore: Long): List<Long>

    @Query("""
        SELECT COUNT(*) FROM epg_sources
        WHERE id = :id AND origin = 'PLAYLIST' AND created_at < :createdBefore
          AND id NOT IN (SELECT epg_source_id FROM provider_epg_sources)
          AND NOT EXISTS (
              SELECT 1 FROM channel_epg_mappings m
              WHERE (m.is_manual_override = 1 AND m.epg_source_id = epg_sources.id)
                 OR (m.is_manual_override = 0 AND m.source LIKE 'pin:' || epg_sources.id || ':%')
          )
    """)
    suspend fun countUnreferencedPlaylistSource(id: Long, createdBefore: Long): Int

    @Query("UPDATE epg_sources SET enabled = :enabled, updated_at = :now WHERE id = :id")
    suspend fun setEnabled(id: Long, enabled: Boolean, now: Long = System.currentTimeMillis())

    @Query("UPDATE epg_sources SET last_refresh_at = :at, last_error = :error, updated_at = :at WHERE id = :id")
    suspend fun updateRefreshStatus(id: Long, at: Long, error: String?)

    @Query("UPDATE epg_sources SET last_error = :error, updated_at = :at WHERE id = :id")
    suspend fun updateRefreshError(id: Long, error: String?, at: Long = System.currentTimeMillis())

    @Query("UPDATE epg_sources SET last_refresh_at = :at, last_success_at = :at, last_error = NULL, updated_at = :at WHERE id = :id")
    suspend fun updateRefreshSuccess(id: Long, at: Long)

    @Query("UPDATE epg_sources SET etag = :etag, last_modified_header = :lastModified WHERE id = :id")
    suspend fun updateConditionalHeaders(id: Long, etag: String?, lastModified: String?)
}

@Dao
abstract class ProviderEpgSourceDao {
    @Query("""
        SELECT pes.*, es.name AS epg_source_name, es.url AS epg_source_url, es.origin AS epg_source_origin
        FROM provider_epg_sources pes
        JOIN epg_sources es ON es.id = pes.epg_source_id
        WHERE pes.provider_id = :providerId
        ORDER BY pes.priority ASC
    """)
    abstract fun getForProvider(providerId: Long): Flow<List<ProviderEpgSourceWithDetails>>

    @Query("""
        SELECT pes.*
        FROM provider_epg_sources pes
        JOIN epg_sources es ON es.id = pes.epg_source_id
        WHERE pes.provider_id = :providerId AND pes.enabled = 1 AND es.enabled = 1
        ORDER BY pes.priority ASC
    """)
    abstract suspend fun getEnabledForProviderSync(providerId: Long): List<ProviderEpgSourceEntity>

    @Query("""
        SELECT pes.*
        FROM provider_epg_sources pes
        WHERE pes.provider_id = :providerId
        ORDER BY pes.priority ASC
    """)
    abstract suspend fun getForProviderSync(providerId: Long): List<ProviderEpgSourceEntity>

    /** The provider's sources that came from a playlist header, without the one at [url]. */
    @Query("""
        SELECT es.id
        FROM provider_epg_sources pes
        JOIN epg_sources es ON es.id = pes.epg_source_id
        WHERE pes.provider_id = :providerId AND es.origin = 'PLAYLIST' AND es.url != :url
    """)
    abstract suspend fun getPlaylistSourceIdsExcept(providerId: Long, url: String): List<Long>

    @Query("SELECT DISTINCT provider_id FROM provider_epg_sources WHERE epg_source_id = :epgSourceId")
    abstract suspend fun getProviderIdsForSourceSync(epgSourceId: Long): List<Long>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract suspend fun insert(assignment: ProviderEpgSourceEntity): Long

    @Update
    abstract suspend fun update(assignment: ProviderEpgSourceEntity)

    @Query("DELETE FROM provider_epg_sources WHERE provider_id = :providerId AND epg_source_id = :epgSourceId")
    abstract suspend fun delete(providerId: Long, epgSourceId: Long)

    @Query("DELETE FROM provider_epg_sources WHERE provider_id = :providerId")
    abstract suspend fun deleteByProvider(providerId: Long)

    /** Atomically swaps the priority of two assignment rows within a single transaction. */
    @Transaction
    open suspend fun swapPriorities(
        entity1: ProviderEpgSourceEntity,
        entity2: ProviderEpgSourceEntity
    ) {
        update(entity1)
        update(entity2)
    }
}

data class ProviderEpgSourceWithDetails(
    val id: Long,
    @ColumnInfo(name = "provider_id") val providerId: Long,
    @ColumnInfo(name = "epg_source_id") val epgSourceId: Long,
    val priority: Int,
    val enabled: Boolean,
    @ColumnInfo(name = "epg_source_name") val epgSourceName: String,
    @ColumnInfo(name = "epg_source_url") val epgSourceUrl: String,
    @ColumnInfo(name = "epg_source_origin")
    val epgSourceOrigin: com.streamvault.domain.model.EpgSourceOrigin =
        com.streamvault.domain.model.EpgSourceOrigin.USER
)

@Dao
interface EpgChannelDao {
    @Query("SELECT * FROM epg_channels WHERE epg_source_id = :sourceId ORDER BY display_name ASC")
    suspend fun getBySource(sourceId: Long): List<EpgChannelEntity>

    @Query("""
        SELECT * FROM epg_channels
        WHERE epg_source_id = :sourceId
          AND (xmltv_channel_id GLOB :pattern
               OR display_name GLOB :pattern
               OR normalized_name GLOB :pattern
               OR (:foldedPattern IS NOT NULL
                   AND (xmltv_channel_id GLOB :foldedPattern
                        OR display_name GLOB :foldedPattern
                        OR normalized_name GLOB :foldedPattern)))
        ORDER BY display_name ASC
        LIMIT :limit
    """)
    suspend fun searchBySource(sourceId: Long, pattern: String, foldedPattern: String?, limit: Int): List<EpgChannelEntity>

    @Query("SELECT * FROM epg_channels WHERE epg_source_id = :sourceId AND xmltv_channel_id = :channelId LIMIT 1")
    suspend fun getBySourceAndChannelId(sourceId: Long, channelId: String): EpgChannelEntity?

    @Query("SELECT * FROM epg_channels WHERE epg_source_id IN (:sourceIds)")
    suspend fun getBySources(sourceIds: List<Long>): List<EpgChannelEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(channels: List<EpgChannelEntity>)

    @Query("DELETE FROM epg_channels WHERE epg_source_id = :sourceId")
    suspend fun deleteBySource(sourceId: Long)

    @Query("UPDATE epg_channels SET epg_source_id = :newSourceId WHERE epg_source_id = :oldSourceId")
    suspend fun moveToSource(oldSourceId: Long, newSourceId: Long)

    @Query("SELECT xmltv_channel_id FROM epg_channels WHERE epg_source_id = :sourceId")
    suspend fun getChannelIdsForSource(sourceId: Long): List<String>

    @Query("DELETE FROM epg_channels WHERE epg_source_id = :sourceId AND xmltv_channel_id IN (:channelIds)")
    suspend fun deleteForChannels(sourceId: Long, channelIds: List<String>): Int

    /** Moves the staged rows of [channelIds] from [oldSourceId] to [newSourceId]. */
    @Query(
        "UPDATE epg_channels SET epg_source_id = :newSourceId " +
            "WHERE epg_source_id = :oldSourceId AND xmltv_channel_id IN (:channelIds)"
    )
    suspend fun moveChannelsToSource(oldSourceId: Long, newSourceId: Long, channelIds: List<String>): Int

    /** Deletes at most [limit] rows of [sourceId]; callers loop so no single statement is huge. */
    @Query("DELETE FROM epg_channels WHERE id IN (SELECT id FROM epg_channels WHERE epg_source_id = :sourceId LIMIT :limit)")
    suspend fun deleteBySourceChunk(sourceId: Long, limit: Int): Int
}

data class GuideChannelSpan(
    @ColumnInfo(name = "channel_id") val channelId: String,
    @ColumnInfo(name = "start_time") val startTime: Long,
    @ColumnInfo(name = "end_time") val endTime: Long
)

@Dao
interface EpgProgrammeDao {
    @Query("""
        SELECT * FROM epg_programmes
        WHERE epg_source_id = :sourceId
          AND xmltv_channel_id = :channelId
          AND end_time > :startTime
          AND start_time < :endTime
        ORDER BY start_time ASC
    """)
    suspend fun getForChannel(sourceId: Long, channelId: String, startTime: Long, endTime: Long): List<EpgProgrammeEntity>

    @Query("""
        SELECT * FROM epg_programmes
        WHERE epg_source_id = :sourceId
          AND xmltv_channel_id IN (:channelIds)
          AND end_time > :startTime
          AND start_time < :endTime
        ORDER BY xmltv_channel_id ASC, start_time ASC
    """)
    suspend fun getForChannels(sourceId: Long, channelIds: List<String>, startTime: Long, endTime: Long): List<EpgProgrammeEntity>

    /**
     * External-guide programmes in the window whose title or description matches [queryPattern] or
     * [foldedPattern] (GLOB patterns, see guideTextPatterns), for channels of [providerId] that are mapped to an external source.
     * Each mapped channel is a range scan on the (source, channel, start) index.
     */
    @Query("""
        SELECT epg_programmes.*, channel_epg_mappings.provider_channel_id AS provider_channel_id
        FROM channel_epg_mappings
        JOIN epg_programmes
          ON epg_programmes.epg_source_id = channel_epg_mappings.epg_source_id
         AND epg_programmes.xmltv_channel_id = channel_epg_mappings.xmltv_channel_id
        WHERE channel_epg_mappings.provider_id = :providerId
          AND channel_epg_mappings.source_type = 'EXTERNAL'
          AND epg_programmes.end_time > :startTime
          AND epg_programmes.start_time < :endTime
          AND (
              epg_programmes.title GLOB :queryPattern
              OR epg_programmes.description GLOB :queryPattern
              OR (:foldedPattern IS NOT NULL
                  AND (epg_programmes.title GLOB :foldedPattern OR epg_programmes.description GLOB :foldedPattern))
          )
        ORDER BY epg_programmes.start_time ASC, channel_epg_mappings.provider_channel_id ASC
        LIMIT :limit
    """)
    suspend fun searchMappedProgrammes(
        providerId: Long,
        queryPattern: String,
        foldedPattern: String?,
        startTime: Long,
        endTime: Long,
        limit: Int
    ): List<EpgProgrammeSearchRow>

    /** [searchMappedProgrammes] limited to the given internal channel ids (a guide category). */
    @Query("""
        SELECT epg_programmes.*, channel_epg_mappings.provider_channel_id AS provider_channel_id
        FROM channel_epg_mappings
        JOIN epg_programmes
          ON epg_programmes.epg_source_id = channel_epg_mappings.epg_source_id
         AND epg_programmes.xmltv_channel_id = channel_epg_mappings.xmltv_channel_id
        WHERE channel_epg_mappings.provider_id = :providerId
          AND channel_epg_mappings.provider_channel_id IN (:channelIds)
          AND channel_epg_mappings.source_type = 'EXTERNAL'
          AND epg_programmes.end_time > :startTime
          AND epg_programmes.start_time < :endTime
          AND (
              epg_programmes.title GLOB :queryPattern
              OR epg_programmes.description GLOB :queryPattern
              OR (:foldedPattern IS NOT NULL
                  AND (epg_programmes.title GLOB :foldedPattern OR epg_programmes.description GLOB :foldedPattern))
          )
        ORDER BY epg_programmes.start_time ASC, channel_epg_mappings.provider_channel_id ASC
        LIMIT :limit
    """)
    suspend fun searchMappedProgrammesForChannels(
        providerId: Long,
        channelIds: List<Long>,
        queryPattern: String,
        foldedPattern: String?,
        startTime: Long,
        endTime: Long,
        limit: Int
    ): List<EpgProgrammeSearchRow>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(programmes: List<EpgProgrammeEntity>)

    @Query("DELETE FROM epg_programmes WHERE epg_source_id = :sourceId")
    suspend fun deleteBySource(sourceId: Long)

    @Query("UPDATE epg_programmes SET epg_source_id = :newSourceId WHERE epg_source_id = :oldSourceId")
    suspend fun moveToSource(oldSourceId: Long, newSourceId: Long)

    @Query("DELETE FROM epg_programmes WHERE end_time < :beforeTime")
    suspend fun deleteOld(beforeTime: Long): Int

    /** Deletes at most [limit] expired rows of [sourceId]; callers loop until it returns less than [limit]. */
    @Query(
        "DELETE FROM epg_programmes WHERE id IN (" +
            "SELECT id FROM epg_programmes WHERE epg_source_id = :sourceId AND end_time < :beforeTime LIMIT :limit)"
    )
    suspend fun deleteOldForSourceChunk(sourceId: Long, beforeTime: Long, limit: Int): Int

    /** Deletes at most [limit] rows of [sourceId]; callers loop so no single statement is huge. */
    @Query("DELETE FROM epg_programmes WHERE id IN (SELECT id FROM epg_programmes WHERE epg_source_id = :sourceId LIMIT :limit)")
    suspend fun deleteBySourceChunk(sourceId: Long, limit: Int): Int

    @Query("SELECT DISTINCT xmltv_channel_id FROM epg_programmes WHERE epg_source_id = :sourceId")
    suspend fun getChannelIdsForSource(sourceId: Long): List<String>

    @Query("DELETE FROM epg_programmes WHERE epg_source_id = :sourceId AND xmltv_channel_id IN (:channelIds)")
    suspend fun deleteForChannels(sourceId: Long, channelIds: List<String>): Int

    /** The time range each of [channelIds] has programmes for. */
    @Query(
        "SELECT xmltv_channel_id AS channel_id, MIN(start_time) AS start_time, MAX(end_time) AS end_time " +
            "FROM epg_programmes WHERE epg_source_id = :sourceId AND xmltv_channel_id IN (:channelIds) " +
            "GROUP BY xmltv_channel_id"
    )
    suspend fun getChannelSpans(sourceId: Long, channelIds: List<String>): List<GuideChannelSpan>

    /** Deletes the channel's rows overlapping the range; rows entirely before or after it stay. */
    @Query(
        "DELETE FROM epg_programmes WHERE epg_source_id = :sourceId AND xmltv_channel_id = :channelId " +
            "AND end_time > :startTime AND start_time < :endTime"
    )
    suspend fun deleteForChannelOverlapping(sourceId: Long, channelId: String, startTime: Long, endTime: Long): Int

    /** Moves the staged rows of [channelIds] from [oldSourceId] to [newSourceId]. */
    @Query(
        "UPDATE epg_programmes SET epg_source_id = :newSourceId " +
            "WHERE epg_source_id = :oldSourceId AND xmltv_channel_id IN (:channelIds)"
    )
    suspend fun moveChannelsToSource(oldSourceId: Long, newSourceId: Long, channelIds: List<String>): Int

    @Query("SELECT EXISTS(SELECT 1 FROM epg_programmes WHERE epg_source_id = :sourceId AND end_time > :now)")
    suspend fun hasProgrammesEndingAfter(sourceId: Long, now: Long): Boolean

    @Query("SELECT COUNT(*) FROM epg_programmes WHERE epg_source_id = :sourceId")
    suspend fun countBySource(sourceId: Long): Int

    @Query("""
        SELECT COUNT(*) FROM epg_programmes
        WHERE epg_source_id = :sourceId
          AND xmltv_channel_id = :channelId
          AND end_time > :now
    """)
    suspend fun countUpcomingForChannel(sourceId: Long, channelId: String, now: Long): Int
}

@Dao
abstract class ChannelEpgMappingDao {
    @Query(
        "SELECT provider_channel_id FROM channel_epg_mappings WHERE provider_id = :providerId AND xmltv_channel_id = :xmltvChannelId " +
            "AND provider_channel_id IN (SELECT id FROM channels) " +
            "ORDER BY is_manual_override DESC, confidence DESC LIMIT 1"
    )
    abstract suspend fun findChannelIdByXmltvId(providerId: Long, xmltvChannelId: String): Long?

    @Query("SELECT * FROM channel_epg_mappings WHERE provider_id = :providerId")
    abstract suspend fun getForProvider(providerId: Long): List<ChannelEpgMappingEntity>

    @Query("SELECT * FROM channel_epg_mappings WHERE provider_id = :providerId AND provider_channel_id = :channelId LIMIT 1")
    abstract suspend fun getForChannel(providerId: Long, channelId: Long): ChannelEpgMappingEntity?

    @Query("""
        SELECT * FROM channel_epg_mappings
        WHERE provider_id = :providerId
          AND provider_channel_id IN (:channelIds)
    """)
    abstract suspend fun getForChannels(providerId: Long, channelIds: List<Long>): List<ChannelEpgMappingEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract suspend fun insertAll(mappings: List<ChannelEpgMappingEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract suspend fun upsert(mapping: ChannelEpgMappingEntity)

    @Query("DELETE FROM channel_epg_mappings WHERE provider_id = :providerId AND provider_channel_id = :channelId")
    abstract suspend fun deleteForChannel(providerId: Long, channelId: Long)

    @Query("DELETE FROM channel_epg_mappings WHERE provider_id = :providerId")
    abstract suspend fun deleteByProvider(providerId: Long)

    /** Drops resolved mappings but keeps the ones the user set by hand, also those set aside. */
    @Query(
        "DELETE FROM channel_epg_mappings WHERE provider_id = :providerId AND is_manual_override = 0 " +
            "AND (source IS NULL OR source NOT LIKE 'pin:%')"
    )
    abstract suspend fun deleteAutomaticByProvider(providerId: Long)

    /** Drops the pins of a guide source that is being deleted. */
    @Query("DELETE FROM channel_epg_mappings WHERE epg_source_id = :sourceId AND is_manual_override = 1")
    abstract suspend fun deletePinsForSource(sourceId: Long)

    /** Forgets set-aside pins of a deleted guide source; the automatic match of the row stays. */
    @Query("UPDATE channel_epg_mappings SET source = NULL WHERE source LIKE 'pin:' || :sourceId || ':%'")
    abstract suspend fun forgetDormantPinsForSource(sourceId: Long)

    /** Re-points a pin whose channel came back under [channelId], replacing that channel's match. */
    @Transaction
    open suspend fun movePin(pin: ChannelEpgMappingEntity, channelId: Long) {
        deleteForChannel(pin.providerId, channelId)
        upsert(pin.copy(providerChannelId = channelId))
    }

    /** Writes a resolution pass without undoing pins the user set or cleared while it ran. */
    @Transaction
    open suspend fun replaceForProvider(providerId: Long, mappings: List<ChannelEpgMappingEntity>) {
        val merged = mergeWithCurrentPins(getForProvider(providerId), mappings)
        deleteByProvider(providerId)
        if (merged.isNotEmpty()) {
            insertAll(merged)
        }
    }

    @Query("""
        SELECT source_type, match_type, COUNT(*) as cnt
        FROM channel_epg_mappings
        WHERE provider_id = :providerId
          AND provider_channel_id IN (SELECT id FROM channels)
        GROUP BY source_type, match_type
    """)
    abstract suspend fun getResolutionStats(providerId: Long): List<EpgResolutionStatRow>

    @Query(
        """
        SELECT COUNT(*) FROM channel_epg_mappings
        WHERE provider_id = :providerId
          AND confidence > 0
          AND confidence < :minConfidence
        """
    )
    abstract suspend fun countLowConfidence(providerId: Long, minConfidence: Float): Int

    @Query(
        """
        SELECT COUNT(*) FROM channel_epg_mappings
        WHERE provider_id = :providerId
          AND failed_attempts < :maxAttempts
          AND (
              source_type = 'NONE'
              OR (confidence > 0 AND confidence < :minConfidence)
          )
        """
    )
    abstract suspend fun countRematchCandidates(providerId: Long, minConfidence: Float, maxAttempts: Int): Int

    @Query(
        """
        SELECT * FROM channel_epg_mappings
        WHERE provider_id = :providerId
          AND failed_attempts < :maxAttempts
          AND (
              source_type = 'NONE'
              OR (confidence > 0 AND confidence < :minConfidence)
          )
        ORDER BY confidence ASC, failed_attempts ASC, provider_channel_id ASC
        LIMIT :limit
        """
    )
    abstract suspend fun getChannelsNeedingRematch(
        providerId: Long,
        minConfidence: Float,
        maxAttempts: Int,
        limit: Int
    ): List<ChannelEpgMappingEntity>
}

data class EpgResolutionStatRow(
    @ColumnInfo(name = "source_type") val sourceType: String,
    @ColumnInfo(name = "match_type") val matchType: String?,
    val cnt: Int
)

/** Takes the identity columns of [existing] for the ones this incoming row leaves null. */
internal fun FavoriteEntity.keepingIdentityOf(existing: FavoriteEntity): FavoriteEntity = copy(
    remoteContentId = remoteContentId ?: existing.remoteContentId,
    parentRemoteContentId = parentRemoteContentId ?: existing.parentRemoteContentId,
    matchTitle = matchTitle ?: existing.matchTitle,
    matchUrl = matchUrl ?: existing.matchUrl,
    catalogMissingSince = catalogMissingSince ?: existing.catalogMissingSince
)

/** Takes the identity columns of [existing] for the ones this incoming row leaves null. */
internal fun PlaybackHistoryEntity.keepingIdentityOf(existing: PlaybackHistoryEntity): PlaybackHistoryEntity = copy(
    remoteContentId = remoteContentId ?: existing.remoteContentId,
    parentRemoteContentId = parentRemoteContentId ?: existing.parentRemoteContentId,
    catalogMissingSince = catalogMissingSince ?: existing.catalogMissingSince
)

/**
 * `@Upsert` only falls back to UPDATE when the primary key clashes, but catalog rows are also unique
 * per (provider, stream). Points every entity at the existing row of its (provider, stream), so a
 * clash on that key updates the row instead of being dropped or throwing, and keeps the last
 * duplicate in the list, as REPLACE did. Run inside the caller's transaction.
 */
internal suspend fun <E> resolveExistingRowIds(
    entities: List<E>,
    providerOf: (E) -> Long,
    streamOf: (E) -> Long,
    idOf: (E) -> Long,
    withId: (E, Long) -> E,
    lookup: suspend (providerId: Long, streamIds: List<Long>) -> List<RemoteIdMapping>
): List<E> {
    val last = LinkedHashMap<Pair<Long, Long>, E>()
    entities.forEach { last[providerOf(it) to streamOf(it)] = it }
    val existing = HashMap<Pair<Long, Long>, Long>()
    last.values.groupBy(providerOf).forEach { (providerId, rows) ->
        chunkedExecute(rows.map(streamOf)) { chunk ->
            lookup(providerId, chunk).forEach { existing[providerId to it.remoteId] = it.id }
        }
    }
    return last.values.map { entity ->
        val id = existing[providerOf(entity) to streamOf(entity)]
        if (id != null && id != idOf(entity)) withId(entity, id) else entity
    }
}
