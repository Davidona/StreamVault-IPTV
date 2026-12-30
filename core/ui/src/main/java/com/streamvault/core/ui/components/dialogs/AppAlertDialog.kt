package com.streamvault.core.ui.components.dialogs

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.AlertDialogDefaults
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import com.streamvault.core.ui.design.LocalAppSpacing
import com.streamvault.core.ui.layout.currentAppLayout
import com.streamvault.core.ui.design.FocusSafeLazyColumn

/**
 * An alert built on [AppDialog], so it shares the scrim, fade and footer jump with every other dialog. Laid out like
 * the Material alert: title, text, then the buttons at the end.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AppAlertDialog(
    onDismissRequest: () -> Unit,
    confirmButton: @Composable () -> Unit,
    dismissButton: (@Composable () -> Unit)? = null,
    title: (@Composable () -> Unit)? = null,
    text: (@Composable () -> Unit)? = null,
    containerColor: Color = AlertDialogDefaults.containerColor,
    titleContentColor: Color = AlertDialogDefaults.titleContentColor,
    textContentColor: Color = AlertDialogDefaults.textContentColor,
) {
    val blockOpenGesture = rememberDialogOpenGestureBlocker()
    val phone = currentAppLayout().isPhone
    val spacing = LocalAppSpacing.current
    AppDialog(onDismissRequest = onDismissRequest) {
        Surface(
            modifier = (
                if (phone) {
                    // A phone alert spans the screen less a 24dp margin at each side (16dp above and below), up to
                    // the usual maximum, so labels are not squeezed. The text scrolls when the alert is taller
                    // than a landscape screen.
                    Modifier
                        .padding(horizontal = spacing.lg, vertical = spacing.md)
                        .widthIn(max = AlertMaxWidth)
                        .fillMaxWidth()
                } else {
                    Modifier.widthIn(min = AlertMinWidth, max = AlertMaxWidth).padding(horizontal = AlertScreenMargin)
                }
                ).onPreviewKeyEvent(blockOpenGesture).dialogPanel(),
            shape = AlertDialogDefaults.shape,
            color = containerColor,
            tonalElevation = AlertDialogDefaults.TonalElevation,
        ) {
            Column(Modifier.padding(AlertContentPadding)) {
                title?.let {
                    AlertSlot(titleContentColor, MaterialTheme.typography.headlineSmall, Modifier.padding(bottom = 16.dp), it)
                }
                text?.let {
                    if (phone) {
                        // The text scrolls, with the list's edge fade, when the alert is taller than the screen.
                        FocusSafeLazyColumn(modifier = Modifier.weight(1f, fill = false)) {
                            item {
                                AlertSlot(textContentColor, MaterialTheme.typography.bodyMedium, Modifier.padding(bottom = 24.dp), it)
                            }
                        }
                    } else {
                        AlertSlot(textContentColor, MaterialTheme.typography.bodyMedium, Modifier.padding(bottom = 24.dp), it)
                    }
                }
                if (phone) {
                    // Wraps when two labels of a long translation do not fit side by side on a 360dp screen.
                    FlowRow(
                        modifier = Modifier.fillMaxWidth().dialogFooter(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        dismissButton?.invoke()
                        confirmButton()
                    }
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth().dialogFooter(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        dismissButton?.invoke()
                        confirmButton()
                    }
                }
            }
        }
    }
}

@Composable
private fun AlertSlot(color: Color, style: TextStyle, modifier: Modifier, content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalContentColor provides color) {
        ProvideTextStyle(style) { Box(modifier) { content() } }
    }
}

private val AlertMinWidth = 280.dp
private val AlertMaxWidth = 560.dp
private val AlertScreenMargin = 48.dp
private val AlertContentPadding = 24.dp
