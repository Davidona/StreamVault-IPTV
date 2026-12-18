package com.streamvault.feature.system.presentation.downloads

import com.streamvault.domain.model.DownloadContentType
import com.streamvault.domain.model.DownloadItem

/** A headed block of the Downloads screen. */
internal sealed interface DownloadSection {
    val key: String
    val items: List<DownloadItem>

    data class Series(val name: String, override val items: List<DownloadItem>) : DownloadSection {
        override val key: String get() = "series:${name.lowercase()}"
    }

    /** Episodes saved without a series name. */
    data class OtherEpisodes(override val items: List<DownloadItem>) : DownloadSection {
        override val key: String get() = "other-episodes"
    }

    data class Movies(override val items: List<DownloadItem>) : DownloadSection {
        override val key: String get() = "movies"
    }
}

/**
 * One section per series, then episodes with no series name, then movies. [downloads] arrive newest
 * first, so the series downloaded to most recently comes first and movies stay newest first.
 * Episodes are listed in watching order.
 */
internal fun groupDownloads(downloads: List<DownloadItem>): List<DownloadSection> {
    val (episodes, movies) = downloads.partition { it.contentType == DownloadContentType.SERIES_EPISODE }
    val (named, unnamed) = episodes.partition { !it.seriesName.isNullOrBlank() }
    val series = named
        .groupBy { it.seriesName.orEmpty().trim().lowercase() }
        .values
        .map { items -> DownloadSection.Series(items.first().seriesName.orEmpty().trim(), items.inWatchingOrder()) }

    return buildList {
        addAll(series)
        if (unnamed.isNotEmpty()) add(DownloadSection.OtherEpisodes(unnamed.inWatchingOrder()))
        if (movies.isNotEmpty()) add(DownloadSection.Movies(movies))
    }
}

private fun List<DownloadItem>.inWatchingOrder(): List<DownloadItem> = sortedWith(
    compareBy<DownloadItem> { it.seasonNumber ?: Int.MAX_VALUE }
        .thenBy { it.episodeNumber ?: Int.MAX_VALUE }
        .thenBy { it.createdAt }
)
