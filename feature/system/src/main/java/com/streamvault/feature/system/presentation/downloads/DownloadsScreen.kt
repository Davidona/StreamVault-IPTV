package com.streamvault.feature.system.presentation.downloads

import com.streamvault.core.ui.design.FocusSafeLazyColumn
import com.streamvault.core.ui.layout.currentAppLayout
import com.streamvault.core.ui.design.contentOnColor
import com.streamvault.core.ui.design.BrowseShapes
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import com.streamvault.core.ui.components.dialogs.PinDialog
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import coil3.compose.AsyncImage
import com.streamvault.feature.system.R
import com.streamvault.core.ui.image.rememberCrossfadeImageModel
import com.streamvault.core.ui.design.BrowseColors as AppColors
import com.streamvault.core.ui.design.FocusOverflowPadding
import com.streamvault.core.ui.design.requestFocusSafely
import com.streamvault.core.ui.design.LocalAppSpacing
import com.streamvault.core.navigation.AppDestination
import com.streamvault.core.navigation.PlayerNavigationRequest
import com.streamvault.domain.model.DownloadItem
import com.streamvault.domain.model.DownloadStatus
import com.streamvault.domain.model.DownloadStorageConfig
import com.streamvault.feature.system.api.SystemScaffoldContent
import com.streamvault.core.ui.components.dialogs.PremiumDialog
import com.streamvault.core.ui.components.dialogs.PremiumDialogFooterButton
import com.streamvault.core.ui.interaction.TvPrimaryButton
import com.streamvault.core.ui.interaction.TvSecondaryButton
import com.streamvault.core.ui.interaction.TvTertiaryButton
import com.streamvault.core.ui.platform.launchPicker

@Composable
fun DownloadsScreen(
    scaffold: SystemScaffoldContent,
    onPlay: (PlayerNavigationRequest) -> Unit,
    viewModel: DownloadsViewModel = hiltViewModel()
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val lifecycleOwner = LocalLifecycleOwner.current
    val pickerContext = LocalContext.current
    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        uri?.let(viewModel::onFolderSelected)
    }

    DisposableEffect(lifecycleOwner, viewModel) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_START) {
                viewModel.refreshTorrentCacheStatus()
                viewModel.refreshMissingFiles()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    HandleDownloadsUserMessage(
        userMessage = uiState.userMessage,
        snackbarHostState = snackbarHostState,
        onShown = viewModel::clearUserMessage
    )

    LaunchedEffect(uiState.playbackToStart) {
        uiState.playbackToStart?.let { request ->
            viewModel.playbackStarted()
            onPlay(request)
        }
    }

    if (uiState.pinItem != null) {
        PinDialog(
            title = stringResource(R.string.downloads_pin_title),
            cancelLabel = stringResource(R.string.downloads_pin_cancel),
            onDismissRequest = viewModel::dismissPin,
            onPinEntered = viewModel::submitPin,
            error = uiState.pinError
        )
    }

    Box(modifier = Modifier.fillMaxSize()) {
        DownloadsContent(
            uiState = uiState,
            scaffold = scaffold,
            onChangeFolder = { folderPicker.launchPicker(pickerContext, null) },
            onOpen = viewModel::open,
            onResume = viewModel::resumeDownload,
            onDelete = viewModel::showDeleteConfirm,
            onConfirmDelete = viewModel::confirmDelete,
            onDismissDelete = viewModel::dismissDeleteConfirm,
            onClearTorrentCache = viewModel::showClearTorrentCacheConfirm,
            onConfirmClearTorrentCache = viewModel::confirmClearTorrentCache,
            onDismissClearTorrentCache = viewModel::dismissClearTorrentCacheConfirm
        )
        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 18.dp)
        )
    }

}

