package com.streamvault.app.settings

import android.content.Context
import com.streamvault.domain.model.Result
import com.streamvault.feature.settings.R
import com.streamvault.feature.settings.api.*
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import javax.inject.Inject
import javax.inject.Singleton

/** Google Play owns updates. Legacy download actions cannot fetch or install APKs. */
@Singleton
class AppSettingsUpdateAdapter @Inject constructor(
    @ApplicationContext private val context: Context,
) : SettingsAppUpdatePort {
    override val downloadState: StateFlow<SettingsUpdateDownloadState> = MutableStateFlow(SettingsUpdateDownloadState())
    override fun shouldAutoCheckForUpdates(lastSuccessfulCheckAt: Long?, lastFailedCheckAt: Long?) = false
    override fun isRemoteVersionNewer(remoteVersionCode: Int?, remoteVersionName: String, remotePublishedAt: String?) = false
    override suspend fun fetchLatestRelease(): Result<SettingsReleaseInfo> = playManaged()
    override suspend fun refreshDownloadState() = SettingsUpdateDownloadState()
    override suspend fun startDownload(release: SettingsReleaseInfo): Result<Unit> = playManaged()
    override suspend fun installDownloadedUpdate(expectedSha256: String?): Result<Unit> = playManaged()
    private fun <T> playManaged(): Result<T> = Result.error(context.getString(R.string.settings_updates_subtitle))
}
