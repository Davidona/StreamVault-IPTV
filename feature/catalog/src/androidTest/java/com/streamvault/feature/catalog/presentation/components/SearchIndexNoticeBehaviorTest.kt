package com.streamvault.feature.catalog.presentation.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.focusable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import com.streamvault.core.ui.design.BrowseVisualStyle
import com.streamvault.core.ui.theme.StreamVaultTheme
import com.streamvault.domain.repository.SearchIndexPauseReason
import com.streamvault.domain.repository.SearchIndexProgress
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class SearchIndexNoticeBehaviorTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val progress = MutableStateFlow<SearchIndexProgress>(SearchIndexProgress.Ready)
    private val fieldFocus = FocusRequester()
    private var resultsCompositions = 0

    @Test
    fun dpadGoesFromTheFieldToTheResultsAndBackPastTheNotice() {
        progress.value = SearchIndexProgress.Running(42)
        setContent()

        composeRule.onNodeWithTag(FIELD).performKeyInput { pressKey(Key.DirectionDown) }
        composeRule.onNodeWithTag(RESULT).assertIsFocused()
        composeRule.onNodeWithTag(RESULT).performKeyInput { pressKey(Key.DirectionUp) }
        composeRule.onNodeWithTag(FIELD).assertIsFocused()
    }

    @Test
    fun focusStaysOnTheResultWhenTheNoticeAppearsUpdatesAndGoes() {
        setContent()
        composeRule.onNodeWithTag(FIELD).performKeyInput { pressKey(Key.DirectionDown) }
        composeRule.onNodeWithText(TITLE).assertDoesNotExist()

        states.forEach { (state, text) ->
            show(state)
            composeRule.onNodeWithText(text).assertIsDisplayed()
            composeRule.onNodeWithText(TITLE).assertIsDisplayed()
            composeRule.onNodeWithTag(RESULT).assertIsFocused()
        }

        show(SearchIndexProgress.Ready)
        composeRule.onNodeWithText(TITLE).assertDoesNotExist()
        composeRule.onNodeWithTag(RESULT).assertIsFocused()
    }

    @Test
    fun aNewPercentRecomposesOnlyTheNotice() {
        progress.value = SearchIndexProgress.Running(1)
        setContent()
        val before = resultsCompositions

        (2..20).forEach { show(SearchIndexProgress.Running(it)) }

        composeRule.onNodeWithText("20%").assertIsDisplayed()
        assertThat(resultsCompositions).isEqualTo(before)
    }

    /** The spoken text must not change with the percent, or a screen reader would speak at every step. */
    @Test
    fun onlyOneLiveRegionAndItStaysTheSameAtEveryPercentAndState() {
        progress.value = SearchIndexProgress.Running(42)
        setContent()
        val spoken = liveRegionText()
        assertThat(spoken).contains(TITLE)
        assertThat(spoken).doesNotContain("42")

        states.forEach { (state, _) ->
            show(state)
            assertThat(liveRegionText()).isEqualTo(spoken)
        }
    }

    private val states = listOf(
        SearchIndexProgress.Running(0) to "0%",
        SearchIndexProgress.Running(43) to "43%",
        SearchIndexProgress.Paused(43, SearchIndexPauseReason.PLAYBACK) to "Paused at 43% while a video is playing",
        SearchIndexProgress.Paused(43, SearchIndexPauseReason.PROVIDER_SYNC) to "Paused at 43% while your provider is syncing",
        SearchIndexProgress.Failed(43) to "Stopped at 43%. It will be retried automatically.",
    )

    private fun liveRegionText(): String {
        val live = composeRule.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.LiveRegion))
        live.assertCountEquals(1)
        return live.fetchSemanticsNodes().single().config[SemanticsProperties.ContentDescription].joinToString()
    }

    private fun show(state: SearchIndexProgress) {
        progress.value = state
        composeRule.waitForIdle()
    }

    private fun setContent() {
        composeRule.setContent {
            StreamVaultTheme {
                BrowseVisualStyle {
                    Column(Modifier.fillMaxWidth()) {
                        Box(Modifier.size(48.dp).testTag(FIELD).focusRequester(fieldFocus).focusable())
                        SearchIndexNotice(progress)
                        SideEffect { resultsCompositions++ }
                        Box(Modifier.size(48.dp).testTag(RESULT).focusable())
                    }
                }
            }
        }
        composeRule.runOnIdle { fieldFocus.requestFocus() }
    }

    private companion object {
        const val FIELD = "field"
        const val RESULT = "result"
        const val TITLE = "Improving search"
    }
}
