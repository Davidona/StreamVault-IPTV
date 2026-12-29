package com.streamvault.data.local.dao

import androidx.sqlite.db.SimpleSQLiteQuery
import androidx.sqlite.db.SupportSQLiteQuery
import com.streamvault.domain.model.FeaturedPoolOrder
import com.streamvault.domain.model.FeaturedPoolRequest
import com.streamvault.domain.model.LibraryFilterType
import com.streamvault.domain.model.LibrarySortBy

/** History statuses that mean watched, whatever the stored position and duration say. */
private const val WATCHED_STATUSES = "('COMPLETED_AUTO', 'COMPLETED_MANUAL')"

/**
 * Filtered and sorted Movies/Series browse over a whole category or library, for every filter and sort
 * pair that has no cursor query. Filtering, sorting and paging all happen in SQL, so a large library is
 * never loaded to pick one page. Must run on SQLite 3.9 (Android 7).
 *
 * Only numbers and fixed SQL are put into the statement text.
 */
data class VodLibrarySelection(
    val providerId: Long,
    val categoryId: Long?,
    val filter: LibraryFilterType,
    val sortBy: LibrarySortBy,
    val hideProtected: Boolean,
    val hiddenCategoryIds: Set<Long> = emptySet()
)

object MovieLibraryQuery {
    private const val COLUMNS =
        "id, stream_id, name, poster_url, category_id, category_name, stream_url, container_extension, " +
            "genre, release_date, duration_seconds, rating, year, provider_id, watch_progress, " +
            "last_watched_at, is_adult, is_user_protected, added_at, tmdb_id"

    fun page(selection: VodLibrarySelection, limit: Int, offset: Int): SupportSQLiteQuery = SimpleSQLiteQuery(
        "SELECT $COLUMNS FROM movies WHERE ${where(selection)} ORDER BY ${order(selection)} LIMIT ? OFFSET ?",
        arrayOf<Any>(selection.providerId, limit, offset)
    )

    /** MovieDao.getFeaturedPool, for more excluded categories than can be bound. */
    fun featuredPool(providerId: Long, request: FeaturedPoolRequest): SupportSQLiteQuery = featuredPoolQuery(
        "movies", COLUMNS, providerId, request,
        newest = "added_at DESC",
        latestRelease = "(CASE WHEN release_date GLOB '[0-9][0-9][0-9][0-9]*' THEN release_date " +
            "ELSE COALESCE(year, '') END) DESC"
    )

    fun count(selection: VodLibrarySelection): SupportSQLiteQuery = SimpleSQLiteQuery(
        "SELECT COUNT(*) FROM movies WHERE ${where(selection)}",
        arrayOf<Any>(selection.providerId)
    )

    /** Every matching row in browse order, with only the columns duplicate grouping reads. */
    fun groupingRows(selection: VodLibrarySelection): SupportSQLiteQuery = SimpleSQLiteQuery(
        "SELECT id, name, category_id, tmdb_id, release_date, year, duration_seconds, NULL AS episode_run_time " +
            "FROM movies WHERE ${where(selection)} ORDER BY ${order(selection)}",
        arrayOf<Any>(selection.providerId)
    )

    private fun where(selection: VodLibrarySelection): String = commonWhere("movies", selection) + when (selection.filter) {
        LibraryFilterType.ALL -> ""
        LibraryFilterType.FAVORITES -> favoriteCondition("movies", "MOVIE")
        LibraryFilterType.IN_PROGRESS ->
            " AND EXISTS (SELECT 1 FROM playback_history h WHERE h.provider_id = movies.provider_id " +
                "AND h.content_type = 'MOVIE' AND h.content_id = movies.id AND h.resume_position_ms > 0 " +
                "AND h.watched_status NOT IN $WATCHED_STATUSES " +
                "AND (h.total_duration_ms <= 0 OR h.resume_position_ms < CAST(h.total_duration_ms * 0.95 AS INTEGER)))"
        LibraryFilterType.UNWATCHED ->
            " AND NOT EXISTS (SELECT 1 FROM playback_history h WHERE h.provider_id = movies.provider_id " +
                "AND h.content_type = 'MOVIE' AND h.content_id = movies.id " +
                "AND (h.resume_position_ms > 0 OR h.watched_status IN $WATCHED_STATUSES))"
        LibraryFilterType.TOP_RATED -> " AND rating > 0"
        LibraryFilterType.RECENTLY_UPDATED -> " AND added_at > 0"
    }

