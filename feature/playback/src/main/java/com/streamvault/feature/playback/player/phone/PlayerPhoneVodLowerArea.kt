package com.streamvault.feature.playback.player.phone

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Audiotrack
import androidx.compose.material.icons.filled.ClosedCaption
import androidx.compose.material.icons.filled.MenuBook
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Settings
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import com.streamvault.core.ui.components.AppFilterChip
import com.streamvault.core.ui.components.phone.PhoneSectionHeader
import com.streamvault.core.ui.design.BrowseColors
import com.streamvault.core.ui.design.BrowseShapes
import com.streamvault.core.ui.design.BrowseVisualStyle
import com.streamvault.core.ui.design.FocusSafeLazyColumn
import com.streamvault.core.ui.design.FocusSafeLazyRow
import com.streamvault.core.ui.design.LocalAppSpacing
import com.streamvault.core.ui.design.selectableFocusBorder
import com.streamvault.core.ui.interaction.TvClickableSurface
import com.streamvault.core.ui.localization.seasonDisplayName
import com.streamvault.domain.model.Episode
import com.streamvault.feature.playback.R
import com.streamvault.feature.playback.cast.CastConnectionState
import com.streamvault.feature.playback.player.PlayerViewModel
import com.streamvault.feature.playback.player.buildVodEpisodeHeader
import com.streamvault.feature.playback.player.buildVodOverlayState
import com.streamvault.feature.playback.player.playEpisode
import com.streamvault.feature.playback.player.sanitizedForPlayer
import com.streamvault.feature.playback.player.stripEpisodeMarker
import com.streamvault.feature.playback.player.vodEpisodeInitialSeason
import com.streamvault.feature.playback.player.vodEpisodeSeasons
import com.streamvault.feature.playback.player.vodEpisodeTargetIndex
import com.streamvault.feature.playback.player.vodStreamBadges

/** Widest the page gets on a tablet; on a phone the window is narrower, so this changes nothing there. */
private val ContentMaxWidth = 640.dp

private val EpisodeRowMinHeight = 56.dp
private val ThumbnailWidth = 96.dp
private val ThumbnailHeight = 54.dp
private val ThumbnailCorner = 8.dp
private val InfoChipCorner = 6.dp
private val PlayingIconSize = 16.dp
private val ThumbnailIconSize = 24.dp

/** The playing episode is only scrolled to when it would start below the first rows. */
private const val ScrollToPlayingFromPosition = 2

private data class VodActionSpec(val icon: ImageVector, val label: String, val onClick: () -> Unit)

