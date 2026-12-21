package com.streamvault.core.ui.platform

import androidx.compose.runtime.compositionLocalOf

/**
 * Whether Google Cast can start on this device: Google Play services present and current, and the Cast framework
 * loads. Many Android TV boxes have no Play services, so Cast buttons there would only show an error. The app
 * provides the real value; Cast buttons are left out when it is false. Defaults to true for previews and tests.
 */
val LocalCastAvailable = compositionLocalOf { true }
