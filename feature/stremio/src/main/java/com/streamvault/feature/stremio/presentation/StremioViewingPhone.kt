package com.streamvault.feature.stremio.presentation

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Replay
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import com.streamvault.core.ui.components.shell.LocalPhoneContentGutter
import com.streamvault.core.ui.components.sheets.AppActionSheet
import com.streamvault.core.ui.components.sheets.AppSheetAction
import com.streamvault.core.ui.design.BrowseColors
import com.streamvault.core.ui.design.BrowseShapes
import com.streamvault.core.ui.design.FocusSafeLazyColumn
import com.streamvault.core.ui.design.FocusSafeLazyRow
import com.streamvault.core.ui.design.LocalAppSpacing
import com.streamvault.core.ui.interaction.TvClickableSurface
import com.streamvault.domain.model.stremio.StremioMetaPreview
import com.streamvault.domain.model.stremio.StremioPlaybackHistory
import com.streamvault.domain.model.stremio.releaseInstant
import com.streamvault.feature.stremio.R
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/** Thumbnail of a viewing row: 120dp x 68dp (16:9). */
private val ThumbWidth = 120.dp
private val ThumbHeight = 68.dp
private val ProgressHeight = 4.dp

/**
 * Continue watching, recently watched and the release calendar on a phone: three chips and a list of full-width rows.
 * A tap on a viewing row opens an action sheet with the same four actions as the television dialog.
 */
@Composable
internal fun StremioViewingPhone(
    state: ViewingState,
    tab: Int,
    onTabChange: (Int) -> Unit,
    viewModel: StremioViewingViewModel,
    onBack: () -> Unit,
    onOpen: (Long, StremioPlaybackHistory) -> Unit,
    onDetails: (Long, StremioMetaPreview) -> Unit,
    modifier: Modifier = Modifier,
) {
    val spacing = LocalAppSpacing.current
    val shellGutter = LocalPhoneContentGutter.current
    val tabs = listOf(R.string.stremio_continue_watching, R.string.stremio_recently_watched, R.string.stremio_release_calendar)
    var menuRow by remember { mutableStateOf<ViewingCard?>(null) }
    Column(modifier.fillMaxSize().padding(horizontal = stremioPhoneInnerGutter()), verticalArrangement = Arrangement.spacedBy(spacing.xs)) {
        StremioPhoneBackBar(
            backDescription = stringResource(R.string.stremio_browse),
            onBack = onBack,
            title = stringResource(tabs[tab.coerceIn(0, tabs.lastIndex)]),
        ) {
            StremioPhoneIconButton(
                icon = Icons.Filled.Refresh,
                contentDescription = stringResource(R.string.stremio_refresh),
                onClick = viewModel::refresh,
            )
        }
        FocusSafeLazyRow(
            horizontalArrangement = Arrangement.spacedBy(spacing.xs),
            verticalAlignment = Alignment.CenterVertically,
            edgeGutterStart = shellGutter,
            edgeGutterEnd = shellGutter,
            fadeWidth = 0.dp,
        ) {
            items(tabs.withIndex().toList()) { (index, label) ->
                StremioPhoneChip(
                    label = stringResource(label),
                    selected = index == tab,
                    onClick = { onTabChange(index) },
                )
            }
        }
        if (state.failed) StremioPhoneMessage(stringResource(R.string.stremio_error_generic), error = true)
        if (tab == 2) {
            if (state.releases.isEmpty()) {
                StremioPhoneCenteredState(Modifier.weight(1f)) {
                    StremioPhoneStateText(stringResource(R.string.stremio_empty_catalog))
                }
            } else {
                FocusSafeLazyColumn(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(spacing.xs),
                ) {
                    items(state.releases, key = { "${it.addonId}:${it.meta.id}:${it.video.id}" }) { row ->
                        ReleaseRowPhone(row) { onDetails(row.addonId, row.meta) }
                    }
                }
            }
        } else {
            val rows = if (tab == 0) state.watching else state.history
            if (rows.isEmpty()) {
                StremioPhoneCenteredState(Modifier.weight(1f)) {
                    StremioPhoneStateText(stringResource(R.string.stremio_empty_catalog))
                }
            } else {
                FocusSafeLazyColumn(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(spacing.xs),
                ) {
                    items(rows, key = { it.history.contentKey }) { row ->
                        ViewingRowPhone(row) { menuRow = row }
                    }
                }
            }
        }
    }

    menuRow?.let { row ->
        val playLabel = stringResource(
            if (row.history.watched || row.upNext) R.string.stremio_item_play else R.string.stremio_resume
        )
        AppActionSheet(
            title = row.preview.name,
            actions = listOf(
                AppSheetAction(label = playLabel, icon = Icons.Filled.PlayArrow, onClick = { onOpen(row.addonId, row.history) }),
                AppSheetAction(
                    label = stringResource(R.string.stremio_start_over),
                    icon = Icons.Filled.Replay,
                    onClick = { viewModel.startOver(row) { onOpen(row.addonId, row.history) } },
                ),
                AppSheetAction(
                    label = stringResource(R.string.stremio_details),
                    icon = Icons.Filled.Info,
                    onClick = { onDetails(row.addonId, row.preview) },
                ),
                AppSheetAction(
                    label = stringResource(R.string.stremio_dismiss),
                    icon = Icons.Filled.Delete,
                    destructive = true,
                    onClick = { viewModel.dismiss(row) },
                ),
            ),
            onDismissRequest = { menuRow = null },
        )
    }
}

