package com.streamvault.feature.playback.player

import android.view.KeyEvent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.tv.material3.Border
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.streamvault.core.ui.design.BrowseColors
import com.streamvault.core.ui.design.FocusSpec
import com.streamvault.core.ui.design.LocalAppShapes
import com.streamvault.core.ui.design.LocalAppSpacing
import com.streamvault.core.ui.design.requestFocusSafely
import com.streamvault.core.ui.interaction.TvButton
import com.streamvault.feature.playback.R

/** The dialog's resolved copy; kept apart from the composable so the mapping is easy to follow. */
private class ConnectionPromptCopy(
    val title: String,
    val body: String,
    val countdown: String?,
    val primaryLabel: String,
    val secondaryLabel: String
)

@Composable
private fun connectionPromptCopy(prompt: PlayerConnectionPrompt): ConnectionPromptCopy = when (prompt) {
    is PlayerConnectionPrompt.ZapBlockedByRecording -> ConnectionPromptCopy(
        title = stringResource(
            if (prompt.limit == 1) R.string.player_conn_zap_title else R.string.player_conn_zap_title_limit
        ),
        body = pluralStringResource(
            R.plurals.player_conn_zap_body,
            prompt.limit,
            prompt.recordingChannelNames.joinToString(", "),
            prompt.limit,
            prompt.targetChannelName
        ),
        countdown = null,
        primaryLabel = stringResource(R.string.player_conn_stay, prompt.playingChannelName),
        secondaryLabel = stringResource(R.string.player_conn_zap_switch)
    )
    is PlayerConnectionPrompt.RecordNeedsSwitch -> ConnectionPromptCopy(
        title = stringResource(R.string.player_conn_record_title),
        body = pluralStringResource(
            R.plurals.player_conn_record_body,
            prompt.limit,
            prompt.limit,
            prompt.playingChannelName,
            prompt.targetChannelName
        ),
        countdown = null,
        primaryLabel = stringResource(R.string.player_conn_record_switch, prompt.targetChannelName),
        secondaryLabel = stringResource(R.string.player_conn_cancel)
    )
    is PlayerConnectionPrompt.ScheduledRecordingStarting -> ConnectionPromptCopy(
        title = stringResource(R.string.player_conn_sched_title, prompt.targetChannelName),
        body = pluralStringResource(
            R.plurals.player_conn_sched_body,
            prompt.limit,
            prompt.limit,
            prompt.playingChannelName,
            prompt.targetChannelName
        ),
        countdown = stringResource(R.string.player_conn_sched_countdown, prompt.secondsRemaining),
        primaryLabel = stringResource(R.string.player_conn_record_switch, prompt.targetChannelName),
        secondaryLabel = stringResource(R.string.player_conn_sched_keep, prompt.playingChannelName)
    )
}

/** Provider connection-limit dialog. Back is routed by the player to [PlayerConnectionPromptController.onBack]. */
@Composable
internal fun PlayerConnectionPromptDialog(
    prompt: PlayerConnectionPrompt,
    onPrimary: () -> Unit,
    onSecondary: () -> Unit
) {
    val copy = connectionPromptCopy(prompt)
    PlayerChoiceDialog(
        title = copy.title,
        body = copy.body,
        countdown = copy.countdown,
        primaryLabel = copy.primaryLabel,
        secondaryLabel = copy.secondaryLabel,
        // A new kind of prompt (not each countdown tick) re-takes focus on the primary action.
        focusKey = prompt::class,
        onPrimary = onPrimary,
        onSecondary = onSecondary
    )
}

/**
 * Where a title opened during a cast goes. It has a window of its own: an upright phone gives the
 * player only a band at the top, too low for this dialog. [onBack] leaves the player.
 */
@Composable
internal fun PlayerCastOpenDialog(
    prompt: CastOpenPrompt,
    onPlayOnTv: () -> Unit,
    onPlayHere: () -> Unit,
    onBack: () -> Unit
) = Dialog(onDismissRequest = onBack, properties = DialogProperties(usePlatformDefaultWidth = false)) {
    PlayerChoiceDialog(
        title = stringResource(R.string.player_cast_open_title),
        body = prompt.receiverName?.takeIf { it.isNotBlank() }
            ?.let { stringResource(R.string.player_cast_open_body_named, it) }
            ?: stringResource(R.string.player_cast_open_body),
        footnote = stringResource(R.string.player_cast_open_settings_hint),
        primaryLabel = stringResource(R.string.player_cast_open_tv),
        secondaryLabel = stringResource(R.string.player_cast_open_phone),
        focusKey = Unit,
        onPrimary = onPlayOnTv,
        onSecondary = onPlayHere
    )
}