    private fun order(selection: VodLibrarySelection): String = when (selection.sortBy) {
        // "Library" order is each filter's own natural order.
        LibrarySortBy.LIBRARY -> when (selection.filter) {
            LibraryFilterType.TOP_RATED -> BY_RATING
            LibraryFilterType.ALL, LibraryFilterType.RECENTLY_UPDATED -> BY_ADDED
            else -> BY_TITLE
        }
        LibrarySortBy.TITLE -> BY_TITLE
        LibrarySortBy.RELEASE ->
            "CASE WHEN COALESCE(release_date, '') != '' THEN 1 ELSE 0 END DESC, release_date DESC, " +
                "CASE WHEN COALESCE(year, '') != '' THEN 1 ELSE 0 END DESC, year DESC, $BY_ADDED"
        LibrarySortBy.UPDATED -> BY_ADDED
        LibrarySortBy.RATING -> BY_RATING
        LibrarySortBy.WATCH_COUNT -> "COALESCE(last_watched_at, 0) DESC, name ASC, id ASC"
    }

    private const val BY_TITLE = "sort_name ASC, id ASC"
    private const val BY_ADDED = "added_at DESC, name ASC, id ASC"
    private const val BY_RATING = "rating DESC, name ASC, id ASC"
}

object SeriesLibraryQuery {
    private const val COLUMNS =
        "id, series_id, provider_series_id, name, poster_url, category_id, category_name, genre, release_date, " +
            "rating, tmdb_id, last_modified, provider_id, is_adult, is_user_protected, catalog_origin, " +
            "episode_playback_template_url, episode_run_time"

    /**
     * One row per history entry of a series or of one of its episodes. It does not depend on the outer
     * row: reading the history again for every series takes seconds in a large library.
     */
    private fun watchedRows(providerId: Long, condition: String = ""): String =
        "(SELECT h.content_id AS watched_series_id, h.last_watched_at AS watched_at FROM playback_history h " +
            "WHERE h.provider_id = $providerId AND h.content_type = 'SERIES'$condition " +
            "UNION ALL SELECT e.series_id, h.last_watched_at FROM playback_history h " +
            "JOIN episodes e ON e.id = h.content_id " +
            "WHERE h.provider_id = $providerId AND h.content_type = 'SERIES_EPISODE'$condition)"

    fun page(selection: VodLibrarySelection, limit: Int, offset: Int): SupportSQLiteQuery = SimpleSQLiteQuery(
        "SELECT $COLUMNS FROM ${source(selection)} WHERE ${where(selection)} ORDER BY ${order(selection)} LIMIT ? OFFSET ?",
        arrayOf<Any>(selection.providerId, limit, offset)
    )

    /** SeriesDao.getFeaturedPool, for more excluded categories than can be bound. */
    fun featuredPool(providerId: Long, request: FeaturedPoolRequest): SupportSQLiteQuery = featuredPoolQuery(
        "series", COLUMNS, providerId, request,
        newest = "last_modified DESC",
        latestRelease = "release_date DESC"
    )

    fun count(selection: VodLibrarySelection): SupportSQLiteQuery = SimpleSQLiteQuery(
        "SELECT COUNT(*) FROM series WHERE ${where(selection)}",
        arrayOf<Any>(selection.providerId)
    )

    /** Every matching row in browse order, with only the columns duplicate grouping reads. */
    fun groupingRows(selection: VodLibrarySelection): SupportSQLiteQuery = SimpleSQLiteQuery(
        "SELECT id, name, category_id, tmdb_id, release_date, NULL AS year, 0 AS duration_seconds, episode_run_time " +
            "FROM ${source(selection)} WHERE ${where(selection)} ORDER BY ${order(selection)}",
        arrayOf<Any>(selection.providerId)
    )

    private fun source(selection: VodLibrarySelection): String =
        if (selection.sortBy != LibrarySortBy.WATCH_COUNT) "series" else {
            "series LEFT JOIN (SELECT watched_series_id, MAX(watched_at) AS watched_at " +
                "FROM ${watchedRows(selection.providerId)} GROUP BY watched_series_id) " +
                "ON watched_series_id = series.id"
        }

