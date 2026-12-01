package com.streamvault.core.ui.localization

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.streamvault.core.ui.R

/**
 * The name to show for an episode: the provider's own [title] when it has one, otherwise the
 * localized "Episode N" label. The data layer leaves untitled episodes blank instead of English text.
 */
@Composable
fun episodeDisplayName(title: String?, episodeNumber: Int): String =
    title?.takeIf(String::isNotBlank) ?: stringResource(R.string.episode_number_label, episodeNumber)