@Composable
internal fun DownloadsContent(
    uiState: DownloadsUiState,
    scaffold: SystemScaffoldContent,
    onChangeFolder: () -> Unit,
    onOpen: (DownloadItem) -> Unit,
    onResume: (DownloadItem) -> Unit,
    onDelete: (DownloadItem) -> Unit,
    onConfirmDelete: () -> Unit,
    onDismissDelete: () -> Unit,
    onClearTorrentCache: () -> Unit = {},
    onConfirmClearTorrentCache: () -> Unit = {},
    onDismissClearTorrentCache: () -> Unit = {},
) {
    // When a deleted download's card disappears, the remote's focus would otherwise jump out of the screen (to the
    // top menu), so it's put on the screen's first button instead.
    val folderButtonFocus = remember { FocusRequester() }
    val gridState = rememberLazyListState()
    var deletingId by remember { mutableStateOf<String?>(null) }
    var openingFocusPending by remember { mutableStateOf(true) }
    LaunchedEffect(deletingId, uiState.downloads) {
        val id = deletingId ?: return@LaunchedEffect
        if (uiState.downloads.none { it.id == id }) {
            deletingId = null
            gridState.scrollToItem(0)
            folderButtonFocus.requestFocusSafely(tag = "DownloadsScreen", target = "Downloads after delete")
        }
    }

    scaffold(
        AppDestination.Downloads,
        stringResource(R.string.nav_downloads),
        uiState.storageConfig.displayName,
        true,
        false
    ) {
      if (currentAppLayout().isPhone) {
        DownloadsPhoneContent(
            uiState = uiState,
            onChangeFolder = onChangeFolder,
            onOpen = onOpen,
            onResume = onResume,
            onDelete = onDelete,
            onClearTorrentCache = onClearTorrentCache,
        )
      } else {
        val downloadFolderLabel = downloadFolderLabel(uiState.storageConfig)
        val header: @Composable () -> Unit = {
            // Focus on opening the screen is asked for here, where the button is composed. The header is a list
            // item, composed during layout, so an effect on the screen itself can run before the button exists.
            // Only once: the header is composed again each time it scrolls back into view.
            if (openingFocusPending) {
                LaunchedEffect(folderButtonFocus) {
                    folderButtonFocus.requestFocusSafely(
                        tag = "DownloadsScreen",
                        target = "Initial downloads content"
                    )
                    openingFocusPending = false
                }
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = DownloadsHorizontalPadding, vertical = 8.dp),
                horizontalAlignment = Alignment.End
            ) {
                TvPrimaryButton(onClick = onChangeFolder, modifier = Modifier.focusRequester(folderButtonFocus)) {
                    androidx.tv.material3.Text(text = stringResource(R.string.download_folder_change))
                }
                Text(
                    text = downloadFolderLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = AppColors.TextTertiary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.End,
                    modifier = Modifier
                        .fillMaxWidth(0.7f)
                        .padding(top = 4.dp)
                )
            }

            TorrentCacheCard(
                status = uiState.torrentCacheStatus,
                isClearing = uiState.isClearingTorrentCache,
                onClear = onClearTorrentCache,
                horizontalPadding = DownloadsHorizontalPadding
            )
        }

        // One list for every state, so the header is the same node while the downloads load and after. A header
        // composed separately for each state would dispose the focused folder button when loading ends, and the
        // remote's focus would fall back to the top menu.
        // The header scrolls with the cards: a card is taller than the space left below a fixed header on a TV,
        // so its buttons would sit off screen where the remote can't reach them.
        DownloadsList(
            downloads = uiState.downloads,
            missingFileIds = uiState.missingFileIds,
            placeholder = when {
                uiState.isLoading -> DownloadsPlaceholder.Loading
                uiState.downloads.isEmpty() -> DownloadsPlaceholder.Empty
                else -> null
            },
            state = gridState,
            header = header,
            onOpenClick = onOpen,
            onResumeClick = onResume,
            onDeleteClick = onDelete,
            modifier = Modifier.fillMaxSize()
        )
      }
    }

    uiState.deleteConfirmItem?.let { item ->
        DeleteConfirmDialog(
            item = item,
            onConfirm = {
                deletingId = item.id
                onConfirmDelete()
            },
            onDismiss = onDismissDelete
        )
    }

    if (uiState.showClearTorrentCacheConfirm) {
        ConfirmDialog(
            title = stringResource(R.string.torrent_cache_title),
            message = stringResource(R.string.torrent_cache_confirm_message),
            confirmLabel = stringResource(R.string.torrent_cache_clear),
            destructive = false,
            onConfirm = onConfirmClearTorrentCache,
            onDismiss = onDismissClearTorrentCache
        )
    }
}

