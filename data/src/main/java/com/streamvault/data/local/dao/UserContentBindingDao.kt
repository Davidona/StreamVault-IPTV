package com.streamvault.data.local.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Transaction

/**
 * Re-points user rows (favorites, playback history, channel preferences) at the catalog row that
 * carries their stable key after a catalog write (docs/review/PLAN-stable-content-identity.md,
 * section 3, binder steps 1, 2, 3, 5 and 6; step 4, the fallback rebind, is in
 * UserContentFallbackBinding.kt).
 *
 * Every statement is driven by the user tables of one provider and content type, which are small,
 * and probes the catalog through its unique key indexes:
 * channels / movies `(provider_id, stream_id)`, series `(provider_id, series_id)` and
 * `(provider_id, provider_series_id)`, episodes `(provider_id, series_id, episode_id)`.
 * Nothing scans the catalog tables.
 *
 * "Bound" means the stored `content_id` / `channel_id` still exists in the catalog; an "orphan"
 * is a row whose catalog row is gone. `content_type` values outside the five known ones are
 * treated as bound so they are never rebound, stamped or purged.
 */
internal object UserContentBindingSql {
    private const val F = "favorites"
    private const val H = "playback_history"
    private const val O = "o"
    private const val P = "channel_preferences"

    // ── Bound checks ────────────────────────────────────────────────────────────────

    const val FAVORITE_BOUND =
        "(CASE $F.content_type " +
            "WHEN 'LIVE' THEN EXISTS (SELECT 1 FROM channels c WHERE c.id = $F.content_id AND c.provider_id = $F.provider_id) " +
            "WHEN 'MOVIE' THEN EXISTS (SELECT 1 FROM movies m WHERE m.id = $F.content_id AND m.provider_id = $F.provider_id) " +
            "WHEN 'VOD' THEN EXISTS (SELECT 1 FROM movies m WHERE m.id = $F.content_id AND m.provider_id = $F.provider_id) " +
            "WHEN 'SERIES' THEN EXISTS (SELECT 1 FROM series s WHERE s.id = $F.content_id AND s.provider_id = $F.provider_id) " +
            "WHEN 'SERIES_EPISODE' THEN EXISTS (SELECT 1 FROM episodes e WHERE e.id = $F.content_id AND e.provider_id = $F.provider_id) " +
            "ELSE 1 END)"

    const val HISTORY_BOUND =
        "(CASE $H.content_type " +
            "WHEN 'LIVE' THEN EXISTS (SELECT 1 FROM channels c WHERE c.id = $H.content_id AND c.provider_id = $H.provider_id) " +
            "WHEN 'MOVIE' THEN EXISTS (SELECT 1 FROM movies m WHERE m.id = $H.content_id AND m.provider_id = $H.provider_id) " +
            "WHEN 'VOD' THEN EXISTS (SELECT 1 FROM movies m WHERE m.id = $H.content_id AND m.provider_id = $H.provider_id) " +
            "WHEN 'SERIES' THEN EXISTS (SELECT 1 FROM series s WHERE s.id = $H.content_id AND s.provider_id = $H.provider_id) " +
            "WHEN 'SERIES_EPISODE' THEN EXISTS (SELECT 1 FROM episodes e WHERE e.id = $H.content_id AND e.provider_id = $H.provider_id) " +
            "ELSE 1 END)"

    private const val HISTORY_O_BOUND =
        "(CASE $O.content_type " +
            "WHEN 'LIVE' THEN EXISTS (SELECT 1 FROM channels c WHERE c.id = $O.content_id AND c.provider_id = $O.provider_id) " +
            "WHEN 'MOVIE' THEN EXISTS (SELECT 1 FROM movies m WHERE m.id = $O.content_id AND m.provider_id = $O.provider_id) " +
            "WHEN 'VOD' THEN EXISTS (SELECT 1 FROM movies m WHERE m.id = $O.content_id AND m.provider_id = $O.provider_id) " +
            "WHEN 'SERIES' THEN EXISTS (SELECT 1 FROM series s WHERE s.id = $O.content_id AND s.provider_id = $O.provider_id) " +
            "WHEN 'SERIES_EPISODE' THEN EXISTS (SELECT 1 FROM episodes e WHERE e.id = $O.content_id AND e.provider_id = $O.provider_id) " +
            "ELSE 1 END)"

    private const val PREFERENCE_BOUND =
        "EXISTS (SELECT 1 FROM channels c WHERE c.id = $P.channel_id AND c.provider_id = $P.provider_id)"

    private const val PREFERENCE_O_BOUND =
        "EXISTS (SELECT 1 FROM channels c WHERE c.id = $O.channel_id AND c.provider_id = $O.provider_id)"

    // ── Catalog row id for a stored key ─────────────────────────────────────────────

    /** Series key: non-blank `provider_series_id`, else `series_id` (see UserContentKeySql.SERIES_KEY). */
    private const val FAVORITE_SERIES_BY_KEY =
        "COALESCE(" +
            "(SELECT s.id FROM series s WHERE s.provider_id = $F.provider_id AND s.provider_series_id = $F.remote_content_id ORDER BY s.id LIMIT 1), " +
            "(SELECT s.id FROM series s WHERE s.provider_id = $F.provider_id AND s.series_id = CAST($F.remote_content_id AS INTEGER) " +
            "AND s.series_id > 0 AND TRIM(COALESCE(s.provider_series_id, '')) = '' AND CAST(s.series_id AS TEXT) = $F.remote_content_id))"

