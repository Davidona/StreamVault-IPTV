package com.streamvault.core.ui.platform

import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.lifecycle.SavedStateHandle
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class OneTimeArgumentTest {
    @get:Rule val rule = createComposeRule()

    @Test fun argumentIsActedOnOncePerNavigation() {
        val handle = SavedStateHandle()
        var shown by mutableStateOf(true)
        val actedOn = mutableListOf<String>()
        rule.setContent {
            if (shown) {
                val query = handle.oneTimeArgument("news")
                LaunchedEffect(query) { if (query != null) actedOn += query }
            }
        }
        rule.waitForIdle()
        assertEquals(listOf("news"), actedOn)

        // Leaving the screen and coming back.
        shown = false
        rule.waitForIdle()
        shown = true
        rule.waitForIdle()
        assertEquals(listOf("news"), actedOn)

        // A new navigation with the same argument, onto the screen already shown.
        rule.runOnIdle { handle.offerNavigationArgumentAgain() }
        rule.waitForIdle()
        assertEquals(listOf("news", "news"), actedOn)
    }
}
