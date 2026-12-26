package com.streamvault.core.ui.platform

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.lifecycle.SavedStateHandle

private const val APPLIED_KEY = "navigationArgumentApplied"

/**
 * A navigation argument that a screen acts on once. A back stack entry keeps its arguments, so without this the screen
 * would act again every time it is composed: on return, after the activity is recreated and after process death.
 * Returns [value] until the screen has seen it, then null until [offerNavigationArgumentAgain].
 */
@Composable
fun <T : Any> SavedStateHandle.oneTimeArgument(value: T?): T? {
    val applied by remember(this) { getStateFlow(APPLIED_KEY, false) }.collectAsState()
    val pending = value.takeIf { !applied }
    if (pending != null) {
        LaunchedEffect(this, pending) {
            // The screen's own effects were launched with this composition, so they run before the next frame.
            withFrameNanos {}
            this@oneTimeArgument[APPLIED_KEY] = true
        }
    }
    return pending
}

/** For a new navigation that reuses the back stack entry. */
fun SavedStateHandle.offerNavigationArgumentAgain() {
    this[APPLIED_KEY] = false
}
