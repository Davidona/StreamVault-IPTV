package com.streamvault.feature.playback.player

import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.DownloadItem
import com.streamvault.domain.model.DownloadRequest
import com.streamvault.domain.model.DownloadStorageConfig
import com.streamvault.domain.model.Result
import com.streamvault.domain.repository.DownloadManager
import com.streamvault.player.PlaybackState
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import org.junit.Test

class PlayerDownloadPlaybackGateTest {

    private val events = mutableListOf<String>()
    private val gate = PlayerDownloadPlaybackGate(RecordingDownloadManager(events))

    @Test
    fun `playing holds downloads once and stopping releases them`() {
        gate.onPlayerState(isPlaying = false, state = PlaybackState.BUFFERING)
        gate.onPlayerState(isPlaying = true, state = PlaybackState.READY)
        gate.onPlayerState(isPlaying = true, state = PlaybackState.READY)
        gate.onPlayerState(isPlaying = false, state = PlaybackState.IDLE)

        assertThat(events).containsExactly("started", "stopped").inOrder()
    }

    @Test
    fun `a pause or rebuffer keeps the hold`() {
        gate.onPlayerState(isPlaying = true, state = PlaybackState.READY)
        gate.onPlayerState(isPlaying = false, state = PlaybackState.BUFFERING)
        gate.onPlayerState(isPlaying = false, state = PlaybackState.READY)

        assertThat(events).containsExactly("started")
    }

    @Test
    fun `ending or an error releases the hold`() {
        gate.onPlayerState(isPlaying = true, state = PlaybackState.READY)
        gate.onPlayerState(isPlaying = false, state = PlaybackState.ENDED)
        gate.onPlayerState(isPlaying = true, state = PlaybackState.READY)
        gate.onPlayerState(isPlaying = false, state = PlaybackState.ERROR)

        assertThat(events).containsExactly("started", "stopped", "started", "stopped").inOrder()
    }

    @Test
    fun `playing a downloaded file holds nothing`() {
        gate.onPlayerState(isPlaying = true, state = PlaybackState.READY, isLocalFile = true)
        assertThat(events).isEmpty()

        gate.onPlayerState(isPlaying = true, state = PlaybackState.READY)
        gate.onPlayerState(isPlaying = true, state = PlaybackState.READY, isLocalFile = true)
        assertThat(events).containsExactly("started", "stopped").inOrder()
    }

    @Test
    fun `leaving the player always releases a held queue and only once`() {
        gate.release()
        gate.onPlayerState(isPlaying = true, state = PlaybackState.READY)
        gate.release()
        gate.release()

        assertThat(events).containsExactly("started", "stopped").inOrder()
    }

    private class RecordingDownloadManager(private val events: MutableList<String>) : DownloadManager {
        override fun observeAllDownloads(): Flow<List<DownloadItem>> = emptyFlow()
        override fun observeDownload(id: String): Flow<DownloadItem?> = emptyFlow()
        override fun observeStorageState(): Flow<DownloadStorageConfig> = emptyFlow()
        override suspend fun enqueueDownload(request: DownloadRequest): Result<DownloadItem> = Result.error("unused")
        override suspend fun resumeDownload(id: String): Result<Unit> = Result.Success(Unit)
        override suspend fun recoverInterruptedDownloads(): Result<Int> = Result.Success(0)
        override suspend fun cancelDownload(id: String): Result<Unit> = Result.Success(Unit)
        override fun onPlaybackStarted() {
            events += "started"
        }
        override fun onPlaybackStopped() {
            events += "stopped"
        }
        override suspend fun deleteDownload(id: String): Result<Unit> = Result.Success(Unit)
        override suspend fun updateStorageConfig(treeUri: String?, displayName: String?): Result<DownloadStorageConfig> =
            Result.Success(DownloadStorageConfig())
    }
}
