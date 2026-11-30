package com.streamvault.data.local.dao

import androidx.room.ColumnInfo
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.streamvault.data.local.entity.SyncMetadataEntity

/** A catalog row as the one-time M3U re-key reads it (channels or movies). */
data class M3uRekeyRow(
    @ColumnInfo(name = "id") val id: Long,
    @ColumnInfo(name = "stream_id") val streamId: Long,
    @ColumnInfo(name = "name") val name: String,
    @ColumnInfo(name = "stream_url") val streamUrl: String,
    /** `channels.epg_channel_id` (the importer's `tvgId ?: tvgName`); always null for movies. */
    @ColumnInfo(name = "external_id") val externalId: String?,
    @ColumnInfo(name = "category_id") val categoryId: Long?
)

data class M3uRekeyQualityScope(
    @ColumnInfo(name = "scope_type") val scopeType: String,
    @ColumnInfo(name = "scope_key") val scopeKey: String
)

/**
 * Statements of the one-time M3U identity v1 -> v2 re-key
 * (docs/review/PLAN-stable-content-identity.md section 5), driven by
 * [com.streamvault.data.sync.M3uIdentityRekeyer] inside one transaction. Inherited by
 * [M3uClassificationDao] so no new DAO has to be wired.
 */
interface M3uIdentityRekeyQueries {
    @Query("SELECT m3u_identity_version FROM sync_metadata WHERE provider_id = :providerId")
    suspend fun rekeyIdentityVersion(providerId: Long): Int?

    @Query("UPDATE sync_metadata SET m3u_identity_version = :version WHERE provider_id = :providerId")
    suspend fun rekeySetIdentityVersion(providerId: Long, version: Int): Int

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun rekeyInsertSyncMetadata(metadata: SyncMetadataEntity): Long

    @Query(
        "SELECT id, stream_id, name, stream_url, epg_channel_id AS external_id, category_id FROM channels " +
            "WHERE provider_id = :providerId AND id > :afterId ORDER BY id LIMIT :limit"
    )
    suspend fun rekeyChannelPage(providerId: Long, afterId: Long, limit: Int): List<M3uRekeyRow>

    @Query(
        "SELECT id, stream_id, name, stream_url, NULL AS external_id, category_id FROM movies " +
            "WHERE provider_id = :providerId AND id > :afterId ORDER BY id LIMIT :limit"
    )
    suspend fun rekeyMoviePage(providerId: Long, afterId: Long, limit: Int): List<M3uRekeyRow>

    /** 0 when another row of the provider already holds [streamId] (the row keeps its v1 id). */
    @Query("UPDATE OR IGNORE channels SET stream_id = :streamId WHERE id = :rowId")
    suspend fun rekeyChannelStreamId(rowId: Long, streamId: Long): Int

    @Query("UPDATE OR IGNORE movies SET stream_id = :streamId WHERE id = :rowId")
    suspend fun rekeyMovieStreamId(rowId: Long, streamId: Long): Int

    // ── Stored keys of the user tables (small; loaded first so only hits are rewritten) ──

    @Query(
        "SELECT DISTINCT remote_content_id FROM favorites WHERE provider_id = :providerId " +
            "AND content_type IN (:contentTypes) AND remote_content_id IS NOT NULL"
    )
    suspend fun rekeyFavoriteKeys(providerId: Long, contentTypes: List<String>): List<String>

    @Query(
        "SELECT DISTINCT remote_content_id FROM playback_history WHERE provider_id = :providerId " +
            "AND content_type IN (:contentTypes) AND remote_content_id IS NOT NULL"
    )
    suspend fun rekeyHistoryKeys(providerId: Long, contentTypes: List<String>): List<String>

    @Query(
        "SELECT DISTINCT remote_content_id FROM channel_preferences WHERE provider_id = :providerId " +
            "AND remote_content_id IS NOT NULL"
    )
    suspend fun rekeyChannelPreferenceKeys(providerId: Long): List<String>

    @Query(
        "SELECT scope_type, scope_key FROM playback_quality_preferences WHERE provider_id = :providerId " +
            "AND scope_type IN (:scopeTypes)"
    )
    suspend fun rekeyQualityScopes(providerId: Long, scopeTypes: List<String>): List<M3uRekeyQualityScope>

    @Query(
        "UPDATE favorites SET remote_content_id = :newKey WHERE provider_id = :providerId " +
            "AND content_type IN (:contentTypes) AND remote_content_id = :oldKey"
    )
    suspend fun rekeyFavorites(providerId: Long, contentTypes: List<String>, oldKey: String, newKey: String): Int

    @Query(
        "UPDATE playback_history SET remote_content_id = :newKey WHERE provider_id = :providerId " +
            "AND content_type IN (:contentTypes) AND remote_content_id = :oldKey"
    )
    suspend fun rekeyHistory(providerId: Long, contentTypes: List<String>, oldKey: String, newKey: String): Int

    @Query(
        "UPDATE channel_preferences SET remote_content_id = :newKey WHERE provider_id = :providerId " +
            "AND remote_content_id = :oldKey"
    )
    suspend fun rekeyChannelPreferences(providerId: Long, oldKey: String, newKey: String): Int

    /** Primary key is (provider, type, key): an existing v2 preference wins over the v1 one. */
    @Query(
        "UPDATE OR IGNORE playback_quality_preferences SET scope_key = :newKey WHERE provider_id = :providerId " +
            "AND scope_type = :scopeType AND scope_key = :oldKey"
    )
    suspend fun rekeyQualityScope(providerId: Long, scopeType: String, oldKey: String, newKey: String): Int

    /** Primary key is (provider, source key): an existing v2 override wins over the v1 one. */
    @Query(
        "UPDATE OR IGNORE m3u_classification_overrides SET source_key = :newKey " +
            "WHERE provider_id = :providerId AND source_key = :oldKey"
    )
    suspend fun rekeyOverrideSourceKey(providerId: Long, oldKey: String, newKey: String): Int
}
