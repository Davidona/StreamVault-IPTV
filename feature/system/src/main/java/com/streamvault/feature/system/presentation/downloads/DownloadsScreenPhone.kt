package com.streamvault.feature.system.presentation.downloads

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import com.streamvault.core.ui.components.phone.PhoneSectionHeader
import com.streamvault.core.ui.components.shell.LocalPhoneContentGutter
import com.streamvault.core.ui.components.sheets.AppActionSheet
import com.streamvault.core.ui.components.sheets.AppSheetAction
import com.streamvault.core.ui.design.BrowseColors
import com.streamvault.core.ui.design.BrowseShapes
import com.streamvault.core.ui.design.FocusSafeLazyColumn
import com.streamvault.core.ui.design.LocalAppSpacing
import com.streamvault.core.ui.image.rememberCrossfadeImageModel
import com.streamvault.core.ui.interaction.TvClickableSurface
import com.streamvault.core.ui.interaction.TvIconButton
import com.streamvault.core.ui.interaction.TvSecondaryButton
import com.streamvault.domain.model.DownloadItem
import com.streamvault.domain.model.DownloadStatus
import com.streamvault.domain.model.TorrentCacheStatus
import com.streamvault.feature.system.R

/** Touch target of every button and icon button on this screen. */
private val TouchTarget = 48.dp

/** Thumbnail of a download row: 16:9. */
private val ThumbWidth = 120.dp
private val ThumbHeight = 68.dp

/** Widest the list grows on an upright tablet or a wide phone window. */
private val ListMaxWidth = 720.dp

/** Height of the progress bar of a running download. */
private val ProgressBarHeight = 6.dp

private val SmallSpinnerSize = 16.dp

/**
 * Phone content of the Downloads screen, drawn inside the shell's scaffold. A vertical list grouped by series with a
 * thumbnail, status line and the row's main action; Delete (behind the existing confirmation) and the main action are
 * in each row's overflow sheet. Delete is immediate and irreversible in [DownloadsViewModel], so there is no swipe to
 * delete.
 */
@Composable
internal fun DownloadsPhoneContent(
    uiState: DownloadsUiState,
    onChangeFolder: () -> Unit,
    onOpen: (DownloadItem) -> Unit,
    onResume: (DownloadItem) -> Unit,
    onDelete: (DownloadItem) -> Unit,
    onClearTorrentCache: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val spacing = LocalAppSpacing.current
    val inner = (spacing.screenGutter - LocalPhoneContentGutter.current).coerceAtLeast(0.dp)
    var sheetItem by remember { mutableStateOf<DownloadItem?>(null) }
    val listState = rememberLazyListState()
    val sections = remember(uiState.downloads) { groupDownloads(uiState.downloads) }

    val header: @Composable () -> Unit = {
        DownloadsHeaderPhone(
            uiState = uiState,
            onChangeFolder = onChangeFolder,
            onClearTorrentCache = onClearTorrentCache,
        )
    }

    Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(modifier = Modifier.widthIn(max = ListMaxWidth).fillMaxSize()) {
            when {
                uiState.isLoading -> {
                    Box(modifier = Modifier.padding(horizontal = inner)) { header() }
                    DownloadsLoadingPhone(Modifier.weight(1f))
                }

                uiState.downloads.isEmpty() -> {
                    Box(modifier = Modifier.padding(horizontal = inner)) { header() }
                    DownloadsEmptyPhone(Modifier.weight(1f))
                }

                else -> FocusSafeLazyColumn(
                    state = listState,
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    contentPadding = PaddingValues(start = inner, end = inner, bottom = spacing.lg),
                    verticalArrangement = Arrangement.spacedBy(spacing.xs),
                ) {
                    item(key = "header") { header() }
                    sections.forEach { section ->
                        item(key = "section:${section.key}") {
                            PhoneSectionHeader(
                                title = when (section) {
                                    is DownloadSection.Series -> section.name
                                    is DownloadSection.OtherEpisodes ->
                                        stringResource(R.string.downloads_section_other_episodes)

                                    is DownloadSection.Movies -> stringResource(R.string.downloads_section_movies)
                                }
                            )
                        }
                        items(section.items, key = { it.id }) { download ->
                            DownloadRowPhone(
                                download = download,
                                fileMissing = download.id in uiState.missingFileIds,
                                onOpen = { onOpen(download) },
                                onResume = { onResume(download) },
                                onMore = { sheetItem = download },
                            )
                        }
                    }
                }
            }
        }
    }

    sheetItem?.let { item ->
        val canPlay = item.status == DownloadStatus.COMPLETED
        val canResume = item.status == DownloadStatus.FAILED || item.status == DownloadStatus.PAUSED
        val actions = buildList {
            if (canPlay) {
                add(
                    AppSheetAction(
                        label = stringResource(R.string.download_play),
                        icon = Icons.Filled.PlayArrow,
                        onClick = { onOpen(item) },
                    )
                )
            }
            if (canResume) {
                add(
                    AppSheetAction(
                        label = stringResource(R.string.download_resume),
                        icon = Icons.Filled.Refresh,
                        onClick = { onResume(item) },
                    )
                )
            }
            // The existing confirmation dialog follows, as on the television screen.
            add(
                AppSheetAction(
                    label = stringResource(R.string.download_delete),
                    icon = Icons.Filled.Delete,
                    destructive = true,
                    onClick = { onDelete(item) },
                )
            )
        }
        AppActionSheet(
            title = item.contentName.ifBlank { stringResource(R.string.downloads_item_title) },
            subtitle = statusLabel(item.status, item.id in uiState.missingFileIds),
            actions = actions,
            onDismissRequest = { sheetItem = null },
        )
    }
}

