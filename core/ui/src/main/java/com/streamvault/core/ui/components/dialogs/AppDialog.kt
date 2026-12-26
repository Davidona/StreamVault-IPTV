package com.streamvault.core.ui.components.dialogs

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import android.util.Log
import android.view.WindowManager
import com.streamvault.core.ui.R

/**
 * Retains the app density and layout direction in Compose's separate dialog window, dims what is behind it so the
 * dialog reads as the top layer, and lets Left and Right jump to the dialog footer (see [dialogFooter]).
 *
 * Pass [dimAmount] = 0 only for a panel that deliberately keeps the screen behind it readable (P3: the dim is a
 * full-screen translucent layer).
 */
@Composable
fun AppDialog(
    onDismissRequest: () -> Unit,
    properties: DialogProperties = DialogProperties(),
    dimAmount: Float = DialogDimAmount,
    content: @Composable () -> Unit,
) {
    val density = LocalDensity.current
    val layoutDirection = LocalLayoutDirection.current
    val footer = remember { DialogFooterState() }
    // The window always covers the screen so the scrim and the panel are one surface that the window animation fades.
    // Content keeps its own size: it is centered with loose constraints, as the platform window used to do.
    val fullScreenProperties = remember(properties) {
        DialogProperties(
            dismissOnBackPress = properties.dismissOnBackPress,
            dismissOnClickOutside = properties.dismissOnClickOutside,
            securePolicy = properties.securePolicy,
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = properties.decorFitsSystemWindows,
        )
    }
    Dialog(onDismissRequest = onDismissRequest, properties = fullScreenProperties) {
        ConfigureDialogWindow()
        val focusManager = LocalFocusManager.current
        CompositionLocalProvider(
            LocalDensity provides density,
            LocalLayoutDirection provides layoutDirection,
            LocalDialogFooter provides footer,
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .dialogEnterFade()
                    .onKeyEvent { event ->
                        if (event.type != KeyEventType.KeyDown) return@onKeyEvent false
                        val direction = when (event.key) {
                            Key.DirectionLeft -> FocusDirection.Left
                            Key.DirectionRight -> FocusDirection.Right
                            else -> return@onKeyEvent false
                        }
                        // Only a Left or Right that has nowhere to go inside the body reaches the footer, so rows
                        // with their own horizontal controls keep working.
                        focusManager.moveFocus(direction) || footer.jumpFrom(direction)
                    },
                contentAlignment = Alignment.Center,
            ) {
                if (dimAmount > 0f) {
                    Box(
                        Modifier
                            .fillMaxSize()
                            .background(Color.Black.copy(alpha = dimAmount))
                            .pointerInput(properties.dismissOnClickOutside) {
                                detectTapGestures { if (properties.dismissOnClickOutside) onDismissRequest() }
                            }
                    )
                }
                content()
            }
        }
    }
}

/**
 * The dim is a scrim drawn inside the window (see [AppDialog]), not the window's dim flag, which the emulator display
 * does not render and which would stack a second layer on the scrim wherever it does. Exit uses the window animation
 * because a dialog that leaves composition cannot run a Compose exit.
 */
@Composable
internal fun ConfigureDialogWindow() {
    val window = (LocalView.current.parent as? DialogWindowProvider)?.window
    SideEffect {
        window?.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        window?.setWindowAnimations(R.style.AppDialogWindowAnimation)
    }
}

internal class DialogFooterState {
    val requester = FocusRequester()
    var hasFocus = false
    var attached = false

    /**
     * Moves focus into the footer from a Left or Right the body could not use. Entering "from the other side" lands
     * on the end of the row the key points at: Right reaches the right-most button (the primary one in a
     * Cancel / Confirm row) and Left the left-most.
     */
    fun jumpFrom(direction: FocusDirection): Boolean {
        if (!attached || hasFocus) return false
        val entering = if (direction == FocusDirection.Right) FocusDirection.Left else FocusDirection.Right
        return try {
            requester.requestFocus(entering)
        } catch (e: IllegalStateException) {
            Log.d("AppDialog", "Dialog footer focus request failed: ${e.message}")
            false
        }
    }
}

/**
 * Keeps taps on the empty parts of a dialog's panel from reaching the scrim behind it, which would close the dialog.
 * Put it on every panel drawn in an [AppDialog] that a tap outside can dismiss.
 */
fun Modifier.dialogPanel(): Modifier = pointerInput(Unit) { detectTapGestures {} }

private val LocalDialogFooter = compositionLocalOf<DialogFooterState?> { null }

/**
 * Marks the row of action buttons under a dialog's content, so Left and Right from the content reach it without
 * scrolling through the whole list first. Apply it to the footer container, once per dialog. Outside an [AppDialog]
 * it does nothing.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun Modifier.dialogFooter(): Modifier {
    val footer = LocalDialogFooter.current ?: return this
    // A requester whose node left composition throws on request, so the jump only runs while the footer is composed.
    DisposableEffect(footer) {
        footer.attached = true
        onDispose {
            footer.attached = false
            footer.hasFocus = false
        }
    }
    return this
        .focusRequester(footer.requester)
        .onFocusChanged { footer.hasFocus = it.hasFocus }
        .focusGroup()
}
