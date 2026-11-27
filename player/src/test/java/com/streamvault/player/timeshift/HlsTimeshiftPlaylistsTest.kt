package com.streamvault.player.timeshift

import com.google.common.truth.Truth.assertThat
import org.junit.Test

/** Review 05#15: HLS capture dedupe, live-edge start, and snapshot playlist fidelity. */
class HlsTimeshiftPlaylistsTest {

    private val base = "https://cdn.example/live/chan/index.m3u8"

    private fun media(text: String) = parseHlsTimeshiftPlaylist(base, text.trimIndent()) as ParsedHlsPlaylist.Media

    @Test
    fun `discontinuity sequence change does not re-fetch the window`() {
        val cursor = HlsCaptureCursor(firstPassTargetDurations = 100)
        val first = media(
            """
            #EXTM3U
            #EXT-X-TARGETDURATION:6
            #EXT-X-MEDIA-SEQUENCE:100
            #EXT-X-DISCONTINUITY-SEQUENCE:0
            #EXTINF:6.0,
            s100.ts
            #EXTINF:6.0,
            s101.ts
            #EXT-X-DISCONTINUITY
            #EXTINF:6.0,
            s102.ts
            #EXTINF:6.0,
            s103.ts
            """
        )
        cursor.selectNew(first).forEach { cursor.markCaptured(it) }

        // The tagged boundary slid out: the discontinuity sequence increments, media sequence keeps going.
        val second = media(
            """
            #EXTM3U
            #EXT-X-TARGETDURATION:6
            #EXT-X-MEDIA-SEQUENCE:102
            #EXT-X-DISCONTINUITY-SEQUENCE:1
            #EXTINF:6.0,
            s102.ts
            #EXTINF:6.0,
            s103.ts
            #EXTINF:6.0,
            s104.ts
            """
        )
        val fresh = cursor.selectNew(second)

        assertThat(fresh.map { it.mediaSequence }).containsExactly(104L)
        // The same segment keeps the same absolute discontinuity number in both polls.
        assertThat(first.segments.first { it.mediaSequence == 102L }.discontinuitySequence).isEqualTo(1L)
        assertThat(second.segments.first { it.mediaSequence == 102L }.discontinuitySequence).isEqualTo(1L)
        assertThat(first.segments.first { it.mediaSequence == 101L }.discontinuitySequence).isEqualTo(0L)
    }

    @Test
    fun `an already captured uri is not fetched again`() {
        val cursor = HlsCaptureCursor()
        val playlist = media(
            """
            #EXTM3U
            #EXT-X-TARGETDURATION:4
            #EXT-X-MEDIA-SEQUENCE:7
            #EXTINF:4.0,
            a.ts
            """
        )
        cursor.selectNew(playlist).forEach { cursor.markCaptured(it) }
        val renumbered = media(
            """
            #EXTM3U
            #EXT-X-TARGETDURATION:4
            #EXT-X-MEDIA-SEQUENCE:8
            #EXTINF:4.0,
            a.ts
            #EXTINF:4.0,
            b.ts
            """
        )

        assertThat(cursor.selectNew(renumbered).map { it.uri }).containsExactly("https://cdn.example/live/chan/b.ts")
    }

    @Test
    fun `first pass starts near the live edge instead of the whole DVR window`() {
        val dvr = buildString {
            appendLine("#EXTM3U")
            appendLine("#EXT-X-TARGETDURATION:6")
            appendLine("#EXT-X-MEDIA-SEQUENCE:1000")
            repeat(600) { index ->
                appendLine("#EXTINF:6.0,")
                appendLine("seg-${1000 + index}.ts")
            }
        }
        val cursor = HlsCaptureCursor()

        val firstPass = cursor.selectNew(media(dvr))

        assertThat(firstPass.map { it.mediaSequence }).containsExactly(1597L, 1598L, 1599L).inOrder()
        firstPass.forEach { cursor.markCaptured(it) }
        assertThat(cursor.selectNew(media(dvr))).isEmpty()
    }

