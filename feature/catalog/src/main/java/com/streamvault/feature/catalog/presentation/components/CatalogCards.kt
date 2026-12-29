package com.streamvault.feature.catalog.presentation.components

import com.streamvault.core.ui.components.shell.BadgeScrimAlpha
import com.streamvault.core.ui.design.BrowseShapes
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Movie as MovieIcon
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Tv as TvIcon
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import com.streamvault.core.ui.design.LocalAppShapes
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import com.streamvault.feature.catalog.R
import com.streamvault.core.ui.image.rememberCrossfadeImageModel
import com.streamvault.core.ui.image.ChannelLogoBadge
import com.streamvault.core.ui.accessibility.rememberReducedMotionEnabled
import com.streamvault.feature.catalog.presentation.components.MoviePosterCard
import com.streamvault.feature.catalog.presentation.components.SeriesPosterCard
import com.streamvault.core.ui.components.shell.ArtworkPillAlpha
import com.streamvault.core.ui.components.streamcheck.StreamCheckBadge
import com.streamvault.core.ui.components.streamcheck.StreamCheckPill
import com.streamvault.core.ui.components.streamcheck.streamCheckLabel
import com.streamvault.core.ui.components.shell.StatusPill
import com.streamvault.core.ui.design.contentOnColor
import com.streamvault.feature.catalog.presentation.components.formatVodRatingLabel
import com.streamvault.domain.playback.archivePlaybackCapability
import com.streamvault.core.ui.design.browse.AccentAmber
import com.streamvault.core.ui.design.browse.AccentCyan
import com.streamvault.core.ui.design.browse.AccentRed
import com.streamvault.core.ui.design.browse.FocusBorder
import com.streamvault.core.ui.design.browse.GradientOverlayBottom
import com.streamvault.core.ui.design.browse.Primary
import com.streamvault.core.ui.design.browse.Surface
import com.streamvault.core.ui.design.browse.SurfaceElevated
import com.streamvault.core.ui.design.browse.SurfaceHighlight
import com.streamvault.core.ui.design.browse.TextPrimary
import com.streamvault.core.ui.design.browse.TextSecondary
import com.streamvault.core.ui.design.browse.TextTertiary
import com.streamvault.domain.model.Channel
import com.streamvault.domain.model.Movie
import com.streamvault.domain.model.Program
import com.streamvault.domain.model.Series
import com.streamvault.core.ui.design.BrowseFocusSpec as FocusSpec
import com.streamvault.core.ui.interaction.mouseClickable
import com.streamvault.core.ui.interaction.rememberTvInteractionSounds

@Composable
fun FocusableCard(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
    width: Dp = 160.dp,
    height: Dp = 240.dp,
    isReorderMode: Boolean = false,
    isDragging: Boolean = false,
    semanticsDescription: String? = null,
    semanticsStateDescription: String? = null,
    focusRequester: androidx.compose.ui.focus.FocusRequester? = null,
    content: @Composable BoxScope.(Boolean) -> Unit
) {
    var isFocused by remember { mutableStateOf(false) }
    val sounds = rememberTvInteractionSounds()
    val focusRequester = focusRequester ?: remember { androidx.compose.ui.focus.FocusRequester() }
    val reducedMotionEnabled = rememberReducedMotionEnabled()

    val scale by animateFloatAsState(
        targetValue = if (isFocused) {
            if (isReorderMode && !isDragging) 1f else FocusSpec.FocusedScale
        } else {
            if (isDragging) FocusSpec.FocusedScale else 1f
        },
        animationSpec = if (reducedMotionEnabled) snap() else tween(durationMillis = 160),
        label = "cardScale"
    )

    Surface(
        onClick = {
            sounds.playSelect()
            onClick()
        },
        onLongClick = onLongClick,
        modifier = modifier
            .focusRequester(focusRequester)
            .width(width)
            .height(height)
            .mouseClickable(
                focusRequester = focusRequester,
                onLongClick = onLongClick,
                onClick = {
                    sounds.playSelect()
                    onClick()
                }
            )
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .semantics(mergeDescendants = true) {
                semanticsDescription?.let { contentDescription = it }
                semanticsStateDescription?.let { stateDescription = it }
            }
            .onFocusChanged {
                if (it.isFocused && !isFocused) {
                    sounds.playNavigate()
                }
                isFocused = it.isFocused
            },
        shape = ClickableSurfaceDefaults.shape(BrowseShapes.Artwork),
        scale = ClickableSurfaceDefaults.scale(
            focusedScale = 1f,
            pressedScale = FocusSpec.PressedScale
        ),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = Surface,
            focusedContainerColor = SurfaceHighlight
        ),
        border = ClickableSurfaceDefaults.border(
            border = Border(
                border = BorderStroke(1.dp, com.streamvault.core.ui.design.BrowseColors.Outline),
                shape = BrowseShapes.Artwork
            ),
            focusedBorder = Border(
                border = BorderStroke(
                    width = if (isDragging) 4.dp else FocusSpec.CardBorderWidth,
                    color = if (isDragging) AccentAmber else FocusBorder
                ),
                shape = BrowseShapes.Artwork
            )
        )
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            content(isFocused)
        }
    }
}

