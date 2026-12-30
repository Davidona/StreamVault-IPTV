package com.streamvault.feature.live.home

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.unit.LayoutDirection
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.Category
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The arrow toward the channels opens them: Right, or Left in right-to-left languages. */
@OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class CategoryItemSideKeysTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun leftToRight() {
        assertThat(pressLeftThenRight(LayoutDirection.Ltr)).containsExactly("search", "channels").inOrder()
    }

    @Test
    fun rightToLeft() {
        assertThat(pressLeftThenRight(LayoutDirection.Rtl)).containsExactly("channels", "search").inOrder()
    }

    private fun pressLeftThenRight(direction: LayoutDirection): List<String> {
        val calls = mutableListOf<String>()
        val requester = FocusRequester()
        composeRule.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides direction) {
                CategoryItem(
                    category = remember { Category(id = 1L, name = "News") },
                    isSelected = false,
                    focusRequester = requester,
                    onClick = {},
                    onJumpToSearch = { calls += "search"; true },
                    onJumpToContent = { calls += "channels"; true },
                    onFocused = {},
                )
            }
        }
        composeRule.runOnIdle { requester.requestFocus() }
        listOf(Key.DirectionLeft, Key.DirectionRight).forEach { key ->
            composeRule.onRoot().performKeyInput { pressKey(key) }
            composeRule.waitForIdle()
        }
        return calls
    }
}
