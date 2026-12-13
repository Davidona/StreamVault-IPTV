package com.streamvault.feature.settings.presentation

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.WarningAmber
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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.streamvault.core.ui.design.AppColors
import com.streamvault.core.ui.design.LocalAppSpacing
import com.streamvault.core.ui.interaction.TvTertiaryButton
import com.streamvault.domain.model.LiveArrow
import com.streamvault.domain.model.LiveKeyAction
import com.streamvault.domain.model.LiveRemoteLayout
import com.streamvault.domain.model.LiveTapAction
import com.streamvault.domain.model.LiveZapAxis
import com.streamvault.domain.model.panelArrows
import com.streamvault.domain.model.reachesChannelList
import com.streamvault.domain.model.resolveLiveKeyMap
import com.streamvault.feature.settings.R

/** Which of the four panel-key pickers is open. */
private enum class LiveRemotePicker(val firstKey: Boolean, val hold: Boolean) {
    FIRST_PRESS(true, false), FIRST_HOLD(true, true), SECOND_PRESS(false, false), SECOND_HOLD(false, true)
}

/**
 * "Live TV remote" (issue #373), laid out as two cards with their controls inside:
 * - "Switch channels": the axis choice, the arrows that switch channels, and its Swap.
 * - "Other keys": one line per remaining arrow with a Press and a Hold picker each.
 * The arrows come from the same [resolveLiveKeyMap] / [panelArrows] the player uses, so every change
 * shows at once, mirrored for RTL. D-pad order: axis, zap swap, press and hold per key, CH swap, reset.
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
    val (firstArrow, secondArrow) = remember(layout, isRtl) { layout.panelArrows(isRtl) }
    var openPicker by rememberSaveable { mutableStateOf<LiveRemotePicker?>(null) }
    val arrows = listOf(LiveArrow.UP, LiveArrow.DOWN, LiveArrow.LEFT, LiveArrow.RIGHT)

    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(spacing.xs)) {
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
            modifier = Modifier.padding(horizontal = spacing.xs)
        )

        LiveRemoteCard(title = stringResource(R.string.settings_live_remote_zap_card)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(spacing.sm)) {
                LiveZapAxis.entries.forEachIndexed { index, axis ->
                    SettingsChoiceOption(
                        label = axisLabel(axis),
                        selected = layout.zapAxis == axis,
                        onSelect = { onUpdate { it.copy(zapAxis = axis) } },
                        focusWhenSelected = false,
                        modifier = Modifier.weight(1f).then(if (index == 0) firstControlModifier else Modifier),
                    )
                }
            }
            arrows.filter { keyMap.binding(it).tap.isZap }.forEach { arrow ->
                LiveRemoteKeyLine(arrow = arrow, label = tapLabel(keyMap.binding(arrow).tap))
            }
            SwitchSettingsRow(
                label = stringResource(R.string.settings_live_remote_swap_zap),
                value = "",
                checked = layout.swapZap,
                onCheckedChange = { enabled -> onUpdate { it.copy(swapZap = enabled) } },
            )
        }

        LiveRemoteCard(title = stringResource(R.string.settings_live_remote_other_keys_card)) {
            LiveRemoteColumnHeaders()
            // Listed by physical position (Up before Down, Left before Right), like the remote.
            listOf(firstArrow to true, secondArrow to false)
                .sortedBy { (arrow, _) -> arrows.indexOf(arrow) }
                .forEach { (arrow, isFirst) ->
                    LiveRemoteKeyActionsRow(
                        arrow = arrow,
                        press = if (isFirst) layout.firstKeyPress else layout.secondKeyPress,
                        hold = if (isFirst) layout.firstKeyHold else layout.secondKeyHold,
                        onPress = {
                            openPicker = if (isFirst) LiveRemotePicker.FIRST_PRESS else LiveRemotePicker.SECOND_PRESS
                        },
                        onHold = {
                            openPicker = if (isFirst) LiveRemotePicker.FIRST_HOLD else LiveRemotePicker.SECOND_HOLD
                        },
                    )
                }
            if (!layout.reachesChannelList) {
                LiveRemoteNotice(text = stringResource(R.string.settings_live_remote_no_channel_list))
            }
            Text(
                text = stringResource(R.string.settings_live_remote_hold_hint),
                style = MaterialTheme.typography.bodyMedium,
                color = colors.secondaryText,
                maxLines = 4,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = spacing.xs)
            )
        }

        SwitchSettingsRow(
            label = stringResource(R.string.settings_swap_channel_keys),
            value = stringResource(R.string.settings_swap_channel_keys_subtitle),
            checked = layout.swapChannelKeys,
            onCheckedChange = { enabled -> onUpdate { it.copy(swapChannelKeys = enabled) } },
        )
        // Full width so D-pad Down from the row above lands here: a narrow start-aligned button loses
        // the focus search to the next full-width row. It stays tertiary: text only until focused.
        TvTertiaryButton(onClick = onReset, modifier = Modifier.fillMaxWidth()) {
            Text(
                text = stringResource(R.string.settings_live_remote_reset),
                style = MaterialTheme.typography.labelLarge,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
        }
    }

    openPicker?.let { picker ->
        val arrow = if (picker.firstKey) firstArrow else secondArrow
        val current = when (picker) {
            LiveRemotePicker.FIRST_PRESS -> layout.firstKeyPress
            LiveRemotePicker.FIRST_HOLD -> layout.firstKeyHold
            LiveRemotePicker.SECOND_PRESS -> layout.secondKeyPress
            LiveRemotePicker.SECOND_HOLD -> layout.secondKeyHold
        }
        val options = if (picker.hold) LiveRemoteLayout.HOLD_ACTIONS else LiveRemoteLayout.PRESS_ACTIONS
        PremiumSelectionDialog(
            title = stringResource(
                if (picker.hold) R.string.settings_live_remote_hold_picker_title
                else R.string.settings_live_remote_press_picker_title,
                arrowName(arrow)
            ),
            onDismiss = { openPicker = null }
        ) {
            options.forEachIndexed { index, action ->
                LevelOption(
                    level = index,
                    text = keyActionLabel(action),
                    currentLevel = options.indexOf(current),
                    onSelect = {
                        onUpdate {
                            when (picker) {
                                LiveRemotePicker.FIRST_PRESS -> it.copy(firstKeyPress = action)
                                LiveRemotePicker.FIRST_HOLD -> it.copy(firstKeyHold = action)
                                LiveRemotePicker.SECOND_PRESS -> it.copy(secondKeyPress = action)
                                LiveRemotePicker.SECOND_HOLD -> it.copy(secondKeyHold = action)
                            }
                        }
                        openPicker = null
                    }
                )
            }
        }
    }
}

/** A card holding one group of keys and the controls that change them. */
@Composable
private fun LiveRemoteCard(title: String, content: @Composable ColumnScope.() -> Unit) {
    val spacing = LocalAppSpacing.current
    val colors = SettingsDesignTokens.colors(AppColors.current)
    Column(
        modifier = Modifier.fillMaxWidth().settingsDetailPanel().padding(spacing.md),
        verticalArrangement = Arrangement.spacedBy(spacing.sm)
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            color = colors.primaryText,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
        content()
    }
}

