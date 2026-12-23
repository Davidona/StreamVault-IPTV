package com.streamvault.feature.stremio.presentation

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.ui.res.pluralStringResource
import com.streamvault.core.ui.design.FocusOverflowPadding
import com.streamvault.core.ui.design.FocusSafeLazyColumn
import com.streamvault.core.ui.design.scrollListToTopOnFocus
import com.streamvault.core.ui.interaction.TvIconButton
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import com.streamvault.core.ui.design.ActiveRowTarget
import com.streamvault.core.ui.design.enterOnActiveItem
import com.streamvault.core.ui.design.FocusSafeLazyRow
import com.streamvault.core.ui.design.LocalAppSpacing
import com.streamvault.core.ui.design.LocalAppTypeTokens
import com.streamvault.core.ui.design.shellHorizontalInset
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.foundation.background
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.platform.LocalUriHandler
import com.streamvault.domain.model.stremio.externalLaunchUrl
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.streamvault.core.navigation.AppDestination
import com.streamvault.core.navigation.StremioPlaybackReference
import com.streamvault.core.navigation.StremioPlayerHandoff
import com.streamvault.core.navigation.StremioSubtitlePlaybackSource
import com.streamvault.core.ui.components.shell.AppSectionHeader
import com.streamvault.core.ui.components.shell.StatusPill
import com.streamvault.core.ui.design.BrowseColors as AppColors
import com.streamvault.core.ui.design.BrowseShapes
import com.streamvault.core.ui.design.browsePanel
import com.streamvault.core.ui.components.dialogs.PinDialog
import com.streamvault.feature.stremio.parentalPinRejectedMessage
import kotlinx.coroutines.launch
import com.streamvault.core.ui.interaction.TvButton
import com.streamvault.core.ui.interaction.TvClickableSurface
import com.streamvault.core.ui.interaction.TvPrimaryButton
import com.streamvault.domain.model.stremio.StremioMediaType
import com.streamvault.domain.model.stremio.StremioStream
import com.streamvault.domain.model.stremio.StremioStreamKind
import com.streamvault.domain.model.stremio.stremioMediaRequestHeaders
import com.streamvault.domain.model.stremio.toMagnetUri
import com.streamvault.feature.stremio.R
import com.streamvault.feature.stremio.api.StremioScaffoldContent