@Composable
fun ChannelCard(
    channel: Channel,
    nowMs: Long,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
    isLocked: Boolean = false,
    isReorderMode: Boolean = false,
    isDragging: Boolean = false,
    isRecording: Boolean = false,
    isScheduledRecording: Boolean = false,
    focusRequester: androidx.compose.ui.focus.FocusRequester? = null,
    guideMatch: Program? = null,
    checkBadge: StreamCheckBadge? = null
) {
    val channelCardShape = LocalAppShapes.current.small
    val cardProgram = channel.cardProgram(guideMatch, nowMs)
    val checkLabel = checkBadge?.let { streamCheckLabel(it) }
    val hasUsableArchive = channel.archivePlaybackCapability().offersCatchUp
    val channelDescription = buildString {
        append(
            channel.displayNumber?.let {
                stringResource(R.string.a11y_channel_with_number, it, channel.name)
            } ?: channel.name
        )
        if (!isLocked) {
            cardProgram?.spokenLabel()?.let {
                append(". ")
                append(it)
            }
            if (channel.isFavorite) {
                append(". ")
                append(stringResource(R.string.a11y_favorite))
            }
            if (hasUsableArchive) {
                append(". ")
                append(stringResource(R.string.a11y_catch_up_available))
            }
            if (checkLabel != null) {
                append(". ")
                append(checkLabel)
            }
        }
    }
    FocusableCard(
        onClick = onClick,
        onLongClick = onLongClick,
        modifier = modifier,
        width = 220.dp,
        height = 124.dp,
        isReorderMode = isReorderMode,
        isDragging = isDragging,
        semanticsDescription = channelDescription,
        semanticsStateDescription = if (isLocked) stringResource(R.string.a11y_locked) else null,
        focusRequester = focusRequester
    ) { isFocused ->
        if (!isLocked) {
            ChannelLogoBadge(
                channelName = channel.name,
                logoUrl = channel.logoUrl,
                shape = channelCardShape,
                textStyle = MaterialTheme.typography.titleMedium,
                textColor = TextSecondary,
                modifier = Modifier.fillMaxSize()
            )
        }

        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .fillMaxHeight(0.55f)
                .background(
                    Brush.verticalGradient(
                        colors = listOf(Color.Transparent, GradientOverlayBottom)
                    )
                )
        )

        Column(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = if (isLocked) stringResource(R.string.card_locked_channel) else channel.name,
                style = MaterialTheme.typography.titleSmall,
                color = if (isFocused) TextPrimary else TextSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )

            if (!isLocked) {
                cardProgram?.let { shown ->
                    val program = shown.program
                    Text(
                        text = shown.label(),
                        style = MaterialTheme.typography.labelMedium,
                        color = TextTertiary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )

                    if (!shown.isUpcoming) LinearProgressIndicator(
                        progress = {
                            channelProgressFraction(
                                nowMs = nowMs,
                                startTimeMs = program.startTime,
                                endTimeMs = program.endTime
                            )
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(2.dp)
                            .clip(RoundedCornerShape(1.dp)),
                        color = AccentCyan,
                        trackColor = SurfaceHighlight
                    )
                }
            }
        }

        if (!isLocked) Column(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(6.dp),
            horizontalAlignment = Alignment.End,
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (channel.isFavorite) {
                    Icon(
                        imageVector = Icons.Filled.Star,
                        contentDescription = null,
                        tint = com.streamvault.core.ui.design.BrowseColors.MediaWarning,
                        modifier = Modifier.size(14.dp)
                    )
                }
                if (channel.errorCount > 0 && checkBadge?.isVerdict != true) {
                    StatusPill(label = stringResource(R.string.badge_error), containerColor = AccentRed, cornerRadius = 4.dp, horizontalPadding = 6.dp, verticalPadding = 2.dp)
                }
                if (hasUsableArchive) {
                    StatusPill(
                        label = stringResource(R.string.badge_catch_up),
                        containerColor = Primary,
                        contentColor = com.streamvault.core.ui.design.BrowseColors.OnPrimary,
                        cornerRadius = 4.dp,
                        horizontalPadding = 6.dp,
                        verticalPadding = 2.dp,
                        containerAlpha = ArtworkPillAlpha
                    )
                }
                if (isRecording) {
                    StatusPill(label = stringResource(R.string.badge_recording), containerColor = AccentRed, cornerRadius = 4.dp, horizontalPadding = 6.dp, verticalPadding = 2.dp)
                } else if (isScheduledRecording) {
                    StatusPill(label = stringResource(R.string.badge_scheduled), containerColor = AccentAmber, cornerRadius = 4.dp, horizontalPadding = 6.dp, verticalPadding = 2.dp)
                }
                if (cardProgram?.isUpcoming != true) StatusPill(
                    label = stringResource(R.string.card_live_badge),
                    containerColor = AccentRed,
                    contentColor = contentOnColor(AccentRed),
                    cornerRadius = 4.dp,
                    horizontalPadding = 6.dp,
                    verticalPadding = 2.dp,
                    containerAlpha = ArtworkPillAlpha
                )
            }
            checkBadge?.let { StreamCheckPill(it, cornerRadius = 4.dp) }
        }

        if (isLocked) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                StatusPill(label = stringResource(R.string.home_locked_short), containerColor = SurfaceHighlight, cornerRadius = 4.dp, horizontalPadding = 6.dp, verticalPadding = 2.dp)
            }
        }
    }
}