@Composable
private fun TorrentCacheCard(
    status: com.streamvault.domain.model.TorrentCacheStatus?,
    isClearing: Boolean,
    onClear: () -> Unit,
    horizontalPadding: Dp = 16.dp
) {
    val context = LocalContext.current
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = horizontalPadding, vertical = 4.dp),
        color = AppColors.Surface,
        shape = BrowseShapes.Control
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                text = stringResource(R.string.torrent_cache_title),
                style = MaterialTheme.typography.titleSmall,
                color = AppColors.TextPrimary
            )
            Text(
                text = stringResource(R.string.torrent_cache_description),
                style = MaterialTheme.typography.bodySmall,
                color = AppColors.TextSecondary
            )
            if (status == null) {
                Text(
                    text = stringResource(R.string.downloads_loading),
                    style = MaterialTheme.typography.labelSmall,
                    color = AppColors.TextTertiary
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
                    color = AppColors.TextPrimary
                )
                if (status.activeSessionCount > 0) {
                    Text(
                        text = stringResource(R.string.torrent_cache_active),
                        style = MaterialTheme.typography.labelSmall,
                        color = AppColors.TextTertiary
                    )
                }
            }
            // Stays enabled while clearing (presses are ignored): a disabled button loses the remote's focus, which
            // would jump to the top menu.
            TvSecondaryButton(
                onClick = { if (!isClearing) onClear() },
                enabled = status != null && status.activeSessionCount == 0,
                modifier = Modifier.align(Alignment.End)
            ) {
                if (isClearing) {
                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                    Spacer(modifier = Modifier.size(8.dp))
                }
                androidx.tv.material3.Text(text = stringResource(R.string.torrent_cache_clear))
            }
        }
    }
}

@Composable
private fun DownloadsLoadingState(modifier: Modifier = Modifier) {
    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            CircularProgressIndicator(
                modifier = Modifier.size(48.dp),
                color = AppColors.Brand
            )
            Text(
                text = stringResource(R.string.downloads_loading),
                style = MaterialTheme.typography.bodyLarge,
                color = AppColors.TextPrimary
            )
        }
    }
}

@Composable
private fun DownloadsEmptyState(modifier: Modifier = Modifier) {
    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = stringResource(R.string.downloads_empty_title),
                style = MaterialTheme.typography.titleLarge,
                color = AppColors.TextPrimary
            )
            Text(
                text = stringResource(R.string.downloads_empty_hint),
                style = MaterialTheme.typography.bodyMedium,
                color = AppColors.TextSecondary,
                modifier = Modifier.padding(horizontal = 32.dp)
            )
        }
    }
}

/** What fills the screen below the header while there are no cards to show. */
private enum class DownloadsPlaceholder { Loading, Empty }

private val DownloadsHorizontalPadding = 16.dp

/**
 * Lets a list item that fills the list also cover the room [FocusSafeLazyColumn] keeps above and below its items for
 * focus rings, so its content is laid out as it would be filling the screen without a list.
 */
private fun Modifier.coverListFocusRoom(): Modifier = layout { measurable, constraints ->
    val room = FocusOverflowPadding.roundToPx()
    val placeable = measurable.measure(
        constraints.copy(minHeight = constraints.minHeight + room * 2, maxHeight = constraints.maxHeight + room * 2)
    )
    layout(placeable.width, constraints.maxHeight) { placeable.place(0, -room) }
}

