package com.streamvault.feature.catalog.presentation.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import com.streamvault.core.ui.components.shell.ArtworkPillAlpha
import com.streamvault.core.ui.components.shell.BadgeScrimAlpha
import com.streamvault.core.ui.components.shell.StatusPill
import com.streamvault.core.ui.design.LocalAppSpacing
import com.streamvault.core.ui.design.browse.AccentRed
import com.streamvault.core.ui.design.browse.SurfaceElevated
import com.streamvault.core.ui.design.browse.TextPrimary
import com.streamvault.core.ui.design.browse.TextSecondary
import com.streamvault.core.ui.design.contentOnColor
import com.streamvault.core.ui.image.ChannelLogoBadge
import com.streamvault.core.ui.image.rememberCrossfadeImageModel
import com.streamvault.domain.model.Channel
import com.streamvault.domain.model.LiveTvVodAiring
import com.streamvault.feature.catalog.R

private val OnTvNowCardWidth = 236.dp
private val OnTvNowArtHeight = 133.dp
// Title, channel and episode/time lines at the TV-readable 14sp body size, plus vertical padding.
private val OnTvNowCaptionHeight = 78.dp

internal sealed interface OnTvTimeLeft {
    data class Minutes(val minutes: Int) : OnTvTimeLeft
    data class Hours(val hours: Int) : OnTvTimeLeft
    data class HoursMinutes(val hours: Int, val minutes: Int) : OnTvTimeLeft
}

internal fun onTvTimeLeft(minutes: Int): OnTvTimeLeft {
    val safeMinutes = minutes.coerceAtLeast(1)
    val hours = safeMinutes / 60
    val remainder = safeMinutes % 60
    return when {
        hours == 0 -> OnTvTimeLeft.Minutes(remainder)
        remainder == 0 -> OnTvTimeLeft.Hours(hours)
        else -> OnTvTimeLeft.HoursMinutes(hours, remainder)
    }
}

/**
 * Shelf of movies or series episodes airing right now on live TV. Cards play the live channel;
 * they never start on-demand playback.
 */
@Composable
fun OnTvNowShelf(
    items: List<LiveTvVodAiring>,
    onChannelClick: (Channel) -> Unit,
    modifier: Modifier = Modifier,
) {
    val nowMs by CatalogChannelProgressTicker.nowMs.collectAsStateWithLifecycle()
    val liveItems = remember(items, nowMs) { items.filter { it.isLiveAt(nowMs) } }
    if (liveItems.isEmpty()) return

    CategoryRow(
        title = stringResource(R.string.live_tv_now_title),
        items = liveItems,
        modifier = modifier,
        keySelector = { it.key },
    ) { airing ->
        OnTvNowCard(
            airing = airing,
            nowMs = nowMs,
            onClick = { onChannelClick(airing.primaryShowing.channel) },
        )
    }
}

@Composable
private fun OnTvNowCard(
    airing: LiveTvVodAiring,
    nowMs: Long,
    onClick: () -> Unit,
) {
    val spacing = LocalAppSpacing.current
    val channel = airing.primaryShowing.channel
    val episodeLabel = if (airing.seasonNumber != null && airing.episodeNumber != null) {
        stringResource(
            R.string.continue_watching_season_episode,
            airing.seasonNumber,
            airing.episodeNumber,
        )
    } else {
        null
    }
    val timeLeftLabel = airing.minutesRemainingAt(nowMs)?.let { minutes ->
        when (val parts = onTvTimeLeft(minutes)) {
            is OnTvTimeLeft.Minutes -> stringResource(R.string.continue_watching_time_left_m, parts.minutes)
            is OnTvTimeLeft.Hours -> stringResource(R.string.continue_watching_time_left_h, parts.hours)
            is OnTvTimeLeft.HoursMinutes -> stringResource(
                R.string.continue_watching_time_left_hm,
                parts.hours,
                parts.minutes,
            )
        }
    }
    val extraLabel = airing.extraChannelCount.takeIf { it > 0 }?.let {
        stringResource(R.string.live_tv_now_extra_channels, it)
    }
    val channelLine = listOfNotNull(channel.name, extraLabel).joinToString(" ")
    val metaLine = listOfNotNull(episodeLabel, timeLeftLabel).joinToString(" · ")
    val description = buildString {
        append(stringResource(R.string.a11y_now_playing, airing.title))
        append(". ")
        append(channel.name)
        if (extraLabel != null) {
            append(' ')
            append(extraLabel)
        }
        if (episodeLabel != null) {
            append(". ")
            append(episodeLabel)
        }
        if (timeLeftLabel != null) {
            append(". ")
            append(timeLeftLabel)
        }
    }
    val artwork = airing.artworkUrl

    FocusableCard(
        onClick = onClick,
        width = OnTvNowCardWidth,
        height = OnTvNowArtHeight + OnTvNowCaptionHeight,
        semanticsDescription = description,
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(OnTvNowArtHeight)
                    .background(SurfaceElevated),
                contentAlignment = Alignment.Center,
            ) {
                if (artwork != null) {
                    AsyncImage(
                        model = rememberCrossfadeImageModel(artwork),
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    ChannelLogoBadge(
                        channelName = channel.name,
                        logoUrl = channel.logoUrl,
                        textStyle = MaterialTheme.typography.titleLarge,
                        textColor = TextSecondary,
                        modifier = Modifier.fillMaxSize(),
                    )
                }

                // Rules 2 and 9: white progress over a black scrim, kept to the track strip.
                LinearProgressIndicator(
                    progress = { airing.progressAt(nowMs) },
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .height(4.dp),
                    color = Color.White,
                    trackColor = Color.Black.copy(alpha = BadgeScrimAlpha),
                    // The default stop dot would draw a stray white mark at the end of the track.
                    drawStopIndicator = {},
                )

                StatusPill(
                    label = stringResource(R.string.card_live_badge),
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(spacing.xs),
                    containerColor = AccentRed,
                    contentColor = contentOnColor(AccentRed),
                    cornerRadius = spacing.xxs,
                    horizontalPadding = spacing.xs,
                    verticalPadding = spacing.xxs,
                    containerAlpha = ArtworkPillAlpha,
                )
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = spacing.xs, vertical = spacing.xs),
                verticalArrangement = Arrangement.spacedBy(spacing.xxs),
            ) {
                Text(
                    text = airing.title,
                    style = MaterialTheme.typography.bodyMedium,
                    color = TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = channelLine,
                    style = MaterialTheme.typography.bodyMedium,
                    color = TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (metaLine.isNotBlank()) {
                    Text(
                        text = metaLine,
                        style = MaterialTheme.typography.bodyMedium,
                        color = TextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}
