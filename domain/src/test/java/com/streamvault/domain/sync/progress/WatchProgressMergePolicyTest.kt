package com.streamvault.domain.sync.progress

import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.PlaybackHistory
import com.streamvault.domain.model.PlaybackWatchedStatus
import org.junit.Test

class WatchProgressMergePolicyTest {
    @Test
    fun `a time at or before the upload is left alone`() {
        assertThat(WatchProgressMergePolicy.correctedRemoteTime(900, fileWrittenAtMs = 1_000, uploadedAtMs = 1_000)).isEqualTo(900)
        // A device whose clock runs behind: its times are simply older, nothing to correct.
        assertThat(WatchProgressMergePolicy.correctedRemoteTime(400, fileWrittenAtMs = 500, uploadedAtMs = 1_000)).isEqualTo(400)
        assertThat(WatchProgressMergePolicy.correctedRemoteTime(5_000, fileWrittenAtMs = 6_000, uploadedAtMs = null)).isEqualTo(5_000)
    }

    @Test
    fun `a time after the upload is moved back by how far the device clock runs ahead`() {
        // Clock 10 000 ms ahead: written at 11 000 on that clock, uploaded at 1 000 on Google's.
        assertThat(WatchProgressMergePolicy.correctedRemoteTime(10_700, fileWrittenAtMs = 11_000, uploadedAtMs = 1_000)).isEqualTo(700)
    }

    @Test
    fun `a corrected time never ends up after the upload`() {
        // The file's own write time is not ahead (or missing), so the only safe value is the upload time.
        assertThat(WatchProgressMergePolicy.correctedRemoteTime(9_000, fileWrittenAtMs = 0, uploadedAtMs = 1_000)).isEqualTo(1_000)
        assertThat(WatchProgressMergePolicy.correctedRemoteTime(12_000, fileWrittenAtMs = 11_000, uploadedAtMs = 1_000)).isEqualTo(1_000)
    }

    private val hours3 = 3L * 60 * 60 * 1000

    @Test
    fun `a device three hours behind keeps its own newer progress`() {
        val trueNow = 100_000_000L
        val localNow = trueNow - hours3
        val offset = WatchProgressMergePolicy.clockOffsetMs(trueNow, localNow, previousMs = 0)
        // Watched here ten minutes ago; the phone's older viewing was an hour ago.
        val local = history(lastWatchedAt = localNow - 600_000, resumePositionMs = 30_000)
        val remote = history(
            lastWatchedAt = WatchProgressMergePolicy.toLocalTime(trueNow - 3_600_000, offset),
            resumePositionMs = 10_000,
        )

        assertThat(WatchProgressMergePolicy.merge(local, remote, localNow)).isNull()
        assertThat(WatchProgressMergePolicy.toSharedTime(local.lastWatchedAt, offset, localNow)).isEqualTo(trueNow - 600_000)
    }

    @Test
    fun `a small clock difference is ignored and a time from the future is not moved forward`() {
        assertThat(WatchProgressMergePolicy.clockOffsetMs(1_000_000, 970_000, previousMs = 0)).isEqualTo(0)
        assertThat(WatchProgressMergePolicy.clockOffsetMs(hours3 + 30_000, 0, previousMs = hours3)).isEqualTo(hours3)
        assertThat(WatchProgressMergePolicy.clockOffsetMs(0, hours3, previousMs = 0)).isEqualTo(-hours3)
        assertThat(WatchProgressMergePolicy.toSharedTime(2_000, offsetMs = hours3, localNowMs = 1_000)).isEqualTo(2_000)
    }

    private val now = 10_000_000L

    private fun history(
        lastWatchedAt: Long,
        resumePositionMs: Long = 1_000L,
        watchCount: Int = 1,
        status: PlaybackWatchedStatus = PlaybackWatchedStatus.IN_PROGRESS,
        type: ContentType = ContentType.MOVIE,
        totalDurationMs: Long = 100_000L,
    ) = PlaybackHistory(
        contentId = 10,
        contentType = type,
        providerId = 5,
        remoteContentId = "m10",
        title = "Movie",
        streamUrl = "https://provider.example.com/movie",
        resumePositionMs = resumePositionMs,
        totalDurationMs = totalDurationMs,
        lastWatchedAt = lastWatchedAt,
        watchCount = watchCount,
        watchedStatus = status,
    )

    @Test fun `a newer change for a title played here moments ago is deferred, not dropped`() {
        val playing = history(lastWatchedAt = now - 30_000)
        assertThat(WatchProgressMergePolicy.isDeferred(playing, changedAt = now - 10_000, nowMs = now)).isTrue()
        assertThat(WatchProgressMergePolicy.isDeferred(playing, changedAt = now - 60_000, nowMs = now)).isFalse()
        assertThat(WatchProgressMergePolicy.isDeferred(history(lastWatchedAt = now - 120_000), now - 10_000, now)).isFalse()
        assertThat(WatchProgressMergePolicy.isDeferred(null, now, now)).isFalse()
    }

    @Test fun `null local returns the remote row`() {
        val remote = history(lastWatchedAt = 2_000)
        assertThat(WatchProgressMergePolicy.merge(null, remote, now)).isEqualTo(remote)
    }

