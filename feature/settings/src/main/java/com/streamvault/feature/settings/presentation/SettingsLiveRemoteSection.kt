package com.streamvault.feature.settings.presentation

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.streamvault.core.ui.design.AppColors
import com.streamvault.core.ui.design.LocalAppSpacing
import com.streamvault.domain.model.LiveArrow
import com.streamvault.domain.model.LiveHoldAction
import com.streamvault.domain.model.LiveKeyMap
import com.streamvault.domain.model.LiveRemoteLayout
import com.streamvault.domain.model.LiveTapAction
import com.streamvault.domain.model.LiveZapAxis
import com.streamvault.domain.model.resolveLiveKeyMap
import com.streamvault.feature.settings.R

private enum class LiveRemotePicker { AXIS, HOLD_CHANNEL_LIST_KEY, HOLD_GUIDE_KEY }

/**
 * "Live TV remote" (issue #373). A read-only preview of what each arrow does, resolved by the same
 * [resolveLiveKeyMap] the player uses, followed by the controls. Every change re-renders the preview,
 * so the preview is the explanation.
 */
@Composable
internal fun LiveRemoteSettingsSection(
    layout: LiveRemoteLayout,
    onUpdate: ((LiveRemoteLayout) -> LiveRemoteLayout) -> Unit,
    onReset: () -> Unit,
    modifier: Modifier = Modifier,
    firstControlModifier: Modifier = Modifier,
) {
    val spacing = LocalAppSpacing.current
    val colors = SettingsDesignTokens.colors(AppColors.current)
    val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val keyMap = remember(layout, isRtl) { resolveLiveKeyMap(layout, isRtl) }
    var openPicker by rememberSaveable { mutableStateOf<LiveRemotePicker?>(null) }

    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(spacing.xxs)) {
        Text(
            text = stringResource(R.string.settings_live_remote_title),
            style = MaterialTheme.typography.titleMedium,
            color = colors.primaryText,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(start = spacing.xs, end = spacing.xs, top = spacing.md)
        )
        Text(
            text = stringResource(R.string.settings_live_remote_subtitle),
            style = MaterialTheme.typography.bodyMedium,
            color = colors.secondaryText,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = spacing.xs).padding(bottom = spacing.xs)
        )
        LiveRemotePreview(keyMap)
        ClickableSettingsRow(
            label = stringResource(R.string.settings_live_remote_axis),
            value = axisLabel(layout.zapAxis),
            onClick = { openPicker = LiveRemotePicker.AXIS },
            modifier = firstControlModifier,
        )
        SwitchSettingsRow(
            label = stringResource(R.string.settings_live_remote_swap_zap),
            value = "",
            checked = layout.swapZap,
            onCheckedChange = { enabled -> onUpdate { it.copy(swapZap = enabled) } },
        )
        SwitchSettingsRow(
            label = stringResource(R.string.settings_live_remote_swap_panels),
            value = "",
            checked = layout.swapPanels,
            onCheckedChange = { enabled -> onUpdate { it.copy(swapPanels = enabled) } },
        )
        ClickableSettingsRow(
            label = stringResource(R.string.settings_live_remote_hold_channel_list_key),
            value = holdLabel(layout.holdChannelListKey),
            onClick = { openPicker = LiveRemotePicker.HOLD_CHANNEL_LIST_KEY },
        )
        ClickableSettingsRow(
            label = stringResource(R.string.settings_live_remote_hold_guide_key),
            value = holdLabel(layout.holdGuideKey),
            onClick = { openPicker = LiveRemotePicker.HOLD_GUIDE_KEY },
        )
        Text(
            text = stringResource(R.string.settings_live_remote_hold_hint),
            style = MaterialTheme.typography.bodyMedium,
            color = colors.secondaryText,
            maxLines = 4,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = spacing.xs, vertical = spacing.xxs)
        )
        SwitchSettingsRow(
            label = stringResource(R.string.settings_swap_channel_keys),
            value = stringResource(R.string.settings_swap_channel_keys_subtitle),
            checked = layout.swapChannelKeys,
            onCheckedChange = { enabled -> onUpdate { it.copy(swapChannelKeys = enabled) } },
        )
        ClickableSettingsRow(
            label = stringResource(R.string.settings_live_remote_reset),
            value = stringResource(R.string.settings_live_remote_reset_subtitle),
            onClick = onReset,
        )
    }

    when (openPicker) {
        LiveRemotePicker.AXIS -> {
            val options = LiveZapAxis.entries
            PremiumSelectionDialog(
                title = stringResource(R.string.settings_live_remote_axis),
                onDismiss = { openPicker = null }
            ) {
                options.forEachIndexed { index, axis ->
                    LevelOption(
                        level = index,
                        text = axisLabel(axis),
                        currentLevel = options.indexOf(layout.zapAxis),
                        onSelect = {
                            onUpdate { it.copy(zapAxis = axis) }
                            openPicker = null
                        }
                    )
                }
            }
        }
        LiveRemotePicker.HOLD_CHANNEL_LIST_KEY, LiveRemotePicker.HOLD_GUIDE_KEY -> {
            val forChannelList = openPicker == LiveRemotePicker.HOLD_CHANNEL_LIST_KEY
            val current = if (forChannelList) layout.holdChannelListKey else layout.holdGuideKey
            val options = LiveHoldAction.entries
            PremiumSelectionDialog(
                title = stringResource(
                    if (forChannelList) R.string.settings_live_remote_hold_channel_list_key
                    else R.string.settings_live_remote_hold_guide_key
                ),
                onDismiss = { openPicker = null }
            ) {
                options.forEachIndexed { index, action ->
                    LevelOption(
                        level = index,
                        text = holdLabel(action),
                        currentLevel = options.indexOf(current),
                        onSelect = {
                            onUpdate {
                                if (forChannelList) it.copy(holdChannelListKey = action) else it.copy(holdGuideKey = action)
                            }
                            openPicker = null
                        }
                    )
                }
            }
        }
        null -> Unit
    }
}

