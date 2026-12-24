package com.streamvault.app.playback

import android.content.Context
import android.content.ContextWrapper
import android.view.WindowManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import com.streamvault.app.MainActivity
import com.streamvault.app.player.external.ExternalPlayerLaunchResult
import com.streamvault.app.player.external.ExternalPlayerLauncher
import com.streamvault.app.player.external.ExternalResumeRequest
import com.streamvault.feature.playback.api.ExternalPlaybackReturn
import com.streamvault.feature.playback.api.ExternalPlaybackSubject
import com.streamvault.feature.playback.api.ExternalPlayerLaunchOutcome
import com.streamvault.feature.playback.api.PlaybackPictureInPictureAction
import com.streamvault.feature.playback.api.PlaybackPictureInPictureState
import com.streamvault.feature.playback.api.PlaybackPlatformHost
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow

@Composable
fun rememberPlaybackPlatformHost(): PlaybackPlatformHost? {
    val mainActivity = LocalContext.current.findMainActivity()
    return remember(mainActivity) {
        mainActivity?.let(::MainActivityPlaybackPlatformHost)
    }
}

class MainActivityPlaybackPlatformHost internal constructor(
    private val operations: MainActivityPlaybackPlatformOperations
) : PlaybackPlatformHost {
    constructor(activity: MainActivity) : this(MainActivityPlaybackPlatformActivity(activity))

    override val pictureInPictureMode: StateFlow<Boolean>
        get() = operations.pictureInPictureMode

    override fun updatePictureInPictureState(state: PlaybackPictureInPictureState) {
        operations.updatePictureInPictureState(state)
    }

    override fun clearPictureInPictureState() {
        operations.clearPictureInPictureState()
    }

    override fun setPictureInPictureActionHandler(handler: ((PlaybackPictureInPictureAction) -> Unit)?) {
        operations.setPictureInPictureActionHandler(handler)
    }

    override fun enterPictureInPicture(): Boolean = operations.enterPictureInPicture()

    override fun setStopKeyHandler(handler: (() -> Unit)?) {
        operations.setStopKeyHandler(handler)
    }

    override fun openCastRouteChooser() {
        operations.openCastRouteChooser()
    }

    override fun setKeepScreenOn(enabled: Boolean) {
        operations.setKeepScreenOn(enabled)
    }

    override fun setBackgroundPlaybackActive(active: Boolean) {
        operations.setBackgroundPlaybackActive(active)
    }

    override val backgroundPlaybackStopRequests: Flow<Unit>
        get() = operations.backgroundPlaybackStopRequests

    override fun launchExternalPlayer(
        url: String,
        chooserTitle: String?,
        headers: Map<String, String>,
        title: String?,
        playback: ExternalPlaybackSubject?
    ): ExternalPlayerLaunchOutcome =
        operations.launchExternalPlayer(url, chooserTitle, headers, title, playback)

    override fun takeExternalPlaybackReturn(): ExternalPlaybackReturn? =
        operations.takeExternalPlaybackReturn()
}

internal interface MainActivityPlaybackPlatformOperations {
    val pictureInPictureMode: StateFlow<Boolean>

    fun updatePictureInPictureState(state: PlaybackPictureInPictureState)

    fun clearPictureInPictureState()

    fun setPictureInPictureActionHandler(handler: ((PlaybackPictureInPictureAction) -> Unit)?) {}

    fun enterPictureInPicture(): Boolean

    fun setStopKeyHandler(handler: (() -> Unit)?) {}

    fun openCastRouteChooser()

    fun setKeepScreenOn(enabled: Boolean)

    fun setBackgroundPlaybackActive(active: Boolean) {}

    val backgroundPlaybackStopRequests: Flow<Unit>
        get() = emptyFlow()

    fun launchExternalPlayer(
        url: String,
        chooserTitle: String?,
        headers: Map<String, String>,
        title: String?,
        playback: ExternalPlaybackSubject?
    ): ExternalPlayerLaunchOutcome

    fun takeExternalPlaybackReturn(): ExternalPlaybackReturn? = null
}

private class MainActivityPlaybackPlatformActivity(
    private val activity: MainActivity
) : MainActivityPlaybackPlatformOperations {
    override val pictureInPictureMode: StateFlow<Boolean>
        get() = activity.pictureInPictureModeFlow

    override fun updatePictureInPictureState(state: PlaybackPictureInPictureState) {
        activity.updatePlayerPictureInPictureState(
            enabled = state.enabled,
            isPlaying = state.isPlaying,
            videoWidth = state.videoWidth,
            videoHeight = state.videoHeight,
            pixelWidthHeightRatio = state.pixelWidthHeightRatio,
            controls = state.controls
        )
    }

    override fun clearPictureInPictureState() {
        activity.clearPlayerPictureInPictureState()
    }

    override fun setPictureInPictureActionHandler(handler: ((PlaybackPictureInPictureAction) -> Unit)?) {
        activity.setPlayerPictureInPictureActionHandler(handler)
    }

    override fun enterPictureInPicture(): Boolean = activity.enterPlayerPictureInPictureModeFromPlayer()

    override fun setStopKeyHandler(handler: (() -> Unit)?) {
        activity.setPlayerStopKeyHandler(handler)
    }

    override fun openCastRouteChooser() {
        activity.openCastRouteChooser()
    }

    override fun setKeepScreenOn(enabled: Boolean) {
        if (enabled) {
            activity.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            activity.window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    override fun setBackgroundPlaybackActive(active: Boolean) {
        if (active) BackgroundPlaybackService.start(activity) else BackgroundPlaybackService.stop(activity)
    }

    override val backgroundPlaybackStopRequests: Flow<Unit>
        get() = BackgroundPlaybackService.stopRequests

    override fun launchExternalPlayer(
        url: String,
        chooserTitle: String?,
        headers: Map<String, String>,
        title: String?,
        playback: ExternalPlaybackSubject?
    ): ExternalPlayerLaunchOutcome {
        val tracker = activity.externalPlaybackTracker
        // Anything opened now replaces what was pending.
        tracker.forget()
        val result = ExternalPlayerLauncher.launch(
            context = activity,
            url = url,
            chooserTitle = chooserTitle,
            headers = headers,
            title = title,
            resume = playback?.let { ExternalResumeRequest(it.startPositionMs) },
            start = { intent ->
                if (playback != null) tracker.launch(intent, playback) else activity.startActivity(intent)
            }
        )
        return when (result) {
            is ExternalPlayerLaunchResult.Success -> ExternalPlayerLaunchOutcome.LAUNCHED
            is ExternalPlayerLaunchResult.InvalidUrl -> ExternalPlayerLaunchOutcome.INVALID_URL
            is ExternalPlayerLaunchResult.NoHandler -> ExternalPlayerLaunchOutcome.NO_HANDLER
            is ExternalPlayerLaunchResult.Failed -> ExternalPlayerLaunchOutcome.FAILED
        }
    }

    override fun takeExternalPlaybackReturn(): ExternalPlaybackReturn? =
        activity.externalPlaybackTracker.takeReturn()
}

private tailrec fun Context.findMainActivity(): MainActivity? = when (this) {
    is MainActivity -> this
    is ContextWrapper -> baseContext.findMainActivity()
    else -> null
}
