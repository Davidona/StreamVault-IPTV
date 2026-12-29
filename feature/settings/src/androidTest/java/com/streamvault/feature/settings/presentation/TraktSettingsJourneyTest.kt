package com.streamvault.feature.settings.presentation

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.truth.Truth.assertThat
import com.streamvault.core.ui.design.AppColors
import com.streamvault.core.ui.theme.StreamVaultTheme
import com.streamvault.domain.trakt.TraktAccount
import com.streamvault.domain.trakt.TraktAccountState
import com.streamvault.domain.trakt.TraktFavoriteImportResult
import com.streamvault.domain.trakt.TraktFavoriteImporter
import com.streamvault.domain.trakt.TraktFeaturePreferences
import com.streamvault.domain.trakt.TraktHistorySync
import com.streamvault.domain.trakt.TraktHistorySyncResult
import com.streamvault.feature.settings.R
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Rule
import org.junit.Test

/** The Trakt page of a connected account, without Trakt. */
@OptIn(ExperimentalTestApi::class)
class TraktSettingsJourneyTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private class Account : TraktAccount {
        override val state = MutableStateFlow(TraktAccountState(configured = true, connected = true, username = "viewer"))
        override suspend fun load() = Unit
        override suspend fun beginSignIn() = error("Not used")
        override suspend fun completeSignIn(callback: String) = Unit
        override suspend fun cancelSignIn() = Unit
        override suspend fun disconnect() = Unit
        override suspend fun refreshProfile() = Unit
    }

    private class Preferences : TraktFeaturePreferences {
        override val scrobblingEnabled = MutableStateFlow(true)
        override val historySyncEnabled = MutableStateFlow(true)
        override val removeUnmarkedEnabled = MutableStateFlow(false)
        override suspend fun setScrobblingEnabled(enabled: Boolean) { scrobblingEnabled.value = enabled }
        override suspend fun setHistorySyncEnabled(enabled: Boolean) { historySyncEnabled.value = enabled }
        override suspend fun setRemoveUnmarkedEnabled(enabled: Boolean) { removeUnmarkedEnabled.value = enabled }
    }

    @Test
    fun deletingPlaysOnTraktIsOffUntilChosenAndNeedsHistorySync() {
        val preferences = Preferences()
        val model = TraktSettingsViewModel(
            Account(),
            object : TraktHistorySync { override suspend fun sync() = TraktHistorySyncResult.Success(0, 0, 0, 0) },
            preferences,
            object : TraktFavoriteImporter { override suspend fun importToLocal() = TraktFavoriteImportResult.Success(0, 0, 0, 0) }
        )
        var theme by mutableStateOf("classic_blue")
        rule.setContent {
            StreamVaultTheme(theme) {
                Column(
                    Modifier.fillMaxSize().background(AppColors.Canvas).padding(24.dp).verticalScroll(rememberScrollState())
                ) { TraktSettingsSection(viewModel = model, customLists = {}) }
            }
        }
        fun switch() = rule.onNode(hasText(rule.activity.getString(R.string.trakt_remove_unmarked_setting)))

        for (id in listOf("light", "amoled_black", "classic_blue")) {
            rule.runOnIdle { theme = id }
            switch().performScrollTo().performSemanticsAction(SemanticsActions.RequestFocus)
            switch().assertIsFocused()
            rule.waitForIdle()
            savePicture(id)
        }
        assertThat(preferences.removeUnmarkedEnabled.value).isFalse()
        switch().performKeyInput { pressKey(Key.Enter) }
        rule.waitUntil { preferences.removeUnmarkedEnabled.value }

        rule.runOnIdle { preferences.historySyncEnabled.value = false }
        switch().assertIsNotEnabled()
        rule.runOnIdle { preferences.historySyncEnabled.value = true }
        switch().assertIsEnabled()
    }

    private fun savePicture(name: String) {
        val directory = File(rule.activity.getExternalFilesDir(null), "trakt-visuals").apply { mkdirs() }
        InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()?.let { picture ->
            File(directory, "$name.png").outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
    }
}
