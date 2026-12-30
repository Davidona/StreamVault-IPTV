package com.streamvault.feature.catalog.presentation.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.streamvault.core.ui.design.BrowseColors
import com.streamvault.core.ui.design.LocalAppSpacing
import com.streamvault.domain.repository.SearchIndexPauseReason
import com.streamvault.domain.repository.SearchIndexProgress
import com.streamvault.feature.catalog.R
import com.streamvault.feature.catalog.presentation.vod.VodBrowseDefaults
import com.streamvault.feature.catalog.presentation.vod.VodCategoryKey
import java.text.NumberFormat
import java.util.Locale
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged

/** The upgrade state to show: as it is while [affected] is true, and Ready (nothing to show) otherwise. */
internal fun Flow<SearchIndexProgress>.shownWhile(affected: Flow<Boolean>): Flow<SearchIndexProgress> =
    combine(affected.distinctUntilChanged()) { progress, isAffected ->
        if (isAffected) progress else SearchIndexProgress.Ready
    }.distinctUntilChanged()

/** False for the lists that are searched in memory (favourites, custom groups, Trakt), which are always complete. */
internal fun librarySearchUsesIndex(query: String, minimumLength: Int, category: VodCategoryKey?): Boolean =
    query.trim().length >= minimumLength &&
        (category == null || category == VodBrowseDefaults.FULL_LIBRARY_CATEGORY || category.providerCategoryId != null)

internal val SearchIndexProgress.percentOrNull: Int?
    get() = when (this) {
        SearchIndexProgress.Ready -> null
        is SearchIndexProgress.Running -> percent
        is SearchIndexProgress.Paused -> percent
        is SearchIndexProgress.Failed -> percent
    }

internal fun formatPercent(percent: Int, locale: Locale): String =
    NumberFormat.getPercentInstance(locale).format(percent / 100.0)

/**
 * Tells the user that the one-time search upgrade is still running, how far it is, and that results may be
 * missing until then. Draws nothing when the upgrade is done. Not focusable.
 *
 * It takes the flow, not the value, so a new percent recomposes this notice and not the results around it.
 */
@Composable
internal fun SearchIndexNotice(progress: StateFlow<SearchIndexProgress>, modifier: Modifier = Modifier) {
    val current by progress.collectAsStateWithLifecycle()
    val percent = current.percentOrNull ?: return
    val spacing = LocalAppSpacing.current
    val locale = LocalConfiguration.current.locales[0]
    val percentText = remember(percent, locale) { formatPercent(percent, locale) }
    val title = stringResource(R.string.search_index_title)
    val detail = stringResource(R.string.search_index_detail)
    // A live region speaks when its text changes, not when it first appears. The text is therefore set right after
    // the notice appears, and holds no percent, so it is spoken once.
    var announced by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit) { announced = true }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(spacing.xxs)
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(spacing.md)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = BrowseColors.TextPrimary,
                maxLines = 1
            )
            Text(
                text = current.statusText(percentText),
                style = MaterialTheme.typography.bodyMedium,
                color = BrowseColors.TextPrimary,
                textAlign = TextAlign.End,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
        }
        LinearProgressIndicator(
            progress = { percent / 100f },
            modifier = Modifier
                .fillMaxWidth()
                .height(spacing.xxs)
                // The status text next to it says the same.
                .clearAndSetSemantics { },
            color = BrowseColors.Brand,
            trackColor = BrowseColors.SurfaceEmphasis,
            drawStopIndicator = {}
        )
        Text(
            text = detail,
            style = MaterialTheme.typography.bodyMedium,
            color = BrowseColors.TextSecondary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.semantics {
                liveRegion = LiveRegionMode.Polite
                if (announced) contentDescription = "$title\n$detail"
            }
        )
    }
}

@Composable
private fun SearchIndexProgress.statusText(percentText: String): String = when (this) {
    SearchIndexProgress.Ready -> ""
    is SearchIndexProgress.Running -> percentText
    is SearchIndexProgress.Paused -> stringResource(
        when (reason) {
            SearchIndexPauseReason.PLAYBACK -> R.string.search_index_paused_playback
            SearchIndexPauseReason.PROVIDER_SYNC -> R.string.search_index_paused_sync
        },
        percentText
    )
    is SearchIndexProgress.Failed -> stringResource(R.string.search_index_failed, percentText)
}
