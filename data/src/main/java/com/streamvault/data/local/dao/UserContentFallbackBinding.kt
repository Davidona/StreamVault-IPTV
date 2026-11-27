package com.streamvault.data.local.dao

import androidx.room.ColumnInfo
import com.streamvault.data.matching.CatalogContentMatcher

/**
 * State recorded right before a catalog write, so the binder's fallback rebind
 * (docs/review/PLAN-stable-content-identity.md section 3 step 4) can tell the rows that write
 * inserted from the rows that were already there.
 *
 * Every catalog table uses AUTOINCREMENT, so ids are never reused and every row inserted after
 * the capture has `id > *FloorId`. The floors are the global `MAX(id)` (an O(1) lookup); the
 * candidate queries add the provider filter. The hints are the catalog values of the rows user
 * content pointed at before the write (TMDB id, category and year are not stored on user rows),
 * keyed by catalog row id.
 */
data class UserContentBindingFloor(
    val channelFloorId: Long,
    val movieFloorId: Long,
    val seriesFloorId: Long,
    val episodeFloorId: Long,
    val channelHints: Map<Long, CatalogRowHint> = emptyMap(),
    val movieHints: Map<Long, CatalogRowHint> = emptyMap(),
    val seriesHints: Map<Long, CatalogRowHint> = emptyMap()
)

/** Catalog values of one row, used as fallback hints for the user rows pointing at it. */
data class CatalogRowHint(
    @ColumnInfo(name = "id") val id: Long,
    @ColumnInfo(name = "name") val name: String?,
    @ColumnInfo(name = "url") val url: String?,
    @ColumnInfo(name = "tmdb_id") val tmdbId: Long?,
    @ColumnInfo(name = "category_name") val categoryName: String?,
    @ColumnInfo(name = "year") val year: String?
)

/** A catalog row inserted by the current write (id above the floor). */
data class FallbackCandidateRow(
    @ColumnInfo(name = "id") val id: Long,
    @ColumnInfo(name = "remote_key") val remoteKey: String?,
    @ColumnInfo(name = "name") val name: String?,
    @ColumnInfo(name = "url") val url: String?,
    @ColumnInfo(name = "tmdb_id") val tmdbId: Long?,
    @ColumnInfo(name = "category_name") val categoryName: String?,
    @ColumnInfo(name = "year") val year: String?,
    @ColumnInfo(name = "parent_id") val parentId: Long?,
    @ColumnInfo(name = "season_number") val seasonNumber: Int?,
    @ColumnInfo(name = "episode_number") val episodeNumber: Int?
)

data class FallbackOrphanFavorite(
    @ColumnInfo(name = "id") val id: Long,
    @ColumnInfo(name = "content_type") val contentType: String,
    @ColumnInfo(name = "content_id") val contentId: Long,
    @ColumnInfo(name = "group_key") val groupKey: Long,
    @ColumnInfo(name = "match_title") val matchTitle: String?,
    @ColumnInfo(name = "match_url") val matchUrl: String?
)

data class FallbackOrphanHistory(
    @ColumnInfo(name = "id") val id: Long,
    @ColumnInfo(name = "content_type") val contentType: String,
    @ColumnInfo(name = "content_id") val contentId: Long,
    @ColumnInfo(name = "title") val title: String?,
    @ColumnInfo(name = "stream_url") val streamUrl: String?,
    @ColumnInfo(name = "series_id") val seriesId: Long?,
    @ColumnInfo(name = "season_number") val seasonNumber: Int?,
    @ColumnInfo(name = "episode_number") val episodeNumber: Int?
)

data class FallbackOrphanPreference(
    @ColumnInfo(name = "id") val id: Long,
    @ColumnInfo(name = "channel_id") val channelId: Long,
    @ColumnInfo(name = "match_title") val matchTitle: String?
)

/** Counts of one fallback pass. */
internal data class UserContentFallbackCounts(
    val favorites: Int = 0,
    val history: Int = 0,
    val preferences: Int = 0,
    val episodeSeriesRepointed: Int = 0
) {
    val rebound: Int get() = favorites + history + preferences
}

internal object UserContentFallbackSql {
    private const val SERIES_KEY = UserContentKeySql.SERIES_KEY

