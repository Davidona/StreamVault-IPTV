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
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.streamvault.core.ui.components.dialogs.AppDialog as Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.foundation.BorderStroke
import androidx.tv.material3.Border
import androidx.tv.material3.Button
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.streamvault.core.ui.design.AppColors
import com.streamvault.core.ui.design.FocusSpec
import com.streamvault.core.ui.design.requestFocusSafely
import com.streamvault.core.ui.device.rememberIsTelevisionDevice
import com.streamvault.core.ui.interaction.mouseClickable
import com.streamvault.core.ui.theme.ErrorColor
import kotlinx.coroutines.delay

@Composable
fun PinEntryDialog(
    title: String,
    cancelLabel: String,
    onDismissRequest: () -> Unit,
    onPinEntered: (String) -> Unit,
    error: String? = null
) {
    var pin by remember { mutableStateOf("") }
    var canInteract by remember { mutableStateOf(false) }
    val firstKeyFocusRequester = remember { FocusRequester() }
    val isTelevisionDevice = rememberIsTelevisionDevice()
    val blockOpenGesture = rememberDialogOpenGestureBlocker()

    LaunchedEffect(Unit) {
        firstKeyFocusRequester.requestFocusSafely(tag = "PinDialog", target = "PIN keypad")
        delay(500)
        canInteract = true
    }
    LaunchedEffect(pin) {
        if (pin.length == 4) {
            val submittedPin = pin
            delay(200)
            if (pin == submittedPin) {
                onPinEntered(submittedPin)
                pin = ""
            }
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
                    .onPreviewKeyEvent(blockOpenGesture)
                    .background(AppColors.SurfaceElevated, RoundedCornerShape(16.dp))
                    .border(1.dp, AppColors.Divider, RoundedCornerShape(16.dp))
                    .padding(24.dp),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(20.dp)
                ) {
                    Text(text = title, style = MaterialTheme.typography.titleLarge, color = AppColors.TextPrimary)
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        repeat(4) { index ->
                            val isFilled = index < pin.length
                            Box(
                                modifier = Modifier.size(20.dp).clip(CircleShape)
                                    .background(if (isFilled) AppColors.Brand else AppColors.ControlContainer)
                                    .border(1.dp, if (isFilled) AppColors.Brand else AppColors.TextSecondary, CircleShape)
                            )
                        }
                    }
                    if (error != null) Text(text = error, style = MaterialTheme.typography.bodyMedium, color = ErrorColor)
                    val keys = listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "", "0", "⌫")
                    val handleKeyPress: (String) -> Unit = { key ->
                        if (canInteract) {
                            if (key == "⌫") {
                                if (pin.isNotEmpty()) pin = pin.dropLast(1)
                            } else if (pin.length < 4) pin += key
                        }
                    }
                    // Numeric keypads keep 1-2-3 left to right in RTL locales, like a phone or ATM keypad.
                    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            keys.chunked(3).forEach { row ->
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                                    row.forEach { key ->
                                        val isFirst = key == "1"
                                        Box(modifier = Modifier.weight(1f)) {
                                            if (key.isEmpty()) {
                                                Spacer(modifier = Modifier.fillMaxWidth().height(48.dp))
                                            } else {
                                                Button(
                                                    onClick = { handleKeyPress(key) },
                                                    modifier = Modifier.fillMaxWidth()
                                                        .then(if (isFirst) Modifier.focusRequester(firstKeyFocusRequester) else Modifier)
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
                                                ) { Text(text = key, style = MaterialTheme.typography.titleMedium) }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                    val dismissHandler = { if (canInteract) onDismissRequest() }
                    Button(
                        onClick = dismissHandler,
                        modifier = Modifier.dialogFooter().mouseClickable(onClick = dismissHandler),
                        colors = ButtonDefaults.colors(
                            containerColor = Color.Transparent,
                            contentColor = AppColors.TextSecondary,
                            focusedContainerColor = AppColors.ControlContainer,
                            focusedContentColor = AppColors.TextPrimary
                        ),
                        border = focusRingBorder(),
                        scale = ButtonDefaults.scale(focusedScale = FocusSpec.FocusedScale)
                    ) { Text(cancelLabel) }
                }
            }
        }
        if (isTelevisionDevice) {
            dialogContent(Modifier.width(360.dp))
        } else {
            BoxWithConstraints(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                val dialogModifier = when {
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