    private const val FAVORITE_SERIES_BY_PARENT =
        "COALESCE(" +
            "(SELECT s.id FROM series s WHERE s.provider_id = $F.provider_id AND s.provider_series_id = $F.parent_remote_content_id ORDER BY s.id LIMIT 1), " +
            "(SELECT s.id FROM series s WHERE s.provider_id = $F.provider_id AND s.series_id = CAST($F.parent_remote_content_id AS INTEGER) " +
            "AND s.series_id > 0 AND TRIM(COALESCE(s.provider_series_id, '')) = '' AND CAST(s.series_id AS TEXT) = $F.parent_remote_content_id))"

    private const val HISTORY_SERIES_BY_KEY =
        "COALESCE(" +
            "(SELECT s.id FROM series s WHERE s.provider_id = $H.provider_id AND s.provider_series_id = $H.remote_content_id ORDER BY s.id LIMIT 1), " +
            "(SELECT s.id FROM series s WHERE s.provider_id = $H.provider_id AND s.series_id = CAST($H.remote_content_id AS INTEGER) " +
            "AND s.series_id > 0 AND TRIM(COALESCE(s.provider_series_id, '')) = '' AND CAST(s.series_id AS TEXT) = $H.remote_content_id))"

    const val HISTORY_SERIES_BY_PARENT =
        "COALESCE(" +
            "(SELECT s.id FROM series s WHERE s.provider_id = $H.provider_id AND s.provider_series_id = $H.parent_remote_content_id ORDER BY s.id LIMIT 1), " +
            "(SELECT s.id FROM series s WHERE s.provider_id = $H.provider_id AND s.series_id = CAST($H.parent_remote_content_id AS INTEGER) " +
            "AND s.series_id > 0 AND TRIM(COALESCE(s.provider_series_id, '')) = '' AND CAST(s.series_id AS TEXT) = $H.parent_remote_content_id))"

    private const val FAVORITE_TARGET =
        "(CASE $F.content_type " +
            "WHEN 'LIVE' THEN (SELECT c.id FROM channels c WHERE c.provider_id = $F.provider_id " +
            "AND c.stream_id = CAST($F.remote_content_id AS INTEGER) AND CAST(c.stream_id AS TEXT) = $F.remote_content_id) " +
            "WHEN 'MOVIE' THEN (SELECT m.id FROM movies m WHERE m.provider_id = $F.provider_id " +
            "AND m.stream_id = CAST($F.remote_content_id AS INTEGER) AND CAST(m.stream_id AS TEXT) = $F.remote_content_id) " +
            "WHEN 'VOD' THEN (SELECT m.id FROM movies m WHERE m.provider_id = $F.provider_id " +
            "AND m.stream_id = CAST($F.remote_content_id AS INTEGER) AND CAST(m.stream_id AS TEXT) = $F.remote_content_id) " +
            "WHEN 'SERIES' THEN $FAVORITE_SERIES_BY_KEY " +
            "WHEN 'SERIES_EPISODE' THEN (SELECT e.id FROM episodes e WHERE e.provider_id = $F.provider_id " +
            "AND e.series_id = $FAVORITE_SERIES_BY_PARENT " +
            "AND e.episode_id = CAST($F.remote_content_id AS INTEGER) AND CAST(e.episode_id AS TEXT) = $F.remote_content_id) " +
            "END)"

    private const val HISTORY_TARGET =
        "(CASE $H.content_type " +
            "WHEN 'LIVE' THEN (SELECT c.id FROM channels c WHERE c.provider_id = $H.provider_id " +
            "AND c.stream_id = CAST($H.remote_content_id AS INTEGER) AND CAST(c.stream_id AS TEXT) = $H.remote_content_id) " +
            "WHEN 'MOVIE' THEN (SELECT m.id FROM movies m WHERE m.provider_id = $H.provider_id " +
            "AND m.stream_id = CAST($H.remote_content_id AS INTEGER) AND CAST(m.stream_id AS TEXT) = $H.remote_content_id) " +
            "WHEN 'VOD' THEN (SELECT m.id FROM movies m WHERE m.provider_id = $H.provider_id " +
            "AND m.stream_id = CAST($H.remote_content_id AS INTEGER) AND CAST(m.stream_id AS TEXT) = $H.remote_content_id) " +
            "WHEN 'SERIES' THEN $HISTORY_SERIES_BY_KEY " +
            "WHEN 'SERIES_EPISODE' THEN (SELECT e.id FROM episodes e WHERE e.provider_id = $H.provider_id " +
            "AND e.series_id = $HISTORY_SERIES_BY_PARENT " +
            "AND e.episode_id = CAST($H.remote_content_id AS INTEGER) AND CAST(e.episode_id AS TEXT) = $H.remote_content_id) " +
            "END)"

    private const val PREFERENCE_TARGET =
        "(SELECT c.id FROM channels c WHERE c.provider_id = $P.provider_id " +
            "AND c.stream_id = CAST($P.remote_content_id AS INTEGER) AND CAST(c.stream_id AS TEXT) = $P.remote_content_id)"

