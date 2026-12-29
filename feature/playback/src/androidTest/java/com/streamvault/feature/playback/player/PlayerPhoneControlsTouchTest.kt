package com.streamvault.feature.playback.player

import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import com.streamvault.feature.playback.player.phone.LivePlayerControlsPhone
import com.streamvault.feature.playback.player.phone.LocalPlayerPhoneState
import com.streamvault.feature.playback.player.phone.PlayerPhoneState
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class PlayerPhoneControlsTouchTest {
    private val playButtonFocus = FocusRequester()
    @get:Rule
    val rule = createComposeRule()

    @Test
    fun emptyAreaOfTheControlsLeavesTouchesToTheGestureLayerBelow() {
        var tapsBelow = 0
        rule.setContent {
            CompositionLocalProvider(LocalPlayerPhoneState provides PlayerPhoneState()) {
                Box(Modifier.fillMaxSize().testTag("player")) {
                    Box(Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures { tapsBelow++ } })
                    LivePlayerControlsPhone(
                        visible = true,
                        title = "News",
                        contentType = "LIVE",
                        isPlaying = true,
                        currentProgram = null,
                        currentChannel = null,
                        currentChannelName = "News",
                        displayChannelNumber = 1,
                        currentPosition = 0L,
                        duration = 0L,
                        aspectRatioLabel = "Fit",
                        subtitleTrackCount = 0,
                        audioTrackCount = 0,
                        videoQualityCount = 0,
                        currentRecordingStatus = null,
                        isMuted = false,
                        mediaTitle = null,
                        playButtonFocusRequester = playButtonFocus,
                        onClose = {},
                        onTogglePlayPause = {},
                        onSeekBackward = {},
                        onSeekForward = {},
                        onRestartProgram = {},
                        onOpenArchive = {},
                        onStartRecording = {},
                        onStopRecording = {},
                        onScheduleRecording = {},
                        onToggleAspectRatio = {},
                        onOpenSubtitleTracks = {},
                        onOpenAudioTracks = {},
                        onOpenVideoTracks = {},
                        onOpenSplitScreen = {},
                        onToggleMute = {},
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
        }

        rule.onNodeWithTag("player").performTouchInput { click(Offset(width * 0.05f, height * 0.5f)) }
        rule.mainClock.advanceTimeBy(1_000)

        rule.runOnIdle { assertEquals(1, tapsBelow) }
    }
}
