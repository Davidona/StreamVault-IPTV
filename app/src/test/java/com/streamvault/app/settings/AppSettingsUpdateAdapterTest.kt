package com.streamvault.app.settings

import android.content.Context
import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.Result
import com.streamvault.feature.settings.R
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever

class AppSettingsUpdateAdapterTest {
    @Test
    fun legacyPreferencesCannotTriggerAnExternalUpdate() = runTest {
        val context = mock<Context>()
        whenever(context.getString(R.string.settings_updates_subtitle)).thenReturn("Google Play")
        val adapter = AppSettingsUpdateAdapter(context)
        assertThat(adapter.shouldAutoCheckForUpdates(null, null)).isFalse()
        assertThat(adapter.isRemoteVersionNewer(Int.MAX_VALUE, "999.0.0", null)).isFalse()
        assertThat(adapter.fetchLatestRelease()).isInstanceOf(Result.Error::class.java)
        assertThat(adapter.installDownloadedUpdate(null)).isInstanceOf(Result.Error::class.java)
        assertThat(adapter.downloadState.value.installPermissionRequired).isFalse()
    }
}
