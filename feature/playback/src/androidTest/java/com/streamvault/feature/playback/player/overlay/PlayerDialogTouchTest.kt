package com.streamvault.feature.playback.player.overlay

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.click
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import androidx.test.platform.app.InstrumentationRegistry
import com.streamvault.feature.playback.R
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class PlayerDialogTouchTest {
    @get:Rule
    val rule = createComposeRule()

    @Test
    fun onlyATapOutsideThePanelClosesThePlayerDialog() {
        var dismissed = 0
        rule.setContent {
            PlayerSpeedSelectionDialog(visible = true, selectedSpeed = 1f, onDismiss = { dismissed++ }, onSelectSpeed = {})
        }
        val title = InstrumentationRegistry.getInstrumentation().targetContext.getString(R.string.player_playback_speed_title)

        // The scrim merges its children, so the merged node would be the whole screen and not the title.
        rule.onNodeWithText(title, useUnmergedTree = true).performTouchInput { click() }
        rule.waitForIdle()
        assertEquals(0, dismissed)

        rule.onNode(isDialog()).performTouchInput { click(Offset(4f, 4f)) }
        rule.waitForIdle()
        assertEquals(1, dismissed)
    }
}