    const val MAX_CHANNEL_ID = "SELECT COALESCE(MAX(id), 0) FROM channels"
    const val MAX_MOVIE_ID = "SELECT COALESCE(MAX(id), 0) FROM movies"
    const val MAX_SERIES_ID = "SELECT COALESCE(MAX(id), 0) FROM series"
    const val MAX_EPISODE_ID = "SELECT COALESCE(MAX(id), 0) FROM episodes"

    // Hints of the catalog rows user content points at (user tables are small; catalog by PK).

    const val CHANNEL_HINTS =
        "SELECT c.id AS id, c.name AS name, c.stream_url AS url, NULL AS tmdb_id, " +
            "c.category_name AS category_name, NULL AS year FROM channels c " +
            "WHERE c.provider_id = :providerId AND c.id IN (" +
            "SELECT f.content_id FROM favorites f WHERE f.provider_id = :providerId AND f.content_type = 'LIVE' " +
            "UNION SELECT h.content_id FROM playback_history h WHERE h.provider_id = :providerId AND h.content_type = 'LIVE' " +
            "UNION SELECT p.channel_id FROM channel_preferences p WHERE p.provider_id = :providerId)"

    const val MOVIE_HINTS =
        "SELECT m.id AS id, m.name AS name, m.stream_url AS url, m.tmdb_id AS tmdb_id, " +
            "m.category_name AS category_name, m.year AS year FROM movies m " +
            "WHERE m.provider_id = :providerId AND m.id IN (" +
            "SELECT f.content_id FROM favorites f WHERE f.provider_id = :providerId AND f.content_type IN ('MOVIE', 'VOD') " +
            "UNION SELECT h.content_id FROM playback_history h WHERE h.provider_id = :providerId AND h.content_type IN ('MOVIE', 'VOD'))"

    /** Includes the series of episode history rows, so they can follow a renumbered series. */
    const val SERIES_HINTS =
        "SELECT s.id AS id, s.name AS name, NULL AS url, s.tmdb_id AS tmdb_id, " +
            "s.category_name AS category_name, SUBSTR(s.release_date, 1, 4) AS year FROM series s " +
            "WHERE s.provider_id = :providerId AND s.id IN (" +
            "SELECT f.content_id FROM favorites f WHERE f.provider_id = :providerId AND f.content_type = 'SERIES' " +
            "UNION SELECT h.content_id FROM playback_history h WHERE h.provider_id = :providerId AND h.content_type = 'SERIES' " +
            "UNION SELECT h.series_id FROM playback_history h WHERE h.provider_id = :providerId " +
            "AND h.content_type = 'SERIES_EPISODE' AND h.series_id IS NOT NULL)"

    // Rows still unbound after the exact rebind.

    const val ORPHAN_FAVORITES =
        "SELECT id, content_type, content_id, group_key, match_title, match_url FROM favorites " +
            "WHERE provider_id = :providerId AND content_type IN (:contentTypes) " +
            "AND ${UserContentBindingSql.FAVORITE_BOUND} = 0 ORDER BY id"

    const val ORPHAN_HISTORY =
        "SELECT id, content_type, content_id, title, stream_url, series_id, season_number, episode_number " +
            "FROM playback_history WHERE provider_id = :providerId AND content_type IN (:contentTypes) " +
            "AND ${UserContentBindingSql.HISTORY_BOUND} = 0 ORDER BY last_watched_at DESC, id DESC"

    const val ORPHAN_PREFERENCES =
        "SELECT id, channel_id, match_title FROM channel_preferences WHERE provider_id = :providerId " +
            "AND NOT EXISTS (SELECT 1 FROM channels c WHERE c.id = channel_preferences.channel_id " +
            "AND c.provider_id = channel_preferences.provider_id) ORDER BY updated_at DESC, id DESC"

    // Candidates: rows of the provider above the floor, paged by id. Each catalog table has an
    // index led by provider_id, whose implicit trailing rowid serves `id > :afterId` in order.

    const val CHANNEL_CANDIDATES =
        "SELECT id, CAST(stream_id AS TEXT) AS remote_key, name, stream_url AS url, NULL AS tmdb_id, " +
            "category_name, NULL AS year, NULL AS parent_id, NULL AS season_number, NULL AS episode_number " +
            "FROM channels WHERE provider_id = :providerId AND id > :afterId ORDER BY id LIMIT :limit"

