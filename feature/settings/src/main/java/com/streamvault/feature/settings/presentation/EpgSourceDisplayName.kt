package com.streamvault.feature.settings.presentation

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.streamvault.domain.model.EpgSourceOrigin
import com.streamvault.feature.settings.R

/**
 * Playlist guide sources are stored as "Playlist EPG N" (the name is also the de-dup/lookup key
 * and what the v95 to v96 migration matches on), so it is never changed in the database. This
 * returns N for such a name, or null for any other name.
 */
internal fun playlistEpgSourceNumber(name: String): Int? =
    PLAYLIST_EPG_NAME.matchEntire(name)?.groupValues?.get(1)?.toIntOrNull()

private val PLAYLIST_EPG_NAME = Regex("""Playlist EPG (\d+)""")

/** Localized name for an auto-created playlist guide source; any other source keeps its own name. */
@Composable
internal fun epgSourceDisplayName(name: String, origin: EpgSourceOrigin): String {
    val number = if (origin == EpgSourceOrigin.PLAYLIST) playlistEpgSourceNumber(name) else null
    return if (number != null) stringResource(R.string.settings_epg_playlist_source_name, number) else name
}
