package com.streamvault.core.ui.components

import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.streamvault.core.ui.design.FocusSafeLazyColumn
import com.streamvault.core.ui.device.isTelevisionDevice
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class TvOutlinedTextFieldNavigationTest {
    @get:Rule val rule = createComposeRule()

    @Before fun onlyOnTelevision() {
        assumeTrue(InstrumentationRegistry.getInstrumentation().targetContext.isTelevisionDevice())
    }

    @Test fun downLeavesEditingForTheFirstRowOfAListBelow() {
        rule.setContent {
            FocusSafeLazyColumn {
                item { EditedField(singleLine = true) }
                item {
                    FocusSafeLazyColumn(Modifier.heightIn(max = 200.dp)) {
                        items(3) { Box(Modifier.size(80.dp).testTag("row$it").focusable()) }
                    }
                }
            }
        }
        press(Key.DirectionDown)
        rule.onNodeWithTag("row0").assertIsFocused()
    }

    @Test fun upLeavesEditingForTheControlAbove() {
        rule.setContent {
            Column {
                Box(Modifier.size(80.dp).testTag("above").focusable())
                EditedField(singleLine = true)
            }
        }
        press(Key.DirectionUp)
        rule.onNodeWithTag("above").assertIsFocused()
    }

    @Test fun downStaysInTheFieldWhenNothingIsBelow() {
        rule.setContent { EditedField(singleLine = true) }
        press(Key.DirectionDown)
        input().assertIsFocused()
    }

    @Test fun downKeepsMovingTheCaretInAFieldWithSeveralLines() {
        rule.setContent {
            Column {
                EditedField(singleLine = false)
                Box(Modifier.size(80.dp).testTag("below").focusable())
            }
        }
        press(Key.DirectionDown)
        input().assertIsFocused()
    }

    @Composable
    private fun EditedField(singleLine: Boolean) {
        var text by remember { mutableStateOf(if (singleLine) "news" else "first\nsecond\nthird") }
        TvOutlinedTextField(
            value = text,
            onValueChange = { text = it },
            singleLine = singleLine,
            autoActivate = true,
            colors = { tvOutlinedFieldColors(it) },
        )
    }

    private fun input() = rule.onNode(hasSetTextAction(), useUnmergedTree = true)

    private fun press(key: Key) {
        rule.waitForIdle()
        input().assertIsFocused()
        rule.onRoot().performKeyInput { pressKey(key) }
        rule.waitForIdle()
    }
}
