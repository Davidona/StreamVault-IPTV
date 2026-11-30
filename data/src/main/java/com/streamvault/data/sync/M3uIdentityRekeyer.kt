package com.streamvault.data.sync

import android.util.Log
import com.streamvault.data.local.DatabaseTransactionRunner
import com.streamvault.data.local.dao.M3uClassificationDao
import com.streamvault.data.local.dao.M3uRekeyRow
import com.streamvault.data.local.entity.M3uClassificationOverrideEntity
import com.streamvault.data.local.entity.SyncMetadataEntity
import com.streamvault.data.parser.M3uSourceIdentity
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.settings.PlaybackQualityPreferenceScopeType

/** What one re-key pass changed; logged and returned for tests. */
internal data class M3uRekeyResult(
    val channelsRekeyed: Int = 0,
    val moviesRekeyed: Int = 0,
    val skippedPinned: Int = 0,
    val skippedUnrecognised: Int = 0,
    val collisions: Int = 0,
    val userRowsRewritten: Int = 0,
    val qualityPreferencesRewritten: Int = 0,
    val overridesRewritten: Int = 0
)

/**
 * One-time, in-place move of an M3U provider's catalog from identity v1 to v2
 * (docs/review/PLAN-stable-content-identity.md section 5). SQLite has no SHA-256, so it runs in
 * Kotlin at the start of the first M3U import after the upgrade, while
 * `sync_metadata.m3u_identity_version` is still 1. The caller holds the provider work lock; the
 * whole pass is ONE transaction, so a failure leaves every row, key and the version flag as before.
 *
 * Per catalog row (channels, then movies), the v1 id is recomputed from the row
 * (`epg_channel_id` = the importer's `tvgId ?: tvgName`, `stream_url`, `name`; movies never stored
 * the tvg-id, so they use none):
 * - rows whose id is pinned by a classification override are skipped (the importer keeps using
 *   the pinned id), and so are their group copies;
 * - `stream_id == v1` becomes v2; a group copy of v1 in the row's category becomes the group copy
 *   of v2, so copies keep deriving from their base id;
 * - anything else (a tvg-id movie, an edited row, an earlier collision) is skipped: the binder's
 *   URL fallback rebinds its user rows when the next import replaces it.
 *
 * Rows move with `UPDATE OR IGNORE` on their own row id, so EPG mappings, recordings, TV-input
 * channels and protection, which reference `channels.id` / `movies.id`, are untouched. A collision
 * leaves the row on its v1 id. For every moved row the same transaction rewrites the v1 key in
 * favorites, playback history, channel preferences and playback-quality preferences
 * (`live_remote_channel` / `movie` scopes), and recomputes overrides' `source_key`.
 */