    const val MOVIE_CANDIDATES =
        "SELECT id, CAST(stream_id AS TEXT) AS remote_key, name, stream_url AS url, tmdb_id, " +
            "category_name, year, NULL AS parent_id, NULL AS season_number, NULL AS episode_number " +
            "FROM movies WHERE provider_id = :providerId AND id > :afterId ORDER BY id LIMIT :limit"

    const val SERIES_CANDIDATES =
        "SELECT s.id AS id, ($SERIES_KEY) AS remote_key, s.name AS name, NULL AS url, s.tmdb_id AS tmdb_id, " +
            "s.category_name AS category_name, SUBSTR(s.release_date, 1, 4) AS year, NULL AS parent_id, " +
            "NULL AS season_number, NULL AS episode_number " +
            "FROM series s WHERE s.provider_id = :providerId AND s.id > :afterId ORDER BY s.id LIMIT :limit"

    const val EPISODE_CANDIDATES =
        "SELECT id, CAST(episode_id AS TEXT) AS remote_key, title AS name, stream_url AS url, NULL AS tmdb_id, " +
            "NULL AS category_name, NULL AS year, series_id AS parent_id, season_number, episode_number " +
            "FROM episodes WHERE provider_id = :providerId AND id > :afterId ORDER BY id LIMIT :limit"

    // Claims: a bound row of the same partition already points at the candidate.

    const val FAVORITE_CLAIMED =
        "SELECT EXISTS (SELECT 1 FROM favorites WHERE provider_id = :providerId AND content_type = :contentType " +
            "AND group_key = :groupKey AND content_id = :contentId)"

    const val HISTORY_CLAIMED =
        "SELECT EXISTS (SELECT 1 FROM playback_history WHERE provider_id = :providerId " +
            "AND content_type = :contentType AND content_id = :contentId)"

    const val PREFERENCE_CLAIMED = "SELECT EXISTS (SELECT 1 FROM channel_preferences WHERE channel_id = :channelId)"

    const val SERIES_EXISTS = "SELECT EXISTS (SELECT 1 FROM series WHERE id = :seriesId AND provider_id = :providerId)"

    // Writes. Only `content_id` / `channel_id` and the identity move, so groups and positions survive.

    const val REBIND_FAVORITE =
        "UPDATE OR IGNORE favorites SET content_id = :contentId, remote_content_id = :remoteKey, " +
            "catalog_missing_since = NULL WHERE id = :id"

    const val REBIND_HISTORY =
        "UPDATE OR IGNORE playback_history SET content_id = :contentId, remote_content_id = :remoteKey, " +
            "series_id = COALESCE(:seriesId, series_id), catalog_missing_since = NULL WHERE id = :id"

    const val REBIND_PREFERENCE =
        "UPDATE OR IGNORE channel_preferences SET channel_id = :channelId, remote_content_id = :remoteKey, " +
            "catalog_missing_since = NULL WHERE id = :id"

    const val REPOINT_EPISODE_HISTORY_SERIES =
        "UPDATE playback_history SET series_id = :seriesId, " +
            "parent_remote_content_id = COALESCE(:parentKey, parent_remote_content_id) WHERE id = :id"
}

/**
 * Fallback rebind for user rows the exact key rebind could not resolve, typically because the
 * provider renumbered the item (Xtream/Stalker stream ids, Jellyfin re-ids).
 *
 * Only catalog rows inserted by the current write (`id > floor`) are candidates, paged by id and
 * filtered in memory down to rows that share a hint with some orphan, so the cost is bounded by
 * what the write inserted. Tiers, in order, each requiring exactly one candidate:
 *  1. normalised URL key (volatile tokens stripped); several hits are narrowed by title, category
 *     and year, otherwise the row stays unbound;
 *  2. TMDB id (> 0), movies and series only;
 *  3. episodes: same season and episode number within the already-resolved series;
 *  4. normalised title (not for episodes), with category name and then year as tie-breaks.
 * A tier that finds several candidates ends the search: the row stays orphaned. A candidate that
 * another row of the same partition (favorite group, history type, channel preference) already
 * points at, or claimed earlier in this pass, is never reused.
 */
internal object UserContentFallbackRebinder {
    private const val PAGE_SIZE = 500

    private enum class Table { CHANNELS, MOVIES, SERIES, EPISODES }

    private enum class Kind { FAVORITE, HISTORY, PREFERENCE }

