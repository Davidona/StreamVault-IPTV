package com.streamvault.feature.system.api

/**
 * Starts the app's download foreground service, which keeps queued and retrying downloads alive
 * in the background and stops itself once none remain.
 */
interface SystemDownloadServiceStarter {
    fun startDownloadService()
}