    @Test
    fun `a stream restart with a lower media sequence is captured again with a discontinuity`() {
        val cursor = HlsCaptureCursor()
        cursor.selectNew(
            media(
                """
                #EXTM3U
                #EXT-X-TARGETDURATION:6
                #EXT-X-MEDIA-SEQUENCE:500
                #EXTINF:6.0,
                old-500.ts
                """
            )
        ).forEach { cursor.markCaptured(it) }

        val restarted = cursor.selectNew(
            media(
                """
                #EXTM3U
                #EXT-X-TARGETDURATION:6
                #EXT-X-MEDIA-SEQUENCE:0
                #EXTINF:6.0,
                new-0.ts
                """
            )
        )

        assertThat(restarted.map { it.mediaSequence }).containsExactly(0L)
        assertThat(cursor.markCaptured(restarted.single())).isTrue()
    }

    @Test
    fun `parser keeps key, map and byte ranges per segment`() {
        val playlist = media(
            """
            #EXTM3U
            #EXT-X-VERSION:6
            #EXT-X-TARGETDURATION:4
            #EXT-X-MEDIA-SEQUENCE:20
            #EXT-X-MAP:URI="init.mp4",BYTERANGE="700@0"
            #EXT-X-KEY:METHOD=AES-128,URI="https://keys.example/k?token=a,b",IV=0x0000000000000000000000000000ABCD
            #EXT-X-BYTERANGE:1000@700
            #EXTINF:4.0,
            media.m4s
            #EXT-X-BYTERANGE:1200
            #EXTINF:4.0,
            media.m4s
            #EXT-X-KEY:METHOD=NONE
            #EXTINF:4.0,
            clear.m4s
            """
        )

        val (first, second, third) = playlist.segments
        assertThat(first.map).isEqualTo(HlsMapInfo("https://cdn.example/live/chan/init.mp4", HlsByteRange(700L, 0L)))
        assertThat(first.key!!.uri).isEqualTo("https://keys.example/k?token=a,b")
        assertThat(first.key!!.iv).isEqualTo("0x0000000000000000000000000000ABCD")
        assertThat(first.key!!.isLocalizable).isTrue()
        assertThat(first.byteRange).isEqualTo(HlsByteRange(1000L, 700L))
        assertThat(second.byteRange).isEqualTo(HlsByteRange(1200L, 1700L))
        assertThat(first.dedupeKey).isNotEqualTo(second.dedupeKey)
        assertThat(third.key).isNull()
        assertThat(third.map).isEqualTo(first.map)
    }

    @Test
    fun `snapshot playlist keeps discontinuity, key with explicit IV, and map changes`() {
        val key = HlsKeyInfo("AES-128", "file:/cache/key-1.key", iv = null, keyFormat = null, keyFormatVersions = null)
        val playlist = buildHlsSnapshotMediaPlaylist(
            listOf(
                HlsSnapshotSegment("file:/c/v-1.m4s", 4_000L, 41L, 3L, key = key, mapUri = "file:/c/init-a.mp4"),
                HlsSnapshotSegment("file:/c/v-2.m4s", 4_000L, 42L, 3L, key = key, mapUri = "file:/c/init-a.mp4"),
                HlsSnapshotSegment("file:/c/v-3.m4s", 4_000L, 43L, 4L, key = null, mapUri = "file:/c/init-b.mp4"),
                HlsSnapshotSegment("file:/c/v-5.m4s", 4_000L, 45L, 4L, key = null, mapUri = "file:/c/init-b.mp4")
            )
        )
        val lines = playlist.lines()

        assertThat(lines).contains("#EXT-X-KEY:METHOD=AES-128,URI=\"file:/cache/key-1.key\",IV=0x00000000000000000000000000000029")
        assertThat(lines).contains("#EXT-X-KEY:METHOD=AES-128,URI=\"file:/cache/key-1.key\",IV=0x0000000000000000000000000000002a")
        assertThat(lines).contains("#EXT-X-KEY:METHOD=NONE")
        assertThat(lines.filter { it == "#EXT-X-MAP:URI=\"file:/c/init-a.mp4\"" }).hasSize(1)
        assertThat(lines.filter { it == "#EXT-X-MAP:URI=\"file:/c/init-b.mp4\"" }).hasSize(1)
        // One for the discontinuity-sequence change, one for the missed segment 44.
        assertThat(lines.count { it == "#EXT-X-DISCONTINUITY" }).isEqualTo(2)
        assertThat(lines.indexOf("#EXT-X-DISCONTINUITY")).isLessThan(lines.indexOf("file:/c/v-3.m4s"))
        assertThat(lines.indexOf("#EXT-X-DISCONTINUITY")).isGreaterThan(lines.indexOf("file:/c/v-2.m4s"))
        assertThat(lines.last { it.isNotBlank() }).isEqualTo("#EXT-X-ENDLIST")
    }

