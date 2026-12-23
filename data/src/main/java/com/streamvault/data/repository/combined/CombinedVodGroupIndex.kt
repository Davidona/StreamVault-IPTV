package com.streamvault.data.repository.combined

import android.util.Log
import androidx.room.withTransaction
import com.streamvault.data.local.StreamVaultDatabase
import com.streamvault.data.local.dao.VodGroupMemberRow
import com.streamvault.data.local.entity.CombinedVodGroupMemberEntity
import com.streamvault.data.local.entity.CombinedVodGroupStateEntity
import com.streamvault.data.repository.VodGroupPage
import com.streamvault.data.repository.VodGroupSlot
import com.streamvault.data.util.findCrossProviderMovieGroups
import com.streamvault.data.util.findCrossProviderSeriesGroups
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.Movie
import com.streamvault.domain.model.Series
import com.streamvault.domain.model.VodDuplicateConfidence
import com.streamvault.domain.model.VodDuplicateHandlingMode
import java.util.concurrent.ConcurrentHashMap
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

/** One page of a combined source's "All" list, grouped across its providers. */
internal data class CombinedGroupPageRequest(
    val profileId: Long,
    /** Enabled members, highest priority first. */
    val providerIds: List<Long>,
    val hideProtected: Boolean,
    val sortBy: String,
    /** `providerId:categoryId` of hidden member categories. */
    val hiddenCategoryKeys: Set<String>,
    val includeLikely: Boolean,
    val offset: Int,
    val limit: Int
)

/**
 * Stored duplicate groups across a combined source's providers (Phase 5, stage C). Grouping a large combined
 * catalogue takes seconds (spike 0c: 4.6 s for 180,000 movies), so it is never done on a browse: [page] returns null
 * until a background build has finished, and the caller lists the providers' titles without cross-provider groups
 * meanwhile. A stale index (a member's titles changed, or the members did) is served while it is rebuilt.
 */
