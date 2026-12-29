package com.streamvault.app.service

import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.DownloadContentType
import com.streamvault.domain.model.DownloadItem
import com.streamvault.domain.model.DownloadStatus
import org.junit.Test

class DownloadResultTrackerTest {

    @Test
    fun `only downloads that end while watched are announced, once`() {
        val tracker = DownloadResultTracker()
        val old = item("old", DownloadStatus.FAILED)

        assertThat(tracker.update(listOf(old, item("a", DownloadStatus.DOWNLOADING))).ended).isEmpty()

        val done = item("a", DownloadStatus.COMPLETED)
        assertThat(tracker.update(listOf(old, done)).ended).containsExactly(done)
        assertThat(tracker.update(listOf(old, done)).ended).isEmpty()
    }

    @Test
    fun `a notice is withdrawn when its download is retried or deleted`() {
        val tracker = DownloadResultTracker()
        tracker.update(listOf(item("a", DownloadStatus.FAILED), item("b", DownloadStatus.COMPLETED)))

        val changes = tracker.update(listOf(item("a", DownloadStatus.PENDING)))

        assertThat(changes.withdrawn).containsExactly("a", "b")
        assertThat(changes.ended).isEmpty()
    }

    private fun item(id: String, status: DownloadStatus) = DownloadItem(
        id = id,
        providerId = 1L,
        contentType = DownloadContentType.MOVIE,
        contentId = 1L,
        contentName = id,
        streamUrl = "http://example.com/$id",
        status = status
    )
}
