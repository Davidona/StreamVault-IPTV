package com.streamvault.player.timeshift

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class DashSnapshotPlaylistTest {

    @Test
    fun `buildDashSnapshotPlaylist emits init map for fmp4 snapshots`() {
        val playlist = buildDashSnapshotPlaylist(
            targetDurationSeconds = 6,
            segments = listOf(
                DashSnapshotPlaylistSegment(fileName = "init-0.mp4", durationMs = 0L, isInit = true),
                DashSnapshotPlaylistSegment(fileName = "segment-0.mp4", durationMs = 4_000L, isInit = false),
                DashSnapshotPlaylistSegment(fileName = "segment-1.mp4", durationMs = 5_500L, isInit = false)
            )
        )

        assertThat(playlist).contains("#EXT-X-VERSION:7")
        assertThat(playlist).contains("#EXT-X-MAP:URI=\"init-0.mp4\"")
        assertThat(playlist).contains("#EXTINF:4.000,")
        assertThat(playlist).contains("segment-0.mp4")
        assertThat(playlist).contains("#EXTINF:5.500,")
        assertThat(playlist).contains("segment-1.mp4")
    }

    @Test
    fun `substituteDashTemplateIdentifier supports plain and width formatted identifiers`() {
        assertThat(substituteDashTemplateIdentifier("seg-\$Number\$.m4s", "Number", 7L))
            .isEqualTo("seg-7.m4s")
        assertThat(substituteDashTemplateIdentifier("seg-\$Number%05d\$.m4s", "Number", 7L))
            .isEqualTo("seg-00007.m4s")
        assertThat(substituteDashTemplateIdentifier("t\$Time%03d\$", "Time", 12345L))
            .isEqualTo("t12345")
        assertThat(substituteDashTemplateIdentifier("seg-\$Number\$.m4s", "Time", 7L))
            .isEqualTo("seg-\$Number\$.m4s")
    }

    @Test
    fun `buildDashSnapshotPlaylist omits extinf for init segment`() {
        val playlist = buildDashSnapshotPlaylist(
            targetDurationSeconds = 6,
            segments = listOf(
                DashSnapshotPlaylistSegment(fileName = "init-0.mp4", durationMs = 0L, isInit = true),
                DashSnapshotPlaylistSegment(fileName = "segment-0.mp4", durationMs = 4_000L, isInit = false)
            )
        )

        assertThat(playlist).doesNotContain("#EXTINF:0.000,")
    }

    @Test
    fun `buildDashSnapshotPlaylist redeclares the map where the init segment changes`() {
        val playlist = buildDashSnapshotPlaylist(
            targetDurationSeconds = 4,
            segments = listOf(
                DashSnapshotPlaylistSegment(fileName = "file:/s/init-1.mp4", durationMs = 0L, isInit = true),
                DashSnapshotPlaylistSegment(fileName = "file:/s/segment-2.mp4", durationMs = 4_000L, isInit = false),
                DashSnapshotPlaylistSegment(fileName = "file:/s/init-3.mp4", durationMs = 0L, isInit = true),
                DashSnapshotPlaylistSegment(fileName = "file:/s/segment-4.mp4", durationMs = 4_000L, isInit = false)
            )
        ).lines()

        assertThat(lines(playlist, "file:/s/init-3.mp4")).isGreaterThan(playlist.indexOf("file:/s/segment-2.mp4"))
        assertThat(lines(playlist, "file:/s/init-3.mp4")).isLessThan(playlist.indexOf("file:/s/segment-4.mp4"))
    }

    private fun lines(playlist: List<String>, initUri: String) = playlist.indexOf("#EXT-X-MAP:URI=\"$initUri\"")
}
