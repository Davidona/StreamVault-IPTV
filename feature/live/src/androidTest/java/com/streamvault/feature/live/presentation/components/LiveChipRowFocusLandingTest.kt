package com.streamvault.feature.live.presentation.components

import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.streamvault.core.ui.design.BrowseVisualStyle
import com.streamvault.core.ui.theme.StreamVaultTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class LiveChipRowFocusLandingTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun downFromAboveLandsOnTheSelectedChip() {
        setContent(selectedKey = "3")
        composeRule.onNodeWithTag(ABOVE_TAG).requestFocus()

        pressKey(Key.DirectionDown)
        chip(3).assertIsFocused()
    }

    @Test
    fun upFromBelowLandsOnTheSelectedChip() {
        setContent(selectedKey = "3")
        composeRule.onNodeWithTag(BELOW_TAG).requestFocus()

        pressKey(Key.DirectionUp)
        chip(3).assertIsFocused()
    }

    @Test
    fun callerSuppliedRequestersStillLandOnTheSelectedChip() {
        setContent(selectedKey = "4", callerRequesters = true)
        composeRule.onNodeWithTag(ABOVE_TAG).requestFocus()

        pressKey(Key.DirectionDown)
        chip(4).assertIsFocused()
    }

    @Test
    fun withNothingSelectedEntryRestoresTheLastFocusedChip() {
        setContent(selectedKey = null)
        chip(2).requestFocus()
        composeRule.onNodeWithTag(BELOW_TAG).requestFocus()

        pressKey(Key.DirectionUp)
        chip(2).assertIsFocused()
    }

    private fun setContent(selectedKey: String?, callerRequesters: Boolean = false) {
        composeRule.setContent {
            val requesters = remember { List(CHIP_COUNT) { FocusRequester() } }
            StreamVaultTheme {
                BrowseVisualStyle {
                    Column {
                        Box(Modifier.fillMaxWidth().height(60.dp).testTag(ABOVE_TAG).focusable())
                        Spacer(Modifier.height(24.dp))
                        LiveChipRowSection(
                            chips = List(CHIP_COUNT) { index ->
                                LiveChipRowItem(
                                    key = (index + 1).toString(),
                                    label = "Chip ${index + 1}",
                                    focusRequester = requesters[index].takeIf { callerRequesters },
                                    onClick = {}
                                )
                            },
                            selectedKey = selectedKey
                        )
                        Spacer(Modifier.height(24.dp))
                        Box(Modifier.fillMaxWidth().height(60.dp).testTag(BELOW_TAG).focusable())
                    }
                }
            }
        }
    }

    private fun chip(number: Int): SemanticsNodeInteraction =
        composeRule.onNode(hasText("Chip $number") and hasClickAction())

    private fun pressKey(key: Key) {
        composeRule.onRoot().performKeyInput { pressKey(key) }
        composeRule.waitForIdle()
    }

    private companion object {
        const val CHIP_COUNT = 5
        const val ABOVE_TAG = "above"
        const val BELOW_TAG = "below"
    }
}
