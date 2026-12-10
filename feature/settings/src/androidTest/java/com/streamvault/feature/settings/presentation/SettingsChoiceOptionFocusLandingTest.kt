package com.streamvault.feature.settings.presentation

import androidx.compose.foundation.layout.Column
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.streamvault.core.ui.theme.StreamVaultTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SettingsChoiceOptionFocusLandingTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun aChoiceDialogOpensOnTheSelectedOption() {
        composeRule.setContent {
            StreamVaultTheme {
                SettingsSingleChoiceDialog(title = "Speed", onDismiss = {}) {
                    SettingsChoiceOption(label = "0.5x", selected = false, onSelect = {})
                    SettingsChoiceOption(label = "1x", selected = true, onSelect = {})
                    SettingsChoiceOption(label = "2x", selected = false, onSelect = {})
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.onNode(hasText("1x") and hasClickAction()).assertIsFocused()
    }

    @Test
    fun aSelectedOptionOnAPageDoesNotTakeFocusOnEntry() {
        composeRule.setContent {
            StreamVaultTheme {
                Column {
                    SettingsChoiceOption(label = "1x", selected = true, onSelect = {})
                    SettingsChoiceOption(label = "2x", selected = false, onSelect = {})
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.onNode(hasText("1x") and hasClickAction()).assertIsNotFocused()
    }
}
