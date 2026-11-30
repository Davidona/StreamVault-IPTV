package com.streamvault.app.service

import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.DownloadContentType
import com.streamvault.domain.model.DownloadItem
import com.streamvault.domain.model.DownloadStatus
import org.junit.Test

class DownloadForegroundServicePolicyTest {

    @Test
    fun `sticky null intent enters interrupted download recovery`() {
        assertThat(resolveDownloadServiceStartMode(null))
            .isEqualTo(DownloadServiceStartMode.RECOVER_INTERRUPTED)
    }

    @Test
    fun `blank sticky download id enters interrupted download recovery`() {
        assertThat(resolveDownloadServiceStartMode(" "))
            .isEqualTo(DownloadServiceStartMode.RECOVER_INTERRUPTED)
    }

    @Test
    fun `explicit download command observes requested download`() {
        assertThat(resolveDownloadServiceStartMode("download-1"))
            .isEqualTo(DownloadServiceStartMode.OBSERVE_REQUESTED)
    }

    @Test
    fun `service follows the running download before queued ones`() {
        val selected = selectForegroundDownload(
            listOf(
                item("queued", DownloadStatus.PENDING),
                item("running", DownloadStatus.DOWNLOADING)
            )
        )

        assertThat(selected?.id).isEqualTo("running")
    }

    @Test
    fun `service stays alive for a queued item after the requested one finishes`() {
        val selected = selectForegroundDownload(
            listOf(
                item("requested", DownloadStatus.COMPLETED),
                item("next", DownloadStatus.PENDING)
            )
        )

        assertThat(selected?.id).isEqualTo("next")
    }

    @Test
    fun `service stays alive while an automatic retry is waiting`() {
        val selected = selectForegroundDownload(
            listOf(item("retrying", DownloadStatus.PAUSED, retryCount = 2))
        )

        assertThat(selected?.id).isEqualTo("retrying")
    }

    @Test
    fun `service stops when nothing needs it, including after a delete`() {
        assertThat(selectForegroundDownload(emptyList())).isNull()
        assertThat(
            selectForegroundDownload(
                listOf(
                    item("done", DownloadStatus.COMPLETED),
                    item("failed", DownloadStatus.FAILED),
                    item("paused", DownloadStatus.PAUSED, retryCount = 0)
                )
            )
        ).isNull()
    }

    private fun item(id: String, status: DownloadStatus, retryCount: Int = 0) = DownloadItem(
        id = id,
        providerId = 1L,
        contentType = DownloadContentType.MOVIE,
        contentId = 1L,
        contentName = id,
        streamUrl = "https://example.test/$id.mp4",
        status = status,
        retryCount = retryCount
    )
}
