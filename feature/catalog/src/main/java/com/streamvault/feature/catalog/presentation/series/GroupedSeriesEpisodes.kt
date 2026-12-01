package com.streamvault.feature.catalog.presentation.series

import com.streamvault.domain.model.Episode
import com.streamvault.domain.model.Series

data class EpisodeSlot(val seasonNumber: Int, val episodeNumber: Int)

internal fun Episode.slot(): EpisodeSlot? =
    EpisodeSlot(seasonNumber, episodeNumber).takeIf { episodeNumber > 0 }

internal data class GroupedSeriesEpisodes(
    val series: Series,
    val versions: Map<EpisodeSlot, List<Episode>>
)

internal fun groupSeriesEpisodes(selected: Series, alternates: List<Series>): GroupedSeriesEpisodes {
    val sources = listOf(selected) + alternates.filter { it.providerId == selected.providerId }
    val seasonHeaders = sources.flatMap { it.seasons }.distinctBy { it.seasonNumber }
    val versions = linkedMapOf<EpisodeSlot, MutableList<Episode>>()
    val unnumbered = mutableListOf<Episode>()
    for (source in sources.distinctBy { it.id }) {
        val episodes = source.seasons.flatMap { it.episodes }
            .filter { it.providerId == selected.providerId && it.seriesId == source.id }
        for (episode in episodes.distinctBy { it.slot() ?: it.id }) {
            val slot = episode.slot()
            if (slot != null) versions.getOrPut(slot) { mutableListOf() }.add(episode)
            else if (source == selected) unnumbered.add(episode)
        }
    }
    val episodesBySeason = (versions.values.map { it.first() } + unnumbered).groupBy { it.seasonNumber }
    val mergedSeasons = seasonHeaders.sortedBy { it.seasonNumber }.map { season ->
        val episodes = episodesBySeason[season.seasonNumber].orEmpty().sortedBy { it.episodeNumber }
        season.copy(episodes = episodes, episodeCount = episodes.size)
    }
    return GroupedSeriesEpisodes(selected.copy(seasons = mergedSeasons), versions.filterValues { it.size > 1 })
}
