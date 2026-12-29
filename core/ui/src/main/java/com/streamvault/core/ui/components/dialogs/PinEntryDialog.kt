package com.streamvault.core.ui.components.dialogs

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.nativeKeyCode
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import android.view.KeyEvent as AndroidKeyEvent
import com.streamvault.core.ui.R
import com.streamvault.core.ui.design.LocalAppSpacing
import androidx.compose.ui.unit.dp
import com.streamvault.core.ui.components.dialogs.AppDialog as Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.tv.material3.Border
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.streamvault.core.ui.design.AppColors
import com.streamvault.core.ui.design.FocusSpec
import com.streamvault.core.ui.design.requestFocusSafely
import com.streamvault.core.ui.device.rememberIsTelevisionDevice
import com.streamvault.core.ui.interaction.CenteredButton
import com.streamvault.core.ui.interaction.mouseClickable
import com.streamvault.core.ui.theme.ErrorColor
import kotlinx.coroutines.delay
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.unit.Dp
import com.streamvault.core.ui.layout.AppLayout
import com.streamvault.core.ui.layout.currentAppLayout

internal const val PIN_LENGTH = 4
private const val DIGIT_GROUP_SIZE = 4
private val PhonePortraitKeyHeight = 56.dp
private val PhoneLandscapeKeyHeight = 48.dp
private const val PhoneLandscapeWidthFraction = 0.7f
private const val BACKSPACE_KEY = "\u232B"

/** Maps the remote's / keyboard's digit keys (including numpad) to a digit string, or null. */
internal fun pinDigitForKeyCode(keyCode: Int): String? = when (keyCode) {
    in AndroidKeyEvent.KEYCODE_0..AndroidKeyEvent.KEYCODE_9 -> (keyCode - AndroidKeyEvent.KEYCODE_0).toString()
    in AndroidKeyEvent.KEYCODE_NUMPAD_0..AndroidKeyEvent.KEYCODE_NUMPAD_9 ->
        (keyCode - AndroidKeyEvent.KEYCODE_NUMPAD_0).toString()
    else -> null
}

/** Splits a long code into groups of four, which are easier to copy down and to check. */
fun groupedDigits(digits: String): String = digits.chunked(DIGIT_GROUP_SIZE).joinToString(" ")

/**
 * Asks for [digitCount] digits and submits on the last one. More than four digits are shown as typed, in groups,
 * because nobody can check a long code from dots. [secondaryLabel] adds a tertiary action above Cancel.
 */
