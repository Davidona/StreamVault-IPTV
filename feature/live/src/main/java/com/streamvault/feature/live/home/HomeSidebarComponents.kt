package com.streamvault.feature.live.home

import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import com.streamvault.core.ui.design.requestFocusSafely
import com.streamvault.core.ui.components.shell.BadgeScrimAlpha
import com.streamvault.core.ui.design.secondarySurfaceColors
import com.streamvault.core.ui.design.FocusOverflowPadding
import com.streamvault.core.ui.design.BrowseShapes
import com.streamvault.core.ui.design.LocalAppSpacing
import com.streamvault.core.ui.design.LocalAppTypeTokens
import com.streamvault.core.ui.design.selectableFocusBorder
import com.streamvault.core.ui.design.selectableSurfaceColors
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import com.streamvault.core.ui.image.ChannelLogoBadge
import com.streamvault.core.ui.design.AppColors
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.LocalContentColor
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.SurfaceDefaults
import androidx.tv.material3.Text
import com.streamvault.core.ui.interaction.HorizontalKeySide
import com.streamvault.core.ui.interaction.horizontalKeySide
import com.streamvault.feature.live.R
import com.streamvault.feature.live.presentation.components.LiveFocusedMarqueeText
import com.streamvault.player.ui.PlayerRenderView
import com.streamvault.core.ui.interaction.TvClickableSurface
import com.streamvault.core.ui.design.browse.OnBackground
import com.streamvault.core.ui.design.browse.OnSurface
import com.streamvault.core.ui.design.browse.OnSurfaceDim
import com.streamvault.core.ui.design.browse.Primary
import com.streamvault.core.ui.design.browse.PrimaryLight
import com.streamvault.core.ui.design.browse.SurfaceElevated
import com.streamvault.core.ui.design.browse.SurfaceHighlight
import com.streamvault.feature.live.presentation.time.LocalLiveTimeFormat
import com.streamvault.feature.live.presentation.time.createLiveTimeFormat
import com.streamvault.domain.model.Category
import com.streamvault.domain.model.Channel
import com.streamvault.player.PlayerEngine
import com.streamvault.player.PlayerRenderSurfaceType
import com.streamvault.player.PlayerSurfaceResizeMode
import java.util.Date

@Composable
fun CompactSplitLauncherButton(
    slotCount: Int,
    slotLimit: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val displaySlotCount = slotCount.coerceAtMost(slotLimit)
    TvClickableSurface(
        onClick = onClick,
        modifier = modifier
            .widthIn(min = 112.dp)
            .height(34.dp),
        shape = ClickableSurfaceDefaults.shape(BrowseShapes.Control),
        colors = secondarySurfaceColors(),
        border = selectableFocusBorder(BrowseShapes.Control),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = stringResource(R.string.action_split),
                style = LocalAppTypeTokens.current.labelReadable,
                color = OnBackground,
                maxLines = 1
            )
            Text(
                text = stringResource(R.string.label_slots_count_dynamic, displaySlotCount, slotLimit),
                style = LocalAppTypeTokens.current.labelReadable,
                color = PrimaryLight,
                maxLines = 1
            )
        }
    }
}

