package com.streamvault.app.system

import android.content.Context
import com.streamvault.domain.manager.TorrentDownloadStreamResolver
import com.streamvault.torrent.TorrentPlaybackService
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class AppTorrentDownloadStreamResolver @Inject constructor(
    @param:ApplicationContext private val context: Context
) : TorrentDownloadStreamResolver {
    override suspend fun resolve(magnetUri: String): String {
        var prepared: String? = null
        return try {
            withContext(Dispatchers.IO) {
                val outputUrl = TorrentPlaybackService.prepareDownload(context, magnetUri).outputUrl
                prepared = outputUrl
                TorrentPlaybackService.awaitPlayable(outputUrl)
                outputUrl
            }
        } catch (error: Throwable) {
            // The caller never learns the address, so a failed or cancelled wait releases it here.
            prepared?.let(::release)
            throw error
        }
    }

    override fun release(outputUrl: String) = TorrentPlaybackService.releaseDownload(outputUrl)
}
