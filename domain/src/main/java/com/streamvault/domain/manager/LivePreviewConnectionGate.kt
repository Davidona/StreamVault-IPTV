package com.streamvault.domain.manager

import com.streamvault.domain.repository.DownloadManager
import com.streamvault.domain.util.LivePlaybackSessionRegistry
import javax.inject.Inject

/** What the small live preview has to ask before it opens a provider connection. */
class LivePreviewConnectionGate @Inject constructor(
    private val connections: LivePlaybackSessionRegistry,
    private val recordingManager: RecordingManager,
    private val downloadManager: DownloadManager
) {
    /**
     * False when recordings and other players already use every connection of the account. True when
     * the provider never reported a limit.
     *
     * @param player the preview's own player, which does not count against itself
     * @param sharedChannelId the channel [player] already streams when it comes back from full screen:
     * a recording of that channel reads its bytes and uses no connection of its own
     */
    suspend fun mayOpen(providerId: Long, player: Any, sharedChannelId: Long? = null): Boolean {
        val limit = recordingManager.getProviderConnectionLimit(providerId) ?: return true
        val recordings = recordingManager.getActiveRecordingConnections(providerId)
            .count { it.channelId != sharedChannelId }
        return recordings + connections.playerConnections(providerId, except = player) < limit
    }

    /** Whether a recording of this account is running, the usual reason [mayOpen] says no. */
    suspend fun isRecording(providerId: Long): Boolean =
        recordingManager.getActiveRecordingConnections(providerId).isNotEmpty()

    /** With "pause downloads while playing" on, a preview on a one-connection account holds them too. */
    suspend fun opened(screen: Any, providerId: Long, stillOpen: () -> Boolean = { true }) {
        val onlyConnection = recordingManager.getProviderConnectionLimit(providerId) == 1
        // The preview may have been left while the limit was read.
        if (stillOpen()) downloadManager.setPreviewStreaming(screen, onlyConnection)
    }

    fun closed(screen: Any) = downloadManager.setPreviewStreaming(screen, false)
}