@Composable
private fun DownloadsList(
    downloads: List<DownloadItem>,
    missingFileIds: Set<String>,
    placeholder: DownloadsPlaceholder?,
    state: LazyListState,
    header: @Composable () -> Unit,
    onOpenClick: (DownloadItem) -> Unit,
    onResumeClick: (DownloadItem) -> Unit,
    onDeleteClick: (DownloadItem) -> Unit,
    modifier: Modifier = Modifier
) {
    val minCardWidth = if (LocalConfiguration.current.screenWidthDp < 700) 180.dp else 250.dp
    val spacing = 12.dp
    val sections = remember(downloads) { groupDownloads(downloads) }

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        // As many columns as GridCells.Adaptive(minCardWidth) would give.
        val columns = ((maxWidth - DownloadsHorizontalPadding * 2 + spacing) / (minCardWidth + spacing))
            .toInt()
            .coerceAtLeast(1)
        // The side padding is on each item instead of the list, so the placeholders get the full width.
        FocusSafeLazyColumn(
            state = state,
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(spacing)
        ) {
            item(key = "header") {
                Column(
                    modifier = if (placeholder == null) {
                        Modifier
                    } else {
                        Modifier
                            .fillParentMaxHeight()
                            .coverListFocusRoom()
                    }
                ) {
                    header()
                    when (placeholder) {
                        DownloadsPlaceholder.Loading -> DownloadsLoadingState(Modifier.weight(1f))
                        DownloadsPlaceholder.Empty -> DownloadsEmptyState(Modifier.weight(1f))
                        null -> Unit
                    }
                }
            }
            if (placeholder == null) sections.forEach { section ->
                item(key = "section:${section.key}") {
                    DownloadSectionHeading(section)
                }
                items(section.items.chunked(columns), key = { row -> row.first().id }) { row ->
                    // The cards of a row share one height, so their buttons line up and Up/Down move straight
                    // between rows instead of sideways to whichever card's buttons happen to sit lower.
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = DownloadsHorizontalPadding)
                            .height(IntrinsicSize.Min),
                        horizontalArrangement = Arrangement.spacedBy(spacing)
                    ) {
                        row.forEach { download ->
                            DownloadCard(
                                download = download,
                                fileMissing = download.id in missingFileIds,
                                onOpenClick = { onOpenClick(download) },
                                onResumeClick = { onResumeClick(download) },
                                onDeleteClick = { onDeleteClick(download) },
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxHeight()
                            )
                        }
                        repeat(columns - row.size) {
                            Spacer(modifier = Modifier.weight(1f))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DownloadSectionHeading(section: DownloadSection) {
    Text(
        text = when (section) {
            is DownloadSection.Series -> section.name
            is DownloadSection.OtherEpisodes -> stringResource(R.string.downloads_section_other_episodes)
            is DownloadSection.Movies -> stringResource(R.string.downloads_section_movies)
        },
        style = MaterialTheme.typography.titleMedium,
        color = AppColors.TextPrimary,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = DownloadsHorizontalPadding)
            .padding(top = LocalAppSpacing.current.xs)
            .semantics { heading() }
    )
}

@Composable
private fun DownloadCard(
    download: DownloadItem,
    fileMissing: Boolean,
    onOpenClick: () -> Unit,
    onResumeClick: () -> Unit,
    onDeleteClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val progress = downloadProgressFraction(download)

    Surface(
        // Tapping a completed card still opens it, but the card is no focus target: a focusable card (even one the
        // remote skips) keeps focus from reaching its buttons or moving to the next card's, so on TV the card's own
        // Play and Delete buttons are the way in. It's still read as one item by accessibility services.
        modifier = modifier
            .fillMaxWidth()
            .clip(BrowseShapes.Control)
            .semantics(mergeDescendants = true) {
                if (download.status == DownloadStatus.COMPLETED) {
                    onClick { onOpenClick(); true }
                }
            }
            .pointerInput(download.status) {
                if (download.status == DownloadStatus.COMPLETED) {
                    detectTapGestures(onTap = { onOpenClick() })
                }
            },
        color = AppColors.Surface,
        shape = BrowseShapes.Control
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight()
                .padding(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(140.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(AppColors.SurfaceElevated)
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
                        color = AppColors.TextTertiary,
                        modifier = Modifier.align(Alignment.Center)
                    )
                }

                StatusBadge(
                    status = download.status,
                    fileMissing = fileMissing,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(8.dp)
                )
            }

            Spacer(modifier = Modifier.height(10.dp))

            Text(
                text = download.contentName.ifBlank { stringResource(R.string.downloads_item_title) },
                style = MaterialTheme.typography.titleSmall,
                color = AppColors.TextPrimary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )

            download.outputDisplayPath?.let { path ->
                Text(
                    text = path,
                    style = MaterialTheme.typography.labelSmall,
                    color = AppColors.TextTertiary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 4.dp)
                )
            }

            DownloadProgress(
                status = download.status,
                progress = progress,
                bytesWritten = download.bytesWritten,
                reason = downloadReason(download) ?: statusLabel(download.status, fileMissing)
            )

            download.totalBytes?.let { size ->
                Text(
                    text = formatDownloadFileSize(size),
                    style = MaterialTheme.typography.labelSmall,
                    color = AppColors.TextTertiary,
                    modifier = Modifier.padding(top = 4.dp)
                )
            }

            Spacer(modifier = Modifier.weight(1f))

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp),
                horizontalArrangement = Arrangement.End
            ) {
                if (download.status == DownloadStatus.COMPLETED) {
                    TvTertiaryButton(onClick = onOpenClick) {
                        Text(text = stringResource(R.string.download_play))
                    }
                }
                // PAUSED too: an automatic retry whose timer died with the app process would
                // otherwise leave the item paused with only Delete.
                if (download.status == DownloadStatus.FAILED || download.status == DownloadStatus.PAUSED) {
                    TvTertiaryButton(onClick = onResumeClick) {
                        Text(text = stringResource(R.string.download_resume))
                    }
                }
                TvTertiaryButton(onClick = onDeleteClick) {
                    Text(text = stringResource(R.string.download_delete))
                }
            }
        }
    }
}