internal class M3uIdentityRekeyer(
    private val dao: M3uClassificationDao,
    private val transactionRunner: DatabaseTransactionRunner,
    private val pageSize: Int = PAGE_SIZE
) {
    /** Re-keys [providerId] when its stored identity version is below v2; null when already done. */
    suspend fun rekeyIfNeeded(providerId: Long): M3uRekeyResult? {
        if (storedVersion(providerId) >= M3uSourceIdentity.CURRENT_VERSION) return null
        val startedAt = System.nanoTime()
        val result = transactionRunner.inTransaction {
            if (storedVersion(providerId) >= M3uSourceIdentity.CURRENT_VERSION) return@inTransaction null
            rekey(providerId)
        } ?: return null
        val elapsedMs = (System.nanoTime() - startedAt) / 1_000_000
        Log.i(TAG, "provider=$providerId m3u identity v1->v2 $result in ${elapsedMs}ms")
        return result
    }

    private suspend fun storedVersion(providerId: Long): Int = dao.rekeyIdentityVersion(providerId) ?: 1

    private suspend fun rekey(providerId: Long): M3uRekeyResult {
        val overridesByStreamId = dao.getOverrides(providerId).groupBy { it.streamId }
        val liveUserKeys = HashSet<String>().apply {
            addAll(dao.rekeyFavoriteKeys(providerId, LIVE_TYPES))
            addAll(dao.rekeyHistoryKeys(providerId, LIVE_TYPES))
            addAll(dao.rekeyChannelPreferenceKeys(providerId))
        }
        val movieUserKeys = HashSet<String>().apply {
            addAll(dao.rekeyFavoriteKeys(providerId, MOVIE_TYPES))
            addAll(dao.rekeyHistoryKeys(providerId, MOVIE_TYPES))
        }
        val qualityKeys = dao.rekeyQualityScopes(providerId, listOf(LIVE_QUALITY_SCOPE, MOVIE_QUALITY_SCOPE))
            .groupBy({ it.scopeType }, { it.scopeKey })
            .mapValues { (_, keys) -> keys.toHashSet() }
        val counters = Counters()

        rekeyTable(
            providerId = providerId,
            overridesByStreamId = overridesByStreamId,
            counters = counters,
            page = dao::rekeyChannelPage,
            update = dao::rekeyChannelStreamId,
            onRekeyed = { oldKey, newKey ->
                counters.channels++
                if (oldKey in liveUserKeys) {
                    counters.userRows += dao.rekeyFavorites(providerId, LIVE_TYPES, oldKey, newKey) +
                        dao.rekeyHistory(providerId, LIVE_TYPES, oldKey, newKey) +
                        dao.rekeyChannelPreferences(providerId, oldKey, newKey)
                }
                if (qualityKeys[LIVE_QUALITY_SCOPE]?.contains(oldKey) == true) {
                    counters.quality += dao.rekeyQualityScope(providerId, LIVE_QUALITY_SCOPE, oldKey, newKey)
                }
            }
        )
        rekeyTable(
            providerId = providerId,
            overridesByStreamId = overridesByStreamId,
            counters = counters,
            page = dao::rekeyMoviePage,
            update = dao::rekeyMovieStreamId,
            onRekeyed = { oldKey, newKey ->
                counters.movies++
                if (oldKey in movieUserKeys) {
                    counters.userRows += dao.rekeyFavorites(providerId, MOVIE_TYPES, oldKey, newKey) +
                        dao.rekeyHistory(providerId, MOVIE_TYPES, oldKey, newKey)
                }
                if (qualityKeys[MOVIE_QUALITY_SCOPE]?.contains(oldKey) == true) {
                    counters.quality += dao.rekeyQualityScope(providerId, MOVIE_QUALITY_SCOPE, oldKey, newKey)
                }
            }
        )

        if (dao.rekeySetIdentityVersion(providerId, M3uSourceIdentity.CURRENT_VERSION) == 0) {
            dao.rekeyInsertSyncMetadata(
                SyncMetadataEntity(providerId = providerId, m3uIdentityVersion = M3uSourceIdentity.CURRENT_VERSION)
            )
        }
        return counters.toResult()
    }

    private suspend fun rekeyTable(
        providerId: Long,
        overridesByStreamId: Map<Long, List<M3uClassificationOverrideEntity>>,
        counters: Counters,
        page: suspend (Long, Long, Int) -> List<M3uRekeyRow>,
        update: suspend (Long, Long) -> Int,
        onRekeyed: suspend (oldKey: String, newKey: String) -> Unit
    ) {
        var afterId = 0L
        while (true) {
            val rows = page(providerId, afterId, pageSize)
            if (rows.isEmpty()) break
            for (row in rows) {
                overridesByStreamId[row.streamId]?.let { overrides ->
                    counters.overrides += rewriteOverrideKeys(providerId, row, overrides)
                }
                val target = targetStreamId(providerId, row, overridesByStreamId.keys, counters) ?: continue
                if (update(row.id, target) == 1) {
                    onRekeyed(row.streamId.toString(), target.toString())
                } else {
                    counters.collisions++
                }
            }
            afterId = rows.last().id
        }
    }

    private fun targetStreamId(
        providerId: Long,
        row: M3uRekeyRow,
        pinnedStreamIds: Set<Long>,
        counters: Counters
    ): Long? {
        val v1 = M3uSourceIdentity.legacyStableLongId(providerId, row.externalId, row.streamUrl, row.name)
        if (row.streamId in pinnedStreamIds || v1 in pinnedStreamIds) {
            counters.skippedPinned++
            return null
        }
        val v2 = M3uSourceIdentity.stableLongIdOf(providerId, row.externalId, row.streamUrl)
        val target = when (row.streamId) {
            v1 -> v2
            M3uSourceIdentity.groupCopyStreamId(providerId, v1, row.categoryId) ->
                M3uSourceIdentity.groupCopyStreamId(providerId, v2, row.categoryId)
            else -> {
                counters.skippedUnrecognised++
                return null
            }
        }
        return target.takeIf { it != row.streamId }
    }

    /** Overrides keep their pinned stream id; only a v1 source key recomputable from [row] moves. */
    private suspend fun rewriteOverrideKeys(
        providerId: Long,
        row: M3uRekeyRow,
        overrides: List<M3uClassificationOverrideEntity>
    ): Int {
        val legacyKey = M3uSourceIdentity.legacySourceKey(providerId, row.externalId, row.streamUrl, row.name)
        val newKey = M3uSourceIdentity.sourceKeyOf(providerId, row.externalId, row.streamUrl)
        if (legacyKey == newKey) return 0
        return overrides.count { override ->
            override.sourceKey == legacyKey && dao.rekeyOverrideSourceKey(providerId, legacyKey, newKey) == 1
        }
    }

    private class Counters {
        var channels = 0
        var movies = 0
        var skippedPinned = 0
        var skippedUnrecognised = 0
        var collisions = 0
        var userRows = 0
        var quality = 0
        var overrides = 0

        fun toResult() = M3uRekeyResult(
            channelsRekeyed = channels,
            moviesRekeyed = movies,
            skippedPinned = skippedPinned,
            skippedUnrecognised = skippedUnrecognised,
            collisions = collisions,
            userRowsRewritten = userRows,
            qualityPreferencesRewritten = quality,
            overridesRewritten = overrides
        )
    }

    private companion object {
        const val TAG = "M3uIdentityRekeyer"
        const val PAGE_SIZE = 2_000
        val LIVE_TYPES = listOf(ContentType.LIVE.name)
        val MOVIE_TYPES = listOf(ContentType.MOVIE.name, ContentType.VOD.name)
        val LIVE_QUALITY_SCOPE = PlaybackQualityPreferenceScopeType.LIVE_REMOTE_CHANNEL.storageValue
        val MOVIE_QUALITY_SCOPE = PlaybackQualityPreferenceScopeType.MOVIE.storageValue
    }
}
