package com.streamvault.feature.playback.player.phone

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.streamvault.core.ui.design.AppColors
import com.streamvault.core.ui.design.LocalAppSpacing
import com.streamvault.core.ui.image.ChannelLogoBadge
import com.streamvault.domain.model.Channel
import com.streamvault.domain.model.Program

private val BannerLogoSize = 40.dp
private val BannerMaxWidth = 420.dp
private val BannerShape = RoundedCornerShape(16.dp)

/**
 * What a phone on its side shows when a channel starts or changes, in place of the television's channel panel:
 * a small card naming the channel and its programme. It takes no touches (a tap on the video opens the controls)
 * and goes away with the same timer as the television panel. The upright page shows the same facts under the
 * video, so the banner is left out there.
 */
@Composable
internal fun BoxScope.PlayerPhoneZapBanner(
    visible: Boolean,
    currentChannel: Channel?,
    displayChannelNumber: Int,
    currentProgram: Program?,
) {
    val state = LocalPlayerPhoneState.current ?: return
    val spacing = LocalAppSpacing.current
    AnimatedVisibility(
        visible = visible && currentChannel != null && state.interactive && !state.portraitPage && !state.locked,
        enter = fadeIn(),
        exit = fadeOut(),
        modifier = Modifier
            .align(Alignment.TopStart)
            .playerPhoneSafeArea()
            .padding(spacing.md),
    ) {
        val channel = currentChannel ?: return@AnimatedVisibility
        Row(
            modifier = Modifier
                .widthIn(max = BannerMaxWidth)
                // Black at 85%: the white text keeps its contrast on any frame (rule 9).
                .background(AppColors.GlassOverVideo, BannerShape)
                .padding(horizontal = spacing.sm, vertical = spacing.xs),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(spacing.sm),
        ) {
            ChannelLogoBadge(
                channelName = channel.name,
                logoUrl = channel.logoUrl,
                modifier = Modifier.size(BannerLogoSize),
                textStyle = MaterialTheme.typography.labelMedium,
            )
            Column {
                Text(
                    text = if (displayChannelNumber > 0) "$displayChannelNumber  ${channel.name}" else channel.name,
                    style = MaterialTheme.typography.titleMedium,
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val programTitle = currentProgram?.title?.takeIf { it.isNotBlank() }
                if (programTitle != null) {
                    Text(
                        text = programTitle,
                        style = MaterialTheme.typography.bodyMedium,
                        color = AppColors.OnGlassOverVideo,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}
