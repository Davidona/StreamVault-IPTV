package com.streamvault.feature.catalog

import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.streamvault.core.ui.design.MoreContentFadeWidth
import com.streamvault.core.ui.theme.StreamVaultTheme
import com.streamvault.feature.catalog.presentation.components.CategoryRow
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * A focused card must not sit under the fade that tells the viewer a row continues (rule 27). The row's fade covers
 * [MoreContentFadeWidth] ending at the screen edge; Right through the row must keep every focused card left of it
 * while more cards remain. The last card has nothing behind it, so the row draws no fade there.
 */
@OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class CategoryRowFadeClearanceTest {

    @get:Rule
    val composeRule = createComposeRule()

    private var screenWidth: Dp = 0.dp

    @Test
    fun searchRailKeepsFocusedCardsClearOfTheEndFade() {
        // The search results pane: starts after the input pane, rail inset 0 so it lines up with the tabs.
        setRail(leftOffset = 264.dp, contentInset = 0.dp)
        assertFocusStaysClearOfFade()
    }

    @Test
    fun homeRowKeepsFocusedCardsClearOfTheEndFade() {
        setRail(leftOffset = 0.dp, contentInset = 20.dp)
        assertFocusStaysClearOfFade()
    }

    private fun setRail(leftOffset: Dp, contentInset: Dp) {
        composeRule.setContent {
            StreamVaultTheme {
                screenWidth = with(LocalDensity.current) { androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp.dp }
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
                    Spacer(Modifier.width(leftOffset))
                    Box(Modifier.weight(1f)) {
                        CategoryRow(
                            title = "Row",
                            items = (0 until CARD_COUNT).toList(),
                            keySelector = { it },
                            contentInset = contentInset
                        ) { index ->
                            Box(Modifier.size(width = 136.dp, height = 90.dp).testTag("card-$index").focusable())
                        }
                    }
                }
            }
        }
    }

    private fun assertFocusStaysClearOfFade() {
        composeRule.waitForIdle()
        card(0).requestFocus()
        composeRule.waitForIdle()
        val fadeStart = screenWidth - MoreContentFadeWidth
        for (index in 1 until CARD_COUNT - 1) {
            composeRule.onRoot().performKeyInput { pressKey(Key.DirectionRight) }
            composeRule.waitForIdle()
            val right = card(index).getBoundsInRoot().right
            assertTrue(
                "card $index right edge $right is under the fade starting at $fadeStart",
                right <= fadeStart + TOLERANCE
            )
        }
    }

    private fun card(index: Int) = composeRule.onNodeWithTag("card-$index")

    private companion object {
        const val CARD_COUNT = 12
        val TOLERANCE = 1.dp
    }
}