@Composable
internal fun StremioItemDetailScreen(
    scaffold: StremioScaffoldContent,
    onPlay: (StremioPlayerHandoff) -> Unit,
    onBack: () -> Unit,
    viewModel: StremioItemDetailViewModel = hiltViewModel(),
    serviceViewModel: StremioStreamingServiceViewModel = hiltViewModel()
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val serviceState by serviceViewModel.state.collectAsStateWithLifecycle()
    val coroutineScope = androidx.compose.runtime.rememberCoroutineScope()
    val incorrectParentalPinMessage = stringResource(R.string.movies_incorrect_pin)
    val parentalPinContext = androidx.compose.ui.platform.LocalContext.current
    var parentalPinError by remember { mutableStateOf<String?>(null) }
    if (state.parentalPinRequired) {
        PinDialog(
            title = stringResource(R.string.pin_dialog_title),
            cancelLabel = stringResource(R.string.pin_dialog_cancel),
            error = parentalPinError,
            onDismissRequest = {
                parentalPinError = null
                viewModel.dismissParentalPin()
            },
            onPinEntered = { pin ->
                coroutineScope.launch {
                    if (viewModel.verifyParentalPin(pin)) {
                        parentalPinError = null
                        viewModel.unlockParental()
                    } else {
                        parentalPinError = parentalPinRejectedMessage(
                            parentalPinContext,
                            viewModel.explainRejectedParentalPin(),
                            incorrectParentalPinMessage
                        )
                    }
                }
            }
        )
    }
    scaffold(
        AppDestination.Addons,
        state.displayName,
        state.displayReleaseInfo,
        true,
        false,
        false
    ) {
      if (com.streamvault.core.ui.layout.currentAppLayout().isPhone) {
        StremioItemDetailPhone(
            state = state,
            onBack = onBack,
            onToggleLibrary = viewModel::toggleLibrary,
            onToggleWatched = viewModel::toggleWatched,
            onLoadMovieStreams = { viewModel.loadStreams(if (state.preview.type == StremioMediaType.TV || state.metadata?.isLive == true) state.preview.id else state.metadata?.defaultVideoId ?: state.preview.id) },
            onLoadEpisodeStreams = viewModel::loadStreams,
            onClearSelectedEpisode = viewModel::clearSelectedEpisode,
            onRetryAllStreams = { videoId -> viewModel.loadStreams(videoId) },
            onRetryMetadata = viewModel::retryMetadata,
            onSetSeasonWatched = viewModel::setSeasonWatched,
            onRetryAddon = viewModel::retryStreamsForAddon,
            onDownload = viewModel::enqueueDownload,
            onPlay = onPlay,
            prepareStream = { serviceState; serviceViewModel.prepare(it) }
        )
      } else {
        Row(
            modifier = Modifier.fillMaxWidth().height(40.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            TvIconButton(onClick = onBack, modifier = Modifier.size(36.dp)) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.stremio_browse))
            }
            Text(stringResource(R.string.stremio_browse), style = MaterialTheme.typography.titleSmall,
                color = AppColors.TextSecondary)
        }
        if (state.libraryFailed) Text(stringResource(R.string.stremio_error_generic))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TvButton(onClick = viewModel::toggleLibrary, enabled = !state.libraryBusy && !state.replayOriginUnavailable) {
                Text(stringResource(if (state.inLibrary) R.string.stremio_library_remove else R.string.stremio_library_add))
            }
            val watched = com.streamvault.domain.model.stremio.stremioWatchedKey(state.preview.type,
                state.requestedVideoId ?: state.preview.id) in state.watchedKeys
            TvButton(onClick = viewModel::toggleWatched, enabled = !state.libraryBusy && !state.replayOriginUnavailable && (state.videos.isEmpty() || state.requestedVideoId != null)) {
                Text(stringResource(if (watched) R.string.stremio_unwatched else R.string.stremio_watched))
            }
        }
        StremioItemDetailContent(
            state = state,
            onLoadMovieStreams = { viewModel.loadStreams(if (state.preview.type == StremioMediaType.TV || state.metadata?.isLive == true) state.preview.id else state.metadata?.defaultVideoId ?: state.preview.id) },
            onLoadEpisodeStreams = viewModel::loadStreams,
            onClearSelectedEpisode = viewModel::clearSelectedEpisode,
            onRetryAllStreams = { videoId -> viewModel.loadStreams(videoId) },
            onRetryMetadata = viewModel::retryMetadata,
            onSetSeasonWatched = viewModel::setSeasonWatched,
            onRetryAddon = viewModel::retryStreamsForAddon,
            onDownload = viewModel::enqueueDownload,
            onPlay = onPlay,
            prepareStream = { serviceState; serviceViewModel.prepare(it) }
        )
      }
    }
}

// Padding the detail body puts around the poster and metadata in the wide layout.
private val DetailBodyPadding = 24.dp

