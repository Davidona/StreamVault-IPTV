package com.streamvault.feature.catalog

import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.streamvault.core.ui.theme.StreamVaultTheme
import com.streamvault.feature.catalog.presentation.components.CategoryRow
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class CategoryRowFocusTest {

    @get:Rule
    val composeRule = createComposeRule()

    private var seeAllCount = 0
    private var pinToggleCount = 0

    @Test
    fun upFromAnyPosterGoesStraightToTheRowAbove() {
        setRow(withActions = true)
        focusPoster(2)
        pressKey(Key.DirectionUp)
        composeRule.onNodeWithTag(ABOVE_TAG).assertIsFocused()

        focusPoster(0)
        pressKey(Key.DirectionUp)
        composeRule.onNodeWithTag(ABOVE_TAG).assertIsFocused()
    }

    @Test
    fun rightFromTheLastPosterReachesSeeAllThenPin() {
        setRow(withActions = true)
        focusPoster(POSTER_COUNT - 1)
        poster(POSTER_COUNT - 1).assertIsFocused()

        pressKey(Key.DirectionRight)
        seeAll().assertIsFocused()
        pressKey(Key.DirectionRight)
        pin(R.string.category_pin).assertIsFocused()
    }

    @Test
    fun enterOnSeeAllOpensTheFullList() {
        setRow(withActions = true)
        focusPoster(POSTER_COUNT - 1)
        pressKey(Key.DirectionRight)

        pressKey(Key.Enter)
        assertEquals(1, seeAllCount)
        assertEquals(0, pinToggleCount)
    }

    @Test
    fun enterOnPinTogglesAndFocusStaysOnIt() {
        setRow(withActions = true)
        focusPoster(POSTER_COUNT - 1)
        pressKey(Key.DirectionRight)
        pressKey(Key.DirectionRight)

        pressKey(Key.Enter)
        assertEquals(1, pinToggleCount)
        assertEquals(0, seeAllCount)
        pin(R.string.category_unpin).assertIsFocused()
        composeRule.onNode(hasContentDescription(string(R.string.category_pinned))).assertExists()
    }

    @Test
    fun rowWithoutPinEndsWithSeeAllOnly() {
        setRow(withActions = true, pinnable = false)
        focusPoster(POSTER_COUNT - 1)

        pressKey(Key.DirectionRight)
        seeAll().assertIsFocused()
        pressKey(Key.DirectionRight)
        seeAll().assertIsFocused()
        composeRule.onNode(hasText(string(R.string.category_pin))).assertDoesNotExist()
    }

    @Test
    fun menuKeyOnAnyPosterOpensTheFullList() {
        setRow(withActions = true)
        focusPoster(2)

        pressKey(Key.Menu)
        assertEquals(1, seeAllCount)
        poster(2).assertIsFocused()
    }

    @Test
    fun rowWithoutActionsGoesStraightToTheRowAbove() {
        setRow(withActions = false)
        focusPoster(0)

        pressKey(Key.DirectionUp)
        composeRule.onNodeWithTag(ABOVE_TAG).assertIsFocused()
    }

    private fun setRow(withActions: Boolean, pinnable: Boolean = true) {
        composeRule.setContent {
            StreamVaultTheme {
                var pinned by remember { mutableStateOf(false) }
                Column {
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .height(80.dp)
                            .testTag(ABOVE_TAG)
                            .focusable()
                    )
                    CategoryRow(
                        title = "Row",
                        items = (0 until POSTER_COUNT).toList(),
                        onSeeAll = if (withActions) ({ seeAllCount++ }) else null,
                        onPinToggle = if (withActions && pinnable) ({ pinned = !pinned; pinToggleCount++ }) else null,
                        isPinned = pinned,
                        keySelector = { it }
                    ) { index ->
                        Box(
                            Modifier
                                .size(width = 160.dp, height = 90.dp)
                                .testTag("poster-$index")
                                .focusable()
                        )
                    }
                }
            }
        }
    }

    // requestFocus on a later poster does not stick on tcl_sim (the row is entered through focusRestorer), so enter at the
    // first poster, as the D-pad does, then walk Right to the wanted one. Focus requested before the lazy row has settled
    // is dropped, so wait for idle first.
    private fun focusPoster(index: Int) {
        composeRule.waitForIdle()
        poster(0).requestFocus()
        composeRule.waitForIdle()
        repeat(index) { pressKey(Key.DirectionRight) }
    }

    private fun poster(index: Int) = composeRule.onNodeWithTag("poster-$index")

    private fun seeAll(): SemanticsNodeInteraction =
        composeRule.onNode(hasText(string(R.string.category_see_all)) and hasClickAction())

    private fun pin(label: Int): SemanticsNodeInteraction =
        composeRule.onNode(hasText(string(label)) and hasClickAction())

    private fun string(id: Int) = InstrumentationRegistry.getInstrumentation().targetContext.getString(id)

    private fun pressKey(key: Key) {
        composeRule.onRoot().performKeyInput { pressKey(key) }
        composeRule.waitForIdle()
    }

    private companion object {
        const val ABOVE_TAG = "above"
        // Few enough that the whole row, including the end card, is composed on screen without scrolling.
        const val POSTER_COUNT = 4
    }
}
