package com.streamvault.feature.catalog.presentation.search

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.streamvault.core.ui.design.BrowseVisualStyle
import com.streamvault.core.ui.theme.StreamVaultTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Focus landing rule for the filters sheet: a group is entered on its active chip, Any only when nothing is picked. */
@OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class SearchFiltersSheetFocusLandingTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun opensOnThePickedYearChipNotOnAny() {
        setContent(initial = SearchFilters(decades = setOf(2020)))

        chip("2020-2029").assertIsFocused()
    }

    @Test
    fun opensOnAnyWhenNothingIsPicked() {
        setContent(initial = SearchFilters())

        anyChips()[0].assertIsFocused()
    }

    @Test
    fun downIntoGenreLandsOnThePickedGenre() {
        setContent(initial = SearchFilters(decades = setOf(2020), genres = setOf("Crime")))

        downOutOfYearGroup()
        chip("Crime").assertIsFocused()
    }

    @Test
    fun downIntoGenreLandsOnAnyWhenNoGenreIsPicked() {
        setContent(initial = SearchFilters(decades = setOf(2020)))

        downOutOfYearGroup()
        anyChips()[1].assertIsFocused()
    }

    @Test
    fun aPickedGenreMissingFromTheOptionsFallsBackToAny() {
        setContent(initial = SearchFilters(decades = setOf(2020), genres = setOf("Western")))

        downOutOfYearGroup()
        anyChips()[1].assertIsFocused()
    }

    private fun setContent(initial: SearchFilters) {
        composeRule.setContent {
            StreamVaultTheme {
                BrowseVisualStyle {
                    SearchFiltersSheet(
                        initial = initial,
                        options = SearchFilterOptions(
                            decades = listOf(2020, 2010),
                            genres = listOf("Drama", "Crime"),
                            hasRatings = true
                        ),
                        unrefined = SearchResultSet(),
                        onApply = { _, _ -> },
                        onDismiss = {}
                    )
                }
            }
        }
        composeRule.waitForIdle()
    }

    // The year group wraps to a second row inside the sheet, so leaving it takes two Down presses.
    private fun downOutOfYearGroup() {
        pressKey(chip("2020-2029"), Key.DirectionDown)
        pressKey(chip("2010-2019"), Key.DirectionDown)
    }

    private fun chip(label: String): SemanticsNodeInteraction =
        composeRule.onNode(hasText(label) and hasClickAction())

    private fun anyChips() = composeRule.onAllNodes(hasText("Any") and hasClickAction()).let { all ->
        List(GROUP_COUNT) { all[it] }
    }

    // The sheet lives in its own dialog window, so the key goes to the focused chip's owner, not the activity root.
    private fun pressKey(target: SemanticsNodeInteraction, key: Key) {
        target.performKeyInput { pressKey(key) }
        composeRule.waitForIdle()
    }

    private companion object {
        const val GROUP_COUNT = 3
    }
}