@Composable
private fun StremioItemDetailContent(
    state: StremioItemDetailState,
    onLoadMovieStreams: () -> Unit,
    onLoadEpisodeStreams: (String) -> Unit,
    onClearSelectedEpisode: () -> Unit,
    onRetryAllStreams: (String) -> Unit,
    onRetryMetadata: () -> Unit,
    onSetSeasonWatched: (Int?, Boolean) -> Unit,
    onRetryAddon: (Long) -> Unit,
    onDownload: (com.streamvault.domain.model.stremio.StremioAddonSource, StremioStream, String) -> Unit,
    onPlay: (StremioPlayerHandoff) -> Unit,
    prepareStream: (StremioStream) -> StremioStream?
) {
    val uriHandler = LocalUriHandler.current
    var externalFailed by remember { mutableStateOf(false) }
    var selectedSeason by rememberSaveable(state.preview.id) { mutableStateOf<Int?>(null) }
    val seasons = stremioSeasonGroups(state.videos)
    LaunchedEffect(seasons) {
        if (selectedSeason !in seasons) selectedSeason = defaultStremioSeason(seasons)
    }
    val listState = rememberLazyListState()
    val findStreamsFocus = remember { FocusRequester() }
    var initialFocusDone by remember { mutableStateOf(false) }
    FocusSafeLazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize().padding(vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = 24.dp - FocusOverflowPadding)
    ) {
        if (externalFailed) item { StremioDetailMessage(stringResource(R.string.stremio_error_generic), error = true) }
        if (state.replayOriginUnavailable) {
            item(key = "history-origin-unavailable") {
                StremioDetailMessage(
                    stringResource(R.string.stremio_history_origin_unavailable),
                    error = true
                )
            }
        }
        item(key = "meta") {
            BoxWithConstraints(
                modifier = Modifier.fillMaxWidth().clip(BrowseShapes.Hero).background(AppColors.Surface)
            ) {
                AsyncImage(
                    model = state.metadata?.background ?: state.displayPoster,
                    contentDescription = null,
                    modifier = Modifier.matchParentSize(), contentScale = ContentScale.Crop
                )
                Box(Modifier.matchParentSize().background(Brush.horizontalGradient(listOf(
                    AppColors.Canvas.copy(alpha = 0.96f), AppColors.Canvas.copy(alpha = 0.80f),
                    AppColors.Canvas.copy(alpha = 0.45f)
                ))))
                val poster = @Composable {
                    Box(
                        modifier = Modifier.width(160.dp).height(230.dp).clip(BrowseShapes.Artwork)
                            .background(AppColors.SurfaceEmphasis),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            state.displayName.take(1).uppercase(),
                            style = MaterialTheme.typography.displaySmall,
                            color = AppColors.BrandStrong
                        )
                        AsyncImage(
                            model = state.displayPoster,
                            contentDescription = null,
                            modifier = Modifier.fillMaxSize(),
                            contentScale = ContentScale.Crop
                        )
                    }
                }
                if (maxWidth < 620.dp) {
                    Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { poster() }
                        StremioMetadataContent(state, onRetryMetadata)
                    }
                } else {
                    Row(Modifier.padding(DetailBodyPadding), horizontalArrangement = Arrangement.spacedBy(24.dp), verticalAlignment = Alignment.CenterVertically) {
                        poster()
                        StremioMetadataContent(state, onRetryMetadata, Modifier.weight(1f))
                    }
                }
            }
        }

        if (state.preview.type == StremioMediaType.TV || state.metadata?.isLive == true || state.videos.isEmpty()) {
            item(key = "movie-streams") {
                // The hero above is not focusable; focus returning to this first control scrolls it back into view.
                Box(Modifier.scrollListToTopOnFocus(listState)) {
                    // Once: the item leaves and re-enters composition as the list scrolls, which must not pull focus back.
                    LaunchedEffect(Unit) {
                        if (!initialFocusDone) {
                            initialFocusDone = true
                            runCatching { findStreamsFocus.requestFocus() }
                        }
                    }
                    TvPrimaryButton(
                        onClick = onLoadMovieStreams,
                        modifier = Modifier.focusRequester(findStreamsFocus),
                        enabled = !state.replayOriginUnavailable
                    ) {
                        Text(stringResource(R.string.stremio_item_find_streams))
                    }
                }
            }
        } else {
            if (state.preview.type == StremioMediaType.SERIES && state.videos.isNotEmpty()) {
                item(key = "bulk-watched") {
                    Box(Modifier.scrollListToTopOnFocus(listState)) {
                    FocusSafeLazyRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        edgeGutterStart = LocalAppSpacing.current.shellHorizontalInset,
                        edgeGutterEnd = LocalAppSpacing.current.shellHorizontalInset
                    ) {
                        item { TvButton(onClick = { onSetSeasonWatched(selectedSeason, true) }, enabled = !state.libraryBusy) { Text(stringResource(R.string.stremio_season_watched)) } }
                        item { TvButton(onClick = { onSetSeasonWatched(selectedSeason, false) }, enabled = !state.libraryBusy) { Text(stringResource(R.string.stremio_season_unwatched)) } }
                        item { TvButton(onClick = { onSetSeasonWatched(null, true) }, enabled = !state.libraryBusy) { Text(stringResource(R.string.stremio_series_watched)) } }
                        item { TvButton(onClick = { onSetSeasonWatched(null, false) }, enabled = !state.libraryBusy) { Text(stringResource(R.string.stremio_series_unwatched)) } }
                    }
                    }
                }
            }
            item(key = "episodes-header") {
                AppSectionHeader(title = stringResource(if (state.preview.type == StremioMediaType.SERIES) R.string.stremio_item_episodes else R.string.stremio_item_videos))
            }
            if (state.metadataLoading) {
                item(key = "episodes-loading") {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = AppColors.Brand)
                        Spacer(Modifier.width(8.dp))
                        Text(
                            stringResource(R.string.stremio_item_metadata_loading),
                            color = AppColors.TextSecondary
                        )
                    }
                }
            } else if (state.videos.isEmpty()) {
                item(key = "episodes-empty") {
                    StremioDetailMessage(stringResource(R.string.stremio_item_no_episode_ids))
                }
            } else if (state.requestedVideoId == null ||
                (state.requestedVideoId == state.preview.id && state.selectedVideo == null)
            ) {
                if (state.preview.type == StremioMediaType.SERIES && seasons.size > 1) {
                    item(key = "season-picker") {
                        val seasonRowState = rememberLazyListState()
                        val selectedSeasonFocus = remember { FocusRequester() }
                        FocusSafeLazyRow(
                            state = seasonRowState,
                            // Entering the row lands on the selected season (focus landing rule).
                            modifier = Modifier.enterOnActiveItem(
                                ActiveRowTarget(selectedSeasonFocus, seasons.indexOf(selectedSeason), seasonRowState)
                            ),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            edgeGutterStart = LocalAppSpacing.current.shellHorizontalInset,
                            edgeGutterEnd = LocalAppSpacing.current.shellHorizontalInset
                        ) {
                            items(seasons, key = { "season:$it" }) { season ->
                                TvButton(
                                    onClick = { selectedSeason = season },
                                    modifier = if (season == selectedSeason) Modifier.focusRequester(selectedSeasonFocus) else Modifier
                                ) {
                                    Text(
                                        text = stremioSeasonLabel(season),
                                        color = if (season == selectedSeason) AppColors.TextPrimary else AppColors.TextSecondary
                                    )
                                }
                            }
                        }
                    }
                }
                items(
                    state.videos.filter { state.preview.type != StremioMediaType.SERIES || it.isInSeasonGroup(selectedSeason) },
                    key = { "episode:${it.id}" }
                ) { video ->
                    TvClickableSurface(
                        onClick = { onLoadEpisodeStreams(video.id) },
                        enabled = !state.replayOriginUnavailable,
                        modifier = Modifier.fillMaxWidth(),
                        shape = ClickableSurfaceDefaults.shape(BrowseShapes.Panel),
                        colors = ClickableSurfaceDefaults.colors(
                            containerColor = AppColors.SurfaceElevated,
                            focusedContainerColor = AppColors.SurfaceEmphasis,
                            contentColor = AppColors.TextPrimary,
                            focusedContentColor = AppColors.TextPrimary
                        )
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 16.dp),
                            horizontalArrangement = Arrangement.spacedBy(14.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(episodeLabel(video), style = MaterialTheme.typography.titleMedium)
                                if (com.streamvault.domain.model.stremio.stremioWatchedKey(state.preview.type, video.id) in state.watchedKeys)
                                    Text(stringResource(R.string.stremio_status_watched))
                                video.overview?.takeIf(String::isNotBlank)?.let { overview ->
                                    Text(
                                        overview,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = AppColors.TextTertiary,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                            StatusPill(
                                label = stringResource(R.string.stremio_item_play),
                                containerColor = AppColors.BrandMuted,
                                textStyle = LocalAppTypeTokens.current.labelReadable
                            )
                        }
                    }
                }
            } else {
                item(key = "selected-episode") {
                    Row(
                        modifier = Modifier.fillMaxWidth().browsePanel(BrowseShapes.Control).padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                state.selectedVideo?.let(::episodeLabel)
                                    ?: state.selectedVideo?.title
                                    ?: stringResource(R.string.stremio_item_episode_id_fallback, state.requestedVideoId.orEmpty()),
                                style = MaterialTheme.typography.titleSmall,
                                color = AppColors.TextPrimary
                            )
                        }
                        TvButton(onClick = {
                            selectedSeason = state.selectedVideo?.let { it.season ?: StremioOtherSeason }
                                ?.takeIf { it in seasons } ?: selectedSeason
                            onClearSelectedEpisode()
                        }) { Text(stringResource(if (state.preview.type == StremioMediaType.SERIES) R.string.stremio_item_change_episode else R.string.stremio_item_videos)) }
                    }
                }
            }
        }

        state.requestedVideoId?.let { requestedVideoId ->
            item(key = "streams-heading") {
                AppSectionHeader(
                    title = stringResource(
                        R.string.stremio_item_streams_for,
                        state.selectedVideo?.title ?: state.displayName
                    ),
                    subtitle = state.selectedVideo?.let(::episodeLabel)
                )
            }
            state.downloadMessage?.let { message ->
                item(key = "download-message") {
                    StremioDetailMessage(
                        message = stringResource(
                            when (message) {
                                StremioDownloadMessage.QUEUED -> R.string.stremio_download_queued
                                StremioDownloadMessage.ALREADY_LISTED -> R.string.stremio_download_already_listed
                                StremioDownloadMessage.FAILED -> R.string.stremio_download_failed
                            }
                        ),
                        error = message == StremioDownloadMessage.FAILED
                    )
                }
            }
            if (state.streamsLoading && state.streams.isEmpty()) {
                item(key = "streams-loading") {
                    Box(Modifier.fillMaxWidth().height(96.dp), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(color = AppColors.Brand)
                    }
                }
            }
            if (state.streamsLoading && state.streams.isNotEmpty()) {
                val settledProviders = (state.streams.map { it.source.addonId } + state.streamFailures.map { it.source.addonId })
                    .distinct().size
                val remaining = (state.streamCandidateCount - settledProviders).coerceAtLeast(0)
                item(key = "streams-progress") {
                    StremioDetailMessage(
                        if (remaining > 0) {
                            pluralStringResource(R.plurals.stremio_item_sources_remaining, remaining, remaining)
                        } else {
                            stringResource(R.string.stremio_item_sources_loading)
                        }
                    )
                }
            }
            state.streamError?.let { message ->
                item(key = "streams-operation-error") {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(message, modifier = Modifier.weight(1f), color = AppColors.Live)
                        TvButton(onClick = { onRetryAllStreams(requestedVideoId) }) {
                            Text(stringResource(R.string.stremio_retry))
                        }
                    }
                }
            }
            if (!state.streamsLoading && state.streams.isEmpty() &&
                state.streamFailures.isEmpty() && state.streamCandidateCount == 0
            ) {
                item(key = "streams-no-addon") {
                    StremioDetailMessage(stringResource(R.string.stremio_item_no_stream_addons))
                }
            } else if (!state.streamsLoading && state.streams.isEmpty() && state.streamFailures.isEmpty()) {
                item(key = "streams-empty") {
                    StremioDetailMessage(stringResource(R.string.stremio_item_no_streams))
                }
            }
            itemsIndexed(
                items = state.streams,
                key = { index, item -> "stream:${item.source.addonId}:$index" }
            ) { _, attributed ->
                val stream = attributed.resource
                val preparedStream = prepareStream(stream)
                val streamKindLabel = stringResource(stream.kind.labelResource())
                val mediaHeaders = preparedStream?.url?.let {
                    stremioMediaRequestHeaders(it, preparedStream.behaviorHints?.proxyHeaders?.request)
                }
                val isHttpUrl = preparedStream?.url?.let {
                    it.startsWith("http://", ignoreCase = true) || it.startsWith("https://", ignoreCase = true)
                } == true
                val externalUrl = stream.externalLaunchUrl(
                    androidx.compose.ui.platform.LocalConfiguration.current.uiMode and android.content.res.Configuration.UI_MODE_TYPE_MASK == android.content.res.Configuration.UI_MODE_TYPE_TELEVISION
                )
                val canPlay = when (preparedStream?.kind) {
                    StremioStreamKind.DIRECT -> mediaHeaders != null && isHttpUrl
                    StremioStreamKind.TORRENT -> stream.toMagnetUri() != null
                    else -> false
                }
                val supportsDownload = state.preview.type != StremioMediaType.TV && state.metadata?.isLive != true
                val canDownload = supportsDownload && canPlay && stream.canDownloadAsSingleFile()
                Column(
                    modifier = Modifier.fillMaxWidth().browsePanel(BrowseShapes.Panel).padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            val streamText = stremioStreamText(stream, streamKindLabel)
                            Text(
                                streamText.title,
                                style = MaterialTheme.typography.titleMedium,
                                color = AppColors.TextPrimary
                            )
                            streamText.details?.let { details ->
                                Text(
                                    details,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = AppColors.TextSecondary,
                                    maxLines = 4,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                StatusPill(
                                    label = streamKindLabel,
                                    containerColor = AppColors.BrandMuted,
                                    textStyle = LocalAppTypeTokens.current.labelReadable
                                )
                                Text(
                                    attributed.source.addonName,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = AppColors.TextTertiary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            if (!canPlay && externalUrl == null) {
                                Text(
                                    unsupportedStreamLabel(stream),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = AppColors.TextSecondary
                                )
                            }
                        }
                        if (!canPlay && externalUrl != null) {
                            TvButton(onClick = {
                                externalFailed = runCatching { uriHandler.openUri(externalUrl) }.isFailure
                            }) { Text(stringResource(R.string.stremio_open_external)) }
                        }
                        if (canPlay) {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                TvPrimaryButton(
                                    onClick = {
                                        buildHandoff(state, attributed.source.installFingerprint, preparedStream ?: stream, requestedVideoId)
                                            ?.let(onPlay)
                                    },
                                    enabled = state.catalogOriginKey != null && requestedVideoId.isNotBlank()
                                ) { Text(stringResource(R.string.stremio_item_play)) }
                                TvButton(
                                    onClick = { onDownload(attributed.source, stream, requestedVideoId) },
                                    enabled = canDownload && requestedVideoId.isNotBlank() && !state.isEnqueueingDownload
                                ) {
                                    if (state.isEnqueueingDownload) {
                                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                                    } else {
                                        Text(
                                            stringResource(
                                                if (canDownload) R.string.stremio_item_download
                                                else R.string.stremio_item_download_unavailable
                                            )
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
            items(state.streamFailures, key = { "stream-error:${it.source.addonId}" }) { failure ->
                Row(
                    modifier = Modifier.fillMaxWidth().browsePanel(BrowseShapes.Control).padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        stringResource(
                            R.string.stremio_item_stream_failed,
                            failure.source.addonName,
                            failure.message
                        ),
                        modifier = Modifier.weight(1f),
                        color = AppColors.Live,
                        style = MaterialTheme.typography.bodyMedium
                    )
                    TvButton(onClick = { onRetryAddon(failure.source.addonId) }) {
                        Text(stringResource(R.string.stremio_retry))
                    }
                }
            }
        }
    }
}

@Composable
private fun StremioMetadataContent(
    state: StremioItemDetailState,
    onRetryMetadata: () -> Unit,
    modifier: Modifier = Modifier
) {
    val uriHandler = LocalUriHandler.current
    var linkFailed by remember { mutableStateOf(false) }
    val titleLabel = androidx.compose.runtime.remember(state.displayName) { stremioTitleLabel(state.displayName) }
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
            titleLabel.title,
            style = MaterialTheme.typography.headlineLarge,
            color = AppColors.TextPrimary
        )
        (state.displayReleaseInfo?.takeIf(String::isNotBlank) ?: titleLabel.year)?.let { releaseInfo ->
            StatusPill(
                label = releaseInfo,
                containerColor = AppColors.BrandMuted,
                textStyle = LocalAppTypeTokens.current.labelReadable
            )
        }
        state.metadata?.genres?.takeIf { it.isNotEmpty() }?.let { genres ->
            Text(
                genres.joinToString(" · "),
                style = MaterialTheme.typography.bodyMedium,
                color = AppColors.TextSecondary
            )
        }
        state.displayDescription?.let { description ->
            Text(
                description.lineSequence().map(String::trim).filter(String::isNotBlank).joinToString("\n"),
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 8,
                overflow = TextOverflow.Ellipsis,
                color = AppColors.TextPrimary
            )
        }
        if (linkFailed) Text(stringResource(R.string.stremio_error_generic))
        state.metadata?.links?.takeIf { it.isNotEmpty() }?.let { links ->
            // Beside the poster, so no bleed at the start; at the end the row grows into the body padding and the shell inset.
            val linksEndGutter = DetailBodyPadding + LocalAppSpacing.current.shellHorizontalInset
            FocusSafeLazyRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                edgeGutterEnd = linksEndGutter
            ) {
                items(links, key = { it.url + it.name }) { link ->
                    TvButton(onClick = { linkFailed = runCatching { uriHandler.openUri(link.url) }.isFailure }) {
                        Text(link.name)
                    }
                }
            }
        }
        state.metaOrigin?.let { origin ->
            StatusPill(
                label = origin.addonName,
                containerColor = AppColors.SurfaceEmphasis,
                contentColor = AppColors.TextSecondary,
                textStyle = LocalAppTypeTokens.current.labelReadable
            )
        }
        if (state.metadataLoading) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = AppColors.Brand)
                Text(stringResource(R.string.stremio_item_metadata_loading), color = AppColors.TextSecondary)
            }
        } else if (state.metadata == null) {
            StremioDetailMessage(stringResource(R.string.stremio_item_preview_only))
            state.metadataError?.let { message ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(message, modifier = Modifier.weight(1f), color = AppColors.Live)
                    TvButton(onClick = onRetryMetadata) { Text(stringResource(R.string.stremio_retry)) }
                }
            }
            state.metadataFailures.forEach { failure ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        stringResource(
                            R.string.stremio_item_metadata_failed,
                            failure.source.addonName,
                            failure.message
                        ),
                        modifier = Modifier.weight(1f),
                        color = AppColors.Live,
                        style = MaterialTheme.typography.bodyMedium
                    )
                    TvButton(onClick = onRetryMetadata) { Text(stringResource(R.string.stremio_retry)) }
                }
            }
        }
    }
}