    private const val SCOPE = "provider_id = :providerId AND content_type IN (:contentTypes)"

    // ── Favorites ───────────────────────────────────────────────────────────────────

    private const val FAV_KEY = "COALESCE(${UserContentKeySql.FAVORITE_REMOTE_KEY}, remote_content_id)"
    private const val FAV_PARENT = "COALESCE(${UserContentKeySql.FAVORITE_PARENT_KEY}, parent_remote_content_id)"
    private const val FAV_TITLE = "COALESCE(${UserContentKeySql.FAVORITE_MATCH_TITLE}, match_title)"
    private const val FAV_URL = "COALESCE(${UserContentKeySql.FAVORITE_MATCH_URL}, match_url)"

    /** Step 1: catalog wins for bound rows; only rows whose values change are written. */
    const val REFRESH_BOUND_FAVORITES =
        "UPDATE favorites SET remote_content_id = $FAV_KEY, parent_remote_content_id = $FAV_PARENT, " +
            "match_title = $FAV_TITLE, match_url = $FAV_URL, catalog_missing_since = NULL " +
            "WHERE $SCOPE AND $FAVORITE_BOUND = 1 AND (catalog_missing_since IS NOT NULL " +
            "OR remote_content_id IS NOT $FAV_KEY OR parent_remote_content_id IS NOT $FAV_PARENT " +
            "OR match_title IS NOT $FAV_TITLE OR match_url IS NOT $FAV_URL)"

    /** Step 3: only `content_id` changes, so group, position and custom group survive. */
    const val REBIND_ORPHAN_FAVORITES =
        "UPDATE OR IGNORE favorites SET content_id = $FAVORITE_TARGET, catalog_missing_since = NULL " +
            "WHERE $SCOPE AND remote_content_id IS NOT NULL AND $FAVORITE_BOUND = 0 AND $FAVORITE_TARGET IS NOT NULL"

    /** Step 2: an orphan whose item already has a favorite in the same partition is a duplicate. */
    const val DELETE_COLLIDING_ORPHAN_FAVORITES =
        "DELETE FROM favorites WHERE $SCOPE AND remote_content_id IS NOT NULL AND $FAVORITE_BOUND = 0 " +
            "AND EXISTS (SELECT 1 FROM favorites b WHERE b.provider_id = favorites.provider_id " +
            "AND b.content_type = favorites.content_type AND b.group_key = favorites.group_key " +
            "AND b.content_id = $FAVORITE_TARGET)"

    /** Step 5. */
    const val STAMP_ORPHAN_FAVORITES =
        "UPDATE favorites SET catalog_missing_since = :now " +
            "WHERE $SCOPE AND catalog_missing_since IS NULL AND $FAVORITE_BOUND = 0"

    // ── Playback history ────────────────────────────────────────────────────────────

    private const val HIST_KEY = "COALESCE(${UserContentKeySql.HISTORY_REMOTE_KEY}, remote_content_id)"
    private const val HIST_PARENT = "COALESCE(${UserContentKeySql.HISTORY_PARENT_KEY}, parent_remote_content_id)"

    const val REFRESH_BOUND_HISTORY =
        "UPDATE playback_history SET remote_content_id = $HIST_KEY, parent_remote_content_id = $HIST_PARENT, " +
            "catalog_missing_since = NULL " +
            "WHERE $SCOPE AND $HISTORY_BOUND = 1 AND (catalog_missing_since IS NOT NULL " +
            "OR remote_content_id IS NOT $HIST_KEY OR parent_remote_content_id IS NOT $HIST_PARENT)"

    /** Episodes also move to the re-added series row. */
    const val REBIND_ORPHAN_HISTORY =
        "UPDATE OR IGNORE playback_history SET content_id = $HISTORY_TARGET, " +
            "series_id = CASE WHEN content_type = 'SERIES_EPISODE' THEN $HISTORY_SERIES_BY_PARENT ELSE series_id END, " +
            "catalog_missing_since = NULL " +
            "WHERE $SCOPE AND remote_content_id IS NOT NULL AND $HISTORY_BOUND = 0 AND $HISTORY_TARGET IS NOT NULL"

    /** Orphans that resolve to the bound row [H]: same key (and parent key for episodes). */
    private const val ORPHAN_OF_BOUND =
        "$O.provider_id = $H.provider_id AND $O.content_type = $H.content_type " +
            "AND $O.remote_content_id = $H.remote_content_id AND $O.id <> $H.id " +
            "AND ($O.content_type <> 'SERIES_EPISODE' OR $O.parent_remote_content_id = $H.parent_remote_content_id) " +
            "AND $HISTORY_O_BOUND = 0"

    private const val NEWER_ORPHAN =
        "FROM playback_history $O WHERE $ORPHAN_OF_BOUND AND $O.last_watched_at > $H.last_watched_at " +
            "ORDER BY $O.last_watched_at DESC, $O.id DESC LIMIT 1"