/**
 * The page under the video for films and episodes on the upright phone player: title block, the actions the
 * television overlay offers (subtitles, audio, chapters, settings), and for an episode the series' episodes with
 * the playing one marked. Choosing an episode plays it through the same call as the television episode sheet.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PlayerPhoneVodLowerArea(
    viewModel: PlayerViewModel,
    title: String,
    contentType: String,
    onOpenSubtitleTracks: () -> Unit,
    onOpenAudioTracks: () -> Unit,
    onOpenPlaybackSettings: () -> Unit,
    onOpenChapters: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val currentSeries by viewModel.currentSeries.collectAsStateWithLifecycle()
    val currentEpisode by viewModel.currentEpisode.collectAsStateWithLifecycle()
    val playbackTitle by viewModel.playbackTitle.collectAsStateWithLifecycle()
    val videoFormat by viewModel.videoFormat.collectAsStateWithLifecycle()
    val audioTracks by viewModel.availableAudioTracks.collectAsStateWithLifecycle()
    val subtitleTracks by viewModel.availableSubtitleTracks.collectAsStateWithLifecycle()
    val stremioSubtitlePickerState by viewModel.stremioSubtitlePickerState.collectAsStateWithLifecycle()
    val castConnectionState by viewModel.castConnectionState.collectAsStateWithLifecycle()
    val chapters by viewModel.playerEngine.chapters.collectAsStateWithLifecycle()

    val spacing = LocalAppSpacing.current
    val isEpisode = contentType == "SERIES_EPISODE"

    val seasons = remember(currentSeries) { vodEpisodeSeasons(currentSeries?.seasons.sanitizedForPlayer()) }
    val showEpisodes = isEpisode && seasons.isNotEmpty()

    val badges = remember(videoFormat) { vodStreamBadges(videoFormat) }
    val vodTitle = playbackTitle.ifBlank { title }
    val episodeHeader = remember(currentEpisode, contentType, vodTitle) {
        currentEpisode?.takeIf { isEpisode }?.let { buildVodEpisodeHeader(it, vodTitle) }
    }
    val displayTitle = remember(vodTitle, episodeHeader) {
        val header = episodeHeader
        if (header != null && header.seasonNumber > 0 && header.episodeNumber > 0) {
            stripEpisodeMarker(vodTitle, header.seasonNumber, header.episodeNumber)
        } else {
            vodTitle
        }
    }
    val seriesName = currentSeries?.name
        ?.takeIf { isEpisode && it.isNotBlank() && !it.equals(displayTitle, ignoreCase = true) }

    // The same conditions the television overlay uses for each action.
    val overlayState = buildVodOverlayState(
        contentType = contentType,
        isCatchUpPlayback = false,
        chapters = chapters,
        currentPositionMs = 0L,
        showEpisodesAction = showEpisodes,
        subtitleTrackCount = subtitleTracks.size,
        showStremioSubtitleAction = stremioSubtitlePickerState.enabled,
        audioTrackCount = audioTracks.size,
        videoQualityCount = 0,
        showExternalPlayerAction = false,
        isCastConnected = castConnectionState == CastConnectionState.CONNECTED,
    )
    val audioLabel = stringResource(R.string.player_audio)
    val subtitlesLabel = stringResource(R.string.player_subs)
    val chaptersLabel = stringResource(R.string.player_chapters)
    val settingsLabel = stringResource(R.string.player_playback_settings)
    val actions = buildList {
        if (overlayState.showAudioAction) add(VodActionSpec(Icons.Default.Audiotrack, audioLabel, onOpenAudioTracks))
        if (overlayState.showSubtitleAction) {
            add(VodActionSpec(Icons.Default.ClosedCaption, subtitlesLabel, onOpenSubtitleTracks))
        }
        if (overlayState.showChapterAction) add(VodActionSpec(Icons.Default.MenuBook, chaptersLabel, onOpenChapters))
        if (overlayState.showSettingsAction) {
            add(VodActionSpec(Icons.Default.Settings, settingsLabel, onOpenPlaybackSettings))
        }
    }

    val currentEpisodeId = currentEpisode?.id ?: 0L
    val currentSeasonNumber = currentEpisode?.seasonNumber
    // The chosen season resets whenever playback moves to another season, so the list follows what is playing.
    var chosenSeason by rememberSaveable(currentSeasonNumber) { mutableStateOf<Int?>(null) }
    val selectedSeasonNumber = chosenSeason?.takeIf { chosen -> seasons.any { it.seasonNumber == chosen } }
        ?: vodEpisodeInitialSeason(seasons, currentSeasonNumber)
    val episodes = remember(seasons, selectedSeasonNumber) {
        seasons.firstOrNull { it.seasonNumber == selectedSeasonNumber }?.episodes.orEmpty()
    }
    val showSeasonChips = seasons.size > 1

    val listState = rememberLazyListState()
    var initialScrollDone by remember { mutableStateOf(false) }
    // Rows before the episodes: title block, action row (when any), episodes header, season chips (when several).
    val rowsBeforeEpisodes = 1 + (if (actions.isNotEmpty()) 1 else 0) + 1 + (if (showSeasonChips) 1 else 0)
    LaunchedEffect(showEpisodes, currentEpisodeId, episodes) {
        if (initialScrollDone || !showEpisodes || currentEpisodeId == 0L || episodes.isEmpty()) return@LaunchedEffect
        initialScrollDone = true
        val position = vodEpisodeTargetIndex(episodes, currentEpisodeId)
        if (position >= ScrollToPlayingFromPosition) listState.scrollToItem(rowsBeforeEpisodes + position)
    }

    BrowseVisualStyle {
        Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            FocusSafeLazyColumn(
                modifier = Modifier
                    .widthIn(max = ContentMaxWidth)
                    .fillMaxWidth(),
                state = listState,
                contentPadding = PaddingValues(
                    start = spacing.screenGutter,
                    end = spacing.screenGutter,
                    top = spacing.sm,
                    bottom = spacing.lg,
                ),
                verticalArrangement = Arrangement.spacedBy(spacing.sm),
            ) {
                item(key = "title") {
                    Column(verticalArrangement = Arrangement.spacedBy(spacing.xs)) {
                        if (seriesName != null) {
                            Text(
                                text = seriesName,
                                style = MaterialTheme.typography.bodyMedium,
                                color = BrowseColors.TextSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Text(
                            text = displayTitle,
                            style = MaterialTheme.typography.titleLarge,
                            color = BrowseColors.TextPrimary,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        val header = episodeHeader
                        val showSeason = header != null && header.seasonNumber > 0
                        val showEpisodeNumber = header != null && header.episodeNumber > 0
                        if (showSeason || showEpisodeNumber || badges.isNotEmpty()) {
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(spacing.xs),
                                verticalArrangement = Arrangement.spacedBy(spacing.xs),
                            ) {
                                if (header != null && showSeason) {
                                    InfoChip(stringResource(R.string.player_season_label, header.seasonNumber))
                                }
                                if (header != null && showEpisodeNumber) {
                                    InfoChip(stringResource(R.string.player_episode_label, header.episodeNumber))
                                }
                                badges.forEach { InfoChip(it) }
                            }
                        }
                        if (header != null && header.episodeTitle.isNotBlank()) {
                            Text(
                                text = header.episodeTitle,
                                style = MaterialTheme.typography.bodyLarge,
                                color = BrowseColors.TextPrimary,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }

                if (actions.isNotEmpty()) {
                    item(key = "actions") {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(spacing.xs),
                            verticalArrangement = Arrangement.spacedBy(spacing.xs),
                        ) {
                            actions.forEach { action ->
                                VodActionChip(icon = action.icon, label = action.label, onClick = action.onClick)
                            }
                        }
                    }
                }

                if (showEpisodes) {
                    item(key = "episodes_header") {
                        PhoneSectionHeader(title = stringResource(R.string.player_episodes))
                    }
                    if (showSeasonChips) {
                        item(key = "season_chips") {
                            val selectedIndex = seasons.indexOfFirst { it.seasonNumber == selectedSeasonNumber }
                            val chipsState = rememberLazyListState(
                                initialFirstVisibleItemIndex = (selectedIndex - 1).coerceAtLeast(0),
                            )
                            FocusSafeLazyRow(
                                modifier = Modifier.fillMaxWidth(),
                                state = chipsState,
                                horizontalArrangement = Arrangement.spacedBy(spacing.xs),
                                verticalAlignment = Alignment.CenterVertically,
                                fadeWidth = 0.dp,
                            ) {
                                items(items = seasons, key = { it.seasonNumber }) { season ->
                                    AppFilterChip(
                                        label = seasonDisplayName(season.name, season.seasonNumber),
                                        selected = season.seasonNumber == selectedSeasonNumber,
                                        onClick = { chosenSeason = season.seasonNumber },
                                        modifier = Modifier.heightIn(min = PlayerPhoneTouchTarget),
                                    )
                                }
                            }
                        }
                    }
                    items(items = episodes, key = { it.id }) { episode ->
                        EpisodeRow(
                            episode = episode,
                            playing = episode.id == currentEpisodeId,
                            onClick = { viewModel.playEpisode(episode) },
                        )
                    }
                }
            }
        }
    }
}

/** Small non-interactive label: season, episode number, resolution, HDR, audio format. */
@Composable
private fun InfoChip(text: String) {
    val spacing = LocalAppSpacing.current
    Text(
        text = text,
        modifier = Modifier
            .clip(RoundedCornerShape(InfoChipCorner))
            .background(BrowseColors.ControlContainer)
            .padding(horizontal = spacing.sm, vertical = spacing.xxs),
        style = MaterialTheme.typography.labelMedium,
        color = BrowseColors.TextPrimary,
        fontWeight = FontWeight.SemiBold,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

/** Secondary action: filled elevated container, icon and label, 48dp tall, no stroke at rest. */
@Composable
private fun VodActionChip(icon: ImageVector, label: String, onClick: () -> Unit) {
    val spacing = LocalAppSpacing.current
    TvClickableSurface(
        onClick = onClick,
        modifier = Modifier.heightIn(min = PlayerPhoneTouchTarget),
        shape = ClickableSurfaceDefaults.shape(BrowseShapes.Control),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = BrowseColors.ControlContainer,
            contentColor = BrowseColors.TextPrimary,
            focusedContainerColor = BrowseColors.SurfaceAccent,
            focusedContentColor = BrowseColors.TextPrimary,
            pressedContainerColor = BrowseColors.SurfaceAccent,
            pressedContentColor = BrowseColors.TextPrimary,
        ),
        border = selectableFocusBorder(BrowseShapes.Control),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
    ) {
        Row(
            modifier = Modifier
                .heightIn(min = PlayerPhoneTouchTarget)
                .padding(horizontal = spacing.md),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(spacing.xs),
        ) {
            Icon(imageVector = icon, contentDescription = null, modifier = Modifier.size(PlayerPhoneIconSize))
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun EpisodeRow(episode: Episode, playing: Boolean, onClick: () -> Unit) {
    val spacing = LocalAppSpacing.current
    val palette = BrowseColors.current
    val titleInk = if (playing) palette.onSelectedContainer else palette.textPrimary
    val detailInk = if (playing) palette.onSelectedContainer else palette.textSecondary
    val episodeLabel = stringResource(R.string.player_episode_label, episode.episodeNumber)
    val detail = episode.duration?.takeIf { it.isNotBlank() }?.let { "$episodeLabel · $it" } ?: episodeLabel
    val rowColors = if (playing) {
        ClickableSurfaceDefaults.colors(
            containerColor = palette.selectedContainer,
            contentColor = palette.onSelectedContainer,
            focusedContainerColor = palette.selectedContainer,
            focusedContentColor = palette.onSelectedContainer,
            pressedContainerColor = palette.selectedContainer,
            pressedContentColor = palette.onSelectedContainer,
        )
    } else {
        ClickableSurfaceDefaults.colors(
            containerColor = palette.surfaceElevated,
            contentColor = palette.textPrimary,
            focusedContainerColor = palette.surfaceEmphasis,
            focusedContentColor = palette.textPrimary,
            pressedContainerColor = palette.surfaceAccent,
            pressedContentColor = palette.textPrimary,
        )
    }
    TvClickableSurface(
        onClick = onClick,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = EpisodeRowMinHeight),
        colors = rowColors,
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
        border = selectableFocusBorder(BrowseShapes.Control),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = spacing.sm, vertical = spacing.xs),
            horizontalArrangement = Arrangement.spacedBy(spacing.sm),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            EpisodeThumbnail(episode)
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(spacing.xxs),
            ) {
                if (playing) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(spacing.xxs),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = Icons.Default.PlayArrow,
                            contentDescription = null,
                            tint = titleInk,
                            modifier = Modifier.size(PlayingIconSize),
                        )
                        Text(
                            text = stringResource(R.string.epg_now_playing),
                            style = MaterialTheme.typography.labelMedium,
                            color = titleInk,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Text(
                    text = episode.title.ifBlank { episodeLabel },
                    style = MaterialTheme.typography.titleSmall,
                    color = titleInk,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = detail,
                    style = MaterialTheme.typography.labelMedium,
                    color = detailInk,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                episode.plot?.takeIf { it.isNotBlank() }?.let { plot ->
                    Text(
                        text = plot,
                        style = MaterialTheme.typography.bodyMedium,
                        color = detailInk,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
private fun EpisodeThumbnail(episode: Episode) {
    val palette = BrowseColors.current
    Box(
        modifier = Modifier
            .size(width = ThumbnailWidth, height = ThumbnailHeight)
            .clip(RoundedCornerShape(ThumbnailCorner))
            .background(palette.controlContainer),
        contentAlignment = Alignment.Center,
    ) {
        if (episode.coverUrl.isNullOrBlank()) {
            Icon(
                imageVector = Icons.Default.PlayArrow,
                contentDescription = null,
                tint = palette.textSecondary,
                modifier = Modifier.size(ThumbnailIconSize),
            )
        } else {
            AsyncImage(
                model = episode.coverUrl,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}
