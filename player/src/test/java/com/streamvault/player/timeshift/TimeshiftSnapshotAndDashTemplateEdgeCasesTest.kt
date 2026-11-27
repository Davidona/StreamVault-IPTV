package com.streamvault.player.timeshift

import com.google.common.truth.Truth.assertThat
import java.util.Locale
import org.junit.Test

/** Snapshot end decision boundaries, position mapping and DASH template/playlist helpers. */
class TimeshiftSnapshotAndDashTemplateEdgeCasesTest {

    private fun snapshot(durationMs: Long, capturedEndMs: Long = durationMs) = LiveTimeshiftSnapshot(
        url = "file:///cache/timeshift/snapshot/index.m3u8",
        durationMs = durationMs,
        backend = LiveTimeshiftBackend.DISK,
        capturedEndMs = capturedEndMs
    )

    // ---- snapshot end decision ----

    @Test
    fun `growth of exactly the minimum continues and one millisecond less returns to live`() {
        val paused = snapshot(60_000L)

        assertThat(resolveTimeshiftSnapshotEnd(paused, 60_000L + MIN_TIMESHIFT_SNAPSHOT_GROWTH_MS))
            .isEqualTo(TimeshiftSnapshotEndAction.ContinueInFreshSnapshot(60_000L))
        assertThat(resolveTimeshiftSnapshotEnd(paused, 60_000L + MIN_TIMESHIFT_SNAPSHOT_GROWTH_MS - 1L))
            .isEqualTo(TimeshiftSnapshotEndAction.ReturnToLive)
    }

    @Test
    fun `a captured total below the snapshot end never continues`() {
        val paused = snapshot(60_000L)

        assertThat(resolveTimeshiftSnapshotEnd(paused, 0L)).isEqualTo(TimeshiftSnapshotEndAction.ReturnToLive)
        assertThat(resolveTimeshiftSnapshotEnd(paused, 59_000L)).isEqualTo(TimeshiftSnapshotEndAction.ReturnToLive)
    }

    @Test
    fun `continuation resumes at the captured end of the old snapshot not at its duration`() {
        // The snapshot was cut after 120 s were captured but only holds the last 60 s.
        val old = snapshot(durationMs = 60_000L, capturedEndMs = 120_000L)

        val action = resolveTimeshiftSnapshotEnd(old, capturedTotalMs = 150_000L)

        assertThat(action).isEqualTo(TimeshiftSnapshotEndAction.ContinueInFreshSnapshot(120_000L))
    }

    // ---- snapshot position mapping ----

    @Test
    fun `captured start is derived from the end and never negative`() {
        assertThat(snapshot(60_000L, 90_000L).capturedStartMs).isEqualTo(30_000L)
        assertThat(snapshot(60_000L, 10_000L).capturedStartMs).isEqualTo(0L)
    }

    @Test
    fun `captured end defaults to the duration for an unpruned snapshot`() {
        val untouched = LiveTimeshiftSnapshot("file:/s", 45_000L, LiveTimeshiftBackend.MEMORY)

        assertThat(untouched.capturedEndMs).isEqualTo(45_000L)
        assertThat(untouched.capturedStartMs).isEqualTo(0L)
    }

    @Test
    fun `snapshot and captured positions round trip inside the snapshot`() {
        val snapshot = snapshot(60_000L, 150_000L)

        for (position in listOf(0L, 1L, 30_000L, 59_999L, 60_000L)) {
            assertThat(snapshot.snapshotPositionFor(snapshot.capturedPositionOf(position))).isEqualTo(position)
        }
    }

    @Test
    fun `positions outside the snapshot are clamped on both mappings`() {
        val snapshot = snapshot(60_000L, 150_000L)

        assertThat(snapshot.capturedPositionOf(-5L)).isEqualTo(90_000L)
        assertThat(snapshot.capturedPositionOf(90_000L)).isEqualTo(150_000L)
        assertThat(snapshot.snapshotPositionFor(0L)).isEqualTo(0L)
        assertThat(snapshot.snapshotPositionFor(Long.MAX_VALUE)).isEqualTo(60_000L)
    }

