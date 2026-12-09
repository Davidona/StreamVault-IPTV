package com.streamvault.core.ui.components.shell

import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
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
import com.streamvault.core.ui.theme.StreamVaultTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class ExtensionsSectionTabsLandingTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun upFromBelowLandsOnTheSelectedTabEvenAfterFocusLeftAnotherTab() {
        setContent(selectedIndex = 1)
        tab("Plugins").requestFocus()
        pressKey(Key.DirectionDown)
        composeRule.onNodeWithTag(BELOW_TAG).assertIsFocused()

        pressKey(Key.DirectionUp)
        tab("Add-ons").assertIsFocused()
    }

    @Test
    fun downFromAboveLandsOnTheSelectedTab() {
        setContent(selectedIndex = 0)
        composeRule.onNodeWithTag(ABOVE_TAG).requestFocus()

        pressKey(Key.DirectionDown)
        tab("Plugins").assertIsFocused()
    }

    private fun setContent(selectedIndex: Int) {
        composeRule.setContent {
            StreamVaultTheme {
                Column {
                    Box(Modifier.width(NEIGHBOUR_WIDTH).height(60.dp).testTag(ABOVE_TAG).focusable())
                    Spacer(Modifier.height(24.dp))
                    ExtensionsSectionTabs(
                        selectedIndex = selectedIndex,
                        pluginsLabel = "Plugins",
                        stremioAddonsLabel = "Add-ons",
                        onTabSelected = {}
                    )
                    Spacer(Modifier.height(24.dp))
                    Box(Modifier.width(NEIGHBOUR_WIDTH).height(60.dp).testTag(BELOW_TAG).focusable())
                }
            }
        }
    }

    private fun tab(label: String): SemanticsNodeInteraction =
        composeRule.onNode(hasText(label) and hasClickAction())

    private fun pressKey(key: Key) {
        composeRule.onRoot().performKeyInput { pressKey(key) }
        composeRule.waitForIdle()
    }

    private companion object {
        // Narrow like the tabs: spatial search weighs center distance, so a full-width neighbour would win over the row.
        val NEIGHBOUR_WIDTH = 200.dp
        const val ABOVE_TAG = "above"
        const val BELOW_TAG = "below"
    }
}