    private fun where(selection: VodLibrarySelection): String = commonWhere("series", selection) + when (selection.filter) {
        LibraryFilterType.ALL -> ""
        LibraryFilterType.FAVORITES -> favoriteCondition("series", "SERIES")
        LibraryFilterType.IN_PROGRESS ->
            " AND id IN (SELECT watched_series_id FROM " + watchedRows(
                selection.providerId,
                " AND h.resume_position_ms > 0 AND h.watched_status NOT IN $WATCHED_STATUSES " +
                    "AND (h.total_duration_ms <= 0 " +
                    "OR h.resume_position_ms < CAST(h.total_duration_ms * 0.95 AS INTEGER))"
            ) + ")"
        // Unwatched while any known episode is unfinished, or no episode is known yet.
        LibraryFilterType.UNWATCHED ->
            " AND (NOT EXISTS (SELECT 1 FROM episodes e WHERE e.series_id = series.id " +
                "AND e.provider_id = series.provider_id) " +
                "OR EXISTS (SELECT 1 FROM episodes e WHERE e.series_id = series.id " +
                "AND e.provider_id = series.provider_id AND NOT EXISTS (SELECT 1 FROM playback_history h " +
                "WHERE h.content_id = e.id AND h.content_type = 'SERIES_EPISODE' " +
                "AND h.provider_id = series.provider_id AND (h.watched_status IN $WATCHED_STATUSES " +
                "OR (h.total_duration_ms > 0 " +
                "AND h.resume_position_ms >= CAST(h.total_duration_ms * 0.95 AS INTEGER))))))"
        LibraryFilterType.TOP_RATED -> " AND rating > 0"
        LibraryFilterType.RECENTLY_UPDATED -> " AND last_modified > 0"
    }

    private fun order(selection: VodLibrarySelection): String = when (selection.sortBy) {
        LibrarySortBy.LIBRARY -> when (selection.filter) {
            LibraryFilterType.TOP_RATED -> BY_RATING
            LibraryFilterType.ALL, LibraryFilterType.RECENTLY_UPDATED -> BY_UPDATED
            else -> BY_TITLE
        }
        LibrarySortBy.TITLE -> BY_TITLE
        LibrarySortBy.RELEASE ->
            "CASE WHEN COALESCE(release_date, '') != '' THEN 1 ELSE 0 END DESC, release_date DESC, $BY_UPDATED"
        LibrarySortBy.UPDATED -> BY_UPDATED
        LibrarySortBy.RATING -> BY_RATING
        LibrarySortBy.WATCH_COUNT -> "COALESCE(watched_at, 0) DESC, name ASC, id ASC"
    }

    private const val BY_TITLE = "sort_name ASC, id ASC"
    private const val BY_UPDATED = "last_modified DESC, name ASC, id ASC"
    private const val BY_RATING = "rating DESC, name ASC, id ASC"
}

private fun featuredPoolQuery(
    table: String,
    columns: String,
    providerId: Long,
    request: FeaturedPoolRequest,
    newest: String,
    latestRelease: String
): SupportSQLiteQuery {
    val order = when (request.order) {
        FeaturedPoolOrder.NEWEST -> newest
        FeaturedPoolOrder.LATEST_RELEASE -> latestRelease
        FeaturedPoolOrder.SAMPLE -> "(id * ${request.sampleMultiplier}) % 1000003"
    }
    val where = commonWhere(
        table,
        VodLibrarySelection(
            providerId, null, LibraryFilterType.ALL, LibrarySortBy.LIBRARY,
            request.excludeAdult, request.excludedCategoryIds
        )
    )
    return SimpleSQLiteQuery(
        "SELECT $columns FROM $table WHERE $where ORDER BY $order, id DESC LIMIT ?",
        arrayOf<Any>(providerId, request.limit)
    )
}

private fun commonWhere(table: String, selection: VodLibrarySelection): String = buildString {
    append("$table.provider_id = ?")
    // Ids are written into the statement: old SQLite allows only 999 bound values.
    selection.categoryId?.let { append(" AND category_id = $it") }
    if (selection.hideProtected) append(" AND is_user_protected = 0 AND is_adult = 0")
    if (selection.categoryId == null && selection.hiddenCategoryIds.isNotEmpty()) {
        append(" AND (category_id IS NULL OR category_id NOT IN (${selection.hiddenCategoryIds.joinToString(",")}))")
    }
}

private fun favoriteCondition(table: String, contentType: String): String =
    " AND EXISTS (SELECT 1 FROM favorites f WHERE f.content_type = '$contentType' " +
        "AND f.provider_id = $table.provider_id AND f.group_id IS NULL AND f.content_id = $table.id)"
