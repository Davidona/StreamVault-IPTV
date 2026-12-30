package com.streamvault.domain.manager

/** The torrent file cannot fit in the free storage; [message] is ready to show to the user. */
class TorrentStorageFullException(message: String) : Exception(message)

/** Resolves a persisted magnet link to a local HTTP stream for the download worker. */
fun interface TorrentDownloadStreamResolver {
    suspend fun resolve(magnetUri: String): String

    /** Gives up what one [resolve] started, once the transfer that read [outputUrl] has ended. */
    fun release(outputUrl: String) = Unit
}
