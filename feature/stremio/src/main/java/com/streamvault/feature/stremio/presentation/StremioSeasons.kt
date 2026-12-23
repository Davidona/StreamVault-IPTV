package com.streamvault.feature.stremio.presentation

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.streamvault.domain.model.stremio.StremioVideo
import com.streamvault.feature.stremio.R

/** Stands for the videos without a season, next to real season numbers. */
internal const val StremioOtherSeason = -1

/** The groups of the season picker; empty when no video has a season. */
internal fun stremioSeasonGroups(videos: List<StremioVideo>): List<Int> {
    val seasons = videos.mapNotNull { it.season }.distinct().sorted()
    val hasOthers = seasons.isNotEmpty() && videos.any { it.season == null }
    return if (hasOthers) seasons + StremioOtherSeason else seasons
}

/** Season 1 or the first real season, so that specials (season 0) are not opened first. */
internal fun defaultStremioSeason(groups: List<Int>): Int? =
    groups.firstOrNull { it > 0 } ?: groups.firstOrNull()

/** Every video belongs to a null [group]. */
internal fun StremioVideo.isInSeasonGroup(group: Int?): Boolean =
    group == null || (season ?: StremioOtherSeason) == group

@Composable
internal fun stremioSeasonLabel(group: Int): String =
    if (group == StremioOtherSeason) {
        stringResource(R.string.stremio_item_season_other)
    } else {
        stringResource(R.string.stremio_item_season_number, group)
    }
