package com.streamvault.app.catalog

import com.streamvault.app.service.DownloadHostLauncher
import com.streamvault.feature.catalog.api.CatalogDownloadStarter
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class AppCatalogDownloadStarter internal constructor(
    private val start: (String) -> Unit,
) : CatalogDownloadStarter {
    @Inject
    constructor(hostLauncher: DownloadHostLauncher) : this(
        { downloadId -> hostLauncher.startForUserAction(downloadId) }
    )

    override fun startDownload(downloadId: String) {
        start(downloadId)
    }
}