@Composable
private fun rowColors() = ClickableSurfaceDefaults.colors(
    containerColor = BrowseColors.SurfaceElevated,
    contentColor = BrowseColors.TextPrimary,
    focusedContainerColor = BrowseColors.SurfaceElevated,
    focusedContentColor = BrowseColors.TextPrimary,
)

@Composable
private fun ViewingRowPhone(row: ViewingCard, onClick: () -> Unit) {
    val spacing = LocalAppSpacing.current
    val history = row.history
    val dateText = remember(history.lastWatchedAt) {
        DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT)
            .format(Instant.ofEpochMilli(history.lastWatchedAt).atZone(ZoneId.systemDefault()))
    }
    TvClickableSurface(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth().heightIn(min = StremioPhoneRowMinHeight),
        shape = ClickableSurfaceDefaults.shape(BrowseShapes.Control),
        colors = rowColors(),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(spacing.xs),
            horizontalArrangement = Arrangement.spacedBy(spacing.sm),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AsyncImage(
                model = row.preview.poster ?: history.posterUrl,
                contentDescription = null,
                modifier = Modifier
                    .size(width = ThumbWidth, height = ThumbHeight)
                    .clip(BrowseShapes.Artwork)
                    .background(BrowseColors.SurfaceEmphasis),
                contentScale = ContentScale.Crop,
            )
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(spacing.xxs)) {
                Text(
                    history.title,
                    style = MaterialTheme.typography.titleSmall,
                    color = BrowseColors.TextPrimary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    dateText,
                    style = MaterialTheme.typography.bodyMedium,
                    color = BrowseColors.TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (row.upNext) StatusLine(stringResource(R.string.stremio_up_next))
                if (history.watched) StatusLine(stringResource(R.string.stremio_status_watched))
                if (row.newEpisodes > 0) StatusLine(stringResource(R.string.stremio_new_episodes, row.newEpisodes))
                if (history.totalDurationMs > 0 && !history.watched) {
                    LinearProgressIndicator(
                        progress = { (history.resumePositionMs.toFloat() / history.totalDurationMs).coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth().heightIn(min = ProgressHeight),
                        color = BrowseColors.Brand,
                        trackColor = BrowseColors.BrandMuted,
                    )
                    StatusLine(
                        stringResource(
                            R.string.stremio_minutes_left,
                            (((history.totalDurationMs - history.resumePositionMs).coerceAtLeast(0) + 59_999) / 60_000).toInt()
                        )
                    )
                }
            }
        }
    }
}

@Composable
private fun StatusLine(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        color = BrowseColors.TextSecondary,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

@Composable
private fun ReleaseRowPhone(row: ReleaseCard, onClick: () -> Unit) {
    val spacing = LocalAppSpacing.current
    TvClickableSurface(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth().heightIn(min = StremioPhoneRowMinHeight),
        shape = ClickableSurfaceDefaults.shape(BrowseShapes.Control),
        colors = rowColors(),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().heightIn(min = StremioPhoneRowMinHeight).padding(spacing.sm),
            verticalArrangement = Arrangement.Center,
        ) {
            Text(
                row.meta.name,
                style = MaterialTheme.typography.titleSmall,
                color = BrowseColors.TextPrimary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                row.video.title ?: row.video.id,
                style = MaterialTheme.typography.bodyMedium,
                color = BrowseColors.TextSecondary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            row.video.releaseInstant()?.atZone(ZoneId.systemDefault())?.let {
                Text(
                    DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT).format(it),
                    style = MaterialTheme.typography.bodyMedium,
                    color = BrowseColors.TextTertiary,
                    maxLines = 1,
                )
            }
        }
    }
}
