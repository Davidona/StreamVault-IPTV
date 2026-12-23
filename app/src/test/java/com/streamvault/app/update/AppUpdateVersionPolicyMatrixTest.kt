package com.streamvault.app.update

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class AppUpdateVersionPolicyMatrixTest {
    private fun newer(
        remoteCode: Int?,
        remoteName: String,
        publishedAt: String? = null,
        currentCode: Int = 29,
        currentName: String = "1.2.7",
        buildTs: Long = 1_700_000_000_000L,
        channel: AppUpdateChannel = AppUpdateChannel.Stable
    ) = isRemoteVersionNewerForBuild(remoteCode, remoteName, publishedAt, currentCode, currentName, buildTs, channel)

    @Test
    fun `higher remote version code wins even with an equal name`() {
        assertThat(newer(remoteCode = 30, remoteName = "1.2.7")).isTrue()
        assertThat(newer(remoteCode = 29, remoteName = "1.2.7")).isFalse()
        assertThat(newer(remoteCode = 28, remoteName = "1.2.7")).isFalse()
    }

    @Test
    fun `without a version code the name decides`() {
        assertThat(newer(null, "1.2.8")).isTrue()
        assertThat(newer(null, "v1.3")).isTrue()
        assertThat(newer(null, "1.2.7")).isFalse()
        assertThat(newer(null, "1.2.6")).isFalse()
        assertThat(newer(null, "1.2.7.1")).isTrue()
    }

    @Test
    fun `a lower version code is not offered even with a higher name`() {
        assertThat(newer(remoteCode = 10, remoteName = "1.3.0")).isFalse()
        assertThat(newer(remoteCode = 28, remoteName = "1.2.10")).isFalse()
    }

    @Test
    fun `known codes decide alone`() {
        assertThat(newer(remoteCode = 30, remoteName = "1.2.0")).isTrue()
        assertThat(newer(remoteCode = 29, remoteName = "1.9.9")).isFalse()
    }

    @Test
    fun `absent code compares names numerically`() {
        assertThat(newer(null, "1.2.10", currentName = "1.2.9")).isTrue()
        assertThat(newer(null, "1.2.9", currentName = "1.2.10")).isFalse()
    }

    @Test
    fun `release from the other channel is never offered`() {
        assertThat(newer(99, "1.9.0-beta.1", channel = AppUpdateChannel.Stable)).isFalse()
        assertThat(newer(99, "1.9.0", currentName = "1.2.7-beta.1", channel = AppUpdateChannel.Beta)).isFalse()
    }

    @Test
    fun `beta same base version is newer only when published after this build`() {
        val build = 1_700_000_000_000L
        val after = "2023-11-14T22:14:00Z"
        val before = "2023-11-14T22:13:00Z"
        assertThat(
            newer(null, "1.2.7-beta.2", after, currentName = "1.2.7-beta.1", buildTs = build, channel = AppUpdateChannel.Beta)
        ).isTrue()
        assertThat(
            newer(null, "1.2.7-beta.2", before, currentName = "1.2.7-beta.1", buildTs = build, channel = AppUpdateChannel.Beta)
        ).isFalse()
    }

    @Test
    fun `beta does not offer its own release published after it was built`() {
        assertThat(newerBeta("1.2.7-beta.000123.01", current = "000123.01")).isFalse()
    }

    @Test
    fun `beta sees a later run or attempt of the same version`() {
        assertThat(newerBeta("1.2.7-beta.000124.01", current = "000123.01")).isTrue()
        assertThat(newerBeta("1.2.7-beta.000123.02", current = "000123.01")).isTrue()
        assertThat(newerBeta("1.2.7-beta.1000000.01", current = "999999.01")).isTrue()
    }

    @Test
    fun `beta ignores an earlier beta even if published later`() {
        assertThat(newerBeta("1.2.7-beta.000122.03", current = "000123.01")).isFalse()
    }

    @Test
    fun `beta with a sequence still follows the base version first`() {
        assertThat(newerBeta("1.2.8-beta.000001.01", current = "000123.01")).isTrue()
        assertThat(newerBeta("1.2.6-beta.000999.01", current = "000123.01")).isFalse()
    }

    @Test
    fun `beta without a sequence in the build falls back to publish time`() {
        assertThat(newerBeta("1.2.7-beta.000123.01", current = "")).isTrue()
        assertThat(newerBeta("1.2.7-beta.000123.01", current = "", publishedAt = "2023-11-14T22:13:00Z")).isFalse()
    }

    private fun newerBeta(
        remoteName: String,
        current: String,
        publishedAt: String = "2023-11-14T22:23:00Z"
    ) = isRemoteVersionNewerForBuild(
        remoteVersionCode = null,
        remoteVersionName = remoteName,
        remotePublishedAt = publishedAt,
        currentVersionCode = 29,
        currentVersionName = "1.2.7-beta",
        currentBuildTimestampUtc = 1_700_000_000_000L,
        currentChannel = AppUpdateChannel.Beta,
        currentBetaSequence = current
    )

    @Test
    fun `beta with missing or unparseable publish time is not newer`() {
        assertThat(
            newer(null, "1.2.7-beta.2", null, currentName = "1.2.7-beta.1", channel = AppUpdateChannel.Beta)
        ).isFalse()
        assertThat(
            newer(null, "1.2.7-beta.2", "yesterday", currentName = "1.2.7-beta.1", channel = AppUpdateChannel.Beta)
        ).isFalse()
        assertThat(
            newer(null, "1.2.7-beta.2", "   ", currentName = "1.2.7-beta.1", channel = AppUpdateChannel.Beta)
        ).isFalse()
    }

    @Test
    fun `stable same base version ignores publish time`() {
        assertThat(newer(null, "1.2.7", "2099-01-01T00:00:00Z")).isFalse()
    }

    @Test
    fun `version name comparison pads missing parts and strips the v prefix`() {
        assertThat(compareVersionNamesStatic("v1.2", "1.2.0")).isEqualTo(0)
        assertThat(compareVersionNamesStatic("1.10", "1.9")).isGreaterThan(0)
        assertThat(compareVersionNamesStatic("1.2.7", "1.2.8")).isLessThan(0)
        assertThat(compareVersionNamesStatic("1.x", "1.0")).isEqualTo(0)
        assertThat(compareVersionNamesStatic("1.2.6", "1.2.7-debug")).isLessThan(0)
        assertThat(compareVersionNamesStatic("1.2.7-debug", "1.2.7")).isEqualTo(0)
    }

    @Test
    fun `stale apk detection at the same version code boundary`() {
        // modified exactly at install time counts as the just installed APK
        assertThat(isDownloadedApkStale(29L, 1_000L, 29L, 1_000L)).isTrue()
        assertThat(isDownloadedApkStale(29L, 1_001L, 29L, 1_000L)).isFalse()
        assertThat(isDownloadedApkStale(0L, 9_999L, 29L, 1_000L)).isTrue()
    }

    @Test
    fun `action state matrix`() {
        val url = "https://example.com/a.apk"
        fun state(status: AppUpdateDownloadStatus, version: String? = "1.2.8", perm: Boolean = false) =
            AppUpdateDownloadState(status = status, versionName = version, installPermissionRequired = perm)

        assertThat(latestAppUpdateAction(null, url, true, state(AppUpdateDownloadStatus.Downloaded)))
            .isEqualTo(AppUpdateActionState.None)
        assertThat(latestAppUpdateAction("  ", url, true, state(AppUpdateDownloadStatus.Downloaded)))
            .isEqualTo(AppUpdateActionState.None)
        assertThat(latestAppUpdateAction("1.2.8", url, true, state(AppUpdateDownloadStatus.Downloaded, perm = true)))
            .isEqualTo(AppUpdateActionState.InstallPermissionRequired)
        assertThat(latestAppUpdateAction("1.2.8", url, true, state(AppUpdateDownloadStatus.Downloading)))
            .isEqualTo(AppUpdateActionState.Downloading)
        assertThat(latestAppUpdateAction("1.2.8", url, true, state(AppUpdateDownloadStatus.Downloaded, version = "1.2.6")))
            .isEqualTo(AppUpdateActionState.DownloadLatest)
        assertThat(latestAppUpdateAction("1.2.8", null, true, AppUpdateDownloadState()))
            .isEqualTo(AppUpdateActionState.None)
        assertThat(latestAppUpdateAction("1.2.7", url, false, state(AppUpdateDownloadStatus.Downloaded, "1.2.7", perm = true)))
            .isEqualTo(AppUpdateActionState.None)
    }

    @Test
    fun `latest downloaded needs matching version and downloaded status`() {
        assertThat(
            isLatestAppUpdateDownloaded("1.2.8", AppUpdateDownloadState(AppUpdateDownloadStatus.Downloaded, "1.2.8"))
        ).isTrue()
        assertThat(
            isLatestAppUpdateDownloaded("1.2.8", AppUpdateDownloadState(AppUpdateDownloadStatus.Downloading, "1.2.8"))
        ).isFalse()
        assertThat(
            isLatestAppUpdateDownloaded(null, AppUpdateDownloadState(AppUpdateDownloadStatus.Downloaded, null))
        ).isFalse()
    }
}
