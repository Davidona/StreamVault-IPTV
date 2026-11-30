package com.streamvault.feature.settings.presentation

import com.google.common.truth.Truth.assertThat
import com.streamvault.feature.settings.api.SettingsUpdateActionState
import com.streamvault.feature.settings.api.SettingsUpdateDownloadState
import com.streamvault.feature.settings.api.SettingsUpdateDownloadStatus
import com.streamvault.feature.settings.api.latestSettingsUpdateAction
import org.junit.Test

class SettingsUpdateActionMatrixTest {
    private val url = "https://example.com/app.apk"

    private fun state(
        status: SettingsUpdateDownloadStatus,
        version: String? = "1.2.8",
        permission: Boolean = false
    ) = SettingsUpdateDownloadState(status = status, versionName = version, installPermissionRequired = permission)

    @Test
    fun `blank or null latest version offers nothing`() {
        val downloaded = state(SettingsUpdateDownloadStatus.DOWNLOADED)
        assertThat(latestSettingsUpdateAction(null, url, true, downloaded)).isEqualTo(SettingsUpdateActionState.NONE)
        assertThat(latestSettingsUpdateAction("", url, true, downloaded)).isEqualTo(SettingsUpdateActionState.NONE)
        assertThat(latestSettingsUpdateAction("  ", url, true, downloaded)).isEqualTo(SettingsUpdateActionState.NONE)
    }

    @Test
    fun `downloaded newer apk offers install or permission`() {
        assertThat(
            latestSettingsUpdateAction("1.2.8", url, true, state(SettingsUpdateDownloadStatus.DOWNLOADED))
        ).isEqualTo(SettingsUpdateActionState.INSTALL_LATEST)
        assertThat(
            latestSettingsUpdateAction("1.2.8", url, true, state(SettingsUpdateDownloadStatus.DOWNLOADED, permission = true))
        ).isEqualTo(SettingsUpdateActionState.INSTALL_PERMISSION_REQUIRED)
    }

    @Test
    fun `stale downloaded apk of the running version never asks for permission or install`() {
        val stale = state(SettingsUpdateDownloadStatus.DOWNLOADED, version = "1.2.7", permission = true)

        assertThat(latestSettingsUpdateAction("1.2.7", url, false, stale))
            .isEqualTo(SettingsUpdateActionState.NONE)
    }

    @Test
    fun `downloaded apk of a different version than latest is not installable`() {
        val old = state(SettingsUpdateDownloadStatus.DOWNLOADED, version = "1.2.6")

        assertThat(latestSettingsUpdateAction("1.2.8", url, true, old))
            .isEqualTo(SettingsUpdateActionState.DOWNLOAD_LATEST)
    }

    @Test
    fun `download in progress for the latest version is reported`() {
        assertThat(
            latestSettingsUpdateAction("1.2.8", url, true, state(SettingsUpdateDownloadStatus.DOWNLOADING))
        ).isEqualTo(SettingsUpdateActionState.DOWNLOADING)
        assertThat(
            latestSettingsUpdateAction("1.2.8", url, true, state(SettingsUpdateDownloadStatus.DOWNLOADING, version = "1.2.6"))
        ).isEqualTo(SettingsUpdateActionState.DOWNLOAD_LATEST)
    }

    @Test
    fun `update available without a download url cannot be downloaded`() {
        val idle = SettingsUpdateDownloadState()

        assertThat(latestSettingsUpdateAction("1.2.8", null, true, idle)).isEqualTo(SettingsUpdateActionState.NONE)
        assertThat(latestSettingsUpdateAction("1.2.8", " ", true, idle)).isEqualTo(SettingsUpdateActionState.NONE)
        assertThat(latestSettingsUpdateAction("1.2.8", url, true, idle)).isEqualTo(SettingsUpdateActionState.DOWNLOAD_LATEST)
    }

    @Test
    fun `failed download offers a fresh download and no update offers nothing`() {
        assertThat(
            latestSettingsUpdateAction("1.2.8", url, true, state(SettingsUpdateDownloadStatus.FAILED))
        ).isEqualTo(SettingsUpdateActionState.DOWNLOAD_LATEST)
        assertThat(
            latestSettingsUpdateAction("1.2.7", url, false, SettingsUpdateDownloadState())
        ).isEqualTo(SettingsUpdateActionState.NONE)
    }
}