    /**
     * Step 2 for history: fold colliding orphans into the bound row before they are deleted. Keeps
     * the latest `last_watched_at`, the highest `watch_count`, and the resume state of whichever
     * row was watched last. (SET expressions see the pre-update row, so `$H.last_watched_at` is
     * the bound row's old value.)
     */
    const val MERGE_ORPHAN_HISTORY_INTO_BOUND =
        "UPDATE playback_history SET " +
            "last_watched_at = MAX(last_watched_at, COALESCE((SELECT MAX($O.last_watched_at) FROM playback_history $O WHERE $ORPHAN_OF_BOUND), last_watched_at)), " +
            "watch_count = MAX(watch_count, COALESCE((SELECT MAX($O.watch_count) FROM playback_history $O WHERE $ORPHAN_OF_BOUND), watch_count)), " +
            "resume_position_ms = COALESCE((SELECT $O.resume_position_ms $NEWER_ORPHAN), resume_position_ms), " +
            "total_duration_ms = COALESCE((SELECT $O.total_duration_ms $NEWER_ORPHAN), total_duration_ms), " +
            "watched_status = COALESCE((SELECT $O.watched_status $NEWER_ORPHAN), watched_status) " +
            "WHERE $SCOPE AND remote_content_id IS NOT NULL AND $HISTORY_BOUND = 1 " +
            "AND EXISTS (SELECT 1 FROM playback_history $O WHERE $ORPHAN_OF_BOUND)"

    const val DELETE_COLLIDING_ORPHAN_HISTORY =
        "DELETE FROM playback_history WHERE $SCOPE AND remote_content_id IS NOT NULL AND $HISTORY_BOUND = 0 " +
            "AND EXISTS (SELECT 1 FROM playback_history b WHERE b.provider_id = playback_history.provider_id " +
            "AND b.content_type = playback_history.content_type AND b.content_id = $HISTORY_TARGET)"

    /**
     * Episode rows whose episode is not loaded yet still follow their re-added series, so series
     * level progress and the series detail page find them; `content_id` is rebound after the
     * episode list is fetched (EpisodeDao.replaceAll).
     */
    const val REPOINT_ORPHAN_EPISODE_HISTORY_SERIES =
        "UPDATE playback_history SET series_id = $HISTORY_SERIES_BY_PARENT " +
            "WHERE provider_id = :providerId AND content_type = 'SERIES_EPISODE' " +
            "AND parent_remote_content_id IS NOT NULL AND $HISTORY_BOUND = 0 " +
            "AND $HISTORY_SERIES_BY_PARENT IS NOT NULL AND series_id IS NOT $HISTORY_SERIES_BY_PARENT"

    const val STAMP_ORPHAN_HISTORY =
        "UPDATE playback_history SET catalog_missing_since = :now " +
            "WHERE $SCOPE AND catalog_missing_since IS NULL AND $HISTORY_BOUND = 0"

    // ── Channel preferences ─────────────────────────────────────────────────────────

    private const val PREF_KEY =
        "COALESCE((SELECT CASE WHEN c.stream_id > 0 THEN CAST(c.stream_id AS TEXT) END FROM channels c " +
            "WHERE c.id = $P.channel_id AND c.provider_id = $P.provider_id), remote_content_id)"
    private const val PREF_TITLE =
        "COALESCE((SELECT c.name FROM channels c WHERE c.id = $P.channel_id AND c.provider_id = $P.provider_id), match_title)"

    const val REFRESH_BOUND_PREFERENCES =
        "UPDATE channel_preferences SET remote_content_id = $PREF_KEY, match_title = $PREF_TITLE, " +
            "catalog_missing_since = NULL " +
            "WHERE provider_id = :providerId AND $PREFERENCE_BOUND AND (catalog_missing_since IS NOT NULL " +
            "OR remote_content_id IS NOT $PREF_KEY OR match_title IS NOT $PREF_TITLE)"

    private const val ORPHAN_PREFERENCE_SAME_KEY =
        "$O.provider_id = $P.provider_id AND $O.remote_content_id = $P.remote_content_id " +
            "AND $O.id <> $P.id AND NOT $PREFERENCE_O_BOUND"

    /** `channel_id` is unique: when an orphan was changed more recently, it replaces the bound row. */
    const val DELETE_BOUND_PREFERENCES_SUPERSEDED_BY_ORPHAN =
        "DELETE FROM channel_preferences WHERE provider_id = :providerId AND remote_content_id IS NOT NULL " +
            "AND $PREFERENCE_BOUND AND EXISTS (SELECT 1 FROM channel_preferences $O " +
            "WHERE $ORPHAN_PREFERENCE_SAME_KEY AND $O.updated_at > $P.updated_at)"

    /** Only the most recently updated orphan per key is rebound; the others collide below. */
    const val REBIND_ORPHAN_PREFERENCES =
        "UPDATE OR IGNORE channel_preferences SET channel_id = $PREFERENCE_TARGET, catalog_missing_since = NULL " +
            "WHERE provider_id = :providerId AND remote_content_id IS NOT NULL AND NOT $PREFERENCE_BOUND " +
            "AND $PREFERENCE_TARGET IS NOT NULL AND NOT EXISTS (SELECT 1 FROM channel_preferences $O " +
            "WHERE $ORPHAN_PREFERENCE_SAME_KEY AND ($O.updated_at > $P.updated_at " +
            "OR ($O.updated_at = $P.updated_at AND $O.id > $P.id)))"

    const val DELETE_COLLIDING_ORPHAN_PREFERENCES =
        "DELETE FROM channel_preferences WHERE provider_id = :providerId AND remote_content_id IS NOT NULL " +
            "AND NOT $PREFERENCE_BOUND AND EXISTS (SELECT 1 FROM channel_preferences b WHERE b.channel_id = $PREFERENCE_TARGET)"

