package com.streamvault.feature.playback.player

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import com.streamvault.feature.playback.player.phone.PlayerPhoneTimeline
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class PlayerPhoneTimelineTest {
    @get:Rule
    val rule = createComposeRule()

    @Test
    fun removingTheTimelineMidDragCancelsTheScrub() {
        var shown by mutableStateOf(true)
        var ended = 0
        var cancelled = 0
        rule.setContent {
            if (shown) {
                PlayerPhoneTimeline(
                    positionMs = 0L,
                    durationMs = 60_000L,
                    onScrubStart = {},
                    onScrub = {},
                    onScrubEnd = { ended++ },
                    onScrubCancel = { cancelled++ },
                    modifier = Modifier.testTag("timeline")
                )
            }
        }

        rule.onNodeWithTag("timeline").performTouchInput { down(center) }
        rule.runOnIdle { shown = false }

        rule.runOnIdle {
            assertEquals(0, ended)
            assertEquals(1, cancelled)
        }
    }
}
