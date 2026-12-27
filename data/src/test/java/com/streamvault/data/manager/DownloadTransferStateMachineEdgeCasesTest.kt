package com.streamvault.data.manager

import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.DownloadFailureReasonCodes
import com.streamvault.domain.model.DownloadStatus
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertThrows
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class DownloadTransferStateMachineEdgeCasesTest {

    @Test
    fun `only pending and never-retried paused downloads can start`() {
        val machine = DownloadTransferStateMachine(maxRetries = 3)

        assertThat(machine.canStartQueued(DownloadStatus.PENDING, 0, null)).isTrue()
        assertThat(machine.canStartQueued(DownloadStatus.PENDING, 3, null)).isTrue()
        assertThat(machine.canStartQueued(DownloadStatus.PENDING, 4, null)).isFalse()
        assertThat(machine.canStartQueued(DownloadStatus.PAUSED, 0, DownloadFailureReasonCodes.WAITING_FOR_PLAYBACK)).isTrue()
        // A paused retry waits for its timer, it is not started by the queue.
        assertThat(machine.canStartQueued(DownloadStatus.PAUSED, 1, null)).isFalse()
        assertThat(machine.canStartQueued(DownloadStatus.FAILED, 0, null)).isFalse()
        assertThat(machine.canStartQueued(DownloadStatus.CANCELLED, 0, null)).isFalse()
        assertThat(machine.canStartQueued(DownloadStatus.COMPLETED, 0, null)).isFalse()
    }

    @Test
    fun `orphaned retry requeue covers the whole retry range and nothing else`() {
        val machine = DownloadTransferStateMachine(maxRetries = 3)

        assertThat((1..3).map { machine.shouldRequeueOrphanedRetry(DownloadStatus.PAUSED, it, false) })
            .containsExactly(true, true, true)
        assertThat(machine.shouldRequeueOrphanedRetry(DownloadStatus.PAUSED, 4, false)).isFalse()
        assertThat(machine.shouldRequeueOrphanedRetry(DownloadStatus.PENDING, 1, false)).isFalse()
        assertThat(machine.shouldRequeueOrphanedRetry(DownloadStatus.CANCELLED, 1, false)).isFalse()
        assertThat(machine.shouldRequeueOrphanedRetry(DownloadStatus.COMPLETED, 1, false)).isFalse()
    }

    @Test
    fun `a machine that never retries fails on the first transient error`() {
        val machine = DownloadTransferStateMachine(maxRetries = 0)

        val transition = machine.failure(0, DownloadFailureKind.TRANSIENT, "network error", outputResumable = true)

        assertThat(transition.status).isEqualTo(DownloadStatus.FAILED)
        assertThat(transition.retryAfterMillis).isNull()
        assertThat(transition.retryCount).isEqualTo(0)
        assertThat(machine.shouldRequeueOrphanedRetry(DownloadStatus.PAUSED, 1, false)).isFalse()
    }

    @Test
    fun `invalid arguments are rejected`() {
        assertThrows(IllegalArgumentException::class.java) { DownloadTransferStateMachine(maxRetries = -1) }
        assertThrows(IllegalArgumentException::class.java) {
            DownloadTransferStateMachine().failure(-1, DownloadFailureKind.TRANSIENT, "x")
        }
        assertThrows(IllegalArgumentException::class.java) { DownloadTransferCopier(bufferSize = 0) }
        assertThrows(IllegalArgumentException::class.java) { DownloadTransferCopier(checkpointBytes = 0L) }
    }

    @Test
    fun `retry delays follow the schedule and cap at five minutes`() {
        assertThat((1..6).map { defaultDownloadRetryDelayMillis(it) })
            .containsExactly(5_000L, 15_000L, 45_000L, 300_000L, 300_000L, 300_000L).inOrder()
        assertThat(defaultDownloadRetryDelayMillis(0)).isEqualTo(300_000L)
    }

    @Test
    fun `injected retry delays are used for the scheduled retry`() {
        val machine = DownloadTransferStateMachine(maxRetries = 5, retryDelayMillis = { it * 100L })

        val transition = machine.failure(2, DownloadFailureKind.TRANSIENT, "boom")

        assertThat(transition.retryCount).isEqualTo(3)
        assertThat(transition.retryAfterMillis).isEqualTo(300L)
        assertThat(transition.reason).isEqualTo("boom")
    }

    @Test
    fun `no cancellation kind discards the partial bytes`() {
        val machine = DownloadTransferStateMachine()

        DownloadCancellationKind.values().forEach { kind ->
            assertThat(machine.cancellation(kind).resetOutput).isFalse()
        }
        assertThat(machine.cancellation(DownloadCancellationKind.USER).reason).isNull()
        assertThat(machine.cancellation(DownloadCancellationKind.FOREGROUND_SERVICE_TIMEOUT).status)
            .isEqualTo(DownloadStatus.PAUSED)
        assertThat(machine.cancellation(DownloadCancellationKind.PLAYBACK_STARTED).status)
            .isEqualTo(DownloadStatus.PAUSED)
    }

    @Test
    fun `storage failure classification`() {
        assertThat(isPermanentDownloadStorageFailure(FileNotFoundException("gone"))).isTrue()
        assertThat(isPermanentDownloadStorageFailure(SecurityException("revoked"))).isTrue()
        assertThat(isPermanentDownloadStorageFailure(DownloadStorageException(IOException("full")))).isTrue()
        assertThat(isPermanentDownloadStorageFailure(IOException("connection reset"))).isFalse()
        assertThat(isPermanentDownloadStorageFailure(IllegalStateException("x"))).isFalse()
    }

    @Test
    fun `truncation check handles zero and oversized advertised lengths`() {
        assertThat(isTruncatedAgainstAdvertisedLength(0L, 0L)).isFalse()
        assertThat(isTruncatedAgainstAdvertisedLength(1L, 0L)).isTrue()
        // A server that sends more than it advertised is not truncated.
        assertThat(isTruncatedAgainstAdvertisedLength(5L, 9L)).isFalse()
        assertThat(isTruncatedAgainstAdvertisedLength(10_000L, 9_999L)).isTrue()
    }

    @Test
    fun `copy continues counting from the resume offset`() = runTest {
        val copier = DownloadTransferCopier(
            ioDispatcher = StandardTestDispatcher(testScheduler),
            bufferSize = 4,
            checkpointBytes = 6
        )
        val output = ByteArrayOutputStream()
        val progress = mutableListOf<DownloadCopyProgress>()

        val total = copier.copy(ByteArrayInputStream("abcdefgh".toByteArray()), output, startingBytes = 100L) {
            progress += it
        }

        assertThat(total).isEqualTo(108L)
        assertThat(progress.map { it.bytesWritten }).containsExactly(104L, 108L).inOrder()
        // The checkpoint distance is measured from the resume offset: 4 bytes, then 8 bytes.
        assertThat(progress.map { it.shouldCheckpoint }).containsExactly(false, true).inOrder()
    }

    @Test
    fun `copy of an empty body writes nothing and reports no progress`() = runTest {
        val copier = DownloadTransferCopier(ioDispatcher = StandardTestDispatcher(testScheduler))
        val progress = mutableListOf<DownloadCopyProgress>()

        val total = copier.copy(ByteArrayInputStream(ByteArray(0)), ByteArrayOutputStream(), 7L) { progress += it }

        assertThat(total).isEqualTo(7L)
        assertThat(progress).isEmpty()
    }

    @Test
    fun `copy rejects a negative resume offset`() = runTest {
        val copier = DownloadTransferCopier(ioDispatcher = StandardTestDispatcher(testScheduler))

        val error = runCatching {
            copier.copy(ByteArrayInputStream(ByteArray(1)), ByteArrayOutputStream(), startingBytes = -1L)
        }.exceptionOrNull()

        assertThat(error).isInstanceOf(IllegalArgumentException::class.java)
    }

    @Test
    fun `a read error from the network is not wrapped as a storage failure`() = runTest {
        val failing = object : InputStream() {
            override fun read(): Int = throw IOException("connection reset")
            override fun read(b: ByteArray): Int = throw IOException("connection reset")
        }
        val copier = DownloadTransferCopier(ioDispatcher = StandardTestDispatcher(testScheduler))

        val error = runCatching { copier.copy(failing, ByteArrayOutputStream(), 0L) }.exceptionOrNull()

        assertThat(error).isInstanceOf(IOException::class.java)
        assertThat(error).isNotInstanceOf(DownloadStorageException::class.java)
        assertThat(isPermanentDownloadStorageFailure(error!!)).isFalse()
    }
}
