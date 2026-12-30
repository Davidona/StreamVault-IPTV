package com.streamvault.feature.playback.player.phone

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.streamvault.core.ui.design.AppColors
import com.streamvault.core.ui.layout.AppLayout
import com.streamvault.core.ui.layout.currentAppLayout
import kotlinx.coroutines.flow.StateFlow

/** Widest shape the video takes at the top of the upright page. */
private const val VideoAspectRatio = 16f / 9f

/** The video never takes more than this share of an upright window, so the list under it stays usable. */
private const val VideoMaxHeightFraction = 0.5f

/** Below this smallest width the device is a phone and gets the rotate button. */
private const val PhoneSmallestWidthDp = 600

/**
 * Hosts the player on a phone or tablet. A television gets [content] with nothing around it, exactly as before.
 *
 * Everywhere else [content] (the video and every overlay drawn on it) keeps one place in the tree, so turning the
 * device never rebuilds it:
 * - upright (phone or tablet): the video takes a 16:9 band at the top and [lowerContent] fills the rest;
 * - on its side, or in picture-in-picture: the video takes the whole window, as before.
 *
 * It also provides [LocalPlayerPhoneState] to the phone layouts, and owns the orientation hold of the rotate button
 * and of the touch lock.
 */
@Composable
internal fun PlayerPhoneFrame(
    isInPictureInPictureMode: Boolean,
    rotateOnStart: StateFlow<Boolean>,
    lowerContent: @Composable () -> Unit,
    state: PlayerPhoneState = remember { PlayerPhoneState() },
    content: @Composable () -> Unit,
) {
    val layout = currentAppLayout()
    if (layout == AppLayout.Tv) {
        // The television player has no lock, so one must not survive a window that grew into this layout.
        SideEffect { state.locked = false }
        content()
        return
    }

    val configuration = LocalConfiguration.current
    val activity = LocalContext.current.findActivity()
    val phone = layout.isPhone
    val portraitPage = layout == AppLayout.PhonePortrait && !isInPictureInPictureMode
    val upright = configuration.orientation == Configuration.ORIENTATION_PORTRAIT
    val canRotate = phone && activity != null && configuration.smallestScreenWidthDp < PhoneSmallestWidthDp
    val orientationHold = remember(activity) { PlayerOrientationHold() }

    SideEffect {
        state.portraitPage = portraitPage
        state.inPictureInPicture = isInPictureInPictureMode
        state.canRotate = canRotate
        state.toggleOrientation = {
            if (activity != null) {
                activity.requestedOrientation = orientationHold.request(
                    if (upright) {
                        ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                    } else {
                        ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
                    }
                )
            }
        }
        // A lock taken on its side must not follow the player into the upright page or a small window.
        if (portraitPage || isInPictureInPictureMode) state.locked = false
    }

    // Setting "Rotate to landscape when playback starts": once per opened player, and only where the rotate button
    // exists. Turning back by hand or with the button afterwards is left alone.
    val rotateOnStartEnabled by rotateOnStart.collectAsStateWithLifecycle()
    var rotatedOnStart by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(rotateOnStartEnabled, canRotate, isInPictureInPictureMode) {
        if (rotateOnStartEnabled && canRotate && !isInPictureInPictureMode && !rotatedOnStart) {
            rotatedOnStart = true
            if (upright && activity != null) {
                activity.requestedOrientation =
                    orientationHold.request(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE)
            }
        }
    }

    // The rotate button holds its choice only while the player is open.
    DisposableEffect(activity, orientationHold) {
        if (activity != null) orientationHold.start(activity.requestedOrientation)
        onDispose {
            if (activity != null) {
                val largeScreen = activity.resources.configuration.smallestScreenWidthDp >= PhoneSmallestWidthDp
                orientationHold.restoreTo(activity.requestedOrientation, largeScreen)
                    ?.let { activity.requestedOrientation = it }
            }
        }
    }

    // Turning the device must not undo the touch lock, so the current orientation is held while it is on. Declared
    // after the effect above, so it is undone first when the player closes.
    DisposableEffect(activity, state.locked) {
        if (activity == null || !state.locked) return@DisposableEffect onDispose {}
        val before = activity.requestedOrientation
        activity.requestedOrientation = orientationHold.request(ActivityInfo.SCREEN_ORIENTATION_LOCKED)
        onDispose {
            val largeScreen = activity.resources.configuration.smallestScreenWidthDp >= PhoneSmallestWidthDp
            activity.requestedOrientation = orientationHold.requestThatRestores(before, largeScreen)
        }
    }

    val videoModifier = if (portraitPage) {
        val bandHeight = minOf(
            configuration.screenWidthDp / VideoAspectRatio,
            configuration.screenHeightDp * VideoMaxHeightFraction,
        )
        Modifier
            .fillMaxWidth()
            .height(bandHeight.dp)
    } else {
        Modifier.fillMaxSize()
    }

    CompositionLocalProvider(LocalPlayerPhoneState provides state.takeIf { phone }) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                // The video band is black (letterbox); the page under it takes the theme's canvas.
                .background(if (portraitPage) AppColors.Canvas else Color.Black)
        ) {
            Box(modifier = videoModifier) { content() }
            if (portraitPage) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                ) { lowerContent() }
            }
        }
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
