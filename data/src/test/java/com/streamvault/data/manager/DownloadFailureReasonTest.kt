package com.streamvault.data.manager

import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.DownloadProblem
import com.streamvault.domain.model.downloadProblemOf
import java.io.IOException
import java.net.UnknownHostException
import org.junit.Test

class DownloadFailureReasonTest {

    @Test
    fun `what stopped a download can be told from what was stored`() {
        fun problem(error: Throwable) =
            downloadProblemOf(storedDownloadFailureReason(error, networkAvailable = true))

        assertThat(problem(DownloadStorageException(IOException("write failed: ENOSPC (No space left on device)"))))
            .isEqualTo(DownloadProblem.STORAGE_FULL)
        assertThat(problem(DownloadStorageException(IOException("EIO")))).isEqualTo(DownloadProblem.STORAGE)
        assertThat(problem(HttpDownloadException(403))).isEqualTo(DownloadProblem.ACCESS_REFUSED)
        assertThat(problem(HttpDownloadException(404))).isEqualTo(DownloadProblem.NOT_FOUND)
        assertThat(problem(HttpDownloadException(500))).isEqualTo(DownloadProblem.SERVER)
        assertThat(problem(UnknownHostException("host"))).isEqualTo(DownloadProblem.NETWORK)
        assertThat(problem(IllegalStateException("something internal"))).isNull()
    }
}
