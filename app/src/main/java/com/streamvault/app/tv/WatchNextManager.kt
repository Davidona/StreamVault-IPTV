package com.streamvault.app.tv

import androidx.core.content.edit
import com.streamvault.domain.util.runSuspendCatching
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.media.tv.TvContract
import android.net.Uri
import android.os.Build
import android.provider.BaseColumns
import android.util.Log
import androidx.annotation.RequiresApi
import com.streamvault.app.MainActivity
import com.streamvault.app.R
import com.streamvault.app.device.isTelevisionDevice
import com.streamvault.app.navigation.ExternalItemLinkCodec
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.PlaybackHistory
import com.streamvault.domain.repository.PlaybackHistoryRepository
import com.streamvault.domain.repository.ProviderRepository
import com.streamvault.domain.usecase.ContinueWatchingResult
import com.streamvault.domain.usecase.GetContinueWatching
import com.streamvault.domain.usecase.isPlaybackFinished
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import com.streamvault.domain.model.stremio.*
import com.streamvault.domain.repository.StremioPlaybackHistoryRepository
import com.streamvault.domain.repository.StremioAddonRepository
import com.streamvault.domain.settings.SettingsPreferences
import com.streamvault.feature.stremio.navigation.StremioRoutePatterns

@Singleton
class WatchNextManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val playbackHistoryRepository: PlaybackHistoryRepository,
    private val providerRepository: ProviderRepository,
    private val stremioHistory: StremioPlaybackHistoryRepository,
    private val stremioAddons: StremioAddonRepository,
    private val preferences: SettingsPreferences,
    private val parental: com.streamvault.feature.stremio.presentation.StremioCatalogParentalAccess,
    private val parentalGate: TvSurfaceParentalGate
) {
    private val updateMutex = Mutex()
    private val getContinueWatching = GetContinueWatching(playbackHistoryRepository)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    @OptIn(FlowPreview::class)
    private val historyRefresh: Job by lazy { scope.launch {
        if (context.isTelevisionDevice()) combine(stremioHistory.observeHistory(),
            stremioAddons.observeAddons(), preferences.hideStremioAddons, parental.state) { _, _, _, _ -> Unit }
            .debounce(500).collectLatest {
                try { refreshWatchNext()
                } catch (cancel: CancellationException) { throw cancel
                } catch (error: Exception) { Log.w(TAG, "Watch Next history refresh failed", error) }
            }
    } }

    suspend fun refreshWatchNext() = withContext(Dispatchers.IO) {
        if (!context.isTelevisionDevice()) return@withContext
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return@withContext
        historyRefresh.start()
        updateMutex.withLock {
            val activeProviderId = providerRepository.getActiveProvider().first()?.id
            val historyEntries = activeProviderId?.let { loadWatchNextHistory(it) }.orEmpty()

            val addonByOrigin = stremioAddons.observeAddons().first().filter { it.enabled }.associateBy { it.installFingerprint() }
            val parent = parental.state.value
            val stremio = if (preferences.hideStremioAddons.first() || !parent.isReady) emptyList() else
                latestStremioItems(stremioHistory.observeHistory().first()).filter { h ->
                    h.catalogOriginKey in addonByOrigin && !h.watched && h.dismissedAtMs == 0L &&
                        h.resumePositionMs > 0 && h.totalDurationMs > 0 &&
                        !com.streamvault.domain.util.AdultContentNameClassifier.isAdultCategoryName(h.title) &&
                        parent.accessFor(StremioCatalogRef(StremioMediaType.fromTypeName(h.mediaType), h.parentSeriesId ?: h.exactVideoId, h.title)).let { !it.hidden && !it.locked }
                }.take(10)
            runSuspendCatching {
                val existingEntries = removeDismissedEntries(loadExistingEntries())
                val targetKeys = historyEntries.mapTo(mutableSetOf(), ::watchNextKey)
                targetKeys += stremio.map { "stremio:${it.contentKey}" }

                existingEntries
                    .filterKeys { it !in targetKeys }
                    .values
                    .forEach { entry -> deleteWatchNextEntry(entry.id) }

                stremio.forEach { history ->
                    if (isDismissed("stremio:${history.contentKey}", history.lastWatchedAt)) return@forEach
                    val addon = addonByOrigin[history.catalogOriginKey] ?: return@forEach
                    val values = buildStremioWatchNextValues(addon.id, history)
                    val existingId = existingEntries["stremio:${history.contentKey}"]?.id
                    if (existingId == null) context.contentResolver.insert(watchNextProgramsUri, values)
                    else updateWatchNextEntry(existingId, values)
                }
                historyEntries.forEach { history ->
                    if (isDismissed(watchNextKey(history), history.lastWatchedAt)) return@forEach
                    val values = buildWatchNextValues(history)
                    val existingId = existingEntries[watchNextKey(history)]?.id
                    if (existingId == null) {
                        context.contentResolver.insert(watchNextProgramsUri, values)
                    } else {
                        updateWatchNextEntry(existingId, values)
                    }
                }
            }.onFailure { throwable ->
                Log.w(TAG, "Watch Next sync failed", throwable)
            }
        }
    }

    /**
     * Updates only the currently playing row. A full history query and rewrite is reserved for
     * lifecycle/provider/completion transitions; steady-state playback touches one TV row.
     */
    suspend fun updateWatchNextProgress(history: PlaybackHistory) = withContext(Dispatchers.IO) {
        if (!context.isTelevisionDevice()) return@withContext
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return@withContext
        updateMutex.withLock {
            // Rows are published for the active provider only; a stale or foreign history entry must not
            // resurface a row that opens Home. A provider switch triggers a full refresh instead.
            val activeProviderId = providerRepository.getActiveProvider().first()?.id
            if (activeProviderId == null || history.providerId != activeProviderId) return@withLock
            runSuspendCatching {
                if (isStartOfWatchedTitle(history)) return@runSuspendCatching
                val key = watchNextKey(history)
                val allEntries = removeDismissedEntries(loadExistingEntries())
                // Like Continue watching, a series is its latest episode: its other episodes leave.
                val superseded = history.seriesId?.takeIf { it > 0L }?.let { seriesId ->
                    allEntries.filter { (otherKey, entry) -> otherKey != key && entry.seriesId == seriesId }
                }.orEmpty()
                superseded.values.forEach { deleteWatchNextEntry(it.id) }
                val existingEntries = allEntries - superseded.keys
                val existing = existingEntries[key]
                if (!isEligibleForWatchNext(history) || !parentalGate.allowsHistory(history)) {
                    existing?.let { deleteWatchNextEntry(it.id) }
                    return@runSuspendCatching
                }

                if (isDismissed(key, history.lastWatchedAt)) return@runSuspendCatching
                val values = buildWatchNextValues(history)
                if (existing != null) {
                    updateWatchNextEntry(existing.id, values)
                    return@runSuspendCatching
                }

                // Keep the platform list bounded without re-reading playback history. If the
                // current item is newer than the least-recent row, replace that one row.
                val replacement = existingEntries.values
                    .minByOrNull { it.lastEngagementAtMs }
                    ?.takeIf { existingEntries.size >= MAX_WATCH_NEXT_ITEMS }
                if (replacement != null && history.lastWatchedAt <= replacement.lastEngagementAtMs) {
                    return@runSuspendCatching
                }
                replacement?.let { deleteWatchNextEntry(it.id) }
                context.contentResolver.insert(watchNextProgramsUri, values)
            }.onFailure { throwable ->
                Log.w(TAG, "Incremental Watch Next update failed", throwable)
            }
        }
    }

    /**
     * The app's own Continue watching shelf for the active provider (one card per series, finished titles gone),
     * reduced to the parental-allowed rows the launcher can show.
     */
    internal suspend fun loadWatchNextHistory(providerId: Long): List<PlaybackHistory> {
        val result = getContinueWatching(
            providerId = providerId,
            limit = SHELF_CANDIDATES,
            requireResumePosition = true
        ).first()
        // Rows already on the launcher stay as they are when the shelf cannot be read.
        check(result is ContinueWatchingResult.Items) { "Continue watching unavailable" }
        val candidates = selectWatchNextHistoryEntries(providerId, result.items, maxItems = Int.MAX_VALUE)
        val allowed = mutableListOf<PlaybackHistory>()
        for (chunk in candidates.chunked(MAX_WATCH_NEXT_ITEMS)) {
            allowed += parentalGate.filterHistory(providerId, chunk)
            if (allowed.size >= MAX_WATCH_NEXT_ITEMS) break
        }
        return allowed.take(MAX_WATCH_NEXT_ITEMS)
    }

    private fun loadExistingEntries(): Map<String, ExistingWatchNextEntry> {
        val projection = arrayOf(
            BaseColumns._ID,
            COLUMN_INTERNAL_PROVIDER_ID,
            COLUMN_LAST_ENGAGEMENT_TIME_UTC_MILLIS,
            COLUMN_SERIES_KEY,
            COLUMN_BROWSABLE
        )
        return context.contentResolver.query(
            watchNextProgramsUri,
            projection,
            null,
            null,
            null
        )?.use { cursor ->
            val idIndex = cursor.getColumnIndexOrThrow(BaseColumns._ID)
            val keyIndex = cursor.getColumnIndexOrThrow(COLUMN_INTERNAL_PROVIDER_ID)
            val lastEngagementIndex = cursor.getColumnIndex(COLUMN_LAST_ENGAGEMENT_TIME_UTC_MILLIS)
            val seriesIndex = cursor.getColumnIndex(COLUMN_SERIES_KEY)
            val browsableIndex = cursor.getColumnIndex(COLUMN_BROWSABLE)
            buildMap {
                while (cursor.moveToNext()) {
                    put(
                        cursor.getString(keyIndex),
                        ExistingWatchNextEntry(
                            id = cursor.getLong(idIndex),
                            lastEngagementAtMs = lastEngagementIndex
                                .takeIf { it >= 0 }
                                ?.let(cursor::getLong)
                                ?: 0L,
                            seriesId = seriesIndex.takeIf { it >= 0 }?.let(cursor::getLong) ?: 0L,
                            dismissed = browsableIndex >= 0 && cursor.getString(browsableIndex) == "0"
                        )
                    )
                }
            }
        }.orEmpty()
    }

    /**
     * The launcher marks a card the viewer removed as not browsable, and an app cannot undo that. Such rows are
     * deleted and remembered, so a new row is inserted only after the title is played again.
     */
    private fun removeDismissedEntries(
        entries: Map<String, ExistingWatchNextEntry>
    ): Map<String, ExistingWatchNextEntry> {
        val dismissed = entries.filterValues { it.dismissed }
        if (dismissed.isEmpty()) return entries
        dismissedPreferences()?.let { preferences ->
            val editor = preferences.edit()
            // Oldest marks go first, so the file cannot grow without limit.
            preferences.all.entries
                .sortedByDescending { it.value as? Long ?: 0L }
                .drop(MAX_DISMISSED_MARKS)
                .forEach { editor.remove(it.key) }
            val now = System.currentTimeMillis()
            dismissed.keys.forEach { editor.putLong(it, now) }
            editor.apply()
        }
        dismissed.values.forEach { deleteWatchNextEntry(it.id) }
        return entries - dismissed.keys
    }

    private fun isDismissed(key: String, lastWatchedAt: Long): Boolean {
        val preferences = dismissedPreferences() ?: return false
        val dismissedAt = preferences.getLong(key, 0L)
        if (dismissedAt == 0L) return false
        if (lastWatchedAt <= dismissedAt) return true
        preferences.edit { remove(key) }
        return false
    }

    private fun dismissedPreferences(): SharedPreferences? =
        context.getSharedPreferences(DISMISSED_PREFERENCES, Context.MODE_PRIVATE)

    private fun updateWatchNextEntry(id: Long, values: ContentValues) {
        context.contentResolver.update(
            ContentUris.withAppendedId(watchNextProgramsUri, id),
            values,
            null,
            null
        )
    }

    private fun deleteWatchNextEntry(id: Long) {
        context.contentResolver.delete(
            ContentUris.withAppendedId(watchNextProgramsUri, id),
            null,
            null
        )
    }

    @RequiresApi(Build.VERSION_CODES.O)
    private fun buildStremioWatchNextValues(addonId: Long, history: StremioPlaybackHistory): ContentValues {
        val intent = Intent(context, MainActivity::class.java).setAction(Intent.ACTION_VIEW)
            .putExtra("com.streamvault.app.extra.STREMIO_ITEM", StremioRoutePatterns.historyRoute(addonId, history))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        return ContentValues().apply {
            put(COLUMN_INTERNAL_PROVIDER_ID, "stremio:${history.contentKey}")
            put(COLUMN_TYPE, if (history.mediaType == "series") TvContract.PreviewPrograms.TYPE_TV_EPISODE else TvContract.PreviewPrograms.TYPE_MOVIE)
            put(COLUMN_TITLE, history.title)
            put(COLUMN_POSTER_ART_URI, history.posterUrl ?: "android.resource://${context.packageName}/${R.mipmap.ic_launcher}")
            put(COLUMN_INTENT_URI, intent.toUri(Intent.URI_INTENT_SCHEME))
            put(COLUMN_SEARCHABLE, 1)
            put(COLUMN_LAST_PLAYBACK_POSITION_MILLIS, history.resumePositionMs)
            put(COLUMN_DURATION_MILLIS, history.totalDurationMs)
            put(COLUMN_LAST_ENGAGEMENT_TIME_UTC_MILLIS, history.lastWatchedAt)
            put(COLUMN_WATCH_NEXT_TYPE, TvContract.WatchNextPrograms.WATCH_NEXT_TYPE_CONTINUE)
        }
    }

    @RequiresApi(Build.VERSION_CODES.O)
    private fun buildWatchNextValues(history: PlaybackHistory): ContentValues {
        val launchIntent = ExternalItemLinkCodec.intent(context,
            requireNotNull(ExternalItemLinkCodec.historyLink(history)))

        return ContentValues().apply {
            put(COLUMN_INTERNAL_PROVIDER_ID, watchNextKey(history))
            put(COLUMN_SERIES_KEY, history.seriesId ?: 0L)
            put(COLUMN_TYPE, watchNextProgramType(history.contentType))
            put(COLUMN_TITLE, history.title)
            put(COLUMN_DESCRIPTION, context.getString(R.string.saved_preset_watch_next))
            put(COLUMN_POSTER_ART_URI, artworkUriFor(history).toString())
            put(COLUMN_INTENT_URI, launchIntent.toUri(Intent.URI_INTENT_SCHEME))
            put(COLUMN_SEARCHABLE, 1)
            put(COLUMN_LAST_PLAYBACK_POSITION_MILLIS, history.resumePositionMs)
            put(COLUMN_DURATION_MILLIS, history.totalDurationMs)
            put(COLUMN_LAST_ENGAGEMENT_TIME_UTC_MILLIS, history.lastWatchedAt)
            put(COLUMN_WATCH_NEXT_TYPE, TvContract.WatchNextPrograms.WATCH_NEXT_TYPE_CONTINUE)
        }
    }

    @RequiresApi(Build.VERSION_CODES.O)
    private fun watchNextProgramType(contentType: ContentType): Int = when (contentType) {
        ContentType.MOVIE,
        ContentType.VOD -> TvContract.PreviewPrograms.TYPE_MOVIE
        ContentType.SERIES,
        ContentType.SERIES_EPISODE -> TvContract.PreviewPrograms.TYPE_TV_EPISODE
        ContentType.LIVE -> TvContract.PreviewPrograms.TYPE_CLIP
    }

    private fun artworkUriFor(history: PlaybackHistory): Uri {
        val remoteArtwork = history.posterUrl?.takeIf { it.isNotBlank() }
        if (remoteArtwork != null) {
            return Uri.parse(remoteArtwork)
        }
        return Uri.parse("android.resource://${context.packageName}/${R.mipmap.ic_launcher}")
    }

    private fun isEligibleForWatchNext(history: PlaybackHistory): Boolean {
        if (history.providerId <= 0L || history.contentId <= 0L) return false
        if (history.resumePositionMs <= 0L || history.totalDurationMs <= 0L) return false
        if (history.contentType != ContentType.MOVIE && history.contentType != ContentType.SERIES_EPISODE) {
            return false
        }
        return !history.isPlaybackFinished()
    }

    /**
     * A watched title starts again from zero, and history ignores a stop in its first minute. The
     * stored row then still says watched, so the launcher must not get a card for it either.
     */
    private suspend fun isStartOfWatchedTitle(history: PlaybackHistory): Boolean =
        history.resumePositionMs < MIN_REWATCH_POSITION_MS &&
            playbackHistoryRepository.getPlaybackHistory(
                history.contentId, history.contentType, history.providerId
            )?.isPlaybackFinished() == true

    private fun watchNextKey(history: PlaybackHistory): String =
        "${history.providerId}:${history.contentType.name}:${history.contentId}"

    private data class ExistingWatchNextEntry(
        val id: Long,
        val lastEngagementAtMs: Long,
        val seriesId: Long,
        val dismissed: Boolean
    )

    private companion object {
        const val TAG = "WatchNextManager"
        const val WATCH_NEXT_PROGRAMS_URI = "content://android.media.tv/watch_next_program"
        const val MAX_WATCH_NEXT_ITEMS = 12
        const val SHELF_CANDIDATES = 100
        // The same minute the history uses to tell a rewatch from opening a title and backing out.
        const val MIN_REWATCH_POSITION_MS = 60_000L
        const val COLUMN_INTERNAL_PROVIDER_ID = "internal_provider_id"
        const val COLUMN_TYPE = "type"
        const val COLUMN_TITLE = "title"
        const val COLUMN_DESCRIPTION = "description"
        const val COLUMN_POSTER_ART_URI = "poster_art_uri"
        const val COLUMN_INTENT_URI = "intent_uri"
        const val COLUMN_SEARCHABLE = "searchable"
        const val COLUMN_LAST_PLAYBACK_POSITION_MILLIS = "last_playback_position_millis"
        const val COLUMN_DURATION_MILLIS = "duration_millis"
        const val COLUMN_LAST_ENGAGEMENT_TIME_UTC_MILLIS = "last_engagement_time_utc_millis"
        const val COLUMN_WATCH_NEXT_TYPE = "watch_next_type"
        // App-private column of the row; holds the local series id of an episode card.
        const val COLUMN_SERIES_KEY = "internal_provider_flag1"
        const val COLUMN_BROWSABLE = "browsable"
        const val DISMISSED_PREFERENCES = "watch_next_dismissed"
        const val MAX_DISMISSED_MARKS = 200
    }

    private val watchNextProgramsUri: Uri
        get() = Uri.parse(WATCH_NEXT_PROGRAMS_URI)
}

internal fun selectWatchNextHistoryEntries(
    activeProviderId: Long?,
    historyEntries: List<PlaybackHistory>,
    maxItems: Int = 12
): List<PlaybackHistory> {
    val scopedProviderId = activeProviderId?.takeIf { it > 0L } ?: return emptyList()
    return historyEntries
        .asSequence()
        .filter { it.providerId == scopedProviderId && it.contentId > 0 }
        .filter { history ->
            history.resumePositionMs > 0L &&
                history.totalDurationMs > 0L &&
                (history.contentType == ContentType.MOVIE || history.contentType == ContentType.SERIES_EPISODE) &&
                !history.isPlaybackFinished()
        }
        .distinctBy { history -> "${history.providerId}:${history.contentType.name}:${history.contentId}" }
        .sortedByDescending { it.lastWatchedAt }
        .take(maxItems)
        .toList()
}
