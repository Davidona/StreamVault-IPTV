package com.streamvault.feature.playback.player

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext

/** True when the device itself can enter picture-in-picture, Android TV included. */
internal fun Context.supportsPictureInPicture(): Boolean =
    Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
        packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)

@Composable
internal fun rememberSupportsPictureInPicture(): Boolean {
    val context = LocalContext.current
    return remember(context) { context.supportsPictureInPicture() }
}