    const val STAMP_ORPHAN_PREFERENCES =
        "UPDATE channel_preferences SET catalog_missing_since = :now " +
            "WHERE provider_id = :providerId AND catalog_missing_since IS NULL AND NOT $PREFERENCE_BOUND"

    // ── Denormalised progress (same columns as MovieDao/EpisodeDao.syncWatchProgressFromHistory) ──

    const val SYNC_MOVIE_PROGRESS_FROM_HISTORY =
        "UPDATE movies SET " +
            "watch_progress = COALESCE((SELECT h.resume_position_ms FROM playback_history h WHERE h.content_id = movies.id " +
            "AND h.content_type = 'MOVIE' AND h.provider_id = movies.provider_id), 0), " +
            "watch_count = COALESCE((SELECT h.watch_count FROM playback_history h WHERE h.content_id = movies.id " +
            "AND h.content_type = 'MOVIE' AND h.provider_id = movies.provider_id), 0), " +
            "last_watched_at = COALESCE((SELECT h.last_watched_at FROM playback_history h WHERE h.content_id = movies.id " +
            "AND h.content_type = 'MOVIE' AND h.provider_id = movies.provider_id), 0) " +
            "WHERE provider_id = :providerId AND id IN (SELECT h.content_id FROM playback_history h " +
            "WHERE h.provider_id = :providerId AND h.content_type = 'MOVIE')"

    const val SYNC_EPISODE_PROGRESS_FROM_HISTORY =
        "UPDATE episodes SET " +
            "watch_progress = COALESCE((SELECT h.resume_position_ms FROM playback_history h WHERE h.content_id = episodes.id " +
            "AND h.content_type = 'SERIES_EPISODE' AND h.provider_id = episodes.provider_id), 0), " +
            "last_watched_at = COALESCE((SELECT h.last_watched_at FROM playback_history h WHERE h.content_id = episodes.id " +
            "AND h.content_type = 'SERIES_EPISODE' AND h.provider_id = episodes.provider_id), 0) " +
            "WHERE provider_id = :providerId AND id IN (SELECT h.content_id FROM playback_history h " +
            "WHERE h.provider_id = :providerId AND h.content_type = 'SERIES_EPISODE')"

    // ── Grace-period purge (plan section 4) ─────────────────────────────────────────

    private const val SECTION_SUCCESS_FAVORITE =
        "(CASE $F.content_type WHEN 'LIVE' THEN sm.last_live_success WHEN 'MOVIE' THEN sm.last_movie_success " +
            "WHEN 'VOD' THEN sm.last_movie_success WHEN 'SERIES' THEN sm.last_series_success " +
            "WHEN 'SERIES_EPISODE' THEN sm.last_series_success ELSE 0 END)"
    private const val SECTION_SUCCESS_HISTORY =
        "(CASE $H.content_type WHEN 'LIVE' THEN sm.last_live_success WHEN 'MOVIE' THEN sm.last_movie_success " +
            "WHEN 'VOD' THEN sm.last_movie_success WHEN 'SERIES' THEN sm.last_series_success " +
            "WHEN 'SERIES_EPISODE' THEN sm.last_series_success ELSE 0 END)"

    /**
     * An orphan is purged only when it has been missing since `cutoff` or earlier AND its section
     * synced successfully after the grace period ended (stamp + grace). That later sync is what
     * confirms the item is still gone: the sync that stamped the row does not count, so a box that
     * goes offline right after an item disappears never loses it. Rows bound again are never purged.
     */
    const val PURGE_EXPIRED_ORPHAN_FAVORITES =
        "DELETE FROM favorites WHERE catalog_missing_since IS NOT NULL AND catalog_missing_since <= :cutoff " +
            "AND $FAVORITE_BOUND = 0 AND EXISTS (SELECT 1 FROM sync_metadata sm WHERE sm.provider_id = $F.provider_id " +
            "AND $SECTION_SUCCESS_FAVORITE > $F.catalog_missing_since + :graceMillis)"

    const val PURGE_EXPIRED_ORPHAN_HISTORY =
        "DELETE FROM playback_history WHERE catalog_missing_since IS NOT NULL AND catalog_missing_since <= :cutoff " +
            "AND $HISTORY_BOUND = 0 AND EXISTS (SELECT 1 FROM sync_metadata sm WHERE sm.provider_id = $H.provider_id " +
            "AND $SECTION_SUCCESS_HISTORY > $H.catalog_missing_since + :graceMillis)"

    const val PURGE_EXPIRED_ORPHAN_PREFERENCES =
        "DELETE FROM channel_preferences WHERE catalog_missing_since IS NOT NULL AND catalog_missing_since <= :cutoff " +
            "AND NOT $PREFERENCE_BOUND AND EXISTS (SELECT 1 FROM sync_metadata sm WHERE sm.provider_id = $P.provider_id " +
            "AND sm.last_live_success > $P.catalog_missing_since + :graceMillis)"