/** Read-only line: a key and what it does. */
@Composable
private fun LiveRemoteKeyLine(arrow: LiveArrow, label: String) {
    val spacing = LocalAppSpacing.current
    val colors = SettingsDesignTokens.colors(AppColors.current)
    Row(
        modifier = Modifier.padding(horizontal = spacing.xs),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(spacing.sm)
    ) {
        LiveRemoteArrowKey(arrow)
        Text(
            text = label,
            style = MaterialTheme.typography.bodyLarge,
            color = colors.primaryText,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/** "Press" and "Hold" over the two picker columns, aligned with [LiveRemoteKeyActionsRow]. */
@Composable
private fun LiveRemoteColumnHeaders() {
    val spacing = LocalAppSpacing.current
    val colors = SettingsDesignTokens.colors(AppColors.current)
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = spacing.xs),
        horizontalArrangement = Arrangement.spacedBy(spacing.sm)
    ) {
        Spacer(Modifier.width(spacing.xl))
        listOf(R.string.settings_live_remote_press, R.string.settings_live_remote_hold).forEach { header ->
            Text(
                text = stringResource(header),
                style = MaterialTheme.typography.labelLarge,
                color = colors.secondaryText,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).padding(horizontal = spacing.md)
            )
        }
    }
}

/** One panel key: its arrow, then a Press picker and a Hold picker side by side. */
@Composable
private fun LiveRemoteKeyActionsRow(
    arrow: LiveArrow,
    press: LiveKeyAction,
    hold: LiveKeyAction,
    onPress: () -> Unit,
    onHold: () -> Unit,
) {
    val spacing = LocalAppSpacing.current
    val name = arrowName(arrow)
    Row(
        modifier = Modifier.fillMaxWidth().padding(start = spacing.xs),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(spacing.sm)
    ) {
        LiveRemoteArrowKey(arrow)
        LiveRemotePickerButton(
            value = keyActionLabel(press),
            description = stringResource(R.string.settings_live_remote_press_picker_title, name),
            onClick = onPress,
            modifier = Modifier.weight(1f)
        )
        LiveRemotePickerButton(
            value = keyActionLabel(hold),
            description = stringResource(R.string.settings_live_remote_hold_picker_title, name),
            onClick = onHold,
            modifier = Modifier.weight(1f)
        )
    }
}