    private class Orphan(
        val kind: Kind,
        val rowId: Long,
        val contentType: String,
        val table: Table,
        /** Favorites: group key; history: unused; preferences: unused. */
        val groupKey: Long,
        val title: String?,
        val url: String?,
        val hint: CatalogRowHint?,
        val seriesId: Long?,
        val seasonNumber: Int?,
        val episodeNumber: Int?,
        val oldContentId: Long
    ) {
        val urlKey: String? = CatalogContentMatcher.urlKey(url ?: hint?.url)
        val titleKey: String? = CatalogContentMatcher.titleKey(title ?: hint?.name)
        val tmdbId: Long? = hint?.tmdbId?.takeIf { it > 0L }
        val partition: String = "$kind|${if (kind == Kind.FAVORITE) "$contentType|$groupKey" else contentType}"
    }

    suspend fun rebind(
        queries: UserContentBindingQueries,
        providerId: Long,
        contentTypes: List<String>,
        floor: UserContentBindingFloor
    ): UserContentFallbackCounts {
        val orphans = loadOrphans(queries, providerId, contentTypes, floor)
        if (orphans.isEmpty()) return UserContentFallbackCounts()

        val claimed = HashSet<String>()
        var favorites = 0
        var history = 0
        var preferences = 0
        // Old series row id -> new series row (with its key), for episode rows of a renumbered series.
        val seriesMoves = HashMap<Long, FallbackCandidateRow>()

        suspend fun bindAll(table: Table, tableOrphans: List<Orphan>) {
            if (tableOrphans.isEmpty()) return
            val candidates = loadCandidates(queries, providerId, table, floorIdOf(floor, table), tableOrphans)
            if (candidates.isEmpty()) return
            for (orphan in tableOrphans) {
                val match = pick(orphan, candidates) ?: continue
                val claimKey = "${orphan.partition}|${match.id}"
                if (claimKey in claimed || isClaimed(queries, providerId, orphan, match.id)) continue
                val updated = when (orphan.kind) {
                    Kind.FAVORITE -> queries.bindingFallbackRebindFavorite(orphan.rowId, match.id, match.remoteKey)
                    Kind.HISTORY -> queries.bindingFallbackRebindHistory(
                        orphan.rowId,
                        match.id,
                        match.remoteKey,
                        if (table == Table.EPISODES) match.parentId else null
                    )
                    Kind.PREFERENCE -> queries.bindingFallbackRebindPreference(orphan.rowId, match.id, match.remoteKey)
                }
                if (updated <= 0) continue
                claimed += claimKey
                if (table == Table.SERIES) seriesMoves[orphan.oldContentId] = match
                when (orphan.kind) {
                    Kind.FAVORITE -> favorites++
                    Kind.HISTORY -> history++
                    Kind.PREFERENCE -> preferences++
                }
            }
        }

        val byTable = orphans.groupBy { it.table }
        bindAll(Table.CHANNELS, byTable[Table.CHANNELS].orEmpty())
        bindAll(Table.MOVIES, byTable[Table.MOVIES].orEmpty())
        bindAll(Table.SERIES, byTable[Table.SERIES].orEmpty())
        val repointed = if (ContentTypeNames.SERIES in contentTypes) {
            repointEpisodeHistorySeries(queries, providerId, floor, byTable[Table.EPISODES].orEmpty(), seriesMoves)
        } else {
            0
        }
        bindAll(Table.EPISODES, byTable[Table.EPISODES].orEmpty())
        return UserContentFallbackCounts(favorites, history, preferences, repointed)
    }

