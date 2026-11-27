package com.streamvault.data.local.dao

/**
 * SQL that copies the stable provider key of a catalog row into the user tables (favorites,
 * playback history, channel preferences). See docs/review/PLAN-stable-content-identity.md
 * section 1 for the key per content type; it is the same identity `PortableContentReference`
 * uses in backups, including the `> 0` / non-blank guards of `BackupManagerImpl`.
 *
 * Every refresh is catalog-first: while the referenced catalog row exists its key and hints win,
 * otherwise the stored values are kept (`COALESCE(catalog, stored)`), so an orphan keeps the key
 * it had while it was bound.
 *
 * The v94 -> v95 migration intentionally has its own frozen copy of this SQL.
 */
internal object UserContentKeySql {
    internal const val SERIES_KEY =
        "CASE WHEN TRIM(COALESCE(s.provider_series_id, '')) <> '' THEN s.provider_series_id " +
            "WHEN s.series_id > 0 THEN CAST(s.series_id AS TEXT) END"

    private const val F = "favorites"
    private const val H = "playback_history"

    internal const val FAVORITE_REMOTE_KEY =
        "CASE $F.content_type " +
            "WHEN 'LIVE' THEN (SELECT CASE WHEN c.stream_id > 0 THEN CAST(c.stream_id AS TEXT) END FROM channels c WHERE c.id = $F.content_id AND c.provider_id = $F.provider_id) " +
            "WHEN 'MOVIE' THEN (SELECT CASE WHEN m.stream_id > 0 THEN CAST(m.stream_id AS TEXT) END FROM movies m WHERE m.id = $F.content_id AND m.provider_id = $F.provider_id) " +
            "WHEN 'VOD' THEN (SELECT CASE WHEN m.stream_id > 0 THEN CAST(m.stream_id AS TEXT) END FROM movies m WHERE m.id = $F.content_id AND m.provider_id = $F.provider_id) " +
            "WHEN 'SERIES' THEN (SELECT $SERIES_KEY FROM series s WHERE s.id = $F.content_id AND s.provider_id = $F.provider_id) " +
            "WHEN 'SERIES_EPISODE' THEN (SELECT CASE WHEN e.episode_id > 0 THEN CAST(e.episode_id AS TEXT) END FROM episodes e WHERE e.id = $F.content_id AND e.provider_id = $F.provider_id) " +
            "END"

    internal const val FAVORITE_PARENT_KEY =
        "CASE WHEN $F.content_type = 'SERIES_EPISODE' THEN " +
            "(SELECT $SERIES_KEY FROM episodes e JOIN series s ON s.id = e.series_id WHERE e.id = $F.content_id AND e.provider_id = $F.provider_id AND s.provider_id = $F.provider_id) " +
            "END"

    internal const val FAVORITE_MATCH_TITLE =
        "CASE $F.content_type " +
            "WHEN 'LIVE' THEN (SELECT c.name FROM channels c WHERE c.id = $F.content_id AND c.provider_id = $F.provider_id) " +
            "WHEN 'MOVIE' THEN (SELECT m.name FROM movies m WHERE m.id = $F.content_id AND m.provider_id = $F.provider_id) " +
            "WHEN 'VOD' THEN (SELECT m.name FROM movies m WHERE m.id = $F.content_id AND m.provider_id = $F.provider_id) " +
            "WHEN 'SERIES' THEN (SELECT s.name FROM series s WHERE s.id = $F.content_id AND s.provider_id = $F.provider_id) " +
            "WHEN 'SERIES_EPISODE' THEN (SELECT e.title FROM episodes e WHERE e.id = $F.content_id AND e.provider_id = $F.provider_id) " +
            "END"