    @Test
    fun `an empty snapshot maps every position to zero`() {
        val empty = snapshot(0L, 5_000L)

        assertThat(empty.snapshotPositionFor(5_000L)).isEqualTo(0L)
        assertThat(empty.capturedPositionOf(100L)).isEqualTo(5_000L)
    }

    // ---- DASH template substitution ----

    @Test
    fun `every occurrence of an identifier is replaced`() {
        assertThat(substituteDashTemplateIdentifier("a-\$Number\$/b-\$Number\$.m4s", "Number", 12L))
            .isEqualTo("a-12/b-12.m4s")
    }

    @Test
    fun `identifier matching is case sensitive and leaves other identifiers alone`() {
        assertThat(substituteDashTemplateIdentifier("seg-\$number\$.m4s", "Number", 3L)).isEqualTo("seg-\$number\$.m4s")
        assertThat(substituteDashTemplateIdentifier("\$RepresentationID\$-\$Number\$", "Number", 3L))
            .isEqualTo("\$RepresentationID\$-3")
    }

    @Test
    fun `width formatting pads but never truncates`() {
        assertThat(substituteDashTemplateIdentifier("\$Number%02d\$", "Number", 123L)).isEqualTo("123")
        assertThat(substituteDashTemplateIdentifier("\$Number%09d\$", "Number", 0L)).isEqualTo("000000000")
        assertThat(substituteDashTemplateIdentifier("\$Time%010d\$", "Time", 90_000L)).isEqualTo("0000090000")
    }

    @Test
    fun `large time values are substituted exactly`() {
        assertThat(substituteDashTemplateIdentifier("t\$Time\$.m4s", "Time", 1_700_000_000_000_000L))
            .isEqualTo("t1700000000000000.m4s")
    }

    @Test
    fun `a template without the identifier is returned unchanged`() {
        assertThat(substituteDashTemplateIdentifier("init.mp4", "Number", 5L)).isEqualTo("init.mp4")
        assertThat(substituteDashTemplateIdentifier("", "Number", 5L)).isEqualTo("")
    }

    @Test
    fun `width and plain forms can be mixed in one template`() {
        assertThat(substituteDashTemplateIdentifier("\$Number%03d\$_\$Number\$", "Number", 7L)).isEqualTo("007_7")
    }

    // ---- DASH snapshot playlist ----

    @Test
    fun `an empty dash snapshot is a valid ended playlist`() {
        val playlist = buildDashSnapshotPlaylist(targetDurationSeconds = 4, segments = emptyList())

        assertThat(playlist.lines().filter { it.isNotEmpty() }).containsExactly(
            "#EXTM3U",
            "#EXT-X-VERSION:7",
            "#EXT-X-TARGETDURATION:4",
            "#EXT-X-MEDIA-SEQUENCE:0",
            "#EXT-X-ENDLIST"
        ).inOrder()
    }

    @Test
    fun `dash segment durations use a dot decimal separator whatever the device locale is`() {
        val original = Locale.getDefault()
        try {
            Locale.setDefault(Locale.FRANCE)
            val playlist = buildDashSnapshotPlaylist(
                4,
                listOf(DashSnapshotPlaylistSegment(fileName = "s.m4s", durationMs = 2_345L, isInit = false))
            )
            assertThat(playlist).contains("#EXTINF:2.345,")
        } finally {
            Locale.setDefault(original)
        }
    }

    @Test
    fun `init entries never produce media lines and media entries keep their order`() {
        val playlist = buildDashSnapshotPlaylist(
            4,
            listOf(
                DashSnapshotPlaylistSegment("i.mp4", 0L, isInit = true),
                DashSnapshotPlaylistSegment("a.m4s", 1_000L, isInit = false),
                DashSnapshotPlaylistSegment("b.m4s", 2_000L, isInit = false)
            )
        ).lines()

        assertThat(playlist).doesNotContain("i.mp4")
        assertThat(playlist.indexOf("a.m4s")).isLessThan(playlist.indexOf("b.m4s"))
        assertThat(playlist.last { it.isNotEmpty() }).isEqualTo("#EXT-X-ENDLIST")
    }
}