    /**
     * A series write cannot bind episode rows (the renumbered series has no episodes yet), but it
     * re-points their `series_id` and parent key at the new series so the series page finds them
     * and the later `EpisodeDao.replaceAll` can bind them by season/episode.
     */
    private suspend fun repointEpisodeHistorySeries(
        queries: UserContentBindingQueries,
        providerId: Long,
        floor: UserContentBindingFloor,
        episodeOrphans: List<Orphan>,
        seriesMoves: MutableMap<Long, FallbackCandidateRow>
    ): Int {
        val lostSeries = episodeOrphans
            .filter { it.kind == Kind.HISTORY && it.seriesId != null }
            .groupBy { requireNotNull(it.seriesId) }
            .filterKeys { oldSeriesId -> !queries.bindingFallbackSeriesExists(providerId, oldSeriesId) }
        if (lostSeries.isEmpty()) return 0
        val unresolved = lostSeries.keys.filter { it !in seriesMoves }.mapNotNull { oldSeriesId ->
            floor.seriesHints[oldSeriesId]?.let { hint ->
                Orphan(
                    kind = Kind.HISTORY, rowId = 0L, contentType = ContentTypeNames.SERIES, table = Table.SERIES,
                    groupKey = 0L, title = null, url = null, hint = hint, seriesId = null,
                    seasonNumber = null, episodeNumber = null, oldContentId = oldSeriesId
                )
            }
        }
        if (unresolved.isNotEmpty()) {
            val candidates = loadCandidates(queries, providerId, Table.SERIES, floor.seriesFloorId, unresolved)
            unresolved.forEach { probe -> pick(probe, candidates)?.let { seriesMoves[probe.oldContentId] = it } }
        }
        var repointed = 0
        lostSeries.forEach { (oldSeriesId, rows) ->
            val target = seriesMoves[oldSeriesId] ?: return@forEach
            rows.forEach { row ->
                repointed += queries.bindingFallbackRepointEpisodeHistorySeries(row.rowId, target.id, target.remoteKey)
            }
        }
        return repointed
    }

    private fun pick(orphan: Orphan, candidates: List<FallbackCandidateRow>): FallbackCandidateRow? {
        orphan.urlKey?.let { key ->
            val hits = candidates.filter { CatalogContentMatcher.urlKey(it.url) == key }
            if (hits.size == 1) return hits.single()
            if (hits.size > 1) return titleTieBreak(orphan, hits.filter { CatalogContentMatcher.titleKey(it.name) == orphan.titleKey })
        }
        if (orphan.table == Table.MOVIES || orphan.table == Table.SERIES) {
            orphan.tmdbId?.let { tmdbId ->
                val hits = candidates.filter { it.tmdbId == tmdbId }
                if (hits.size == 1) return hits.single()
                if (hits.size > 1) return null
            }
        }
        if (orphan.table == Table.EPISODES) {
            val seriesId = orphan.seriesId ?: return null
            val season = orphan.seasonNumber ?: return null
            val episode = orphan.episodeNumber ?: return null
            return candidates.filter {
                it.parentId == seriesId && it.seasonNumber == season && it.episodeNumber == episode
            }.singleOrNull()
        }
        val titleKey = orphan.titleKey ?: return null
        return titleTieBreak(orphan, candidates.filter { CatalogContentMatcher.titleKey(it.name) == titleKey })
    }

    private fun titleTieBreak(orphan: Orphan, hits: List<FallbackCandidateRow>): FallbackCandidateRow? {
        if (hits.isEmpty()) return null
        return CatalogContentMatcher.resolveTitleTieBreak(
            hits,
            listOf(
                orphan.hint?.categoryName to { row: FallbackCandidateRow -> row.categoryName },
                orphan.hint?.year to { row: FallbackCandidateRow -> row.year }
            )
        )
    }

    private suspend fun isClaimed(
        queries: UserContentBindingQueries,
        providerId: Long,
        orphan: Orphan,
        candidateId: Long
    ): Boolean = when (orphan.kind) {
        Kind.FAVORITE -> queries.bindingFallbackFavoriteClaimed(providerId, orphan.contentType, orphan.groupKey, candidateId)
        Kind.HISTORY -> queries.bindingFallbackHistoryClaimed(providerId, orphan.contentType, candidateId)
        Kind.PREFERENCE -> queries.bindingFallbackPreferenceClaimed(candidateId)
    }

