package com.streamvault.core.ui.localization

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.streamvault.core.ui.R

/**
 * The name to show for a season: the provider's own [name] when it has one, otherwise the
 * localized "Season N" label. The data layer leaves unnamed seasons null instead of English text.
 */
@Composable
fun seasonDisplayName(name: String?, seasonNumber: Int): String =
    name?.takeIf(String::isNotBlank) ?: stringResource(R.string.season_number_label, seasonNumber)
