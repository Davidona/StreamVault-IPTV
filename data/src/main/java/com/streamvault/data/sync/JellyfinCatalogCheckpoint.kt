package com.streamvault.data.sync

import com.streamvault.data.remote.jellyfin.JellyfinCatalogLimitException
import com.streamvault.data.remote.jellyfin.JellyfinPaginationException

internal enum class JellyfinCatalogPhase {
    MOVIES,
    SERIES,
    READY
}

internal data class JellyfinCatalogCheckpoint(
    val movieSessionId: Long,
    val seriesSessionId: Long,
    val phase: JellyfinCatalogPhase,
    val movieStartIndex: Int = 0,
    val movieTotal: Int? = null,
    val seriesStartIndex: Int = 0,
    val seriesTotal: Int? = null,
    /**
     * Rows staged so far. The start indices are server cursors and advance by the raw row count;
     * rows the provider filters out (no Id) are not staged, so the staged count can be lower.
     * Null (checkpoints written before this field existed) means "same as the cursor".
     */
    val movieStaged: Int? = null,
    val seriesStaged: Int? = null
) {
    val movieStagedCount: Int get() = movieStaged ?: movieStartIndex
    val seriesStagedCount: Int get() = seriesStaged ?: seriesStartIndex

    /**
     * [pageItemCount] is the number of rows the server returned (advances the cursor);
     * [acceptedCount] the number that survived filtering and were staged.
     */
    fun afterMoviePage(
        reportedTotal: Int,
        pageItemCount: Int,
        stagedCount: Int,
        acceptedCount: Int = pageItemCount
    ): JellyfinCatalogCheckpoint {
        val expectedTotal = movieTotal ?: reportedTotal
        validatePage(
            "movie", movieStartIndex, expectedTotal, reportedTotal, pageItemCount, acceptedCount,
            movieStagedCount, stagedCount, 200_000
        )
        return copy(
            movieStartIndex = movieStartIndex + pageItemCount,
            movieTotal = expectedTotal,
            movieStaged = stagedCount
        )
    }

    fun afterSeriesPage(
        reportedTotal: Int,
        pageItemCount: Int,
        stagedCount: Int,
        acceptedCount: Int = pageItemCount
    ): JellyfinCatalogCheckpoint {
        val expectedTotal = seriesTotal ?: reportedTotal
        validatePage(
            "series", seriesStartIndex, expectedTotal, reportedTotal, pageItemCount, acceptedCount,
            seriesStagedCount, stagedCount, 100_000
        )
        return copy(
            seriesStartIndex = seriesStartIndex + pageItemCount,
            seriesTotal = expectedTotal,
            seriesStaged = stagedCount
        )
    }

    fun isConsistent(movieStageCount: Int, seriesStageCount: Int): Boolean {
        val movieComplete = movieTotal != null && movieStartIndex == movieTotal
        val seriesComplete = seriesTotal != null && seriesStartIndex == seriesTotal
        return movieStageCount == movieStagedCount &&
            seriesStageCount == seriesStagedCount &&
            movieTotal?.let { movieStartIndex <= it } != false &&
            seriesTotal?.let { seriesStartIndex <= it } != false &&
            (phase == JellyfinCatalogPhase.MOVIES || movieComplete) &&
            (phase != JellyfinCatalogPhase.READY || seriesComplete)
    }

    fun encode(): String = listOf(
        VERSION,
        movieSessionId,
        seriesSessionId,
        phase.name,
        movieStartIndex,
        movieTotal ?: UNKNOWN_TOTAL,
        seriesStartIndex,
        seriesTotal ?: UNKNOWN_TOTAL,
        movieStaged ?: UNKNOWN_TOTAL,
        seriesStaged ?: UNKNOWN_TOTAL
    ).joinToString("|")

    companion object {
        private const val VERSION = "jellyfin-v2"
        private const val VERSION_V1 = "jellyfin-v1"
        private const val UNKNOWN_TOTAL = -1

        fun decode(value: String?): JellyfinCatalogCheckpoint? = runCatching {
            val fields = value?.split('|') ?: return null
            val isV2 = fields.size == 10 && fields[0] == VERSION
            if (!isV2 && !(fields.size == 8 && fields[0] == VERSION_V1)) return null
            JellyfinCatalogCheckpoint(
                movieSessionId = fields[1].toLong().takeIf { it > 0L } ?: return null,
                seriesSessionId = fields[2].toLong().takeIf { it > 0L } ?: return null,
                phase = JellyfinCatalogPhase.valueOf(fields[3]),
                movieStartIndex = fields[4].toInt().takeIf { it >= 0 } ?: return null,
                movieTotal = fields[5].toInt().takeIf { it >= 0 },
                seriesStartIndex = fields[6].toInt().takeIf { it >= 0 } ?: return null,
                seriesTotal = fields[7].toInt().takeIf { it >= 0 },
                movieStaged = if (isV2) fields[8].toInt().takeIf { it >= 0 } else null,
                seriesStaged = if (isV2) fields[9].toInt().takeIf { it >= 0 } else null
            )
        }.getOrNull()
    }
}

private fun validatePage(
    label: String,
    startIndex: Int,
    expectedTotal: Int,
    reportedTotal: Int,
    pageItemCount: Int,
    acceptedCount: Int,
    previousStaged: Int,
    stagedCount: Int,
    maximumTotal: Int
) {
    if (reportedTotal != expectedTotal) {
        throw JellyfinPaginationException("Jellyfin $label total changed during pagination")
    }
    if (reportedTotal > maximumTotal) {
        throw JellyfinCatalogLimitException("Jellyfin $label catalog exceeds $maximumTotal items")
    }
    val nextStart = startIndex + pageItemCount
    if (
        pageItemCount < 0 ||
        nextStart > expectedTotal ||
        nextStart <= startIndex && nextStart < expectedTotal
    ) {
        throw JellyfinPaginationException("Jellyfin $label pagination did not advance")
    }
    if (acceptedCount < 0 || acceptedCount > pageItemCount || stagedCount != previousStaged + acceptedCount) {
        throw JellyfinPaginationException("Jellyfin $label pagination repeated or omitted items")
    }
}