@Composable
private fun DownloadsHeaderPhone(
    uiState: DownloadsUiState,
    onChangeFolder: () -> Unit,
    onClearTorrentCache: () -> Unit,
) {
    val spacing = LocalAppSpacing.current
    val folderLabel = downloadFolderLabel(uiState.storageConfig)
    Column(
        modifier = Modifier.fillMaxWidth().padding(bottom = spacing.xs),
        verticalArrangement = Arrangement.spacedBy(spacing.xs)
    ) {
        TvSecondaryButton(
            onClick = onChangeFolder,
            modifier = Modifier.fillMaxWidth(),
            minHeight = TouchTarget
        ) {
            Text(
                text = stringResource(R.string.download_folder_change),
                style = MaterialTheme.typography.labelLarge,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
        }
        Text(
            text = folderLabel,
            style = MaterialTheme.typography.bodySmall,
            color = BrowseColors.TextSecondary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth()
        )
        TorrentCacheCardPhone(
            status = uiState.torrentCacheStatus,
            isClearing = uiState.isClearingTorrentCache,
            onClear = onClearTorrentCache
        )
    }
}

@Composable
private fun TorrentCacheCardPhone(
    status: TorrentCacheStatus?,
    isClearing: Boolean,
    onClear: () -> Unit,
) {
    val spacing = LocalAppSpacing.current
    val context = LocalContext.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(BrowseShapes.Control)
            .background(BrowseColors.Surface)
            .padding(spacing.sm),
        verticalArrangement = Arrangement.spacedBy(spacing.xxs)
    ) {
        Text(
            text = stringResource(R.string.torrent_cache_title),
            style = MaterialTheme.typography.titleSmall,
            color = BrowseColors.TextPrimary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            text = stringResource(R.string.torrent_cache_description),
            style = MaterialTheme.typography.bodyMedium,
            color = BrowseColors.TextSecondary,
            maxLines = 4,
            overflow = TextOverflow.Ellipsis
        )
        if (status == null) {
            Text(
                text = stringResource(R.string.downloads_loading),
                style = MaterialTheme.typography.bodySmall,
                color = BrowseColors.TextSecondary
            )
        } else {
            Text(
                text = stringResource(
                    R.string.torrent_cache_usage,
                    android.text.format.Formatter.formatShortFileSize(context, status.cachedBytes),
                    android.text.format.Formatter.formatShortFileSize(context, status.cacheLimitBytes),
                    status.availableStorageBytes?.let {
                        android.text.format.Formatter.formatShortFileSize(context, it)
                    } ?: "—"
                ),
                style = MaterialTheme.typography.labelMedium,
                color = BrowseColors.TextPrimary,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis
            )
            if (status.activeSessionCount > 0) {
                Text(
                    text = stringResource(R.string.torrent_cache_active),
                    style = MaterialTheme.typography.bodySmall,
                    color = BrowseColors.TextSecondary,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        Spacer(modifier = Modifier.height(spacing.xxs))
        // Stays enabled while clearing (presses are ignored), as on the television screen.
        TvSecondaryButton(
            onClick = { if (!isClearing) onClear() },
            enabled = status != null && status.activeSessionCount == 0,
            modifier = Modifier.fillMaxWidth(),
            minHeight = TouchTarget
        ) {
            if (isClearing) {
                CircularProgressIndicator(
                    modifier = Modifier.size(SmallSpinnerSize),
                    strokeWidth = 2.dp,
                    color = BrowseColors.Brand
                )
                Spacer(modifier = Modifier.size(spacing.xs))
            }
            Text(
                text = stringResource(R.string.torrent_cache_clear),
                style = MaterialTheme.typography.labelLarge,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
        }
    }
}

@Composable
private fun DownloadsLoadingPhone(modifier: Modifier = Modifier) {
    val spacing = LocalAppSpacing.current
    Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(spacing.md)
        ) {
            CircularProgressIndicator(modifier = Modifier.size(TouchTarget), color = BrowseColors.Brand)
            Text(
                text = stringResource(R.string.downloads_loading),
                style = MaterialTheme.typography.bodyLarge,
                color = BrowseColors.TextPrimary,
                textAlign = TextAlign.Center
            )
        }
    }
}

@Composable
private fun DownloadsEmptyPhone(modifier: Modifier = Modifier) {
    val spacing = LocalAppSpacing.current
    Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(
            modifier = Modifier.padding(horizontal = spacing.md),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(spacing.xs)
        ) {
            Text(
                text = stringResource(R.string.downloads_empty_title),
                style = MaterialTheme.typography.titleLarge,
                color = BrowseColors.TextPrimary,
                textAlign = TextAlign.Center
            )
            Text(
                text = stringResource(R.string.downloads_empty_hint),
                style = MaterialTheme.typography.bodyMedium,
                color = BrowseColors.TextSecondary,
                textAlign = TextAlign.Center
            )
        }
    }
}

/**
 * One download: a tappable summary (finished downloads play on tap, as on the television card), the row's main action
 * and an overflow button. The summary is a sibling of the buttons, not their parent, so each has its own touch target
 * and focus.
 */
@Composable
private fun DownloadRowPhone(
    download: DownloadItem,
    fileMissing: Boolean,
    onOpen: () -> Unit,
    onResume: () -> Unit,
    onMore: () -> Unit,
) {
    val completed = download.status == DownloadStatus.COMPLETED
    val resumable = download.status == DownloadStatus.FAILED || download.status == DownloadStatus.PAUSED
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(BrowseShapes.Control)
            .background(BrowseColors.Surface),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (completed) {
            TvClickableSurface(
                onClick = onOpen,
                modifier = Modifier.weight(1f),
                shape = ClickableSurfaceDefaults.shape(BrowseShapes.Control),
                colors = ClickableSurfaceDefaults.colors(
                    containerColor = Color.Transparent,
                    contentColor = BrowseColors.TextPrimary,
                    focusedContainerColor = BrowseColors.SurfaceElevated,
                    focusedContentColor = BrowseColors.TextPrimary,
                    pressedContainerColor = BrowseColors.SurfaceElevated,
                    pressedContentColor = BrowseColors.TextPrimary,
                ),
            ) {
                DownloadSummaryPhone(download, fileMissing)
            }
        } else {
            Box(modifier = Modifier.weight(1f).semantics(mergeDescendants = true) {}) {
                DownloadSummaryPhone(download, fileMissing)
            }
        }
        if (completed) {
            TvIconButton(onClick = onOpen, modifier = Modifier.size(TouchTarget)) {
                Icon(
                    imageVector = Icons.Filled.PlayArrow,
                    contentDescription = stringResource(R.string.download_play),
                )
            }
        }
        if (resumable) {
            TvIconButton(onClick = onResume, modifier = Modifier.size(TouchTarget)) {
                Icon(
                    imageVector = Icons.Filled.Refresh,
                    contentDescription = stringResource(R.string.download_resume),
                )
            }
        }
        TvIconButton(onClick = onMore, modifier = Modifier.size(TouchTarget)) {
            Icon(
                imageVector = Icons.Filled.MoreVert,
                contentDescription = stringResource(com.streamvault.core.ui.R.string.navigation_more),
            )
        }
    }
}

