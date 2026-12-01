package com.streamvault.app.update

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class AppUpdateVersionPolicyTest {

    @Test
    fun `downloaded apk of the running version is not offered for install`() {
        val downloaded = AppUpdateDownloadState(
            status = AppUpdateDownloadStatus.Downloaded,
            versionName = "1.2.7"
        )

        assertThat(
            latestAppUpdateAction("1.2.7", "https://example.com/a.apk", isUpdateAvailable = false, downloaded)
        ).isEqualTo(AppUpdateActionState.None)
        assertThat(
            latestAppUpdateAction("1.2.7", "https://example.com/a.apk", isUpdateAvailable = true, downloaded)
        ).isEqualTo(AppUpdateActionState.InstallLatest)
    }

    @Test
    fun `downloaded apk is stale when older or already installed`() {
        assertThat(isDownloadedApkStale(28L, 5_000L, currentVersionCode = 29L, currentInstalledAtMs = 1_000L)).isTrue()
        assertThat(isDownloadedApkStale(29L, 900L, currentVersionCode = 29L, currentInstalledAtMs = 1_000L)).isTrue()
        assertThat(isDownloadedApkStale(29L, 1_100L, currentVersionCode = 29L, currentInstalledAtMs = 1_000L)).isFalse()
        assertThat(isDownloadedApkStale(30L, 900L, currentVersionCode = 29L, currentInstalledAtMs = 1_000L)).isFalse()
        assertThat(isDownloadedApkStale(null, 900L, currentVersionCode = 29L, currentInstalledAtMs = 1_000L)).isFalse()
    }
}