/** A dropdown-like field: the current action and a chevron. Selecting it opens the picker dialog. */
@Composable
private fun LiveRemotePickerButton(
    value: String,
    description: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val spacing = LocalAppSpacing.current
    val colors = SettingsDesignTokens.colors(AppColors.current)
    SettingsActionSurface(
        onClick = onClick,
        modifier = modifier.semantics(mergeDescendants = true) { contentDescription = "$description, $value" }
    ) {
        Row(
            modifier = Modifier.fillMaxWidth()
                .heightIn(min = SettingsDesignTokens.simpleRowMinHeight)
                .padding(horizontal = spacing.md, vertical = spacing.xs),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(spacing.xs)
        ) {
            Text(
                text = value,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Medium,
                color = colors.primaryText,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Icon(
                imageVector = Icons.Rounded.KeyboardArrowDown,
                contentDescription = null,
                tint = colors.secondaryText,
                modifier = Modifier.size(spacing.lg)
            )
        }
    }
}

/** A short notice inside a card: an icon plus text, so it never relies on colour (rule 10). */
@Composable
private fun LiveRemoteNotice(text: String) {
    val spacing = LocalAppSpacing.current
    val colors = SettingsDesignTokens.colors(AppColors.current)
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = spacing.xs),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(spacing.sm)
    ) {
        Icon(
            imageVector = Icons.Rounded.WarningAmber,
            contentDescription = null,
            tint = colors.primaryText,
            modifier = Modifier.size(spacing.lg)
        )
        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium,
            color = colors.primaryText,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis
        )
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
    val degrees = when (arrow) {
        LiveArrow.UP -> 0f
        LiveArrow.RIGHT -> 90f
        LiveArrow.DOWN -> 180f
        LiveArrow.LEFT -> 270f
    }
    Box(
        modifier = Modifier.size(spacing.xl).background(palette.canvas, SettingsDetailShapes.Control),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = Icons.Rounded.KeyboardArrowUp,
            contentDescription = arrowName(arrow),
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
private fun arrowName(arrow: LiveArrow): String = stringResource(
    when (arrow) {
        LiveArrow.UP -> R.string.settings_live_remote_arrow_up
        LiveArrow.DOWN -> R.string.settings_live_remote_arrow_down
        LiveArrow.LEFT -> R.string.settings_live_remote_arrow_left
        LiveArrow.RIGHT -> R.string.settings_live_remote_arrow_right
    }
)

/** Labels for the zap key lines; only the two zap actions reach it. */
@Composable
private fun tapLabel(tap: LiveTapAction): String = stringResource(
    if (tap == LiveTapAction.PREVIOUS_CHANNEL) R.string.settings_remote_action_previous_channel
    else R.string.settings_remote_action_next_channel
)

@Composable
private fun keyActionLabel(action: LiveKeyAction): String = stringResource(
    when (action) {
        LiveKeyAction.NONE -> R.string.settings_remote_action_none
        LiveKeyAction.CHANNEL_LIST -> R.string.settings_remote_action_open_channel_list
        LiveKeyAction.GUIDE -> R.string.settings_remote_action_open_guide
        LiveKeyAction.LAST_CHANNEL -> R.string.settings_remote_action_last_channel
        LiveKeyAction.CATEGORIES -> R.string.settings_remote_action_open_category_list
        LiveKeyAction.AUDIO_TRACK -> R.string.settings_live_remote_hold_audio
        LiveKeyAction.SUBTITLES -> R.string.settings_live_remote_hold_subtitles
    }
)