    /** History rows whose item can still be opened (used by the Continue Watching / recent lists). */
    const val HISTORY_RESOLVABLE =
        "(CASE $H.content_type " +
            "WHEN 'SERIES_EPISODE' THEN EXISTS (SELECT 1 FROM episodes e WHERE e.id = $H.content_id AND e.provider_id = $H.provider_id) " +
            "OR ($H.series_id IS NOT NULL AND EXISTS (SELECT 1 FROM series s WHERE s.id = $H.series_id AND s.provider_id = $H.provider_id)) " +
            "ELSE $HISTORY_BOUND = 1 END)"
}

/** Counts of one binder pass, for logs and tests. */
data class UserContentBindingCounts(
    /** All rebound rows, exact and fallback. */
    val rebound: Int = 0,
    val merged: Int = 0,
    val droppedDuplicates: Int = 0,
    val stamped: Int = 0,
    /** The part of [rebound] resolved by the fallback tiers (URL key, TMDB id, title, season/episode). */
    val fallbackRebound: Int = 0
) {
    operator fun plus(other: UserContentBindingCounts) = UserContentBindingCounts(
        rebound = rebound + other.rebound,
        merged = merged + other.merged,
        droppedDuplicates = droppedDuplicates + other.droppedDuplicates,
        stamped = stamped + other.stamped,
        fallbackRebound = fallbackRebound + other.fallbackRebound
    )
}

data class UserContentPurgeCounts(
    val favorites: Int,
    val history: Int,
    val channelPreferences: Int
) {
    val total: Int get() = favorites + history + channelPreferences
}

/**
 * Binder statements. Catalog DAOs whose own `@Transaction` methods rewrite catalog rows
 * ([MovieDao], [SeriesDao], [EpisodeDao]) inherit this so they can bind inside that transaction;
 * [UserContentBindingDao] is the standalone entry point.
 */
interface UserContentBindingQueries {
    @Query(UserContentBindingSql.REFRESH_BOUND_FAVORITES)
    suspend fun bindingRefreshBoundFavorites(providerId: Long, contentTypes: List<String>): Int

    @Query(UserContentBindingSql.REBIND_ORPHAN_FAVORITES)
    suspend fun bindingRebindOrphanFavorites(providerId: Long, contentTypes: List<String>): Int

    @Query(UserContentBindingSql.DELETE_COLLIDING_ORPHAN_FAVORITES)
    suspend fun bindingDeleteCollidingOrphanFavorites(providerId: Long, contentTypes: List<String>): Int

    @Query(UserContentBindingSql.STAMP_ORPHAN_FAVORITES)
    suspend fun bindingStampOrphanFavorites(providerId: Long, contentTypes: List<String>, now: Long): Int

    @Query(UserContentBindingSql.REFRESH_BOUND_HISTORY)
    suspend fun bindingRefreshBoundHistory(providerId: Long, contentTypes: List<String>): Int

    @Query(UserContentBindingSql.REBIND_ORPHAN_HISTORY)
    suspend fun bindingRebindOrphanHistory(providerId: Long, contentTypes: List<String>): Int

    @Query(UserContentBindingSql.MERGE_ORPHAN_HISTORY_INTO_BOUND)
    suspend fun bindingMergeOrphanHistoryIntoBound(providerId: Long, contentTypes: List<String>): Int

    @Query(UserContentBindingSql.DELETE_COLLIDING_ORPHAN_HISTORY)
    suspend fun bindingDeleteCollidingOrphanHistory(providerId: Long, contentTypes: List<String>): Int

    @Query(UserContentBindingSql.REPOINT_ORPHAN_EPISODE_HISTORY_SERIES)
    suspend fun bindingRepointOrphanEpisodeHistorySeries(providerId: Long): Int

    @Query(UserContentBindingSql.STAMP_ORPHAN_HISTORY)
    suspend fun bindingStampOrphanHistory(providerId: Long, contentTypes: List<String>, now: Long): Int

    @Query(UserContentBindingSql.REFRESH_BOUND_PREFERENCES)
    suspend fun bindingRefreshBoundPreferences(providerId: Long): Int

    @Query(UserContentBindingSql.DELETE_BOUND_PREFERENCES_SUPERSEDED_BY_ORPHAN)
    suspend fun bindingDeleteBoundPreferencesSupersededByOrphan(providerId: Long): Int

    @Query(UserContentBindingSql.REBIND_ORPHAN_PREFERENCES)
    suspend fun bindingRebindOrphanPreferences(providerId: Long): Int

    @Query(UserContentBindingSql.DELETE_COLLIDING_ORPHAN_PREFERENCES)
    suspend fun bindingDeleteCollidingOrphanPreferences(providerId: Long): Int

    @Query(UserContentBindingSql.STAMP_ORPHAN_PREFERENCES)
    suspend fun bindingStampOrphanPreferences(providerId: Long, now: Long): Int

    @Query(UserContentBindingSql.SYNC_MOVIE_PROGRESS_FROM_HISTORY)
    suspend fun bindingSyncMovieProgressFromHistory(providerId: Long): Int

    @Query(UserContentBindingSql.SYNC_EPISODE_PROGRESS_FROM_HISTORY)
    suspend fun bindingSyncEpisodeProgressFromHistory(providerId: Long): Int

    // ── Fallback rebind (UserContentFallbackBinding.kt) ─────────────────────────────

    @Query(UserContentFallbackSql.MAX_CHANNEL_ID)
    suspend fun bindingMaxChannelId(): Long