@Composable
private fun StremioDetailMessage(message: String, error: Boolean = false) {
    Row(
        modifier = Modifier.fillMaxWidth().browsePanel(BrowseShapes.Control).padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            message,
            color = if (error) AppColors.Live else AppColors.TextSecondary,
            style = MaterialTheme.typography.bodyMedium
        )
    }
}

internal fun episodeLabel(video: com.streamvault.domain.model.stremio.StremioVideo): String {
    val number = listOfNotNull(video.season?.let { "S$it" }, video.episode?.let { "E$it" })
        .joinToString("")
    return listOfNotNull(number.takeIf(String::isNotBlank), video.title ?: video.id).joinToString(" · ")
}

@Composable
internal fun unsupportedStreamLabel(stream: StremioStream): String {
    val stringRes = when {
    stream.kind == StremioStreamKind.ARCHIVE || stream.kind == StremioStreamKind.USENET -> R.string.stremio_service_required
    stream.kind == StremioStreamKind.DIRECT && stream.url?.let {
        stremioMediaRequestHeaders(it, stream.behaviorHints?.proxyHeaders?.request)
    } == null -> R.string.stremio_item_headers_unavailable
    stream.kind == StremioStreamKind.TORRENT -> R.string.stremio_item_torrent_invalid
    stream.kind == StremioStreamKind.UNKNOWN -> R.string.stremio_item_unsupported_stream
    stream.kind == StremioStreamKind.YOUTUBE || stream.kind == StremioStreamKind.EXTERNAL ->
        R.string.stremio_item_external_unavailable
    else -> R.string.stremio_item_external_unavailable
    }
    return stringResource(stringRes)
}