@Composable
private fun StatusBadge(status: DownloadStatus, fileMissing: Boolean, modifier: Modifier = Modifier) {
    val color = when (status) {
        DownloadStatus.COMPLETED -> if (fileMissing) AppColors.Warning else AppColors.Success
        DownloadStatus.DOWNLOADING -> AppColors.Brand
        DownloadStatus.PAUSED -> AppColors.Warning
        DownloadStatus.FAILED -> AppColors.Live
        DownloadStatus.PENDING -> AppColors.TextTertiary
        DownloadStatus.CANCELLED -> AppColors.TextDisabled
    }

    Surface(
        modifier = modifier,
        color = color.copy(alpha = 0.9f),
        shape = RoundedCornerShape(8.dp)
    ) {
        Text(
            text = statusLabel(status, fileMissing),
            style = MaterialTheme.typography.labelSmall,
            color = contentOnColor(color),
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
        )
    }
}

@Composable
private fun DownloadProgress(status: DownloadStatus, progress: Float?, bytesWritten: Long, reason: String) {
    when (status) {
        DownloadStatus.DOWNLOADING -> {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                val barModifier = Modifier
                    .weight(1f)
                    .height(4.dp)
                if (progress != null) {
                    LinearProgressIndicator(
                        progress = { progress },
                        modifier = barModifier,
                        color = AppColors.Brand,
                        trackColor = AppColors.SurfaceElevated
                    )
                } else {
                    // The size is unknown: the bar only shows that bytes are arriving.
                    LinearProgressIndicator(
                        modifier = barModifier,
                        color = AppColors.Brand,
                        trackColor = AppColors.SurfaceElevated
                    )
                }
                Text(
                    text = progress?.let { "${(it * 100).toInt()}%" } ?: formatDownloadFileSize(bytesWritten),
                    style = MaterialTheme.typography.labelSmall,
                    color = AppColors.TextSecondary
                )
            }
        }

        DownloadStatus.FAILED,
        DownloadStatus.PAUSED,
        DownloadStatus.CANCELLED,
        DownloadStatus.PENDING,
        DownloadStatus.COMPLETED -> {
            // The badge on the poster already names the status, so a reason takes this line.
            Text(
                text = reason,
                style = MaterialTheme.typography.labelSmall,
                color = AppColors.TextSecondary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 8.dp)
            )
        }
    }
}

