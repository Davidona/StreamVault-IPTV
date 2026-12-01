package com.streamvault.data.repository

import android.util.Log
import androidx.room.InvalidationTracker
import androidx.room.withTransaction
import com.streamvault.data.local.StreamVaultDatabase
import com.streamvault.data.local.dao.VodGroupMemberRow
import com.streamvault.data.local.entity.VodGroupIndexStateEntity
import com.streamvault.data.local.entity.VodGroupMemberEntity
import com.streamvault.data.util.findMovieGroups
import com.streamvault.data.util.findSeriesGroups
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.Movie
import com.streamvault.domain.model.Series
import com.streamvault.domain.model.VodDuplicateConfidence
import com.streamvault.domain.model.VodDuplicateHandlingMode
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.abs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

data class VodGroupPageRequest(
    val providerId: Long,
    val categoryId: Long?,
    val hideProtected: Boolean,
    val sortBy: String,
    val hiddenCategoryIds: Set<Long>,
    val includeLikely: Boolean,
    val offset: Int,
    val limit: Int
)

/** One browse tile: a single title ([confidence] null) or the visible members of a group. */
data class VodGroupSlot(val memberIds: List<Long>, val confidence: VodDuplicateConfidence?)

data class VodGroupPage(val slots: List<VodGroupSlot>, val totalCount: Int)

/**
 * Stored duplicate groups for VOD browse, so a page is read in SQL instead of grouping the whole
 * catalogue in memory on every browse. Returns null when the index cannot be used; callers then
 * group in memory.
 */
interface VodGroupIndex {
    suspend fun page(contentType: ContentType, request: VodGroupPageRequest): VodGroupPage?

    object Unavailable : VodGroupIndex {
        override suspend fun page(contentType: ContentType, request: VodGroupPageRequest): VodGroupPage? = null
    }
}

/**
 * Builds the index for a provider on its first grouped browse (one full pass, the same work the
 * in-memory path did on every browse). Triggers then mark it dirty when a movie or series column
 * that grouping reads changes. A dirty index is still served, so browse stays fast, while it is
 * rebuilt in the background. Until that finishes, new titles show ungrouped.
 */