internal fun buildHandoff(
    state: StremioItemDetailState,
    streamOriginKey: String,
    stream: StremioStream,
    exactVideoId: String
): StremioPlayerHandoff? {
    val (url, requestHeaders) = when (stream.kind) {
        StremioStreamKind.DIRECT -> {
            val directUrl = stream.url?.takeIf {
                it.startsWith("http://", ignoreCase = true) || it.startsWith("https://", ignoreCase = true)
            } ?: return null
            val headers = stremioMediaRequestHeaders(directUrl, stream.behaviorHints?.proxyHeaders?.request)
                ?: return null
            directUrl to headers.headers
        }
        StremioStreamKind.TORRENT -> (stream.toMagnetUri() ?: return null) to emptyMap()
        else -> return null
    }
    val catalogOriginKey = state.catalogOriginKey ?: return null
    val contentType = if (state.metadata?.isLive == true) "LIVE" else when (state.preview.type) {
        StremioMediaType.MOVIE -> "MOVIE"
        StremioMediaType.SERIES -> "SERIES_EPISODE"
        StremioMediaType.TV -> "LIVE"
        else -> if (state.metadata?.isLive == true) "LIVE" else "MOVIE"
    }
    return StremioPlayerHandoff(
        streamUrl = url,
        title = state.selectedVideo?.title?.let { "${state.displayName} · $it" } ?: state.displayName,
        artworkUrl = state.selectedVideo?.thumbnail ?: state.displayPoster,
        contentType = contentType,
        mediaRequestHeaders = requestHeaders,
        reference = StremioPlaybackReference(
            mediaType = state.preview.type.typeName,
            exactVideoId = exactVideoId,
            parentSeriesId = state.preview.id.takeIf { state.preview.type == StremioMediaType.SERIES || state.videos.isNotEmpty() },
            catalogOriginKey = catalogOriginKey,
            metaOriginKey = state.metaOrigin?.installFingerprint,
            streamOriginKey = streamOriginKey,
            videoHash = stream.behaviorHints?.videoHash,
            videoSize = stream.behaviorHints?.videoSize,
            filename = stream.behaviorHints?.filename,
            bingeGroup = stream.behaviorHints?.bingeGroup,
            itemTitle = state.displayName
        ),
        inlineSubtitles = stream.subtitles.map { subtitle ->
            StremioSubtitlePlaybackSource(
                url = subtitle.url,
                language = subtitle.lang,
                id = subtitle.id,
                label = subtitle.label
            )
        }
    )
}

internal fun StremioStreamKind.labelResource(): Int = when (this) {
    StremioStreamKind.DIRECT -> R.string.stremio_stream_kind_direct
    StremioStreamKind.TORRENT -> R.string.stremio_stream_kind_torrent
    StremioStreamKind.YOUTUBE -> R.string.stremio_stream_kind_youtube
    StremioStreamKind.EXTERNAL -> R.string.stremio_stream_kind_external
    StremioStreamKind.UNKNOWN -> R.string.stremio_stream_kind_unknown
    StremioStreamKind.ARCHIVE -> R.string.stremio_stream_kind_archive
    StremioStreamKind.USENET -> R.string.stremio_stream_kind_usenet
}