@Composable
private fun DownloadSummaryPhone(download: DownloadItem, fileMissing: Boolean) {
    val spacing = LocalAppSpacing.current
    val progress = downloadProgressFraction(download)
    val statusLine = listOfNotNull(
        statusLabel(download.status, fileMissing),
        downloadReason(download),
        download.totalBytes?.let { formatDownloadFileSize(it) }
    ).joinToString(" · ")

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(spacing.xs),
        horizontalArrangement = Arrangement.spacedBy(spacing.sm),
        verticalAlignment = Alignment.CenterVertically
    ) {
        DownloadThumbPhone(download)
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(spacing.xxs)
        ) {
            Text(
                text = download.contentName.ifBlank { stringResource(R.string.downloads_item_title) },
                style = MaterialTheme.typography.titleSmall,
                color = BrowseColors.TextPrimary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = statusLine,
                style = MaterialTheme.typography.bodyMedium,
                color = BrowseColors.TextSecondary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            download.outputDisplayPath?.let { path ->
                Text(
                    text = path,
                    style = MaterialTheme.typography.bodySmall,
                    color = BrowseColors.TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (download.status == DownloadStatus.DOWNLOADING) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(spacing.xs),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val barModifier = Modifier
                        .weight(1f)
                        .height(ProgressBarHeight)
                    // The muted brand track keeps the bar at 3:1 or more in every theme (the accent surface does not in vintage).
                    if (progress != null) {
                        LinearProgressIndicator(
                            progress = { progress },
                            modifier = barModifier,
                            color = BrowseColors.Brand,
                            trackColor = BrowseColors.BrandMuted
                        )
                    } else {
                        // The size is unknown: the bar only shows that bytes are arriving.
                        LinearProgressIndicator(
                            modifier = barModifier,
                            color = BrowseColors.Brand,
                            trackColor = BrowseColors.BrandMuted
                        )
                    }
                    Text(
                        text = progress?.let { "${(it * 100).toInt()}%" }
                            ?: formatDownloadFileSize(download.bytesWritten),
                        style = MaterialTheme.typography.bodySmall,
                        color = BrowseColors.TextSecondary,
                        maxLines = 1
                    )
                }
            }
        }
    }
}

@Composable
private fun DownloadThumbPhone(download: DownloadItem) {
    Box(
        modifier = Modifier
            .size(width = ThumbWidth, height = ThumbHeight)
            .clip(BrowseShapes.Artwork)
            .background(BrowseColors.SurfaceElevated),
        contentAlignment = Alignment.Center
    ) {
        if (download.posterUrl != null) {
            AsyncImage(
                model = rememberCrossfadeImageModel(download.posterUrl),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        } else {
            Text(
                text = stringResource(R.string.downloads_no_thumb),
                style = MaterialTheme.typography.bodySmall,
                color = BrowseColors.TextSecondary,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = LocalAppSpacing.current.xxs)
            )
        }
    }
}