@Composable
fun LivePreviewPane(
    channel: Channel?,
    playerEngine: PlayerEngine?,
    isLoading: Boolean,
    errorMessage: String?,
    modifier: Modifier = Modifier
) {
    val renderSurfaceType by (playerEngine?.renderSurfaceType)?.collectAsStateWithLifecycle(
        initialValue = PlayerRenderSurfaceType.SURFACE_VIEW
    ) ?: remember { mutableStateOf(PlayerRenderSurfaceType.SURFACE_VIEW) }

    Surface(
        modifier = modifier,
        shape = BrowseShapes.Panel,
        colors = SurfaceDefaults.colors(containerColor = SurfaceElevated),
        border = Border(BorderStroke(1.dp, com.streamvault.core.ui.design.BrowseColors.Outline), shape = BrowseShapes.Panel)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = stringResource(R.string.live_preview_title),
                style = MaterialTheme.typography.titleSmall,
                color = Primary
            )

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(16f / 9f)
                    .background(Color.Black, BrowseShapes.Control),
                contentAlignment = Alignment.Center
            ) {
                if (playerEngine != null && errorMessage == null) {
                    PlayerRenderView(
                        playerEngine = playerEngine,
                        resizeMode = PlayerSurfaceResizeMode.FIT,
                        surfaceType = renderSurfaceType,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.padding(horizontal = 20.dp)
                    ) {
                        // A message means a channel is selected already.
                        if (errorMessage == null) {
                            Text(
                                text = stringResource(R.string.live_preview_placeholder_title),
                                style = MaterialTheme.typography.titleSmall,
                                color = Color.White,
                                textAlign = TextAlign.Center
                            )
                        }
                        Text(
                            text = errorMessage ?: stringResource(R.string.live_preview_placeholder_subtitle),
                            style = MaterialTheme.typography.bodySmall,
                            color = Color.White.copy(alpha = 0.7f),
                            textAlign = TextAlign.Center
                        )
                    }
                }

                if (isLoading && channel != null) {
                    PreviewTuningCaption(modifier = Modifier.align(Alignment.BottomStart).padding(LocalAppSpacing.current.xs))
                }
            }

            if (channel != null) {
                PreviewNowOnAirStrip(channel = channel)
                channel.currentProgram?.let { program ->
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        val appTimeFormat = LocalLiveTimeFormat.current
                        val timeFormat = remember(appTimeFormat) { appTimeFormat.createLiveTimeFormat() }
                        Text(
                            text = stringResource(
                                R.string.time_range_format,
                                timeFormat.format(Date(program.startTime)),
                                timeFormat.format(Date(program.endTime))
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = OnSurfaceDim
                        )
                        LinearProgressIndicator(
                            progress = { program.progressPercent() },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(4.dp),
                            color = Primary,
                            trackColor = SurfaceHighlight
                        )
                        if (program.description.isNotBlank()) {
                            Text(
                                text = program.description,
                                style = MaterialTheme.typography.bodySmall,
                                color = OnSurface,
                                maxLines = 3,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                } ?: Text(
                    text = stringResource(R.string.live_preview_no_epg),
                    style = MaterialTheme.typography.bodySmall,
                    color = OnSurfaceDim
                )

                Text(
                    text = stringResource(R.string.live_preview_open_hint),
                    style = MaterialTheme.typography.labelMedium,
                    color = Primary
                )
            }
        }
    }
}

/** Caption over the video corner while the stream tunes. The dot is a shape, so state does not rely on colour alone. */
@Composable
private fun PreviewTuningCaption(modifier: Modifier = Modifier) {
    val spacing = LocalAppSpacing.current
    Row(
        modifier = modifier
            .background(Color.Black.copy(alpha = BadgeScrimAlpha), BrowseShapes.Control)
            .padding(horizontal = spacing.sm, vertical = spacing.xs),
        horizontalArrangement = Arrangement.spacedBy(spacing.xs),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(8.dp)
                .background(AppColors.Live, CircleShape)
        )
        Text(
            text = stringResource(R.string.live_preview_tuning),
            style = MaterialTheme.typography.labelMedium,
            color = Color.White,
            maxLines = 1
        )
    }
}