/** The download folder's name, with the free space there when it is known. */
@Composable
internal fun downloadFolderLabel(config: DownloadStorageConfig): String {
    val context = LocalContext.current
    val name = config.displayName
        ?: config.treeUri
        ?: stringResource(R.string.download_folder_default)
    val free = config.availableBytes?.let {
        stringResource(R.string.downloads_free_space, android.text.format.Formatter.formatShortFileSize(context, it))
    }
    return listOfNotNull(name, free).joinToString(" · ")
}

@Composable
internal fun statusLabel(status: DownloadStatus, fileMissing: Boolean = false): String {
    if (fileMissing && status == DownloadStatus.COMPLETED) return stringResource(R.string.downloads_file_missing)
    return when (status) {
        DownloadStatus.COMPLETED -> stringResource(R.string.downloads_status_completed)
        DownloadStatus.DOWNLOADING -> stringResource(R.string.downloads_status_downloading)
        DownloadStatus.FAILED -> stringResource(R.string.downloads_status_failed)
        DownloadStatus.PENDING -> stringResource(R.string.downloads_status_pending)
        DownloadStatus.PAUSED -> stringResource(R.string.downloads_status_paused)
        DownloadStatus.CANCELLED -> stringResource(R.string.downloads_status_cancelled)
    }
}

@Composable
private fun DeleteConfirmDialog(
    item: DownloadItem,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    ConfirmDialog(
        title = stringResource(R.string.downloads_delete_confirm_title),
        message = stringResource(
            R.string.downloads_delete_confirm_msg,
            item.contentName.ifBlank { stringResource(R.string.downloads_item_title) }
        ),
        confirmLabel = stringResource(R.string.downloads_delete_confirm_delete),
        destructive = true,
        onConfirm = onConfirm,
        onDismiss = onDismiss
    )
}

/**
 * The app's TV dialog: its buttons show clearly which one the remote is on, and it ignores presses for a moment after
 * opening, so the OK that opened it can't also confirm it.
 */
@Composable
private fun ConfirmDialog(
    title: String,
    message: String,
    confirmLabel: String,
    destructive: Boolean,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    PremiumDialog(
        title = title,
        onDismissRequest = onDismiss,
        widthFraction = 0.44f,
        bodyHeightFraction = 0.22f,
        content = {
            Text(
                text = message,
                style = MaterialTheme.typography.bodyLarge,
                color = AppColors.TextSecondary
            )
        },
        footer = {
            PremiumDialogFooterButton(
                label = stringResource(R.string.settings_cancel),
                onClick = onDismiss
            )
            PremiumDialogFooterButton(
                label = confirmLabel,
                onClick = onConfirm,
                destructive = destructive,
                emphasized = true
            )
        }
    )
}

@Composable
fun HandleDownloadsUserMessage(
    userMessage: String?,
    snackbarHostState: SnackbarHostState,
    onShown: () -> Unit
) {
    LaunchedEffect(userMessage) {
        userMessage?.let { message ->
            snackbarHostState.showSnackbar(message)
            onShown()
        }
    }
}

/** How far [download] is, from 0 to 1; null when its size is not known. */
internal fun downloadProgressFraction(download: DownloadItem): Float? =
    download.totalBytes?.takeIf { it > 0L }?.let { total ->
        (download.bytesWritten.toFloat() / total.toFloat()).coerceIn(0f, 1f)
    }

internal fun formatDownloadFileSize(bytes: Long): String {
    return when {
        bytes < 1024L -> "$bytes B"
        bytes < 1024L * 1024 -> "${bytes / 1024} KB"
        bytes < 1024L * 1024L * 1024L -> "${bytes / (1024L * 1024L)} MB"
        else -> "${bytes / (1024L * 1024L * 1024L)} GB"
    }
}
