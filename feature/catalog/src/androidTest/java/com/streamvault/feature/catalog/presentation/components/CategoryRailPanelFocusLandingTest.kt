package com.streamvault.feature.catalog.presentation.components

import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.streamvault.core.ui.design.ActiveRowTarget
import com.streamvault.core.ui.design.BrowseVisualStyle
import com.streamvault.core.ui.theme.StreamVaultTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class CategoryRailPanelFocusLandingTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun leftFromTheGridLandsOnTheSelectedCategoryNotTheSearchField() {
        setContent(selectedIndex = 3)
        composeRule.onNodeWithTag(GRID_TAG).requestFocus()

        pressKey(Key.DirectionLeft)
        composeRule.onNodeWithTag(rowTag(3)).assertIsFocused()
    }

    private fun setContent(selectedIndex: Int) {
        composeRule.setContent {
            val selectedFocus = remember { FocusRequester() }
            val listState = rememberLazyListState()
            StreamVaultTheme {
                BrowseVisualStyle {
                    Row {
                        CategoryRailPanel(
                            title = "Categories",
                            searchValue = "",
                            onSearchValueChange = {},
                            searchPlaceholder = "Search",
                            modifier = Modifier.width(320.dp).height(700.dp),
                            listState = listState,
                            activeItem = ActiveRowTarget(selectedFocus, selectedIndex, listState)
                        ) {
                            items((0 until ROW_COUNT).toList(), key = { it }) { index ->
                                Box(
                                    Modifier
                                        .fillMaxWidth()
                                        .height(56.dp)
                                        .testTag(rowTag(index))
                                        .then(if (index == selectedIndex) Modifier.focusRequester(selectedFocus) else Modifier)
                                        .focusable()
                                )
                            }
                        }
                        Spacer(Modifier.width(24.dp))
                        Box(Modifier.size(200.dp, 100.dp).testTag(GRID_TAG).focusable())
                    }
                }
            }
        }
    }

    private fun rowTag(index: Int) = "row_$index"

    private fun pressKey(key: Key) {
        composeRule.onRoot().performKeyInput { pressKey(key) }
        composeRule.waitForIdle()
    }

    private companion object {
        const val ROW_COUNT = 6
        const val GRID_TAG = "grid"
    }
}
