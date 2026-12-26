package com.streamvault.feature.stremio.presentation

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.OpenInBrowser
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import com.streamvault.core.ui.platform.rememberNotificationPermissionAsk
import com.streamvault.core.navigation.StremioPlayerHandoff
import com.streamvault.core.ui.components.shell.AppSectionHeader
import com.streamvault.core.ui.components.shell.LocalPhoneContentGutter
import com.streamvault.core.ui.components.shell.StatusPill
import com.streamvault.core.ui.design.BrowseColors
import com.streamvault.core.ui.design.BrowseShapes
import com.streamvault.core.ui.design.FocusSafeLazyColumn
import com.streamvault.core.ui.design.FocusSafeLazyRow
import com.streamvault.core.ui.design.LocalAppSpacing
import com.streamvault.core.ui.design.LocalAppTypeTokens
import com.streamvault.core.ui.design.browsePanel
import com.streamvault.core.ui.interaction.TvClickableSurface
import com.streamvault.core.ui.interaction.TvIconButton
import com.streamvault.core.ui.layout.AppLayout
import com.streamvault.core.ui.layout.currentAppLayout
import com.streamvault.core.ui.layout.isRoomyPhoneLayout
import com.streamvault.domain.model.stremio.StremioAddonSource
import com.streamvault.domain.model.stremio.StremioMediaType
import com.streamvault.domain.model.stremio.StremioStream
import com.streamvault.domain.model.stremio.StremioStreamKind
import com.streamvault.domain.model.stremio.externalLaunchUrl
import com.streamvault.domain.model.stremio.stremioMediaRequestHeaders
import com.streamvault.domain.model.stremio.stremioWatchedKey
import com.streamvault.domain.model.stremio.toMagnetUri
import com.streamvault.feature.stremio.R

/** Backdrop height by window: a short band on a phone on its side, taller on an upright tablet. */
private val HeroHeightPhone = 180.dp
private val HeroHeightLandscape = 140.dp
private val HeroHeightTablet = 240.dp

/** Poster beside the title: 96dp x 144dp (2:3). */
private val PosterWidth = 96.dp
private val PosterHeight = 144.dp
private val InlineIconSize = 24.dp

/**
 * Item detail on a phone, inside the app shell (the shell keeps the system insets and the bottom bar).
 * Backdrop with a 48dp back button on a black scrim, poster and title, description, the one primary action (Find
 * streams) and secondary actions, then the season picker, episode rows and stream rows as full-width rows.
 * A stream row plays on tap and has its own 48dp Download button; Series have no primary: the episode rows are the
 * main control.
 */