/** Kicker, logo and programme for the focused channel, sitting under the video and never behind it. */
@Composable
private fun PreviewNowOnAirStrip(channel: Channel) {
    val spacing = LocalAppSpacing.current
    val program = channel.currentProgram
    val accent = AppColors.AccentSoft
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(BrowseShapes.Control)
            .drawWithCache {
                val brush = Brush.radialGradient(
                    colors = listOf(accent, Color.Transparent),
                    center = Offset.Zero,
                    radius = size.width
                )
                onDrawBehind { drawRect(brush) }
            }
            .padding(horizontal = spacing.sm, vertical = spacing.xs),
        horizontalArrangement = Arrangement.spacedBy(spacing.sm),
        verticalAlignment = Alignment.CenterVertically
    ) {
        ChannelLogoBadge(
            channelName = channel.name,
            logoUrl = channel.logoUrl,
            modifier = Modifier.size(40.dp),
            textStyle = MaterialTheme.typography.labelMedium
        )
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            if (program != null) {
                Text(
                    text = stringResource(R.string.live_now_on_air),
                    style = MaterialTheme.typography.labelMedium,
                    color = AppColors.TextSecondary,
                    maxLines = 1
                )
            }
            // The strip always describes the one channel in view, so its title scrolls without needing focus.
            LiveFocusedMarqueeText(
                text = program?.title ?: channel.name,
                isFocused = true,
                style = MaterialTheme.typography.titleMedium,
                color = OnBackground,
                modifier = Modifier.fillMaxWidth()
            )
            if (program != null) {
                Text(
                    text = channel.name,
                    style = MaterialTheme.typography.bodySmall,
                    color = OnSurfaceDim,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
fun CategoryItem(
    category: Category,
    isSelected: Boolean,
    isLocked: Boolean = false,
    isPinned: Boolean = false,
    focusRequester: FocusRequester,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
    onJumpToSearch: () -> Boolean,
    onJumpToContent: () -> Boolean,
    onFocused: () -> Unit,
    onFocusChanged: (Boolean) -> Unit = {}
) {
    var isFocused by remember { mutableStateOf(false) }
    val spacing = LocalAppSpacing.current
    val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl

    TvClickableSurface(
        onClick = onClick,
        onLongClick = onLongClick,
        modifier = Modifier
            .fillMaxWidth()
            // The panel clips at its edge, so the row leaves room there for the ring and its gap.
            .padding(horizontal = FocusOverflowPadding, vertical = 2.dp)
            .focusRequester(focusRequester)
            .onFocusChanged {
                isFocused = it.isFocused
                onFocusChanged(it.isFocused)
                if (it.isFocused) onFocused()
            }
            .onPreviewKeyEvent { event ->
                if (event.nativeKeyEvent.action == android.view.KeyEvent.ACTION_DOWN) {
                    // The channels are on the end side of this list, which is the left in right-to-left languages.
                    when (horizontalKeySide(event.nativeKeyEvent.keyCode, isRtl)) {
                        HorizontalKeySide.START -> onJumpToSearch()
                        HorizontalKeySide.END -> onJumpToContent()
                        null -> false
                    }
                } else false
            },
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
        shape = ClickableSurfaceDefaults.shape(BrowseShapes.Control),
        colors = selectableSurfaceColors(isSelected),
        border = selectableFocusBorder(BrowseShapes.Control)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = spacing.xs, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            if (isPinned) {
                PinnedCategoryGlyph(
                    tint = LocalContentColor.current,
                    modifier = Modifier.padding(end = 8.dp)
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                LiveFocusedMarqueeText(
                    text = category.localizedName(),
                    isFocused = isFocused,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                    fontWeight = if (isSelected) FontWeight.SemiBold else null
                )
                category.providerLabel?.let { provider ->
                    CategoryProviderLine(provider = provider, isSelected = isSelected, isFocused = isFocused)
                }
            }

            Text(
                text = category.count.toString(),
                style = LocalAppTypeTokens.current.labelNumeric,
                modifier = Modifier.padding(start = spacing.sm)
            )

            if (isLocked) {
                Text(
                    text = stringResource(R.string.home_locked_short),
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(start = spacing.xs)
                )
            }
        }
    }
}

@Composable
private fun PinnedCategoryGlyph(
    tint: Color,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier.size(12.dp)) {
        val headRadius = size.minDimension * 0.18f
        val centerX = size.width * 0.45f
        val headCenterY = size.height * 0.26f
        drawCircle(
            color = tint,
            radius = headRadius,
            center = androidx.compose.ui.geometry.Offset(centerX, headCenterY)
        )
        drawLine(
            color = tint,
            start = androidx.compose.ui.geometry.Offset(centerX, headCenterY + headRadius * 0.6f),
            end = androidx.compose.ui.geometry.Offset(centerX, size.height * 0.8f),
            strokeWidth = size.minDimension * 0.12f
        )
        drawLine(
            color = tint,
            start = androidx.compose.ui.geometry.Offset(size.width * 0.18f, size.height * 0.38f),
            end = androidx.compose.ui.geometry.Offset(size.width * 0.72f, size.height * 0.38f),
            strokeWidth = size.minDimension * 0.14f
        )
    }
}
