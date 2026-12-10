package com.streamvault.feature.catalog.presentation.components

import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import com.streamvault.core.ui.design.BrowseVisualStyle
import com.streamvault.core.ui.theme.StreamVaultTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class VodFilterRowFocusLandingTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun downFromAboveLandsOnTheSelectedSortChip() {
        setContent(selectedSortKey = "rating")
        composeRule.onNodeWithTag(ABOVE_TAG).requestFocus()

        pressKey(Key.DirectionDown)
        chip("Rating").assertIsFocused()
    }

    // The row-level entry goes to the selected sort chip even when another control was focused last (user ruling).
    @Test
    fun reenteringTheRowLandsOnTheSelectedSortChipNotTheLastFocusedControl() {
        setContent(selectedSortKey = "rating")
        chip("Favorites").requestFocus()
        pressKey(Key.DirectionDown)
        composeRule.onNodeWithTag(BELOW_TAG).assertIsFocused()

        pressKey(Key.DirectionUp)
        chip("Rating").assertIsFocused()
    }

    @Test
    fun withNoSortSelectedEntryRestoresTheLastFocusedControl() {
        setContent(selectedSortKey = "none")
        chip("Favorites").requestFocus()
        pressKey(Key.DirectionDown)
        composeRule.onNodeWithTag(BELOW_TAG).assertIsFocused()

        pressKey(Key.DirectionUp)
        chip("Favorites").assertIsFocused()
    }

    private fun setContent(selectedSortKey: String) {
        composeRule.setContent {
            StreamVaultTheme {
                BrowseVisualStyle {
                    Column {
                        Box(Modifier.fillMaxWidth().height(60.dp).testTag(ABOVE_TAG).focusable())
                        Spacer(Modifier.height(24.dp))
                        VodFilterRow(
                            leadingActions = listOf(VodActionChip(key = "favorites", label = "Favorites", onClick = {})),
                            sortLabel = "Sort",
                            sortOptions = listOf(
                                SelectionChip("newest", "Newest"),
                                SelectionChip("rating", "Rating"),
                                SelectionChip("az", "A-Z")
                            ),
                            selectedSortKey = selectedSortKey,
                            onSortSelected = {},
                            categoryLabel = "Category",
                            categoryName = "All",
                            onCategoryClick = {},
                            moreLabel = "More",
                            moreValue = "None",
                            onMoreClick = {},
                            trailingActions = emptyList()
                        )
                        Spacer(Modifier.height(24.dp))
                        Box(Modifier.fillMaxWidth().height(60.dp).testTag(BELOW_TAG).focusable())
                    }
                }
            }
        }
    }

    private fun chip(label: String): SemanticsNodeInteraction =
        composeRule.onNode(hasText(label) and hasClickAction())

    private fun pressKey(key: Key) {
        composeRule.onRoot().performKeyInput { pressKey(key) }
        composeRule.waitForIdle()
    }

    private companion object {
        const val ABOVE_TAG = "above"
        const val BELOW_TAG = "below"
    }
}