@Singleton
class RoomVodGroupIndex @Inject constructor(
    private val database: StreamVaultDatabase
) : VodGroupIndex {
    private val dao get() = database.vodGroupIndexDao()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val locks = ConcurrentHashMap<String, Mutex>()
    private val triggerLock = Mutex()
    private val countCache = ConcurrentHashMap<Pair<ContentType, VodGroupPageRequest>, Int>()
    private val countGeneration = AtomicLong()

    @Volatile
    private var countObserverAdded = false

    @Volatile
    private var triggersReady = false

    override suspend fun page(contentType: ContentType, request: VodGroupPageRequest): VodGroupPage? {
        if (contentType != ContentType.MOVIE && contentType != ContentType.SERIES) return null
        if (request.hiddenCategoryIds.size > MAX_HIDDEN_CATEGORY_IDS) return null
        return try {
            if (!prepare(request.providerId, contentType)) return null
            readPage(contentType, request) ?: readPage(contentType, request)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Log.w(TAG, "Stored VOD groups unavailable for provider ${request.providerId}", error)
            null
        }
    }

    /** Rebuilds now if the index was never built. Schedules a background rebuild if it is dirty. */
    private suspend fun prepare(providerId: Long, type: ContentType): Boolean {
        ensureTriggers()
        val state = dao.getState(providerId, type.name)
        if (state == null || state.builtAt == 0L) {
            rebuild(providerId, type)
            return (dao.getState(providerId, type.name)?.builtAt ?: 0L) != 0L
        }
        if (state.needsRebuild()) {
            scope.launch {
                try {
                    rebuild(providerId, type)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    Log.w(TAG, "Background VOD group rebuild failed for provider $providerId", error)
                }
            }
        }
        return true
    }

    internal suspend fun rebuild(providerId: Long, type: ContentType) {
        locks.getOrPut("$providerId:${type.name}") { Mutex() }.withLock {
            val before = dao.getState(providerId, type.name)
            if (before != null && before.builtAt != 0L && !before.needsRebuild()) return
            // Clear the flag before reading rows. A write after this point sets it again, so the
            // next browse rebuilds; a write is never lost to a rebuild that read older rows.
            // builtAt stays negative until the new groups are committed, so a rebuild cut short by
            // process death is run again instead of leaving old groups marked current.
            val unfinished = -abs(before?.builtAt ?: 0L)
            dao.upsertState(VodGroupIndexStateEntity(providerId, type.name, dirty = false, builtAt = unfinished))
            try {
                val startedAt = System.nanoTime()
                val members = withContext(Dispatchers.Default) { computeMembers(providerId, type) }
                database.withTransaction {
                    dao.deleteMembers(providerId, type.name)
                    members.chunked(INSERT_CHUNK).forEach { dao.insertMembers(it) }
                    dao.markBuilt(providerId, type.name, System.currentTimeMillis())
                }
                Log.i(
                    TAG,
                    "Built ${type.name} groups provider=$providerId members=${members.size} " +
                        "elapsedMs=${(System.nanoTime() - startedAt) / 1_000_000}"
                )
            } catch (error: Throwable) {
                withContext(NonCancellable) { dao.markDirty(providerId, type.name) }
                throw error
            }
        }
    }

    /** A negative [VodGroupIndexStateEntity.builtAt] is a rebuild that has not committed. */
    private fun VodGroupIndexStateEntity.needsRebuild(): Boolean = dirty || builtAt < 0L

    private suspend fun computeMembers(providerId: Long, type: ContentType): List<VodGroupMemberEntity> =
        when (type) {
            ContentType.MOVIE -> {
                val movies = database.movieDao().getGroupingRows(providerId, null, false, "TITLE").map {
                    Movie(
                        id = it.id, name = it.name, providerId = providerId, tmdbId = it.tmdbId,
                        releaseDate = it.releaseDate, year = it.year, durationSeconds = it.durationSeconds
                    )
                }
                findMovieGroups(movies, VodDuplicateHandlingMode.GROUPED).flatMap { group ->
                    val anchor = group.members.minOf(Movie::id)
                    group.members.map { VodGroupMemberEntity(providerId, type.name, it.id, anchor, group.confidence.name) }
                }
            }
            else -> {
                val series = database.seriesDao().getGroupingRows(providerId, null, false, "TITLE").map {
                    Series(
                        id = it.id, name = it.name, providerId = providerId, tmdbId = it.tmdbId,
                        releaseDate = it.releaseDate, episodeRunTime = it.episodeRunTime
                    )
                }
                findSeriesGroups(series, VodDuplicateHandlingMode.GROUPED).flatMap { group ->
                    val anchor = group.members.minOf(Series::id)
                    group.members.map { VodGroupMemberEntity(providerId, type.name, it.id, anchor, group.confidence.name) }
                }
            }
        }

    /** Returns null if the index was rebuilt while the page was being read; the caller reads again. */
    private suspend fun readPage(type: ContentType, request: VodGroupPageRequest): VodGroupPage? {
        val builtAt = dao.getState(request.providerId, type.name)?.builtAt
        val hidden = request.hiddenCategoryIds.toList()
        val anchors: List<Long>
        val members: List<VodGroupMemberRow>
        with(request) {
            if (type == ContentType.MOVIE) {
                anchors = dao.getMovieGroupPage(providerId, categoryId, hideProtected, sortBy, hidden, includeLikely, limit, offset)
                members = if (anchors.isEmpty()) emptyList()
                    else dao.getMovieGroupMembers(providerId, categoryId, hideProtected, sortBy, hidden, includeLikely, anchors)
            } else {
                anchors = dao.getSeriesGroupPage(providerId, categoryId, hideProtected, sortBy, hidden, includeLikely, limit, offset)
                members = if (anchors.isEmpty()) emptyList()
                    else dao.getSeriesGroupMembers(providerId, categoryId, hideProtected, sortBy, hidden, includeLikely, anchors)
            }
        }
        val total = groupCount(type, request, hidden)
        if (dao.getState(request.providerId, type.name)?.builtAt != builtAt) return null
        val membersByAnchor = members.groupBy { it.anchorId }
        val slots = anchors.map { anchor ->
            membersByAnchor[anchor]?.let { rows ->
                VodGroupSlot(rows.map { it.contentId }, VodDuplicateConfidence.valueOf(rows.first().confidence))
            } ?: VodGroupSlot(listOf(anchor), null)
        }
        return VodGroupPage(slots, total)
    }

    /**
     * The count is a second full pass, so it is kept until Room reports a write to a table it reads.
     * Every page after the first then costs one pass.
     */
    private suspend fun groupCount(type: ContentType, request: VodGroupPageRequest, hidden: List<Long>): Int {
        ensureCountObserver()
        val key = type to request.copy(offset = 0, limit = 0)
        countCache[key]?.let { return it }
        val generation = countGeneration.get()
        val count = with(request) {
            if (type == ContentType.MOVIE) dao.countMovieGroups(providerId, categoryId, hideProtected, sortBy, hidden, includeLikely)
            else dao.countSeriesGroups(providerId, categoryId, hideProtected, sortBy, hidden, includeLikely)
        }
        if (countGeneration.get() == generation) countCache[key] = count
        return count
    }

    private fun ensureCountObserver() {
        if (countObserverAdded) return
        synchronized(countCache) {
            if (countObserverAdded) return
            database.invalidationTracker.addObserver(
                object : InvalidationTracker.Observer(arrayOf("movies", "series", "vod_group_members")) {
                    override fun onInvalidated(tables: Set<String>) {
                        countGeneration.incrementAndGet()
                        countCache.clear()
                    }
                }
            )
            countObserverAdded = true
        }
    }

    private suspend fun ensureTriggers() {
        if (triggersReady) return
        triggerLock.withLock {
            if (triggersReady) return
            withContext(Dispatchers.IO) {
                val db = database.openHelper.writableDatabase
                TRIGGERS.forEach(db::execSQL)
            }
            triggersReady = true
        }
    }

    private companion object {
        const val TAG = "VodGroupIndex"
        const val INSERT_CHUNK = 500
        const val MAX_HIDDEN_CATEGORY_IDS = 500

        private fun markDirty(type: String, providerFilter: String) =
            "UPDATE vod_group_index_state SET dirty = 1 WHERE $providerFilter AND content_type = '$type' AND dirty = 0;"

        // Versioned names: a changed definition needs a new name, since IF NOT EXISTS keeps the old one.
        val TRIGGERS = listOf(
            "CREATE TRIGGER IF NOT EXISTS vod_group_movies_ai_v1 AFTER INSERT ON movies BEGIN " +
                markDirty("MOVIE", "provider_id = NEW.provider_id") + " END",
            "CREATE TRIGGER IF NOT EXISTS vod_group_movies_ad_v1 AFTER DELETE ON movies BEGIN " +
                markDirty("MOVIE", "provider_id = OLD.provider_id") + " END",
            "CREATE TRIGGER IF NOT EXISTS vod_group_movies_au_v1 " +
                "AFTER UPDATE OF name, tmdb_id, release_date, year, duration_seconds, provider_id ON movies " +
                "WHEN OLD.name IS NOT NEW.name OR OLD.tmdb_id IS NOT NEW.tmdb_id " +
                "OR OLD.release_date IS NOT NEW.release_date OR OLD.year IS NOT NEW.year " +
                "OR OLD.duration_seconds IS NOT NEW.duration_seconds OR OLD.provider_id IS NOT NEW.provider_id BEGIN " +
                markDirty("MOVIE", "provider_id IN (OLD.provider_id, NEW.provider_id)") + " END",
            "CREATE TRIGGER IF NOT EXISTS vod_group_series_ai_v1 AFTER INSERT ON series BEGIN " +
                markDirty("SERIES", "provider_id = NEW.provider_id") + " END",
            "CREATE TRIGGER IF NOT EXISTS vod_group_series_ad_v1 AFTER DELETE ON series BEGIN " +
                markDirty("SERIES", "provider_id = OLD.provider_id") + " END",
            "CREATE TRIGGER IF NOT EXISTS vod_group_series_au_v1 " +
                "AFTER UPDATE OF name, tmdb_id, release_date, episode_run_time, provider_id ON series " +
                "WHEN OLD.name IS NOT NEW.name OR OLD.tmdb_id IS NOT NEW.tmdb_id " +
                "OR OLD.release_date IS NOT NEW.release_date OR OLD.episode_run_time IS NOT NEW.episode_run_time " +
                "OR OLD.provider_id IS NOT NEW.provider_id BEGIN " +
                markDirty("SERIES", "provider_id IN (OLD.provider_id, NEW.provider_id)") + " END"
        )
    }
}