@Composable
internal fun StremioItemDetailPhone(
    state: StremioItemDetailState,
    onBack: () -> Unit,
    onToggleLibrary: () -> Unit,
    onToggleWatched: () -> Unit,
    onLoadMovieStreams: () -> Unit,
    onLoadEpisodeStreams: (String) -> Unit,
    onClearSelectedEpisode: () -> Unit,
    onRetryAllStreams: (String) -> Unit,
    onRetryMetadata: () -> Unit,
    onSetSeasonWatched: (Int?, Boolean) -> Unit,
    onRetryAddon: (Long) -> Unit,
    onDownload: (StremioAddonSource, StremioStream, String) -> Unit,
    onPlay: (StremioPlayerHandoff) -> Unit,
    prepareStream: (StremioStream) -> StremioStream?,
    modifier: Modifier = Modifier,
) {
    val spacing = LocalAppSpacing.current
    val inner = stremioPhoneInnerGutter()
    // A download reports its progress in a notification: ask once, then start it whatever the answer.
    val askNotifications = rememberNotificationPermissionAsk()
    val shellGutter = LocalPhoneContentGutter.current
    val uriHandler = LocalUriHandler.current
    var externalFailed by remember { mutableStateOf(false) }
    var linkFailed by remember { mutableStateOf(false) }
    var selectedSeason by rememberSaveable(state.preview.id) { mutableStateOf<Int?>(null) }
    val seasons = stremioSeasonGroups(state.videos)
    LaunchedEffect(seasons) {
        if (selectedSeason !in seasons) selectedSeason = defaultStremioSeason(seasons)
    }
    val isMovieFlow = state.preview.type == StremioMediaType.TV || state.metadata?.isLive == true || state.videos.isEmpty()
    val showEpisodeList = state.requestedVideoId == null ||
        (state.requestedVideoId == state.preview.id && state.selectedVideo == null)
    val episodeSelected = !isMovieFlow && !state.metadataLoading && state.videos.isNotEmpty() && !showEpisodeList
    // Back from a chosen episode returns to the episode list, as the Change episode button does.
    BackHandler(enabled = episodeSelected) {
        selectedSeason = state.selectedVideo?.let { it.season ?: StremioOtherSeason }
            ?.takeIf { it in seasons } ?: selectedSeason
        onClearSelectedEpisode()
    }

    val layout = currentAppLayout()
    val heroHeight = when {
        layout == AppLayout.PhoneLandscape -> HeroHeightLandscape
        isRoomyPhoneLayout() -> HeroHeightTablet
        else -> HeroHeightPhone
    }
    val titleLabel = remember(state.displayName) { stremioTitleLabel(state.displayName) }
    val backdrop = state.metadata?.background?.takeIf(String::isNotBlank)
    val watched = stremioWatchedKey(state.preview.type, state.requestedVideoId ?: state.preview.id) in state.watchedKeys

    FocusSafeLazyColumn(
        modifier = modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(spacing.sm),
        contentPadding = PaddingValues(start = inner, end = inner, bottom = spacing.lg),
    ) {
        item(key = "hero") {
            if (backdrop != null) {
                Box(Modifier.fillMaxWidth().height(heroHeight).clip(BrowseShapes.Panel).background(BrowseColors.Surface)) {
                    AsyncImage(
                        model = backdrop,
                        contentDescription = null,
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Crop,
                    )
                    // The back button sits on artwork, so it has its own black scrim (55% or more).
                    Box(
                        Modifier
                            .align(Alignment.TopStart)
                            .padding(spacing.xs)
                            .clip(CircleShape)
                            .background(Color.Black.copy(alpha = StremioPhoneScrimAlpha))
                    ) {
                        TvIconButton(onClick = onBack, modifier = Modifier.size(StremioPhoneTouchTarget)) {
                            Icon(
                                Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = stringResource(R.string.stremio_browse),
                                tint = StremioPhoneScrimInk,
                            )
                        }
                    }
                }
            } else {
                StremioPhoneBackBar(
                    backDescription = stringResource(R.string.stremio_browse),
                    onBack = onBack,
                    title = null,
                )
            }
        }

        item(key = "title") {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(spacing.md)) {
                Box(
                    modifier = Modifier
                        .width(PosterWidth)
                        .height(PosterHeight)
                        .clip(BrowseShapes.Artwork)
                        .background(BrowseColors.SurfaceEmphasis),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        state.displayName.take(1).uppercase(),
                        style = MaterialTheme.typography.displaySmall,
                        color = BrowseColors.BrandStrong,
                    )
                    AsyncImage(
                        model = state.displayPoster,
                        contentDescription = null,
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Crop,
                    )
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(spacing.xs)) {
                    Text(
                        titleLabel.title,
                        style = MaterialTheme.typography.titleLarge,
                        color = BrowseColors.TextPrimary,
                        maxLines = 4,
                        overflow = TextOverflow.Ellipsis,
                    )
                    (state.displayReleaseInfo?.takeIf(String::isNotBlank) ?: titleLabel.year)?.let { releaseInfo ->
                        StatusPill(
                            label = releaseInfo,
                            containerColor = BrowseColors.BrandMuted,
                            textStyle = LocalAppTypeTokens.current.labelReadable,
                        )
                    }
                    state.metadata?.genres?.takeIf { it.isNotEmpty() }?.let { genres ->
                        Text(
                            genres.joinToString(" · "),
                            style = MaterialTheme.typography.bodyMedium,
                            color = BrowseColors.TextSecondary,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    state.metaOrigin?.let { origin ->
                        StatusPill(
                            label = origin.addonName,
                            containerColor = BrowseColors.SurfaceEmphasis,
                            contentColor = BrowseColors.TextSecondary,
                            textStyle = LocalAppTypeTokens.current.labelReadable,
                        )
                    }
                }
            }
        }

        state.displayDescription?.let { description ->
            item(key = "description") {
                Text(
                    description.lineSequence().map(String::trim).filter(String::isNotBlank).joinToString("\n"),
                    style = MaterialTheme.typography.bodyMedium,
                    color = BrowseColors.TextPrimary,
                )
            }
        }

        if (externalFailed || linkFailed) {
            item(key = "external-failed") { StremioPhoneMessage(stringResource(R.string.stremio_error_generic), error = true) }
        }
        if (state.replayOriginUnavailable) {
            item(key = "history-origin-unavailable") {
                StremioPhoneMessage(stringResource(R.string.stremio_history_origin_unavailable), error = true)
            }
        }
        if (state.libraryFailed) {
            item(key = "library-failed") { StremioPhoneMessage(stringResource(R.string.stremio_error_generic), error = true) }
        }

        if (state.metadataLoading) {
            item(key = "metadata-loading") {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(spacing.xs)) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                        color = BrowseColors.Brand,
                    )
                    Text(
                        stringResource(R.string.stremio_item_metadata_loading),
                        style = MaterialTheme.typography.bodyMedium,
                        color = BrowseColors.TextSecondary,
                    )
                }
            }
        } else if (state.metadata == null) {
            item(key = "preview-only") { StremioPhoneMessage(stringResource(R.string.stremio_item_preview_only)) }
            state.metadataError?.let { message ->
                item(key = "metadata-error") {
                    StremioPhoneErrorRow(message, stringResource(R.string.stremio_retry), onRetryMetadata)
                }
            }
            state.metadataFailures.forEachIndexed { index, failure ->
                item(key = "metadata-failure:$index") {
                    StremioPhoneErrorRow(
                        stringResource(R.string.stremio_item_metadata_failed, failure.source.addonName, failure.message),
                        stringResource(R.string.stremio_retry),
                        onRetryMetadata,
                    )
                }
            }
        }

        state.metadata?.links?.takeIf { it.isNotEmpty() }?.let { links ->
            item(key = "links") {
                FocusSafeLazyRow(
                    horizontalArrangement = Arrangement.spacedBy(spacing.xs),
                    verticalAlignment = Alignment.CenterVertically,
                    edgeGutterStart = shellGutter + inner,
                    edgeGutterEnd = shellGutter + inner,
                    fadeWidth = 0.dp,
                ) {
                    items(links, key = { it.url + it.name }) { link ->
                        StremioPhoneSecondaryButton(
                            label = link.name,
                            onClick = { linkFailed = runCatching { uriHandler.openUri(link.url) }.isFailure },
                        )
                    }
                }
            }
        }

        // The one primary action: Find streams, for a movie or live item. A series has episode rows instead.
        if (isMovieFlow) {
            item(key = "find-streams") {
                StremioPhonePrimaryButton(
                    label = stringResource(R.string.stremio_item_find_streams),
                    onClick = onLoadMovieStreams,
                    enabled = !state.replayOriginUnavailable,
                    leadingIcon = Icons.Filled.PlayArrow,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }

        item(key = "secondary-actions") {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(spacing.xs)) {
                StremioPhoneSecondaryButton(
                    label = stringResource(if (state.inLibrary) R.string.stremio_library_remove else R.string.stremio_library_add),
                    onClick = onToggleLibrary,
                    enabled = !state.libraryBusy && !state.replayOriginUnavailable,
                    modifier = Modifier.weight(1f),
                )
                StremioPhoneSecondaryButton(
                    label = stringResource(if (watched) R.string.stremio_unwatched else R.string.stremio_watched),
                    onClick = onToggleWatched,
                    enabled = !state.libraryBusy && !state.replayOriginUnavailable &&
                        (state.videos.isEmpty() || state.requestedVideoId != null),
                    leadingIcon = if (watched) Icons.Filled.Check else null,
                    modifier = Modifier.weight(1f),
                )
            }
        }

        if (!isMovieFlow) {
            if (state.preview.type == StremioMediaType.SERIES) {
                item(key = "bulk-watched") {
                    FocusSafeLazyRow(
                        horizontalArrangement = Arrangement.spacedBy(spacing.xs),
                        verticalAlignment = Alignment.CenterVertically,
                        edgeGutterStart = shellGutter + inner,
                        edgeGutterEnd = shellGutter + inner,
                        fadeWidth = 0.dp,
                    ) {
                        item {
                            StremioPhoneSecondaryButton(
                                label = stringResource(R.string.stremio_season_watched),
                                onClick = { onSetSeasonWatched(selectedSeason, true) },
                                enabled = !state.libraryBusy,
                            )
                        }
                        item {
                            StremioPhoneSecondaryButton(
                                label = stringResource(R.string.stremio_season_unwatched),
                                onClick = { onSetSeasonWatched(selectedSeason, false) },
                                enabled = !state.libraryBusy,
                            )
                        }
                        item {
                            StremioPhoneSecondaryButton(
                                label = stringResource(R.string.stremio_series_watched),
                                onClick = { onSetSeasonWatched(null, true) },
                                enabled = !state.libraryBusy,
                            )
                        }
                        item {
                            StremioPhoneSecondaryButton(
                                label = stringResource(R.string.stremio_series_unwatched),
                                onClick = { onSetSeasonWatched(null, false) },
                                enabled = !state.libraryBusy,
                            )
                        }
                    }
                }
            }
            item(key = "episodes-header") {
                AppSectionHeader(
                    title = stringResource(
                        if (state.preview.type == StremioMediaType.SERIES) R.string.stremio_item_episodes else R.string.stremio_item_videos
                    )
                )
            }
            when {
                state.metadataLoading -> item(key = "episodes-loading") {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(spacing.xs)) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = BrowseColors.Brand,
                        )
                        Text(
                            stringResource(R.string.stremio_item_metadata_loading),
                            style = MaterialTheme.typography.bodyMedium,
                            color = BrowseColors.TextSecondary,
                        )
                    }
                }
                state.videos.isEmpty() -> item(key = "episodes-empty") {
                    StremioPhoneMessage(stringResource(R.string.stremio_item_no_episode_ids))
                }
                showEpisodeList -> {
                    if (state.preview.type == StremioMediaType.SERIES && seasons.size > 1) {
                        item(key = "season-picker") {
                            FocusSafeLazyRow(
                                horizontalArrangement = Arrangement.spacedBy(spacing.xs),
                                verticalAlignment = Alignment.CenterVertically,
                                edgeGutterStart = shellGutter + inner,
                                edgeGutterEnd = shellGutter + inner,
                                fadeWidth = 0.dp,
                            ) {
                                items(seasons, key = { "season:$it" }) { season ->
                                    StremioPhoneChip(
                                        label = stremioSeasonLabel(season),
                                        selected = season == selectedSeason,
                                        onClick = { selectedSeason = season },
                                    )
                                }
                            }
                        }
                    }
                    items(
                        state.videos.filter {
                            state.preview.type != StremioMediaType.SERIES || it.isInSeasonGroup(selectedSeason)
                        },
                        key = { "episode:${it.id}" }
                    ) { video ->
                        val episodeWatched = stremioWatchedKey(state.preview.type, video.id) in state.watchedKeys
                        TvClickableSurface(
                            onClick = { onLoadEpisodeStreams(video.id) },
                            enabled = !state.replayOriginUnavailable,
                            modifier = Modifier.fillMaxWidth().heightIn(min = StremioPhoneRowMinHeight),
                            shape = ClickableSurfaceDefaults.shape(BrowseShapes.Control),
                            colors = rowColors(),
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = StremioPhoneRowMinHeight)
                                    .padding(horizontal = spacing.md, vertical = spacing.xs),
                                horizontalArrangement = Arrangement.spacedBy(spacing.sm),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(spacing.xxs)) {
                                    Text(
                                        episodeLabel(video),
                                        style = MaterialTheme.typography.titleSmall,
                                        color = BrowseColors.TextPrimary,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    if (episodeWatched) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(spacing.xxs),
                                        ) {
                                            Icon(Icons.Filled.Check, contentDescription = null, modifier = Modifier.size(16.dp))
                                            Text(
                                                stringResource(R.string.stremio_status_watched),
                                                style = MaterialTheme.typography.bodyMedium,
                                                color = BrowseColors.TextSecondary,
                                                maxLines = 1,
                                            )
                                        }
                                    }
                                    video.overview?.takeIf(String::isNotBlank)?.let { overview ->
                                        Text(
                                            overview,
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = BrowseColors.TextTertiary,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                                Icon(
                                    Icons.Filled.PlayArrow,
                                    contentDescription = stringResource(R.string.stremio_item_play),
                                    modifier = Modifier.size(InlineIconSize),
                                )
                            }
                        }
                    }
                }
                else -> item(key = "selected-episode") {
                    Column(
                        modifier = Modifier.fillMaxWidth().browsePanel(BrowseShapes.Control).padding(spacing.sm),
                        verticalArrangement = Arrangement.spacedBy(spacing.xs),
                    ) {
                        Text(
                            state.selectedVideo?.let(::episodeLabel)
                                ?: state.selectedVideo?.title
                                ?: stringResource(R.string.stremio_item_episode_id_fallback, state.requestedVideoId.orEmpty()),
                            style = MaterialTheme.typography.titleSmall,
                            color = BrowseColors.TextPrimary,
                        )
                        StremioPhoneSecondaryButton(
                            label = stringResource(
                                if (state.preview.type == StremioMediaType.SERIES) R.string.stremio_item_change_episode
                                else R.string.stremio_item_videos
                            ),
                            onClick = {
                                selectedSeason = state.selectedVideo?.let { it.season ?: StremioOtherSeason }
                                    ?.takeIf { it in seasons } ?: selectedSeason
                                onClearSelectedEpisode()
                            },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
        }

        state.requestedVideoId?.let { requestedVideoId ->
            item(key = "streams-heading") {
                AppSectionHeader(
                    title = stringResource(R.string.stremio_item_streams_for, state.selectedVideo?.title ?: state.displayName),
                    subtitle = state.selectedVideo?.let(::episodeLabel),
                )
            }
            state.downloadMessage?.let { message ->
                item(key = "download-message") {
                    StremioPhoneMessage(
                        message = stringResource(
                            when (message) {
                                StremioDownloadMessage.QUEUED -> R.string.stremio_download_queued
                                StremioDownloadMessage.ALREADY_LISTED -> R.string.stremio_download_already_listed
                                StremioDownloadMessage.FAILED -> R.string.stremio_download_failed
                            }
                        ),
                        error = message == StremioDownloadMessage.FAILED,
                    )
                }
            }
            if (state.streamsLoading && state.streams.isEmpty()) {
                item(key = "streams-loading") {
                    Box(Modifier.fillMaxWidth().height(96.dp), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(color = BrowseColors.Brand)
                    }
                }
            }
            if (state.streamsLoading && state.streams.isNotEmpty()) {
                val settledProviders = (state.streams.map { it.source.addonId } + state.streamFailures.map { it.source.addonId })
                    .distinct().size
                val remaining = (state.streamCandidateCount - settledProviders).coerceAtLeast(0)
                item(key = "streams-progress") {
                    StremioPhoneMessage(
                        if (remaining > 0) pluralStringResource(R.plurals.stremio_item_sources_remaining, remaining, remaining)
                        else stringResource(R.string.stremio_item_sources_loading)
                    )
                }
            }
            state.streamError?.let { message ->
                item(key = "streams-operation-error") {
                    StremioPhoneErrorRow(message, stringResource(R.string.stremio_retry), onAction = { onRetryAllStreams(requestedVideoId) })
                }
            }
            if (!state.streamsLoading && state.streams.isEmpty() && state.streamFailures.isEmpty() && state.streamCandidateCount == 0) {
                item(key = "streams-no-addon") { StremioPhoneMessage(stringResource(R.string.stremio_item_no_stream_addons)) }
            } else if (!state.streamsLoading && state.streams.isEmpty() && state.streamFailures.isEmpty()) {
                item(key = "streams-empty") { StremioPhoneMessage(stringResource(R.string.stremio_item_no_streams)) }
            }
            itemsIndexed(
                items = state.streams,
                key = { index, item -> "stream:${item.source.addonId}:$index" }
            ) { _, attributed ->
                val stream = attributed.resource
                val preparedStream = prepareStream(stream)
                val kindLabel = stringResource(stream.kind.labelResource())
                val mediaHeaders = preparedStream?.url?.let {
                    stremioMediaRequestHeaders(it, preparedStream.behaviorHints?.proxyHeaders?.request)
                }
                val isHttpUrl = preparedStream?.url?.let {
                    it.startsWith("http://", ignoreCase = true) || it.startsWith("https://", ignoreCase = true)
                } == true
                val externalUrl = stream.externalLaunchUrl(false)
                val canPlay = when (preparedStream?.kind) {
                    StremioStreamKind.DIRECT -> mediaHeaders != null && isHttpUrl
                    StremioStreamKind.TORRENT -> stream.toMagnetUri() != null
                    else -> false
                }
                val supportsDownload = state.preview.type != StremioMediaType.TV && state.metadata?.isLive != true
                val canDownload = supportsDownload && canPlay && stream.canDownloadAsSingleFile()
                val playEnabled = state.catalogOriginKey != null && requestedVideoId.isNotBlank()
                val summary: @Composable () -> Unit = {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = StremioPhoneRowMinHeight)
                            .padding(horizontal = spacing.md, vertical = spacing.xs),
                        horizontalArrangement = Arrangement.spacedBy(spacing.sm),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (canPlay || externalUrl != null) {
                            Icon(
                                if (canPlay) Icons.Filled.PlayArrow else Icons.Filled.OpenInBrowser,
                                contentDescription = null,
                                modifier = Modifier.size(InlineIconSize),
                            )
                        }
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(spacing.xxs)) {
                            val streamText = stremioStreamText(stream, kindLabel)
                            Text(
                                streamText.title,
                                style = MaterialTheme.typography.titleSmall,
                                color = BrowseColors.TextPrimary,
                                maxLines = 3,
                                overflow = TextOverflow.Ellipsis,
                            )
                            streamText.details?.let { details ->
                                Text(
                                    details,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = BrowseColors.TextSecondary,
                                    maxLines = 4,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(spacing.xs),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                StatusPill(
                                    label = kindLabel,
                                    containerColor = BrowseColors.BrandMuted,
                                    textStyle = LocalAppTypeTokens.current.labelReadable,
                                )
                                Text(
                                    attributed.source.addonName,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = BrowseColors.TextTertiary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f, fill = false),
                                )
                            }
                            if (!canPlay && externalUrl == null) {
                                Text(
                                    unsupportedStreamLabel(stream),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = BrowseColors.TextSecondary,
                                )
                            }
                            if (!canPlay && externalUrl != null) {
                                Text(
                                    stringResource(R.string.stremio_open_external),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = BrowseColors.TextSecondary,
                                )
                            }
                        }
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(spacing.xs),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (canPlay || externalUrl != null) {
                        TvClickableSurface(
                            onClick = {
                                if (canPlay) {
                                    buildHandoff(state, attributed.source.installFingerprint, preparedStream ?: stream, requestedVideoId)
                                        ?.let(onPlay)
                                } else if (externalUrl != null) {
                                    externalFailed = runCatching { uriHandler.openUri(externalUrl) }.isFailure
                                }
                            },
                            enabled = !canPlay || playEnabled,
                            modifier = Modifier.weight(1f).heightIn(min = StremioPhoneRowMinHeight),
                            shape = ClickableSurfaceDefaults.shape(BrowseShapes.Control),
                            colors = rowColors(),
                        ) { summary() }
                    } else {
                        Box(Modifier.weight(1f).browsePanel(BrowseShapes.Control)) { summary() }
                    }
                    if (canPlay) {
                        if (state.isEnqueueingDownload) {
                            Box(Modifier.size(StremioPhoneTouchTarget), contentAlignment = Alignment.Center) {
                                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = BrowseColors.Brand)
                            }
                        } else {
                            StremioPhoneIconButton(
                                icon = Icons.Filled.Download,
                                contentDescription = stringResource(
                                    if (canDownload) R.string.stremio_item_download else R.string.stremio_item_download_unavailable
                                ),
                                onClick = { askNotifications { onDownload(attributed.source, stream, requestedVideoId) } },
                                enabled = canDownload && requestedVideoId.isNotBlank(),
                            )
                        }
                    }
                }
            }
            items(state.streamFailures, key = { "stream-error:${it.source.addonId}" }) { failure ->
                StremioPhoneErrorRow(
                    stringResource(R.string.stremio_item_stream_failed, failure.source.addonName, failure.message),
                    stringResource(R.string.stremio_retry),
                    onAction = { onRetryAddon(failure.source.addonId) },
                )
            }
        }
    }
}

@Composable
private fun rowColors() = ClickableSurfaceDefaults.colors(
    containerColor = BrowseColors.SurfaceElevated,
    contentColor = BrowseColors.TextPrimary,
    focusedContainerColor = BrowseColors.SurfaceElevated,
    focusedContentColor = BrowseColors.TextPrimary,
    disabledContainerColor = BrowseColors.SurfaceElevated,
    disabledContentColor = BrowseColors.TextTertiary,
)