    @Test
    fun `explicit IV is carried unchanged`() {
        val key = HlsKeyInfo("AES-128", "file:/k", iv = "0xABC", keyFormat = null, keyFormatVersions = null)
        val playlist = buildHlsSnapshotMediaPlaylist(
            listOf(
                HlsSnapshotSegment("file:/a.ts", 6_000L, 1L, 0L, key = key),
                HlsSnapshotSegment("file:/b.ts", 6_000L, 2L, 0L, key = key)
            )
        )

        assertThat(playlist.lines().count { it.startsWith("#EXT-X-KEY") }).isEqualTo(1)
        assertThat(playlist).contains("IV=0xABC")
        assertThat(playlist).doesNotContain("#EXT-X-DISCONTINUITY")
    }

    @Test
    fun `master selects the variant's default audio rendition and the snapshot master references both`() {
        val master = parseHlsTimeshiftPlaylist(
            base,
            """
            #EXTM3U
            #EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="aac",NAME="English",LANGUAGE="en",DEFAULT=YES,AUTOSELECT=YES,URI="audio/en.m3u8"
            #EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="aac",NAME="Deutsch",LANGUAGE="de",DEFAULT=NO,URI="audio/de.m3u8"
            #EXT-X-STREAM-INF:BANDWIDTH=800000,CODECS="avc1.4d401f,mp4a.40.2",RESOLUTION=640x360,AUDIO="aac"
            low.m3u8
            #EXT-X-STREAM-INF:BANDWIDTH=2500000,CODECS="avc1.640028,mp4a.40.2",RESOLUTION=1280x720,AUDIO="aac"
            mid.m3u8
            #EXT-X-STREAM-INF:BANDWIDTH=6000000,CODECS="avc1.640032,mp4a.40.2",RESOLUTION=1920x1080,AUDIO="aac"
            high.m3u8
            """.trimIndent()
        ) as ParsedHlsPlaylist.Master

        assertThat(master.variantUrl).isEqualTo("https://cdn.example/live/chan/mid.m3u8")
        assertThat(master.audio!!.uri).isEqualTo("https://cdn.example/live/chan/audio/en.m3u8")

        val snapshotMaster = buildHlsSnapshotMasterPlaylist("file:/s/video.m3u8", "file:/s/audio.m3u8", master.variantAttributes, master.audio!!)
        assertThat(snapshotMaster).contains("URI=\"file:/s/audio.m3u8\"")
        assertThat(snapshotMaster).contains("LANGUAGE=\"en\"")
        assertThat(snapshotMaster).contains("CODECS=\"avc1.640028,mp4a.40.2\"")
        assertThat(snapshotMaster).contains("AUDIO=\"timeshift-audio\"")
        assertThat(snapshotMaster.lines()).contains("file:/s/video.m3u8")
    }

    @Test
    fun `muxed audio rendition without uri needs no separate capture`() {
        val master = parseHlsTimeshiftPlaylist(
            base,
            """
            #EXTM3U
            #EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="a",NAME="Main",DEFAULT=YES
            #EXT-X-STREAM-INF:BANDWIDTH=1000,AUDIO="a"
            v.m3u8
            """.trimIndent()
        ) as ParsedHlsPlaylist.Master

        assertThat(master.audio).isNull()
    }

    @Test
    fun `local file extension follows the remote segment`() {
        assertThat(hlsLocalFileExtension("https://h/a/seg1.aac?x=1")).isEqualTo("aac")
        assertThat(hlsLocalFileExtension("https://h/a/seg1.m4s")).isEqualTo("m4s")
        assertThat(hlsLocalFileExtension("https://h/a/segment")).isEqualTo("ts")
    }
}