    @Query(UserContentFallbackSql.MAX_MOVIE_ID)
    suspend fun bindingMaxMovieId(): Long

    @Query(UserContentFallbackSql.MAX_SERIES_ID)
    suspend fun bindingMaxSeriesId(): Long

    @Query(UserContentFallbackSql.MAX_EPISODE_ID)
    suspend fun bindingMaxEpisodeId(): Long

    @Query(UserContentFallbackSql.CHANNEL_HINTS)
    suspend fun bindingChannelHints(providerId: Long): List<CatalogRowHint>

    @Query(UserContentFallbackSql.MOVIE_HINTS)
    suspend fun bindingMovieHints(providerId: Long): List<CatalogRowHint>

    @Query(UserContentFallbackSql.SERIES_HINTS)
    suspend fun bindingSeriesHints(providerId: Long): List<CatalogRowHint>

    @Query(UserContentFallbackSql.ORPHAN_FAVORITES)
    suspend fun bindingFallbackOrphanFavorites(providerId: Long, contentTypes: List<String>): List<FallbackOrphanFavorite>

    @Query(UserContentFallbackSql.ORPHAN_HISTORY)
    suspend fun bindingFallbackOrphanHistory(providerId: Long, contentTypes: List<String>): List<FallbackOrphanHistory>

    @Query(UserContentFallbackSql.ORPHAN_PREFERENCES)
    suspend fun bindingFallbackOrphanPreferences(providerId: Long): List<FallbackOrphanPreference>

    @Query(UserContentFallbackSql.CHANNEL_CANDIDATES)
    suspend fun bindingFallbackChannelCandidates(providerId: Long, afterId: Long, limit: Int): List<FallbackCandidateRow>

    @Query(UserContentFallbackSql.MOVIE_CANDIDATES)
    suspend fun bindingFallbackMovieCandidates(providerId: Long, afterId: Long, limit: Int): List<FallbackCandidateRow>

    @Query(UserContentFallbackSql.SERIES_CANDIDATES)
    suspend fun bindingFallbackSeriesCandidates(providerId: Long, afterId: Long, limit: Int): List<FallbackCandidateRow>

    @Query(UserContentFallbackSql.EPISODE_CANDIDATES)
    suspend fun bindingFallbackEpisodeCandidates(providerId: Long, afterId: Long, limit: Int): List<FallbackCandidateRow>

    @Query(UserContentFallbackSql.FAVORITE_CLAIMED)
    suspend fun bindingFallbackFavoriteClaimed(providerId: Long, contentType: String, groupKey: Long, contentId: Long): Boolean

    @Query(UserContentFallbackSql.HISTORY_CLAIMED)
    suspend fun bindingFallbackHistoryClaimed(providerId: Long, contentType: String, contentId: Long): Boolean

    @Query(UserContentFallbackSql.PREFERENCE_CLAIMED)
    suspend fun bindingFallbackPreferenceClaimed(channelId: Long): Boolean

    @Query(UserContentFallbackSql.SERIES_EXISTS)
    suspend fun bindingFallbackSeriesExists(providerId: Long, seriesId: Long): Boolean

    @Query(UserContentFallbackSql.REBIND_FAVORITE)
    suspend fun bindingFallbackRebindFavorite(id: Long, contentId: Long, remoteKey: String?): Int

    @Query(UserContentFallbackSql.REBIND_HISTORY)
    suspend fun bindingFallbackRebindHistory(id: Long, contentId: Long, remoteKey: String?, seriesId: Long?): Int

    @Query(UserContentFallbackSql.REBIND_PREFERENCE)
    suspend fun bindingFallbackRebindPreference(id: Long, channelId: Long, remoteKey: String?): Int

    @Query(UserContentFallbackSql.REPOINT_EPISODE_HISTORY_SERIES)
    suspend fun bindingFallbackRepointEpisodeHistorySeries(id: Long, seriesId: Long, parentKey: String?): Int

    /**
     * Records the id floors (and the hints of rows user content points at) right before a
     * catalog write of [contentTypes]; pass the result to [bindUserContentAfterCatalogWrite].
     */
    @Transaction
    suspend fun captureUserContentBindingFloor(providerId: Long, contentTypes: List<String>): UserContentBindingFloor {
        val live = ContentTypeNames.LIVE in contentTypes
        val movies = ContentTypeNames.MOVIE in contentTypes || ContentTypeNames.VOD in contentTypes
        val series = ContentTypeNames.SERIES in contentTypes
        return UserContentBindingFloor(
            channelFloorId = bindingMaxChannelId(),
            movieFloorId = bindingMaxMovieId(),
            seriesFloorId = bindingMaxSeriesId(),
            episodeFloorId = bindingMaxEpisodeId(),
            channelHints = if (live) bindingChannelHints(providerId).associateBy { it.id } else emptyMap(),
            movieHints = if (movies) bindingMovieHints(providerId).associateBy { it.id } else emptyMap(),
            seriesHints = if (series) bindingSeriesHints(providerId).associateBy { it.id } else emptyMap()
        )
    }

