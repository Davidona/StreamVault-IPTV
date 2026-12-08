package com.streamvault.core.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.streamvault.core.ui.theme.StreamVaultTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class AppChipGroupLandingTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun enteringAGroupFromTheLeftLandsOnItsActiveChip() {
        setContent(withActiveRequester = true)
        chip("Newest").requestFocus()

        pressKey(Key.DirectionRight)
        chip("A-Z").assertIsFocused()
        pressKey(Key.DirectionRight)
        chip("Unwatched").assertIsFocused()
    }

    @Test
    fun withoutAnActiveRequesterEntryStaysSpatial() {
        setContent(withActiveRequester = false)
        chip("A-Z").requestFocus()

        pressKey(Key.DirectionRight)
        chip("All").assertIsFocused()
    }

    private fun setContent(withActiveRequester: Boolean) {
        composeRule.setContent {
            val activeRequester = remember { FocusRequester() }
            StreamVaultTheme {
                Row(Modifier.padding(24.dp), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                    AppChipGroup(label = "Sort") {
                        AppFilterChip(label = "Newest", selected = true, onClick = {})
                        AppFilterChip(label = "A-Z", selected = false, onClick = {})
                    }
                    AppChipGroup(
                        label = "Show",
                        activeChipFocusRequester = activeRequester.takeIf { withActiveRequester }
                    ) {
                        AppFilterChip(label = "All", selected = false, onClick = {})
                        AppFilterChip(
                            label = "Unwatched",
                            selected = true,
                            onClick = {},
                            modifier = Modifier.focusRequester(activeRequester)
                        )
                    }
                }
            }
        }
    }

    private fun chip(label: String) = composeRule.onNode(hasText(label) and hasClickAction())

    private fun pressKey(key: Key) {
        composeRule.onRoot().performKeyInput { pressKey(key) }
        composeRule.waitForIdle()
    }
}