/**
 * The player's two-answer dialog. One filled-brand primary (focused on entry) and one
 * surfaceElevated secondary; the only stroke is the focus ring. The panel is opaque so no
 * translucent layer is added over the video.
 */
@Composable
private fun PlayerChoiceDialog(
    title: String,
    body: String,
    primaryLabel: String,
    secondaryLabel: String,
    focusKey: Any,
    onPrimary: () -> Unit,
    onSecondary: () -> Unit,
    countdown: String? = null,
    footnote: String? = null
) {
    // The browse palette is the contrast-adjusted AppPalette (the raw brand fails onPrimary 4.5:1 in classic_blue).
    val palette = BrowseColors.current
    val spacing = LocalAppSpacing.current
    val shape = LocalAppShapes.current.medium
    val buttonShape = ButtonDefaults.shape(LocalAppShapes.current.small)
    val primaryFocus = remember { FocusRequester() }
    val secondaryFocus = remember { FocusRequester() }
    LaunchedEffect(focusKey) {
        primaryFocus.requestFocusSafely(tag = "PlayerChoiceDialog", target = "Primary action")
    }

    val focusRing = ButtonDefaults.border(
        focusedBorder = Border(
            border = BorderStroke(FocusSpec.BorderWidth, palette.focus),
            shape = LocalAppShapes.current.small
        )
    )
    val focusScale = ButtonDefaults.scale(focusedScale = FocusSpec.FocusedScale)

    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(
            modifier = Modifier
                .widthIn(max = 560.dp)
                .padding(horizontal = spacing.lg)
                .background(palette.surface, shape)
                .focusGroup()
                .onPreviewKeyEvent { event ->
                    // Left/right have nowhere to go inside a stacked dialog; keep focus from leaving it.
                    event.nativeKeyEvent.action == KeyEvent.ACTION_DOWN &&
                        (event.nativeKeyEvent.keyCode == KeyEvent.KEYCODE_DPAD_LEFT ||
                            event.nativeKeyEvent.keyCode == KeyEvent.KEYCODE_DPAD_RIGHT)
                }
                .verticalScroll(rememberScrollState())
                .padding(spacing.xl),
            verticalArrangement = Arrangement.spacedBy(spacing.md),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.headlineMedium,
                color = palette.textPrimary,
                textAlign = TextAlign.Center,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = body,
                style = MaterialTheme.typography.bodyLarge,
                color = palette.textSecondary,
                textAlign = TextAlign.Center,
                maxLines = 8,
                overflow = TextOverflow.Ellipsis
            )
            countdown?.let {
                // Text, not color, carries the state: the default action and its deadline are spelled out.
                Text(
                    text = it,
                    style = MaterialTheme.typography.titleMedium,
                    color = palette.textPrimary,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            TvButton(
                onClick = onPrimary,
                modifier = Modifier
                    .fillMaxWidth()
                    .focusRequester(primaryFocus)
                    .focusProperties {
                        up = secondaryFocus
                        down = secondaryFocus
                    },
                shape = buttonShape,
                scale = focusScale,
                border = focusRing,
                colors = ButtonDefaults.colors(
                    containerColor = palette.brand,
                    contentColor = palette.onPrimary,
                    focusedContainerColor = palette.brand,
                    focusedContentColor = palette.onPrimary,
                    pressedContainerColor = palette.brandStrong,
                    pressedContentColor = palette.onPrimary
                )
            ) {
                Text(
                    text = primaryLabel,
                    style = MaterialTheme.typography.titleMedium,
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.fillMaxWidth()
                )
            }
            TvButton(
                onClick = onSecondary,
                modifier = Modifier
                    .fillMaxWidth()
                    .focusRequester(secondaryFocus)
                    .focusProperties {
                        up = primaryFocus
                        down = primaryFocus
                    },
                shape = buttonShape,
                scale = focusScale,
                border = focusRing,
                colors = ButtonDefaults.colors(
                    containerColor = palette.surfaceElevated,
                    contentColor = palette.textPrimary,
                    focusedContainerColor = palette.surfaceElevated,
                    focusedContentColor = palette.textPrimary,
                    pressedContainerColor = palette.surfaceElevated,
                    pressedContentColor = palette.textPrimary
                )
            ) {
                Text(
                    text = secondaryLabel,
                    style = MaterialTheme.typography.titleMedium,
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.fillMaxWidth()
                )
            }
            footnote?.let {
                Text(
                    text = it,
                    style = MaterialTheme.typography.bodyMedium,
                    color = palette.textSecondary,
                    textAlign = TextAlign.Center,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}
