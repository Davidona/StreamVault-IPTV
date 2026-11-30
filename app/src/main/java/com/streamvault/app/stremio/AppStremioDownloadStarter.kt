package com.streamvault.app.stremio

import com.streamvault.app.service.DownloadHostLauncher
import com.streamvault.feature.stremio.api.StremioDownloadStarter
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class AppStremioDownloadStarter @Inject constructor(
    private val hostLauncher: DownloadHostLauncher
) : StremioDownloadStarter {
    // Started from the Stremio detail screen, so the app is visible: a UIDT job on API 34+.
    override fun startDownload(downloadId: String) {
        hostLauncher.startForUserAction(downloadId)
    }
}
