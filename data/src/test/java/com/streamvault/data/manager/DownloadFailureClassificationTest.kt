package com.streamvault.data.manager

import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.DownloadStatus
import java.io.IOException
import java.net.UnknownHostException
import javax.net.ssl.SSLException
import org.junit.Test

class DownloadFailureClassificationTest {

    private fun kind(error: Throwable) = classifyDownloadFailure(error, networkAvailable = true)

    @Test
    fun `failures that can pass are retried`() {
        listOf(
            UnknownHostException("host"),
            SSLException("handshake"),
            IOException("Download ended before the advertised length")
        ).forEach { assertThat(kind(it)).isEqualTo(DownloadFailureKind.TRANSIENT) }
        listOf(403, 408, 423, 429, 456, 458, 500, 503, 509).forEach {
            assertThat(kind(HttpDownloadException(it))).isEqualTo(DownloadFailureKind.TRANSIENT)
        }
    }

    @Test
    fun `a missing file or unwritable output discards the partial file`() {
        assertThat(kind(HttpDownloadException(404))).isEqualTo(DownloadFailureKind.PERMANENT)
        assertThat(kind(HttpDownloadException(410))).isEqualTo(DownloadFailureKind.PERMANENT)
        assertThat(kind(DownloadStorageException(IOException("No space left"))))
            .isEqualTo(DownloadFailureKind.PERMANENT)
    }

    @Test
    fun `another HTTP refusal fails at once and keeps the partial file`() {
        val transition = DownloadTransferStateMachine()
            .failure(0, kind(HttpDownloadException(401)), "HTTP 401", outputResumable = true)

        assertThat(transition.status).isEqualTo(DownloadStatus.FAILED)
        assertThat(transition.resetOutput).isFalse()
    }

    @Test
    fun `only real progress of a resumable file starts the retries over`() {
        val step = DOWNLOAD_RETRY_PROGRESS_BYTES

        assertThat(retryCountAfterAttempt(4, true, step, step * 2)).isEqualTo(0)
        assertThat(retryCountAfterAttempt(4, true, step, step * 2 - 1)).isEqualTo(4)
        // Restarted from zero and failed short of what was already there.
        assertThat(retryCountAfterAttempt(4, true, step * 3, step)).isEqualTo(4)
        assertThat(retryCountAfterAttempt(4, false, 0L, step * 2)).isEqualTo(4)
    }

    @Test
    fun `a different size on resume means a different file`() {
        assertThat(isChangedDownloadSize(100L, 120L)).isTrue()
        assertThat(isChangedDownloadSize(100L, 100L)).isFalse()
        assertThat(isChangedDownloadSize(null, 100L)).isFalse()
        assertThat(isChangedDownloadSize(100L, null)).isFalse()
    }
}