    /**
     * Binder pass for [contentTypes] of one provider, run inside the transaction of the catalog
     * write: refresh bound rows, exact rebind, drop/merge collisions, fallback rebind against the
     * rows above [floor] (skipped when [floor] is null), stamp the rest, then recompute
     * denormalised progress when anything moved. `LIVE` also covers channel preferences.
     */
    @Transaction
    suspend fun bindUserContentAfterCatalogWrite(
        providerId: Long,
        contentTypes: List<String>,
        now: Long,
        floor: UserContentBindingFloor?
    ): UserContentBindingCounts {
        if (contentTypes.isEmpty()) return UserContentBindingCounts()
        bindingRefreshBoundFavorites(providerId, contentTypes)
        bindingRefreshBoundHistory(providerId, contentTypes)
        // Rebind first (UPDATE OR IGNORE), then everything still colliding is a duplicate of a
        // bound row: merged into it (history) and deleted. This covers orphan-vs-bound and
        // orphan-vs-orphan with one pass.
        val exactRebound = bindingRebindOrphanFavorites(providerId, contentTypes) +
            bindingRebindOrphanHistory(providerId, contentTypes)
        val merged = bindingMergeOrphanHistoryIntoBound(providerId, contentTypes)
        var dropped = bindingDeleteCollidingOrphanFavorites(providerId, contentTypes) +
            bindingDeleteCollidingOrphanHistory(providerId, contentTypes)
        if (ContentTypeNames.SERIES_EPISODE in contentTypes) {
            bindingRepointOrphanEpisodeHistorySeries(providerId)
        }
        var preferencesRebound = 0
        if (ContentTypeNames.LIVE in contentTypes) {
            bindingRefreshBoundPreferences(providerId)
            dropped += bindingDeleteBoundPreferencesSupersededByOrphan(providerId)
            preferencesRebound = bindingRebindOrphanPreferences(providerId)
            dropped += bindingDeleteCollidingOrphanPreferences(providerId)
        }
        // Rows still unbound: the item may have been renumbered (same item, new key).
        val fallback = floor?.let { UserContentFallbackRebinder.rebind(this, providerId, contentTypes, it) }
            ?: UserContentFallbackCounts()
        val rebound = exactRebound + fallback.favorites + fallback.history
        if (rebound > 0) {
            // Rebound rows pick up the current key and title/URL hints.
            bindingRefreshBoundFavorites(providerId, contentTypes)
            bindingRefreshBoundHistory(providerId, contentTypes)
        }
        if (ContentTypeNames.LIVE in contentTypes && preferencesRebound + fallback.preferences > 0) {
            bindingRefreshBoundPreferences(providerId)
        }
        val stamped = bindingStampOrphanFavorites(providerId, contentTypes, now) +
            bindingStampOrphanHistory(providerId, contentTypes, now) +
            (if (ContentTypeNames.LIVE in contentTypes) bindingStampOrphanPreferences(providerId, now) else 0)
        if (rebound > 0 || merged > 0) {
            if (ContentTypeNames.MOVIE in contentTypes) bindingSyncMovieProgressFromHistory(providerId)
            if (ContentTypeNames.SERIES_EPISODE in contentTypes) bindingSyncEpisodeProgressFromHistory(providerId)
        }
        return UserContentBindingCounts(
            rebound = rebound + preferencesRebound + fallback.preferences,
            merged = merged,
            droppedDuplicates = dropped,
            stamped = stamped,
            fallbackRebound = fallback.rebound
        )
    }
}

/** Content type groups bound together after a catalog write of one section. */
object ContentTypeNames {
    const val LIVE = "LIVE"
    const val MOVIE = "MOVIE"
    const val VOD = "VOD"
    const val SERIES = "SERIES"
    const val SERIES_EPISODE = "SERIES_EPISODE"

    val LIVE_TYPES: List<String> = listOf(LIVE)
    val MOVIE_TYPES: List<String> = listOf(MOVIE, VOD)
    /** A series write can resolve episode rows whose episodes survived and re-point their series. */
    val SERIES_TYPES: List<String> = listOf(SERIES, SERIES_EPISODE)
    val EPISODE_TYPES: List<String> = listOf(SERIES_EPISODE)
}

@Dao
interface UserContentBindingDao : UserContentBindingQueries {
    @Query(UserContentBindingSql.PURGE_EXPIRED_ORPHAN_FAVORITES)
    suspend fun purgeExpiredOrphanFavorites(cutoff: Long, graceMillis: Long): Int

    @Query(UserContentBindingSql.PURGE_EXPIRED_ORPHAN_HISTORY)
    suspend fun purgeExpiredOrphanHistory(cutoff: Long, graceMillis: Long): Int

    @Query(UserContentBindingSql.PURGE_EXPIRED_ORPHAN_PREFERENCES)
    suspend fun purgeExpiredOrphanPreferences(cutoff: Long, graceMillis: Long): Int

    /** Grace-period purge: missing for [graceMillis] or longer and confirmed by a successful sync after the grace period. */
    @Transaction
    suspend fun purgeExpiredOrphans(now: Long, graceMillis: Long): UserContentPurgeCounts {
        val cutoff = now - graceMillis
        return UserContentPurgeCounts(
            favorites = purgeExpiredOrphanFavorites(cutoff, graceMillis),
            history = purgeExpiredOrphanHistory(cutoff, graceMillis),
            channelPreferences = purgeExpiredOrphanPreferences(cutoff, graceMillis)
        )
    }
}