@Singleton
class CombinedVodGroupIndex @Inject constructor(
    private val database: StreamVaultDatabase
) {
    private val dao get() = database.combinedVodGroupDao()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val locks = ConcurrentHashMap<String, Mutex>()
    private val triggerLock = Mutex()

    @Volatile
    private var triggersReady = false

    /** Starts a build in the background when the groups are missing or stale. Cheap when they are current. */
    internal fun warmUp(profileId: Long, providerIds: List<Long>, type: ContentType) {
        if (providerIds.size < 2) return
        scope.launch {
            try {
                if (needsBuild(profileId, providerIds, type)) rebuild(profileId, providerIds, type)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.w(TAG, "Combined ${type.name} group build failed for combined source $profileId", error)
            }
        }
    }

    /** Row ids grouped with [contentId] in "All", itself included; empty when it is in no stored group. */
    internal suspend fun groupContentIds(
        profileId: Long,
        type: ContentType,
        contentId: Long,
        includeLikely: Boolean
    ): List<Long> = dao.getGroupContentIds(profileId, type.name, contentId, includeLikely)

    /** The page, or null when no groups have been built yet (a build is then started). */
    internal suspend fun page(type: ContentType, request: CombinedGroupPageRequest): VodGroupPage? {
        if (type != ContentType.MOVIE && type != ContentType.SERIES) return null
        if (request.providerIds.size < 2 || request.hiddenCategoryKeys.size > MAX_HIDDEN_CATEGORY_KEYS) return null
        return try {
            ensureTriggers()
            val state = dao.getState(request.profileId, type.name)
            if (state == null || state.builtAt == 0L) {
                warmUp(request.profileId, request.providerIds, type)
                return null
            }
            if (state.isStale(request.providerIds)) warmUp(request.profileId, request.providerIds, type)
            readPage(type, request) ?: readPage(type, request)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Log.w(TAG, "Combined groups unavailable for combined source ${request.profileId}", error)
            null
        }
    }

    private suspend fun needsBuild(profileId: Long, providerIds: List<Long>, type: ContentType): Boolean {
        ensureTriggers()
        val state = dao.getState(profileId, type.name)
        return state == null || state.builtAt == 0L || state.isStale(providerIds)
    }

    private fun CombinedVodGroupStateEntity.isStale(providerIds: List<Long>): Boolean =
        dirty || builtAt < 0L || membersKey != membersKeyOf(providerIds)

    internal suspend fun rebuild(profileId: Long, providerIds: List<Long>, type: ContentType) {
        locks.getOrPut("$profileId:${type.name}") { Mutex() }.withLock {
            val key = membersKeyOf(providerIds)
            val before = dao.getState(profileId, type.name)
            if (before != null && before.builtAt > 0L && !before.dirty && before.membersKey == key) return
            // As in RoomVodGroupIndex: clear the flag before reading rows, keep builtAt negative until committed.
            dao.upsertState(
                CombinedVodGroupStateEntity(profileId, type.name, key, dirty = false, builtAt = -abs(before?.builtAt ?: 0L))
            )
            try {
                val startedAt = System.nanoTime()
                val members = withContext(Dispatchers.Default) { computeMembers(profileId, providerIds, type) }
                database.withTransaction {
                    dao.deleteMembers(profileId, type.name)
                    members.chunked(INSERT_CHUNK).forEach { dao.insertMembers(it) }
                    dao.markBuilt(profileId, type.name, System.currentTimeMillis())
                }
                Log.i(
                    TAG,
                    "Built combined ${type.name} groups source=$profileId providers=${providerIds.size} " +
                        "members=${members.size} elapsedMs=${(System.nanoTime() - startedAt) / 1_000_000}"
                )
            } catch (error: Throwable) {
                withContext(NonCancellable) { dao.markDirty(profileId, type.name) }
                throw error
            }
        }
    }

    private suspend fun computeMembers(
        profileId: Long,
        providerIds: List<Long>,
        type: ContentType
    ): List<CombinedVodGroupMemberEntity> = when (type) {
        ContentType.MOVIE -> {
            val movies = providerIds.flatMap { providerId ->
                database.movieDao().getGroupingRows(providerId, null, false, "TITLE").map {
                    Movie(
                        id = it.id, name = it.name, providerId = providerId, tmdbId = it.tmdbId,
                        releaseDate = it.releaseDate, year = it.year, durationSeconds = it.durationSeconds
                    )
                }
            }
            findCrossProviderMovieGroups(movies, VodDuplicateHandlingMode.GROUPED).flatMap { group ->
                val anchor = group.members.minOf(Movie::id)
                group.members.map { CombinedVodGroupMemberEntity(profileId, type.name, it.id, anchor, group.confidence.name) }
            }
        }
        else -> {
            val series = providerIds.flatMap { providerId ->
                database.seriesDao().getGroupingRows(providerId, null, false, "TITLE").map {
                    Series(
                        id = it.id, name = it.name, providerId = providerId, tmdbId = it.tmdbId,
                        releaseDate = it.releaseDate, episodeRunTime = it.episodeRunTime
                    )
                }
            }
            findCrossProviderSeriesGroups(series, VodDuplicateHandlingMode.GROUPED).flatMap { group ->
                val anchor = group.members.minOf(Series::id)
                group.members.map { CombinedVodGroupMemberEntity(profileId, type.name, it.id, anchor, group.confidence.name) }
            }
        }
    }

    /** Null if the groups were rebuilt while the page was being read; the caller reads again. */
    private suspend fun readPage(type: ContentType, request: CombinedGroupPageRequest): VodGroupPage? {
        val builtAt = dao.getState(request.profileId, type.name)?.builtAt
        val hidden = request.hiddenCategoryKeys.toList()
        val anchors: List<Long>
        val members: List<VodGroupMemberRow>
        val total: Int
        with(request) {
            if (type == ContentType.MOVIE) {
                anchors = dao.getMovieGroupPage(profileId, providerIds, hideProtected, sortBy, hidden, includeLikely, limit, offset)
                members = if (anchors.isEmpty()) emptyList()
                    else dao.getMovieGroupMembers(profileId, providerIds, hideProtected, hidden, includeLikely, anchors)
                total = dao.countMovieGroups(profileId, providerIds, hideProtected, hidden, includeLikely)
            } else {
                anchors = dao.getSeriesGroupPage(profileId, providerIds, hideProtected, sortBy, hidden, includeLikely, limit, offset)
                members = if (anchors.isEmpty()) emptyList()
                    else dao.getSeriesGroupMembers(profileId, providerIds, hideProtected, hidden, includeLikely, anchors)
                total = dao.countSeriesGroups(profileId, providerIds, hideProtected, hidden, includeLikely)
            }
        }
        if (dao.getState(request.profileId, type.name)?.builtAt != builtAt) return null
        val membersByAnchor = members.groupBy { it.anchorId }
        val slots = anchors.map { anchor ->
            membersByAnchor[anchor]?.let { rows ->
                VodGroupSlot(rows.map { it.contentId }, VodDuplicateConfidence.valueOf(rows.first().confidence))
            } ?: VodGroupSlot(listOf(anchor), null)
        }
        return VodGroupPage(slots, total)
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

    internal companion object {
        private const val TAG = "CombinedVodGroupIndex"
        private const val INSERT_CHUNK = 500
        private const val MAX_HIDDEN_CATEGORY_KEYS = 500

        fun membersKeyOf(providerIds: List<Long>): String = providerIds.sorted().joinToString(",")

        private fun markDirty(type: String, providerExpression: String) =
            "UPDATE combined_vod_group_state SET dirty = 1 WHERE content_type = '$type' AND dirty = 0 AND profile_id IN " +
                "(SELECT profile_id FROM combined_m3u_profile_members WHERE provider_id IN ($providerExpression));"

        // Versioned names: a changed definition needs a new name, since IF NOT EXISTS keeps the old one.
        private val TRIGGERS = listOf(
            "CREATE TRIGGER IF NOT EXISTS combined_vod_group_movies_ai_v1 AFTER INSERT ON movies BEGIN " +
                markDirty("MOVIE", "NEW.provider_id") + " END",
            "CREATE TRIGGER IF NOT EXISTS combined_vod_group_movies_ad_v1 AFTER DELETE ON movies BEGIN " +
                markDirty("MOVIE", "OLD.provider_id") + " END",
            "CREATE TRIGGER IF NOT EXISTS combined_vod_group_movies_au_v1 " +
                "AFTER UPDATE OF name, tmdb_id, release_date, year, duration_seconds, provider_id ON movies " +
                "WHEN OLD.name IS NOT NEW.name OR OLD.tmdb_id IS NOT NEW.tmdb_id " +
                "OR OLD.release_date IS NOT NEW.release_date OR OLD.year IS NOT NEW.year " +
                "OR OLD.duration_seconds IS NOT NEW.duration_seconds OR OLD.provider_id IS NOT NEW.provider_id BEGIN " +
                markDirty("MOVIE", "OLD.provider_id, NEW.provider_id") + " END",
            "CREATE TRIGGER IF NOT EXISTS combined_vod_group_series_ai_v1 AFTER INSERT ON series BEGIN " +
                markDirty("SERIES", "NEW.provider_id") + " END",
            "CREATE TRIGGER IF NOT EXISTS combined_vod_group_series_ad_v1 AFTER DELETE ON series BEGIN " +
                markDirty("SERIES", "OLD.provider_id") + " END",
            "CREATE TRIGGER IF NOT EXISTS combined_vod_group_series_au_v1 " +
                "AFTER UPDATE OF name, tmdb_id, release_date, episode_run_time, provider_id ON series " +
                "WHEN OLD.name IS NOT NEW.name OR OLD.tmdb_id IS NOT NEW.tmdb_id " +
                "OR OLD.release_date IS NOT NEW.release_date OR OLD.episode_run_time IS NOT NEW.episode_run_time " +
                "OR OLD.provider_id IS NOT NEW.provider_id BEGIN " +
                markDirty("SERIES", "OLD.provider_id, NEW.provider_id") + " END"
        )
    }
}