/** What a protected title or channel shows where its artwork would be. */
@Composable
internal fun LockedTile(modifier: Modifier = Modifier) {
    Box(modifier = modifier.background(SurfaceElevated), contentAlignment = Alignment.Center) {
        StatusPill(
            label = stringResource(R.string.home_locked_short),
            containerColor = SurfaceHighlight,
            cornerRadius = 4.dp,
            horizontalPadding = 6.dp,
            verticalPadding = 2.dp
        )
    }
}

@Composable
private fun BoxScope.VodTypeBadge(
    label: String,
    icon: ImageVector,
    useIcon: Boolean,
    modifier: Modifier = Modifier
) {
    if (useIcon) {
        Box(
            modifier = modifier
                .align(Alignment.BottomEnd)
                .padding(end = 8.dp, bottom = 8.dp)
                .background(Color.Black.copy(alpha = 0.72f), RoundedCornerShape(4.dp))
                .padding(4.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = Color.White,
                modifier = Modifier.size(13.dp)
            )
        }
    } else {
        StatusPill(
            label = label,
            containerColor = Color.Black.copy(alpha = 0.72f),
            cornerRadius = 4.dp,
            horizontalPadding = 6.dp,
            verticalPadding = 2.dp,
            modifier = modifier
                .align(Alignment.BottomStart)
                .padding(start = 8.dp, bottom = 8.dp)
        )
    }
}

/** Watched tick beside the favourite star: below the star phones put the card's "more" button. */
@Composable
private fun BoxScope.PosterCornerBadges(isFavorite: Boolean, isWatched: Boolean) {
    if (!isFavorite && !isWatched) return
    Row(
        modifier = Modifier.align(Alignment.TopEnd).padding(6.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        // The card's description says it.
        if (isWatched) WatchedTick(contentDescription = null)
        if (isFavorite) {
            Box(
                modifier = Modifier
                    .background(Color.Black.copy(alpha = BadgeScrimAlpha), RoundedCornerShape(4.dp))
                    .padding(4.dp)
            ) {
                Icon(
                    imageVector = Icons.Filled.Star,
                    contentDescription = null,
                    tint = com.streamvault.core.ui.design.BrowseColors.MediaWarning,
                    modifier = Modifier.size(12.dp)
                )
            }
        }
    }
}

@Composable
fun MovieCard(
    movie: Movie,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
    isLocked: Boolean = false,
    showTypeBadge: Boolean = false,
    useTypeBadgeIcon: Boolean = false,
    watchProgress: Float = 0f,
    isReorderMode: Boolean = false,
    isDragging: Boolean = false,
    width: Dp = 136.dp,
    height: Dp = 204.dp
) {
    val movieProvider = LocalVodProviderLabels.current[movie.providerId]
    val isWatched = !isLocked && movie in LocalWatchedTitles.current.titles
    val movieDescription = buildString {
        append(movie.name)
        movieProvider?.let {
            append(". ")
            append(it)
        }
        movie.year?.takeIf { it.isNotBlank() }?.let {
            append(". ")
            append(it)
        }
        if (movie.isFavorite && !isLocked) {
            append(". ")
            append(stringResource(R.string.a11y_favorite))
        }
        if (isWatched) {
            append(". ")
            append(stringResource(R.string.watched_status))
        }
    }
    FocusableCard(
        onClick = onClick,
        onLongClick = onLongClick,
        modifier = modifier,
        width = width,
        height = height,
        isReorderMode = isReorderMode,
        isDragging = isDragging,
        semanticsDescription = movieDescription,
        semanticsStateDescription = if (isLocked) stringResource(R.string.a11y_locked) else null
    ) {
        if (!isLocked) {
            MoviePosterCard(
                movie = movie,
                modifier = Modifier.fillMaxSize()
            )
        } else {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(SurfaceElevated),
                contentAlignment = Alignment.Center
            ) {
                StatusPill(
                    label = if (isLocked) stringResource(R.string.home_locked_short) else stringResource(R.string.badge_movie),
                    containerColor = SurfaceHighlight,
                    cornerRadius = 4.dp,
                    horizontalPadding = 6.dp,
                    verticalPadding = 2.dp
                )
            }
        }

        if (watchProgress > 0f && !isLocked) {
            LinearProgressIndicator(
                progress = { watchProgress.coerceIn(0f, 1f) },
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .height(3.dp),
                color = Primary,
                trackColor = Color.Transparent
            )
        }

        if (!isLocked) {
            if (showTypeBadge) {
                VodTypeBadge(
                    label = stringResource(R.string.badge_movie),
                    icon = Icons.Filled.MovieIcon,
                    useIcon = useTypeBadgeIcon
                )
            }

            if (movie.rating > 0f) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(8.dp)
                        .background(Color.Black.copy(alpha = 0.6f), RoundedCornerShape(4.dp))
                        .padding(horizontal = 6.dp, vertical = 2.dp)
                ) {
                    Text(
                        text = formatVodRatingLabel(movie.rating),
                        style = MaterialTheme.typography.labelSmall,
                        color = com.streamvault.core.ui.design.BrowseColors.MediaWarning
                    )
                }
            }

            PosterCornerBadges(isFavorite = movie.isFavorite, isWatched = isWatched)
        }
    }
}