    internal const val FAVORITE_MATCH_URL =
        "CASE $F.content_type " +
            "WHEN 'LIVE' THEN (SELECT NULLIF(c.stream_url, '') FROM channels c WHERE c.id = $F.content_id AND c.provider_id = $F.provider_id) " +
            "WHEN 'MOVIE' THEN (SELECT NULLIF(m.stream_url, '') FROM movies m WHERE m.id = $F.content_id AND m.provider_id = $F.provider_id) " +
            "WHEN 'VOD' THEN (SELECT NULLIF(m.stream_url, '') FROM movies m WHERE m.id = $F.content_id AND m.provider_id = $F.provider_id) " +
            "WHEN 'SERIES_EPISODE' THEN (SELECT NULLIF(e.stream_url, '') FROM episodes e WHERE e.id = $F.content_id AND e.provider_id = $F.provider_id) " +
            "END"

    const val REFRESH_FAVORITE_KEYS =
        "UPDATE favorites SET " +
            "remote_content_id = COALESCE($FAVORITE_REMOTE_KEY, remote_content_id), " +
            "parent_remote_content_id = COALESCE($FAVORITE_PARENT_KEY, parent_remote_content_id), " +
            "match_title = COALESCE($FAVORITE_MATCH_TITLE, match_title), " +
            "match_url = COALESCE($FAVORITE_MATCH_URL, match_url) " +
            "WHERE provider_id = :providerId AND content_id = :contentId AND content_type = :contentType"

    internal const val HISTORY_REMOTE_KEY =
        "CASE $H.content_type " +
            "WHEN 'LIVE' THEN (SELECT CASE WHEN c.stream_id > 0 THEN CAST(c.stream_id AS TEXT) END FROM channels c WHERE c.id = $H.content_id AND c.provider_id = $H.provider_id) " +
            "WHEN 'MOVIE' THEN (SELECT CASE WHEN m.stream_id > 0 THEN CAST(m.stream_id AS TEXT) END FROM movies m WHERE m.id = $H.content_id AND m.provider_id = $H.provider_id) " +
            "WHEN 'VOD' THEN (SELECT CASE WHEN m.stream_id > 0 THEN CAST(m.stream_id AS TEXT) END FROM movies m WHERE m.id = $H.content_id AND m.provider_id = $H.provider_id) " +
            "WHEN 'SERIES' THEN (SELECT $SERIES_KEY FROM series s WHERE s.id = $H.content_id AND s.provider_id = $H.provider_id) " +
            "WHEN 'SERIES_EPISODE' THEN (SELECT CASE WHEN e.episode_id > 0 THEN CAST(e.episode_id AS TEXT) END FROM episodes e WHERE e.id = $H.content_id AND e.provider_id = $H.provider_id) " +
            "END"

    /** Via the episode row, or via `playback_history.series_id` when the episode row is gone. */
    internal const val HISTORY_PARENT_KEY =
        "CASE WHEN $H.content_type = 'SERIES_EPISODE' THEN COALESCE(" +
            "(SELECT $SERIES_KEY FROM episodes e JOIN series s ON s.id = e.series_id WHERE e.id = $H.content_id AND e.provider_id = $H.provider_id AND s.provider_id = $H.provider_id), " +
            "(SELECT $SERIES_KEY FROM series s WHERE s.id = $H.series_id AND s.provider_id = $H.provider_id)" +
            ") END"

    const val REFRESH_HISTORY_KEYS =
        "UPDATE playback_history SET " +
            "remote_content_id = COALESCE($HISTORY_REMOTE_KEY, remote_content_id), " +
            "parent_remote_content_id = COALESCE($HISTORY_PARENT_KEY, parent_remote_content_id) " +
            "WHERE content_id = :contentId AND content_type = :contentType AND provider_id = :providerId"

    const val REFRESH_CHANNEL_PREFERENCE_KEYS =
        "UPDATE channel_preferences SET " +
            "remote_content_id = COALESCE((SELECT CASE WHEN c.stream_id > 0 THEN CAST(c.stream_id AS TEXT) END FROM channels c " +
            "WHERE c.id = channel_preferences.channel_id AND c.provider_id = channel_preferences.provider_id), remote_content_id), " +
            "match_title = COALESCE((SELECT c.name FROM channels c " +
            "WHERE c.id = channel_preferences.channel_id AND c.provider_id = channel_preferences.provider_id), match_title) " +
            "WHERE channel_id = :channelId"
}