    @Test fun `newer remote wins and takes its position and time`() {
        val local = history(lastWatchedAt = 1_000, resumePositionMs = 1_000)
        val remote = history(lastWatchedAt = 2_000, resumePositionMs = 7_000)
        val merged = WatchProgressMergePolicy.merge(local, remote, now)!!
        assertThat(merged.resumePositionMs).isEqualTo(7_000)
        assertThat(merged.lastWatchedAt).isEqualTo(2_000)
    }

    @Test fun `newer remote keeps the larger watch count`() {
        val local = history(lastWatchedAt = 1_000, watchCount = 4)
        val remote = history(lastWatchedAt = 2_000, watchCount = 2)
        assertThat(WatchProgressMergePolicy.merge(local, remote, now)!!.watchCount).isEqualTo(4)
    }

    @Test fun `older remote is ignored`() {
        val local = history(lastWatchedAt = 2_000, resumePositionMs = 5_000)
        val remote = history(lastWatchedAt = 1_000, resumePositionMs = 9_000)
        assertThat(WatchProgressMergePolicy.merge(local, remote, now)).isNull()
    }

    @Test fun `older remote with a higher watch count only raises the count`() {
        val local = history(lastWatchedAt = 2_000, resumePositionMs = 5_000, watchCount = 1)
        val remote = history(lastWatchedAt = 1_000, resumePositionMs = 9_000, watchCount = 3)
        val merged = WatchProgressMergePolicy.merge(local, remote, now)!!
        assertThat(merged).isEqualTo(local.copy(watchCount = 3))
    }

    @Test fun `equal times let a completed remote beat an in progress local`() {
        val local = history(lastWatchedAt = 1_000, resumePositionMs = 50_000)
        val remote = history(lastWatchedAt = 1_000, resumePositionMs = 100_000, status = PlaybackWatchedStatus.COMPLETED_AUTO)
        val merged = WatchProgressMergePolicy.merge(local, remote, now)!!
        assertThat(merged.watchedStatus).isEqualTo(PlaybackWatchedStatus.COMPLETED_AUTO)
    }

    @Test fun `equal times keep a completed local against an in progress remote`() {
        val local = history(lastWatchedAt = 1_000, status = PlaybackWatchedStatus.COMPLETED_MANUAL)
        val remote = history(lastWatchedAt = 1_000, resumePositionMs = 90_000)
        assertThat(WatchProgressMergePolicy.merge(local, remote, now)).isNull()
    }

    @Test fun `equal times and status prefer the larger position`() {
        val local = history(lastWatchedAt = 1_000, resumePositionMs = 5_000)
        assertThat(WatchProgressMergePolicy.merge(local, history(lastWatchedAt = 1_000, resumePositionMs = 8_000), now)!!.resumePositionMs)
            .isEqualTo(8_000)
        assertThat(WatchProgressMergePolicy.merge(local, history(lastWatchedAt = 1_000, resumePositionMs = 2_000), now)).isNull()
    }

    @Test fun `an identical remote changes nothing`() {
        val local = history(lastWatchedAt = 1_000)
        assertThat(WatchProgressMergePolicy.merge(local, local.copy(), now)).isNull()
    }

    @Test fun `live rows are never merged`() {
        val remote = history(lastWatchedAt = 2_000, type = ContentType.LIVE)
        assertThat(WatchProgressMergePolicy.merge(null, remote, now)).isNull()
        assertThat(WatchProgressMergePolicy.merge(remote.copy(lastWatchedAt = 1_000), remote, now)).isNull()
    }

    @Test fun `a title played here within the active window is left alone`() {
        val local = history(lastWatchedAt = now - 10_000, resumePositionMs = 1_000)
        val remote = history(lastWatchedAt = now + 5_000, resumePositionMs = 9_000)
        assertThat(WatchProgressMergePolicy.merge(local, remote, now)).isNull()
    }

    @Test fun `a title last played here outside the active window can be updated`() {
        val local = history(lastWatchedAt = now - WatchProgressMergePolicy.ACTIVE_PLAYBACK_WINDOW_MS, resumePositionMs = 1_000)
        val remote = history(lastWatchedAt = now, resumePositionMs = 9_000)
        assertThat(WatchProgressMergePolicy.merge(local, remote, now)!!.resumePositionMs).isEqualTo(9_000)
    }

    @Test fun `removal deletes a row not watched since`() {
        val local = history(lastWatchedAt = 1_000)
        assertThat(WatchProgressMergePolicy.shouldRemove(local, removedAt = 2_000, nowMs = now)).isTrue()
    }

    @Test fun `removal keeps a row watched after the removal`() {
        val local = history(lastWatchedAt = 3_000)
        assertThat(WatchProgressMergePolicy.shouldRemove(local, removedAt = 2_000, nowMs = now)).isFalse()
        assertThat(WatchProgressMergePolicy.shouldRemove(history(lastWatchedAt = 2_000), removedAt = 2_000, nowMs = now)).isFalse()
    }

    @Test fun `removal keeps a row inside the active window`() {
        val local = history(lastWatchedAt = now - 10_000)
        assertThat(WatchProgressMergePolicy.shouldRemove(local, removedAt = now, nowMs = now)).isFalse()
    }

    @Test fun `removal needs a local row of a syncable type`() {
        assertThat(WatchProgressMergePolicy.shouldRemove(null, removedAt = 2_000, nowMs = now)).isFalse()
        assertThat(WatchProgressMergePolicy.shouldRemove(history(1_000, type = ContentType.LIVE), 2_000, now)).isFalse()
    }
}
