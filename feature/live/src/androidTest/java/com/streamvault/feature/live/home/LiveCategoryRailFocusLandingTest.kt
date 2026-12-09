package com.streamvault.feature.live.home

import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.SemanticsNodeInteraction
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
import com.streamvault.core.ui.design.enterOnItem
import com.streamvault.domain.model.Category
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The Live categories rail is wired inside LiveHomeScreen, which is too large to mount here. This test builds the same
 * modifier chain (`enterOnItem` before `focusGroup` on the sidebar column) around the real
 * [LiveCategoryListHost], so it covers the landing behavior but not the screen's own wiring of the selected id.
 */
@OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class LiveCategoryRailFocusLandingTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun leftFromChannelsLandsOnTheSelectedCategory() {
        setContent(selectedId = 3L)
        composeRule.onNodeWithTag(CHANNEL_TAG).requestFocus()

        pressKey(Key.DirectionLeft)
        category(3).assertIsFocused()
    }

    @Test
    fun upFromTheFirstCategoryStillReachesTheHeader() {
        setContent(selectedId = 1L)
        category(1).requestFocus()

        pressKey(Key.DirectionUp)
        composeRule.onNodeWithTag(HEADER_TAG).assertIsFocused()
    }

    @Test
    fun withNothingSelectedEntryRestoresTheLastFocusedCategory() {
        setContent(selectedId = null)
        category(4).requestFocus()
        pressKey(Key.DirectionRight)
        composeRule.onNodeWithTag(CHANNEL_TAG).assertIsFocused()

        pressKey(Key.DirectionLeft)
        category(4).assertIsFocused()
    }

    private fun setContent(selectedId: Long?) {
        composeRule.setContent {
            val categories = remember { List(CATEGORY_COUNT) { Category(id = it + 1L, name = "Category ${it + 1}") } }
            val requesters = remember { mutableMapOf<Long, FocusRequester>() }
            val listState = rememberLazyListState()
            var lastFocusedId by remember { mutableStateOf<Long?>(null) }
            val entryTarget = remember(selectedId) {
                {
                    val id = selectedId ?: lastFocusedId
                    id?.let { ActiveRowTarget(requesters.getOrPut(it) { FocusRequester() }, categories.indexOfFirst { c -> c.id == it }, listState) }
                }
            }
            Row {
                Column(
                    Modifier
                        .width(300.dp)
                        .height(600.dp)
                        .enterOnItem(entryTarget)
                        .focusGroup()
                ) {
                    Box(Modifier.fillMaxWidth().height(60.dp).testTag(HEADER_TAG).focusable())
                    LiveCategoryListHost(
                        categories = categories,
                        categoryFocusRequesters = requesters,
                        state = listState,
                        itemContent = { category, requester ->
                            Box(
                                Modifier
                                    .fillMaxWidth()
                                    .height(60.dp)
                                    .testTag(categoryTag(category.id))
                                    .focusRequester(requester)
                                    .onFocusChanged { if (it.isFocused) lastFocusedId = category.id }
                                    .focusable()
                            )
                        }
                    )
                }
                Spacer(Modifier.width(24.dp))
                Box(Modifier.size(200.dp, 100.dp).testTag(CHANNEL_TAG).focusable())
            }
        }
    }

    private fun category(id: Long): SemanticsNodeInteraction = composeRule.onNodeWithTag(categoryTag(id))

    private fun pressKey(key: Key) {
        composeRule.onRoot().performKeyInput { pressKey(key) }
        composeRule.waitForIdle()
    }

    private fun categoryTag(id: Long) = "category_$id"

    private companion object {
        const val CATEGORY_COUNT = 6
        const val HEADER_TAG = "header"
        const val CHANNEL_TAG = "channel"
    }
}
