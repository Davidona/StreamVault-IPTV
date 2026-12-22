package com.streamvault.data.epg

import androidx.sqlite.db.SimpleSQLiteQuery
import androidx.sqlite.db.SupportSQLiteQuery

/**
 * Builds the programme scans of a guide search. Neither reads the whole guide:
 * both walk an index that ends in the start and end time, so SQLite only opens the rows of programmes that
 * overlap the window and compares text on those.
 */
internal object GuideSearchQuery {
    /**
     * A programme that began longer ago than this is treated as over. It bounds the index range, which would
     * otherwise include every past programme kept for catch-up.
     */
    const val MAX_PROGRAMME_LENGTH_MS = 24 * 60 * 60 * 1000L

    /** With [startingInWindow] the programmes already on air when the window opens are not even read. */
    private fun earliestStart(startTime: Long, startingInWindow: Boolean): Long =
        if (startingInWindow) startTime else startTime - MAX_PROGRAMME_LENGTH_MS

    /** Programmes of the provider's own guide overlapping `[startTime, endTime)`, earliest first. */
    fun nativeGuide(
        providerId: Long,
        terms: GuideSearchTerms,
        startTime: Long,
        endTime: Long,
        limit: Int,
        startingInWindow: Boolean = false
    ): SupportSQLiteQuery {
        val args = mutableListOf<Any>(providerId, earliestStart(startTime, startingInWindow), endTime, startTime)
        val text = terms.condition(listOf("title", "description"), args)
        args += limit
        return SimpleSQLiteQuery(
            "SELECT NULL AS source_id, channel_id AS guide_key, title, NULL AS subtitle, description, " +
                "start_time, end_time FROM programs " +
                "WHERE provider_id = ? AND start_time > ? AND start_time < ? AND end_time > ? AND $text " +
                "ORDER BY start_time ASC LIMIT ?",
            args.toTypedArray()
        )
    }

    /**
     * Programmes of the external guides [providerId]'s channels are mapped to. Channels that share a guide
     * entry (SD, HD, 4K) read it once: the scan starts from the distinct entries, and CROSS JOIN keeps that order.
     */
    fun externalGuides(
        providerId: Long,
        terms: GuideSearchTerms,
        startTime: Long,
        endTime: Long,
        limit: Int,
        startingInWindow: Boolean = false
    ): SupportSQLiteQuery {
        val args = mutableListOf<Any>(providerId, earliestStart(startTime, startingInWindow), endTime, startTime)
        val text = terms.condition(listOf("p.title", "p.subtitle", "p.description"), args)
        args += limit
        return SimpleSQLiteQuery(
            "SELECT p.epg_source_id AS source_id, p.xmltv_channel_id AS guide_key, p.title, p.subtitle, " +
                "p.description, p.start_time, p.end_time " +
                "FROM (SELECT DISTINCT epg_source_id, xmltv_channel_id FROM channel_epg_mappings " +
                "WHERE provider_id = ? AND source_type = 'EXTERNAL') k " +
                "CROSS JOIN epg_programmes p ON p.epg_source_id = k.epg_source_id " +
                "AND p.xmltv_channel_id = k.xmltv_channel_id " +
                "WHERE p.start_time > ? AND p.start_time < ? AND p.end_time > ? AND $text " +
                "ORDER BY p.start_time ASC LIMIT ?",
            args.toTypedArray()
        )
    }

    /**
     * Every word in at least one of [columns]; a null column is simply no match. A text whose length in characters
     * equals its length in bytes is plain ASCII, which decides the cheaper of the two patterns that can find the word.
     */
    private fun GuideSearchTerms.condition(columns: List<String>, args: MutableList<Any>): String =
        filters.joinToString(" AND ") { filter ->
            columns.joinToString(" OR ", prefix = "(", postfix = ")") { column ->
                val isAscii = "length($column) = length(CAST($column AS BLOB))"
                if (filter.like != null) {
                    args += filter.like
                    args += filter.glob
                    "CASE WHEN $isAscii THEN $column LIKE ? ELSE $column GLOB ? END"
                } else {
                    args += filter.glob
                    "CASE WHEN $isAscii THEN 0 ELSE $column GLOB ? END"
                }
            }
        }
}