@Composable
fun PinEntryDialog(
    title: String,
    cancelLabel: String,
    onDismissRequest: () -> Unit,
    onPinEntered: (String) -> Unit,
    error: String? = null,
    digitCount: Int = PIN_LENGTH,
    secondaryLabel: String? = null,
    onSecondaryAction: () -> Unit = {}
) {
    var pin by remember { mutableStateOf("") }
    val isTelevisionDevice = rememberIsTelevisionDevice()
    // The delay keeps a held OK key from typing into the dialog it opened. A finger has left the screen by then.
    var canInteract by remember { mutableStateOf(!isTelevisionDevice) }
    val firstKeyFocusRequester = remember { FocusRequester() }
    val appLayout = currentAppLayout()
    // Keys are finger-sized on a phone; the shorter landscape key lets the keypad fit a 360dp-tall screen.
    val keyMinHeight = when (appLayout) {
        AppLayout.PhonePortrait -> PhonePortraitKeyHeight
        AppLayout.PhoneLandscape -> PhoneLandscapeKeyHeight
        else -> Dp.Unspecified
    }
    val blockOpenGesture = rememberDialogOpenGestureBlocker()

    LaunchedEffect(Unit) {
        firstKeyFocusRequester.requestFocusSafely(tag = "PinDialog", target = "PIN keypad")
        delay(500)
        canInteract = true
    }
    LaunchedEffect(pin) {
        if (pin.length == digitCount) {
            val submittedPin = pin
            delay(200)
            if (pin == submittedPin) {
                onPinEntered(submittedPin)
                pin = ""
            }
        }
    }
    val spacing = LocalAppSpacing.current
    val backspaceDescription = stringResource(R.string.pin_entry_backspace)
    val keys = remember { listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "", "0", BACKSPACE_KEY) }
    val handleKeyPress: (String) -> Unit = { key ->
        if (canInteract) {
            if (key == BACKSPACE_KEY) {
                if (pin.isNotEmpty()) pin = pin.dropLast(1)
            } else if (pin.length < digitCount) pin += key
        }
    }
    val handleRemoteKey: (KeyEvent) -> Boolean = { event ->
        val digit = pinDigitForKeyCode(event.key.nativeKeyCode)
        val isBackspace = event.key.nativeKeyCode == AndroidKeyEvent.KEYCODE_DEL ||
            event.key.nativeKeyCode == AndroidKeyEvent.KEYCODE_FORWARD_DEL
        if (digit == null && !isBackspace) {
            false
        } else {
            if (event.type == KeyEventType.KeyDown) {
                handleKeyPress(digit ?: BACKSPACE_KEY)
            }
            true
        }
    }
    Dialog(
        onDismissRequest = onDismissRequest,
        properties = DialogProperties(
            dismissOnBackPress = canInteract,
            dismissOnClickOutside = canInteract,
            usePlatformDefaultWidth = false
        )
    ) {
        val dialogContent: @Composable (Modifier) -> Unit = { resolvedModifier ->
            Box(
                modifier = resolvedModifier
                    .dialogPanel()
                    .onPreviewKeyEvent(blockOpenGesture)
                    .onPreviewKeyEvent { event -> handleRemoteKey(event) }
                    .background(AppColors.SurfaceElevated, RoundedCornerShape(16.dp))
                    .border(1.dp, AppColors.Divider, RoundedCornerShape(16.dp))
                    .padding(spacing.lg),
                contentAlignment = Alignment.Center
            ) {
                val prompt: @Composable () -> Unit = {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleLarge,
                        color = AppColors.TextPrimary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (digitCount > PIN_LENGTH) {
                        Text(
                            text = groupedDigits(pin.padEnd(digitCount, '\u2022')),
                            style = MaterialTheme.typography.titleLarge.copy(textDirection = TextDirection.Ltr),
                            color = AppColors.TextPrimary,
                            maxLines = 1
                        )
                    } else {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(spacing.md),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            repeat(digitCount) { index ->
                                val isFilled = index < pin.length
                                // Filled = solid brand disc; empty = hollow ring. Differ by fill and shape, not only colour.
                                Box(
                                    modifier = Modifier.size(20.dp).clip(CircleShape)
                                        .background(if (isFilled) AppColors.Brand else AppColors.ControlContainer)
                                        .border(1.dp, if (isFilled) AppColors.Brand else AppColors.TextSecondary, CircleShape)
                                )
                            }
                        }
                    }
                    if (error != null) {
                        Text(
                            text = error,
                            style = MaterialTheme.typography.bodyMedium,
                            color = ErrorColor,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                val keypad: @Composable () -> Unit = {
                    // Numeric keypads keep 1-2-3 left to right in RTL locales, like a phone or ATM keypad.
                    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                        Column(verticalArrangement = Arrangement.spacedBy(spacing.xs)) {
                            keys.chunked(3).forEach { row ->
                                Row(horizontalArrangement = Arrangement.spacedBy(spacing.xs), modifier = Modifier.fillMaxWidth()) {
                                    row.forEach { key ->
                                        val isFirst = key == "1"
                                        Box(modifier = Modifier.weight(1f)) {
                                            if (key.isEmpty()) {
                                                Spacer(modifier = Modifier.fillMaxWidth().height(48.dp))
                                            } else {
                                                val isBackspace = key == BACKSPACE_KEY
                                                CenteredButton(
                                                    onClick = { handleKeyPress(key) },
                                                    modifier = Modifier.fillMaxWidth()
                                                        .then(
                                                            if (keyMinHeight != Dp.Unspecified) Modifier.heightIn(min = keyMinHeight)
                                                            else Modifier
                                                        )
                                                        .then(if (isFirst) Modifier.focusRequester(firstKeyFocusRequester) else Modifier)
                                                        .then(
                                                            if (isBackspace) Modifier.semantics { contentDescription = backspaceDescription }
                                                            else Modifier
                                                        )
                                                        .mouseClickable(onClick = { handleKeyPress(key) }),
                                                    colors = ButtonDefaults.colors(
                                                        containerColor = AppColors.ControlContainer,
                                                        contentColor = AppColors.TextPrimary,
                                                        // SurfaceAccent is darker than the rest fill in dark themes, which makes a focused key look sunken.
                                                        focusedContainerColor = AppColors.ControlContainer,
                                                        focusedContentColor = AppColors.TextPrimary
                                                    ),
                                                    border = focusRingBorder(),
                                                    scale = ButtonDefaults.scale(focusedScale = FocusSpec.FocusedScale)
                                                ) {
                                                    Text(
                                                        text = key,
                                                        style = MaterialTheme.typography.titleMedium,
                                                        modifier = Modifier.fillMaxWidth(),
                                                        textAlign = TextAlign.Center
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                // Tertiary: text only, no stroke at rest; focus adds the ring and a filled container.
                val textButton: @Composable (String, () -> Unit) -> Unit = { label, action ->
                    val handler = { if (canInteract) action() }
                    CenteredButton(
                        onClick = handler,
                        modifier = Modifier
                            .then(if (keyMinHeight != Dp.Unspecified) Modifier.heightIn(min = PhoneLandscapeKeyHeight) else Modifier)
                            .mouseClickable(onClick = handler),
                        colors = ButtonDefaults.colors(
                            containerColor = Color.Transparent,
                            contentColor = AppColors.TextSecondary,
                            focusedContainerColor = AppColors.ControlContainer,
                            focusedContentColor = AppColors.TextPrimary
                        ),
                        border = focusRingBorder(),
                        scale = ButtonDefaults.scale(focusedScale = FocusSpec.FocusedScale)
                    ) { Text(text = label, maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center) }
                }
                val actions: @Composable () -> Unit = {
                    Column(
                        modifier = Modifier.dialogFooter(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(spacing.xs)
                    ) {
                        if (secondaryLabel != null) textButton(secondaryLabel, onSecondaryAction)
                        textButton(cancelLabel, onDismissRequest)
                    }
                }
                if (appLayout == AppLayout.PhoneLandscape) {
                    // A landscape phone is too short for the stacked layout: the keypad sits beside the prompt.
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(spacing.lg),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(
                            modifier = Modifier.weight(1f),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(spacing.md)
                        ) {
                            prompt()
                            actions()
                        }
                        Box(modifier = Modifier.weight(1f)) { keypad() }
                    }
                } else {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(spacing.md)
                    ) {
                        prompt()
                        keypad()
                        actions()
                    }
                }
            }
        }
        if (isTelevisionDevice) {
            dialogContent(Modifier.width(360.dp))
        } else {
            BoxWithConstraints(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                val dialogModifier = when {
                    appLayout == AppLayout.PhoneLandscape -> Modifier.fillMaxWidth(PhoneLandscapeWidthFraction)
                    maxWidth < 700.dp -> Modifier.fillMaxWidth(0.9f)
                    maxWidth < 1280.dp -> Modifier.fillMaxWidth(0.54f)
                    else -> Modifier.width(360.dp)
                }
                dialogContent(dialogModifier)
            }
        }
    }
}

@Composable
private fun focusRingBorder() = ButtonDefaults.border(
    focusedBorder = Border(border = BorderStroke(FocusSpec.BorderWidth, AppColors.Focus))
)
