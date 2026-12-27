package com.streamvault.data.trakt

import android.util.Log
import com.streamvault.data.local.dao.EpisodeDao
import com.streamvault.data.local.dao.MovieDao
import com.streamvault.data.local.dao.SeriesDao
import com.streamvault.data.mapper.toDomain
import com.streamvault.data.preferences.PreferencesRepository
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.PlaybackHistory
import com.streamvault.domain.trakt.HandMarkListener
import com.streamvault.domain.trakt.TraktAccount
import com.streamvault.domain.trakt.TraktMediaIdentity
import com.streamvault.domain.trakt.TraktMediaIdentityResolver
import com.streamvault.domain.trakt.loadIfNeeded
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** A title unmarked by hand whose plays up to [unmarkedAtMs] are still to be deleted on Trakt. */
internal data class TraktPendingUnmark(val media: TraktMediaIdentity, val unmarkedAtMs: Long) {
    fun encode(): String = when (media) {
        is TraktMediaIdentity.MovieId -> "M|${media.tmdbId}|$unmarkedAtMs"
        is TraktMediaIdentity.EpisodeId -> "E|${media.showTmdbId}|${media.season}|${media.number}|$unmarkedAtMs"
    }

    companion object {
        fun decode(text: String): TraktPendingUnmark? = runCatching {
            val parts = text.split('|')
            val numbers = parts.drop(1).map { it.toLong() }
            when {
                parts[0] == "M" && numbers.size == 2 ->
                    TraktPendingUnmark(TraktMediaIdentity.MovieId(numbers[0]), numbers[1])
                parts[0] == "E" && numbers.size == 4 -> TraktPendingUnmark(
                    TraktMediaIdentity.EpisodeId(numbers[0], numbers[1].toInt(), numbers[2].toInt()), numbers[3])
                else -> null
            }
        }.getOrNull()
    }
}

/**
 * Tells Trakt soon about titles marked by hand, instead of at the next periodic sync. Unmarked titles are noted for
 * [TraktHistorySyncService], which deletes their plays, only while the user has that setting on.
 */
class TraktHandMarks(
    private val account: TraktAccount,
    private val preferences: PreferencesRepository,
    private val movies: MovieDao,
    private val series: SeriesDao,
    private val episodes: EpisodeDao,
    private val syncSoon: () -> Unit,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    private val now: () -> Long = System::currentTimeMillis,
) : HandMarkListener {
    private val mutex = Mutex()

    override fun onMarked(titles: List<PlaybackHistory>, watched: Boolean) {
        val markedAt = now()
        scope.launch {
            try {
                mutex.withLock { handle(titles, watched, markedAt) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // Optional: the periodic sync still sends what was marked as watched.
                Log.w(TAG, "Trakt was not told about a mark")
            }
        }
    }

    private suspend fun handle(titles: List<PlaybackHistory>, watched: Boolean, markedAt: Long) {
        if (!preferences.historySyncEnabled.first() || preferences.isIncognitoMode.first()) return
        if (!watched && !preferences.removeUnmarkedEnabled.first()) return
        account.loadIfNeeded()
        val state = account.state.value.takeIf { it.connected } ?: return
        // The name is only known once Trakt answered. Offline since the start, the account of the last sync counts.
        val owner = state.username ?: preferences.getLastTraktAccount() ?: return
        val pending = preferences.getTraktPendingUnmarks(owner).orEmpty()
        if (watched && pending.isEmpty()) return syncSoon()
        val media = identitiesOf(titles)
        // A newer mark takes the place of what was noted for the same title.
        val replaced = pending.filterTo(mutableSetOf()) { TraktPendingUnmark.decode(it)?.media in media }
        val added = if (watched) emptySet() else media.mapTo(mutableSetOf()) { TraktPendingUnmark(it, markedAt).encode() }
        if (replaced.isNotEmpty() || added.isNotEmpty()) {
            preferences.updateTraktPendingUnmarks(owner, add = added, remove = replaced)
        }
        if (watched || added.isNotEmpty()) syncSoon()
    }

    private suspend fun identitiesOf(titles: List<PlaybackHistory>): Set<TraktMediaIdentity> {
        val movieIds = titles.filter { it.contentType == ContentType.MOVIE }.map { it.contentId }.distinct()
        val episodeRows = titles.filter { it.contentType == ContentType.SERIES_EPISODE }
        val result = linkedSetOf<TraktMediaIdentity>()
        movieIds.chunked(400).flatMap { movies.getByIdsSync(it) }
            .mapNotNullTo(result) { TraktMediaIdentityResolver.movie(it.toDomain()) }
        val episodeIds = episodeRows.mapTo(HashSet()) { it.contentId }
        episodeRows.mapNotNull { it.seriesId }.distinct().chunked(400).flatMap { series.getByIdsSync(it) }.forEach { row ->
            val show = row.toDomain()
            episodes.getEntitiesBySeriesSync(show.id).map { it.toDomain() }
                .filter { it.id in episodeIds }
                .mapNotNullTo(result) { TraktMediaIdentityResolver.episode(show, it) }
        }
        return result
    }

    private companion object {
        const val TAG = "TraktHandMarks"
    }
}
