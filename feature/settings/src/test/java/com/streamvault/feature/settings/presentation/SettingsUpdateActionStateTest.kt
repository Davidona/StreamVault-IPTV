package com.streamvault.feature.settings.presentation

import com.google.common.truth.Truth.assertThat
import com.streamvault.feature.settings.api.SettingsUpdateActionState
import com.streamvault.feature.settings.api.SettingsUpdateDownloadState
import com.streamvault.feature.settings.api.SettingsUpdateDownloadStatus
import com.streamvault.feature.settings.api.latestSettingsUpdateAction
import org.junit.Test

class SettingsUpdateActionStateTest {
    @Test
    fun `downloaded apk of the running version does not offer install`() {
        val downloaded = SettingsUpdateDownloadState(
            status = SettingsUpdateDownloadStatus.DOWNLOADED,
            versionName = "1.2.7",
        )

        assertThat(
            latestSettingsUpdateAction("1.2.7", "https://example.com/a.apk", isUpdateAvailable = false, downloaded),
        ).isEqualTo(SettingsUpdateActionState.NONE)
        assertThat(
            latestSettingsUpdateAction("1.2.7", "https://example.com/a.apk", isUpdateAvailable = true, downloaded),
        ).isEqualTo(SettingsUpdateActionState.INSTALL_LATEST)
    }
}