@Composable
fun SeriesCard(
    series: Series,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
    isLocked: Boolean = false,
    showTypeBadge: Boolean = false,
    useTypeBadgeIcon: Boolean = false,
    watchProgress: Float = 0f,
    subtitle: String? = null,
    isReorderMode: Boolean = false,
    isDragging: Boolean = false,
    width: Dp = 136.dp,
    height: Dp = 204.dp
) {
    val seriesProvider = LocalVodProviderLabels.current[series.providerId]
    val isWatched = !isLocked && series in LocalWatchedTitles.current.titles
    val seriesDescription = buildString {
        append(series.name)
        seriesProvider?.let {
            append(". ")
            append(it)
        }
        subtitle?.takeIf { it.isNotBlank() }?.let {
            append(". ")
            append(it)
        } ?: series.genre?.takeIf { it.isNotBlank() }?.let {
            append(". ")
            append(it)
        }
        if (series.isFavorite && !isLocked) {
            append(". ")
            append(stringResource(R.string.a11y_favorite))
        }
        if (isWatched) {
            append(". ")
            append(stringResource(R.string.watched_status))
        }
    }
    FocusableCard(
        onClick = onClick,
        onLongClick = onLongClick,
        modifier = modifier,
        width = width,
        height = height,
        isReorderMode = isReorderMode,
        isDragging = isDragging,
        semanticsDescription = seriesDescription,
        semanticsStateDescription = if (isLocked) stringResource(R.string.a11y_locked) else null
    ) {
        if (!isLocked) {
            SeriesPosterCard(
                series = series,
                modifier = Modifier.fillMaxSize()
            )
        } else {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(SurfaceElevated),
                contentAlignment = Alignment.Center
            ) {
                StatusPill(
                    label = if (isLocked) stringResource(R.string.home_locked_short) else stringResource(R.string.badge_series),
                    containerColor = SurfaceHighlight,
                    cornerRadius = 4.dp,
                    horizontalPadding = 6.dp,
                    verticalPadding = 2.dp
                )
            }
        }

        if (watchProgress > 0f && !isLocked) {
            LinearProgressIndicator(
                progress = { watchProgress.coerceIn(0f, 1f) },
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .height(3.dp),
                color = Primary,
                trackColor = Color.Transparent
            )
        }

        if (!isLocked) {
            if (showTypeBadge) {
                VodTypeBadge(
                    label = stringResource(R.string.badge_series),
                    icon = Icons.Filled.TvIcon,
                    useIcon = useTypeBadgeIcon
                )
            }

            if (series.rating > 0f) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(8.dp)
                        .background(Color.Black.copy(alpha = 0.6f), RoundedCornerShape(4.dp))
                        .padding(horizontal = 6.dp, vertical = 2.dp)
                ) {
                    Text(
                        text = formatVodRatingLabel(series.rating),
                        style = MaterialTheme.typography.labelSmall,
                        color = com.streamvault.core.ui.design.BrowseColors.MediaWarning
                    )
                }
            }

            PosterCornerBadges(isFavorite = series.isFavorite, isWatched = isWatched)
        }
    }
}