    /** Pages the rows above the floor and keeps only those sharing a hint with an orphan. */
    private suspend fun loadCandidates(
        queries: UserContentBindingQueries,
        providerId: Long,
        table: Table,
        floorId: Long,
        orphans: List<Orphan>
    ): List<FallbackCandidateRow> {
        val urlKeys = orphans.mapNotNullTo(HashSet()) { it.urlKey }
        val titleKeys = orphans.mapNotNullTo(HashSet()) { it.titleKey }
        val tmdbIds = orphans.mapNotNullTo(HashSet()) { it.tmdbId }
        val coordinates = orphans.mapNotNullTo(HashSet()) { orphan ->
            val seriesId = orphan.seriesId ?: return@mapNotNullTo null
            val season = orphan.seasonNumber ?: return@mapNotNullTo null
            val episode = orphan.episodeNumber ?: return@mapNotNullTo null
            Triple(seriesId, season, episode)
        }
        val kept = ArrayList<FallbackCandidateRow>()
        var afterId = floorId
        while (true) {
            val page = when (table) {
                Table.CHANNELS -> queries.bindingFallbackChannelCandidates(providerId, afterId, PAGE_SIZE)
                Table.MOVIES -> queries.bindingFallbackMovieCandidates(providerId, afterId, PAGE_SIZE)
                Table.SERIES -> queries.bindingFallbackSeriesCandidates(providerId, afterId, PAGE_SIZE)
                Table.EPISODES -> queries.bindingFallbackEpisodeCandidates(providerId, afterId, PAGE_SIZE)
            }
            page.filterTo(kept) { row ->
                (urlKeys.isNotEmpty() && CatalogContentMatcher.urlKey(row.url) in urlKeys) ||
                    (row.tmdbId != null && row.tmdbId in tmdbIds) ||
                    (titleKeys.isNotEmpty() && CatalogContentMatcher.titleKey(row.name) in titleKeys) ||
                    (row.parentId != null && row.seasonNumber != null && row.episodeNumber != null &&
                        Triple(row.parentId, row.seasonNumber, row.episodeNumber) in coordinates)
            }
            if (page.size < PAGE_SIZE) break
            afterId = page.last().id
        }
        return kept
    }

    private suspend fun loadOrphans(
        queries: UserContentBindingQueries,
        providerId: Long,
        contentTypes: List<String>,
        floor: UserContentBindingFloor
    ): List<Orphan> {
        val result = ArrayList<Orphan>()
        queries.bindingFallbackOrphanFavorites(providerId, contentTypes).forEach { row ->
            val table = tableOf(row.contentType) ?: return@forEach
            result += Orphan(
                kind = Kind.FAVORITE, rowId = row.id, contentType = row.contentType, table = table,
                groupKey = row.groupKey, title = row.matchTitle, url = row.matchUrl,
                hint = hintOf(floor, table, row.contentId), seriesId = null, seasonNumber = null,
                episodeNumber = null, oldContentId = row.contentId
            )
        }
        queries.bindingFallbackOrphanHistory(providerId, contentTypes).forEach { row ->
            val table = tableOf(row.contentType) ?: return@forEach
            result += Orphan(
                kind = Kind.HISTORY, rowId = row.id, contentType = row.contentType, table = table,
                groupKey = 0L, title = row.title?.takeIf { it.isNotBlank() }, url = row.streamUrl?.takeIf { it.isNotBlank() },
                hint = hintOf(floor, table, row.contentId), seriesId = row.seriesId, seasonNumber = row.seasonNumber,
                episodeNumber = row.episodeNumber, oldContentId = row.contentId
            )
        }
        if (ContentTypeNames.LIVE in contentTypes) {
            queries.bindingFallbackOrphanPreferences(providerId).forEach { row ->
                result += Orphan(
                    kind = Kind.PREFERENCE, rowId = row.id, contentType = ContentTypeNames.LIVE, table = Table.CHANNELS,
                    groupKey = 0L, title = row.matchTitle, url = null,
                    hint = floor.channelHints[row.channelId], seriesId = null, seasonNumber = null,
                    episodeNumber = null, oldContentId = row.channelId
                )
            }
        }
        return result
    }

    private fun tableOf(contentType: String): Table? = when (contentType) {
        ContentTypeNames.LIVE -> Table.CHANNELS
        ContentTypeNames.MOVIE, ContentTypeNames.VOD -> Table.MOVIES
        ContentTypeNames.SERIES -> Table.SERIES
        ContentTypeNames.SERIES_EPISODE -> Table.EPISODES
        else -> null
    }

    private fun hintOf(floor: UserContentBindingFloor, table: Table, contentId: Long): CatalogRowHint? = when (table) {
        Table.CHANNELS -> floor.channelHints[contentId]
        Table.MOVIES -> floor.movieHints[contentId]
        Table.SERIES -> floor.seriesHints[contentId]
        Table.EPISODES -> null
    }

    private fun floorIdOf(floor: UserContentBindingFloor, table: Table): Long = when (table) {
        Table.CHANNELS -> floor.channelFloorId
        Table.MOVIES -> floor.movieFloorId
        Table.SERIES -> floor.seriesFloorId
        Table.EPISODES -> floor.episodeFloorId
    }
}