/** Two read-only cards: the arrows that switch channels, and the arrows that open panels. */
@Composable
private fun LiveRemotePreview(keyMap: LiveKeyMap) {
    val spacing = LocalAppSpacing.current
    val arrows = listOf(LiveArrow.UP, LiveArrow.DOWN, LiveArrow.LEFT, LiveArrow.RIGHT)
    Row(
        modifier = Modifier.fillMaxWidth().padding(bottom = spacing.xs),
        horizontalArrangement = Arrangement.spacedBy(spacing.sm)
    ) {
        LiveRemotePreviewCard(
            title = stringResource(R.string.settings_live_remote_zap_card),
            arrows = arrows.filter { keyMap.binding(it).tap.isZap },
            keyMap = keyMap,
            modifier = Modifier.weight(1f)
        )
        LiveRemotePreviewCard(
            title = stringResource(R.string.settings_live_remote_panels_card),
            arrows = arrows.filterNot { keyMap.binding(it).tap.isZap },
            keyMap = keyMap,
            modifier = Modifier.weight(1f)
        )
    }
}

@Composable
private fun LiveRemotePreviewCard(
    title: String,
    arrows: List<LiveArrow>,
    keyMap: LiveKeyMap,
    modifier: Modifier = Modifier
) {
    val spacing = LocalAppSpacing.current
    val colors = SettingsDesignTokens.colors(AppColors.current)
    Column(
        modifier = modifier.settingsDetailPanel().padding(spacing.md),
        verticalArrangement = Arrangement.spacedBy(spacing.sm)
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            color = colors.secondaryText,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
        arrows.forEach { arrow ->
            val binding = keyMap.binding(arrow)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(spacing.sm)) {
                LiveRemoteArrowKey(arrow)
                Column(Modifier.weight(1f)) {
                    Text(
                        text = tapLabel(binding.tap),
                        style = MaterialTheme.typography.bodyLarge,
                        color = colors.primaryText,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (binding.hold != LiveHoldAction.OFF) {
                        Text(
                            text = stringResource(R.string.settings_live_remote_hold_format, holdLabel(binding.hold)),
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.secondaryText,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}

/**
 * A physical key on the remote. Deliberate exception to start/end (AGENTS.md rule 21): the icon names
 * a key, not a reading direction, so it is drawn by rotation and never mirrored. In RTL the rows
 * already come out mirrored from [resolveLiveKeyMap].
 */
@Composable
private fun LiveRemoteArrowKey(arrow: LiveArrow) {
    val spacing = LocalAppSpacing.current
    val palette = AppColors.current
    val (degrees, description) = when (arrow) {
        LiveArrow.UP -> 0f to R.string.settings_live_remote_arrow_up
        LiveArrow.RIGHT -> 90f to R.string.settings_live_remote_arrow_right
        LiveArrow.DOWN -> 180f to R.string.settings_live_remote_arrow_down
        LiveArrow.LEFT -> 270f to R.string.settings_live_remote_arrow_left
    }
    Box(
        modifier = Modifier.size(spacing.xl).background(palette.surfaceElevated, SettingsDetailShapes.Control),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = Icons.Rounded.KeyboardArrowUp,
            contentDescription = stringResource(description),
            tint = palette.textPrimary,
            modifier = Modifier.size(spacing.lg).rotate(degrees)
        )
    }
}

@Composable
private fun axisLabel(axis: LiveZapAxis): String = stringResource(
    when (axis) {
        LiveZapAxis.VERTICAL -> R.string.settings_live_remote_axis_vertical
        LiveZapAxis.HORIZONTAL -> R.string.settings_live_remote_axis_horizontal
    }
)

@Composable
private fun tapLabel(tap: LiveTapAction): String = stringResource(
    when (tap) {
        LiveTapAction.NEXT_CHANNEL -> R.string.settings_remote_action_next_channel
        LiveTapAction.PREVIOUS_CHANNEL -> R.string.settings_remote_action_previous_channel
        LiveTapAction.CHANNEL_LIST -> R.string.settings_remote_action_open_channel_list
        LiveTapAction.GUIDE -> R.string.settings_remote_action_open_guide
    }
)

@Composable
private fun holdLabel(action: LiveHoldAction): String = stringResource(
    when (action) {
        LiveHoldAction.OFF -> R.string.settings_remote_action_none
        LiveHoldAction.LAST_CHANNEL -> R.string.settings_remote_action_last_channel
        LiveHoldAction.CATEGORIES -> R.string.settings_remote_action_open_category_list
        LiveHoldAction.AUDIO_TRACK -> R.string.settings_live_remote_hold_audio
        LiveHoldAction.SUBTITLES -> R.string.settings_live_remote_hold_subtitles
    }
)
