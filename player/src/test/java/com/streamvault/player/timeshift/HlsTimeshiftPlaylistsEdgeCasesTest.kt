package com.streamvault.player.timeshift

import com.google.common.truth.Truth.assertThat
import java.io.IOException
import java.util.Locale
import org.junit.Assert.assertThrows
import org.junit.Test

/** Parser, capture cursor and snapshot generation edge cases for HLS live rewind. */
class HlsTimeshiftPlaylistsEdgeCasesTest {

    private val base = "https://cdn.example/live/chan/index.m3u8"

    private fun media(text: String) = parseHlsTimeshiftPlaylist(base, text) as ParsedHlsPlaylist.Media

    private fun master(text: String) = parseHlsTimeshiftPlaylist(base, text) as ParsedHlsPlaylist.Master

    /** A live window of [count] segments named `<prefix><sequence>.ts` starting at [startSequence]. */
    private fun window(startSequence: Long, count: Int, durationSeconds: Int = 2, target: Int = 2, prefix: String = "s"): ParsedHlsPlaylist.Media {
        val text = buildString {
            appendLine("#EXTM3U")
            appendLine("#EXT-X-TARGETDURATION:$target")
            appendLine("#EXT-X-MEDIA-SEQUENCE:$startSequence")
            for (i in 0 until count) {
                appendLine("#EXTINF:$durationSeconds.0,")
                appendLine("$prefix${startSequence + i}.ts")
            }
        }
        return media(text)
    }

    // ---- attributes ----

    @Test
    fun `attribute parsing keeps commas inside quoted values`() {
        val attributes = parseHlsAttributes("#EXT-X-KEY:METHOD=AES-128,URI=\"https://k/x?a=1,b=2\",IV=0x01")

        assertThat(attributes["METHOD"]).isEqualTo("AES-128")
        assertThat(attributes["URI"]).isEqualTo("https://k/x?a=1,b=2")
        assertThat(attributes["IV"]).isEqualTo("0x01")
    }

    @Test
    fun `attribute parsing of a tag without attributes is empty`() {
        assertThat(parseHlsAttributes("#EXT-X-DISCONTINUITY")).isEmpty()
        assertThat(parseHlsAttributes("#EXT-X-MAP:")).isEmpty()
    }

    // ---- media playlist defaults ----

    @Test
    fun `a bare playlist gets default target duration, sequence and segment duration`() {
        val playlist = media("#EXTM3U\nseg.ts\n")

        assertThat(playlist.targetDurationSeconds).isEqualTo(6)
        assertThat(playlist.mediaSequence).isEqualTo(0L)
        assertThat(playlist.endList).isFalse()
        assertThat(playlist.segments.single().durationMs).isEqualTo(6_000L)
        assertThat(playlist.segments.single().uri).isEqualTo("https://cdn.example/live/chan/seg.ts")
    }

    @Test
    fun `end list and invalid numeric tags are handled`() {
        val playlist = media(
            """
            #EXTM3U
            #EXT-X-TARGETDURATION:abc
            #EXT-X-MEDIA-SEQUENCE:xyz
            #EXTINF:nonsense,
            a.ts
            #EXT-X-ENDLIST
            """
        )

        assertThat(playlist.endList).isTrue()
        assertThat(playlist.targetDurationSeconds).isEqualTo(6)
        assertThat(playlist.mediaSequence).isEqualTo(0L)
        assertThat(playlist.segments.single().durationMs).isEqualTo(6_000L)
    }

    @Test
    fun `segment durations are read in milliseconds and never drop below one`() {
        val playlist = media(
            """
            #EXTM3U
            #EXTINF:4.5,title
            a.ts
            #EXTINF:2.0,
            b.ts
            #EXTINF:0,
            c.ts
            """
        )

        assertThat(playlist.segments.map { it.durationMs }).containsExactly(4_500L, 2_000L, 1L).inOrder()
    }

    @Test
    fun `media sequence numbers start at the declared sequence and increase by one`() {
        val playlist = window(startSequence = 1_000L, count = 3)

        assertThat(playlist.mediaSequence).isEqualTo(1_000L)
        assertThat(playlist.segments.map { it.mediaSequence }).containsExactly(1_000L, 1_001L, 1_002L).inOrder()
    }

    @Test
    fun `relative, absolute and root relative segment uris resolve against the playlist`() {
        val playlist = media(
            """
            #EXTM3U
            ../other/a.ts
            https://elsewhere.example/b.ts
            /abs/c.ts?token=x
            """
        )

        assertThat(playlist.segments.map { it.uri }).containsExactly(
            "https://cdn.example/live/other/a.ts",
            "https://elsewhere.example/b.ts",
            "https://cdn.example/abs/c.ts?token=x"
        ).inOrder()
    }

    @Test
    fun `discontinuities advance the absolute discontinuity sequence of later segments`() {
        val playlist = media(
            """
            #EXTM3U
            #EXT-X-DISCONTINUITY-SEQUENCE:5
            a.ts
            #EXT-X-DISCONTINUITY
            b.ts
            c.ts
            #EXT-X-DISCONTINUITY
            d.ts
            """
        )

        assertThat(playlist.discontinuitySequence).isEqualTo(5L)
        assertThat(playlist.segments.map { it.discontinuitySequence }).containsExactly(5L, 6L, 6L, 7L).inOrder()
    }

    // ---- byte ranges ----

    @Test
    fun `an implicit byte range continues after the previous range of the same resource`() {
        val playlist = media(
            """
            #EXTM3U
            #EXT-X-BYTERANGE:100@10
            #EXTINF:2.0,
            media.ts
            #EXT-X-BYTERANGE:50
            #EXTINF:2.0,
            media.ts
            #EXT-X-BYTERANGE:30
            #EXTINF:2.0,
            other.ts
            #EXTINF:2.0,
            media.ts
            """
        )

        val (first, second, other, plain) = playlist.segments
        assertThat(first.byteRange).isEqualTo(HlsByteRange(100L, 10L))
        assertThat(second.byteRange).isEqualTo(HlsByteRange(50L, 110L))
        assertThat(other.byteRange).isEqualTo(HlsByteRange(30L, 0L))
        assertThat(plain.byteRange).isNull()
    }

    @Test
    fun `a byte range renders its inclusive range header`() {
        assertThat(HlsByteRange(length = 100L, offset = 50L).rangeHeader).isEqualTo("bytes=50-149")
        assertThat(HlsByteRange(length = 1L, offset = 0L).rangeHeader).isEqualTo("bytes=0-0")
    }

    @Test
    fun `dedupe keys separate byte ranges of the same uri`() {
        val a = RemoteHlsSegment("https://h/m.ts", 1_000L, byteRange = HlsByteRange(10L, 0L))
        val b = RemoteHlsSegment("https://h/m.ts", 1_000L, byteRange = HlsByteRange(10L, 10L))
        val whole = RemoteHlsSegment("https://h/m.ts", 1_000L)

        assertThat(setOf(a.dedupeKey, b.dedupeKey, whole.dedupeKey)).hasSize(3)
        assertThat(HlsMapInfo("https://h/i.mp4", null).dedupeKey)
            .isNotEqualTo(HlsMapInfo("https://h/i.mp4", HlsByteRange(5L, 0L)).dedupeKey)
    }

    // ---- keys and maps ----

    @Test
    fun `key localizability depends on method, uri and key format`() {
        fun key(method: String = "AES-128", uri: String? = "https://k/1", format: String? = null) =
            HlsKeyInfo(method, uri, iv = null, keyFormat = format, keyFormatVersions = null)

        assertThat(key().isLocalizable).isTrue()
        assertThat(key(format = "IDENTITY").isLocalizable).isTrue()
        assertThat(key(format = "com.apple.streamingkeydelivery").isLocalizable).isFalse()
        assertThat(key(uri = null).isLocalizable).isFalse()
        assertThat(key(method = "none").isLocalizable).isFalse()
    }

    @Test
    fun `a key stays in effect until it changes and a relative key uri resolves`() {
        val playlist = media(
            """
            #EXTM3U
            #EXT-X-KEY:METHOD=AES-128,URI="keys/1.key"
            a.ts
            b.ts
            #EXT-X-KEY:METHOD=AES-128,URI="keys/2.key",IV=0x02
            c.ts
            #EXT-X-KEY:METHOD=NONE
            d.ts
            """
        )

        val (a, b, c, d) = playlist.segments
        assertThat(a.key!!.uri).isEqualTo("https://cdn.example/live/chan/keys/1.key")
        assertThat(b.key).isEqualTo(a.key)
        assertThat(c.key!!.uri).isEqualTo("https://cdn.example/live/chan/keys/2.key")
        assertThat(c.key!!.iv).isEqualTo("0x02")
        assertThat(d.key).isNull()
    }

    @Test
    fun `a map without a uri clears nothing and yields no map`() {
        val playlist = media(
            """
            #EXTM3U
            #EXT-X-MAP:BYTERANGE="10@0"
            a.m4s
            """
        )

        assertThat(playlist.segments.single().map).isNull()
    }

    @Test
    fun `a changed map applies only to the following segments`() {
        val playlist = media(
            """
            #EXTM3U
            #EXT-X-MAP:URI="init-a.mp4"
            a.m4s
            #EXT-X-MAP:URI="init-b.mp4"
            b.m4s
            """
        )

        assertThat(playlist.segments.map { it.map!!.uri }).containsExactly(
            "https://cdn.example/live/chan/init-a.mp4",
            "https://cdn.example/live/chan/init-b.mp4"
        ).inOrder()
    }

    // ---- master playlists ----

    @Test
    fun `a master without any variant uri is rejected`() {
        assertThrows(IOException::class.java) {
            parseHlsTimeshiftPlaylist(base, "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=1000\n")
        }
        assertThrows(IOException::class.java) {
            parseHlsTimeshiftPlaylist(base, "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=1000\n#EXT-X-ENDLIST\n")
        }
    }

    @Test
    fun `variant choice is the middle bandwidth regardless of listing order`() {
        val chosen = master(
            """
            #EXTM3U
            #EXT-X-STREAM-INF:BANDWIDTH=5000
            hi.m3u8
            #EXT-X-STREAM-INF:BANDWIDTH=1000
            lo.m3u8
            #EXT-X-STREAM-INF:BANDWIDTH=3000
            mid.m3u8
            """
        )

        assertThat(chosen.variantUrl).endsWith("/mid.m3u8")
    }

    @Test
    fun `with two variants the higher bandwidth is chosen and one variant is used as is`() {
        val two = master("#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=100\nlo.m3u8\n#EXT-X-STREAM-INF:BANDWIDTH=200\nhi.m3u8\n")
        val one = master("#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=100\nonly.m3u8\n")

        assertThat(two.variantUrl).endsWith("/hi.m3u8")
        assertThat(one.variantUrl).endsWith("/only.m3u8")
    }

    @Test
    fun `four variants choose the third lowest and a missing bandwidth counts as zero`() {
        val chosen = master(
            """
            #EXTM3U
            #EXT-X-STREAM-INF:BANDWIDTH=400
            d.m3u8
            #EXT-X-STREAM-INF:CODECS="avc1"
            none.m3u8
            #EXT-X-STREAM-INF:BANDWIDTH=300
            c.m3u8
            #EXT-X-STREAM-INF:BANDWIDTH=200
            b.m3u8
            """
        )

        // Sorted: none(0), b(200), c(300), d(400); index 4 / 2 = 2 -> c.
        assertThat(chosen.variantUrl).endsWith("/c.m3u8")
    }

    @Test
    fun `a stream inf followed by a tag instead of a uri is skipped`() {
        val chosen = master(
            """
            #EXTM3U
            #EXT-X-STREAM-INF:BANDWIDTH=100
            #EXT-X-STREAM-INF:BANDWIDTH=200
            real.m3u8
            """
        )

        assertThat(chosen.variantUrl).endsWith("/real.m3u8")
    }

    @Test
    fun `audio rendition falls back to autoselect and then to the first of the group`() {
        val autoselect = master(
            """
            #EXTM3U
            #EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="a",NAME="First",URI="first.m3u8"
            #EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="a",NAME="Second",AUTOSELECT=YES,URI="second.m3u8"
            #EXT-X-STREAM-INF:BANDWIDTH=1,AUDIO="a"
            v.m3u8
            """
        )
        val first = master(
            """
            #EXTM3U
            #EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="a",NAME="Only",CHANNELS="2",URI="only.m3u8"
            #EXT-X-STREAM-INF:BANDWIDTH=1,AUDIO="a"
            v.m3u8
            """
        )

        assertThat(autoselect.audio!!.name).isEqualTo("Second")
        assertThat(first.audio!!.uri).endsWith("/only.m3u8")
        assertThat(first.audio!!.channels).isEqualTo("2")
    }

    @Test
    fun `default flag is matched case insensitively`() {
        val chosen = master(
            """
            #EXTM3U
            #EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="a",NAME="Other",URI="other.m3u8"
            #EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="a",NAME="Main",DEFAULT=yes,URI="main.m3u8"
            #EXT-X-STREAM-INF:BANDWIDTH=1,AUDIO="a"
            v.m3u8
            """
        )

        assertThat(chosen.audio!!.name).isEqualTo("Main")
    }

    @Test
    fun `no separate audio is captured when the group is missing, mismatched or not audio`() {
        val noAttribute = master(
            """
            #EXTM3U
            #EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="a",NAME="x",DEFAULT=YES,URI="x.m3u8"
            #EXT-X-STREAM-INF:BANDWIDTH=1
            v.m3u8
            """
        )
        val mismatched = master(
            """
            #EXTM3U
            #EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="a",NAME="x",DEFAULT=YES,URI="x.m3u8"
            #EXT-X-STREAM-INF:BANDWIDTH=1,AUDIO="b"
            v.m3u8
            """
        )
        val subtitlesOnly = master(
            """
            #EXTM3U
            #EXT-X-MEDIA:TYPE=SUBTITLES,GROUP-ID="a",NAME="x",DEFAULT=YES,URI="x.m3u8"
            #EXT-X-STREAM-INF:BANDWIDTH=1,AUDIO="a"
            v.m3u8
            """
        )

        assertThat(noAttribute.audio).isNull()
        assertThat(mismatched.audio).isNull()
        assertThat(subtitlesOnly.audio).isNull()
    }

    @Test
    fun `a default rendition that is muxed means there is nothing separate to capture`() {
        val chosen = master(
            """
            #EXTM3U
            #EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="a",NAME="Muxed",DEFAULT=YES
            #EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="a",NAME="Alt",URI="alt.m3u8"
            #EXT-X-STREAM-INF:BANDWIDTH=1,AUDIO="a"
            v.m3u8
            """
        )

        assertThat(chosen.audio).isNull()
    }

    // ---- capture cursor ----

    @Test
    fun `an empty playlist selects nothing`() {
        val empty = media("#EXTM3U\n#EXT-X-TARGETDURATION:2\n")

        assertThat(HlsCaptureCursor().selectNew(empty)).isEmpty()
    }

    @Test
    fun `the first pass keeps only the last target durations of the window`() {
        val cursor = HlsCaptureCursor()

        val selected = cursor.selectNew(window(startSequence = 100L, count = 10))

        // Target 2 s x 3 durations = 6 s = three 2 s segments.
        assertThat(selected.map { it.mediaSequence }).containsExactly(107L, 108L, 109L).inOrder()
    }

    @Test
    fun `a single segment longer than the first pass budget is still captured`() {
        val cursor = HlsCaptureCursor()

        val selected = cursor.selectNew(window(startSequence = 0L, count = 1, durationSeconds = 20, target = 2))

        assertThat(selected).hasSize(1)
    }

    @Test
    fun `a custom first pass depth is honoured and at least one segment is always kept`() {
        assertThat(HlsCaptureCursor(firstPassTargetDurations = 1).selectNew(window(0L, 10)).map { it.mediaSequence })
            .containsExactly(9L)
        assertThat(HlsCaptureCursor(firstPassTargetDurations = 0).selectNew(window(0L, 10)).map { it.mediaSequence })
            .containsExactly(9L)
    }

    @Test
    fun `after the first pass every new segment is selected without the depth limit`() {
        val cursor = HlsCaptureCursor()
        cursor.selectNew(window(0L, 3)).forEach(cursor::markCaptured)

        val next = cursor.selectNew(window(1L, 12))

        assertThat(next.map { it.mediaSequence }).containsExactlyElementsIn((3L..12L).toList()).inOrder()
    }

    @Test
    fun `renumbered segments with an already captured uri are not fetched again`() {
        val cursor = HlsCaptureCursor()
        val first = media("#EXTM3U\n#EXT-X-MEDIA-SEQUENCE:5\n#EXTINF:2.0,\na.ts\n")
        cursor.selectNew(first).forEach(cursor::markCaptured)
        val renumbered = media("#EXTM3U\n#EXT-X-MEDIA-SEQUENCE:6\n#EXTINF:2.0,\na.ts\n#EXTINF:2.0,\nb.ts\n")

        val next = cursor.selectNew(renumbered)

        assertThat(next.map { it.uri.substringAfterLast('/') }).containsExactly("b.ts")
    }

    @Test
    fun `a backwards sequence with familiar segments is not a restart`() {
        val cursor = HlsCaptureCursor()
        cursor.selectNew(window(10L, 3)).forEach(cursor::markCaptured)
        val rewound = media("#EXTM3U\n#EXT-X-MEDIA-SEQUENCE:3\n#EXTINF:2.0,\ns11.ts\n#EXTINF:2.0,\ns99.ts\n")

        assertThat(cursor.selectNew(rewound)).isEmpty()
        assertThat(cursor.lastMediaSequence).isEqualTo(12L)
    }

    @Test
    fun `restart is reported once on the first captured segment after it`() {
        val cursor = HlsCaptureCursor()
        cursor.selectNew(window(100L, 3)).forEach { assertThat(cursor.markCaptured(it)).isFalse() }
        val restarted = cursor.selectNew(window(0L, 2, prefix = "n"))

        assertThat(restarted).isNotEmpty()
        assertThat(cursor.markCaptured(restarted.first())).isTrue()
        assertThat(cursor.markCaptured(restarted.last())).isFalse()
    }

    @Test
    fun `same uri with different byte ranges are both selected`() {
        val cursor = HlsCaptureCursor()
        val playlist = media(
            """
            #EXTM3U
            #EXT-X-TARGETDURATION:2
            #EXT-X-BYTERANGE:100@0
            #EXTINF:2.0,
            m.ts
            #EXT-X-BYTERANGE:100@100
            #EXTINF:2.0,
            m.ts
            """
        )

        assertThat(cursor.selectNew(playlist)).hasSize(2)
    }

    @Test
    fun `remembered segments are bounded and the oldest are forgotten`() {
        val cursor = HlsCaptureCursor(maxRememberedSegments = 2)
        cursor.selectNew(window(1L, 3, target = 6)).forEach(cursor::markCaptured)

        // s1 was forgotten; s3 is still remembered. Both appear again with newer sequence numbers.
        val replay = media("#EXTM3U\n#EXT-X-MEDIA-SEQUENCE:20\n#EXTINF:2.0,\ns3.ts\n#EXTINF:2.0,\ns1.ts\n")

        assertThat(cursor.selectNew(replay).map { it.uri.substringAfterLast('/') }).containsExactly("s1.ts")
    }

    @Test
    fun `the last captured sequence never moves backwards`() {
        val cursor = HlsCaptureCursor()
        val segments = window(10L, 3).segments

        cursor.markCaptured(segments[2])
        cursor.markCaptured(segments[0])

        assertThat(cursor.lastMediaSequence).isEqualTo(12L)
    }

    // ---- snapshot media playlist ----

    private fun segment(
        n: Long,
        durationMs: Long = 4_000L,
        discontinuity: Long = 0L,
        force: Boolean = false,
        key: HlsKeyInfo? = null,
        map: String? = null
    ) = HlsSnapshotSegment("file:/c/v-$n.ts", durationMs, n, discontinuity, force, key, map)

    @Test
    fun `an empty snapshot is a valid ended playlist`() {
        val playlist = buildHlsSnapshotMediaPlaylist(emptyList())

        assertThat(playlist).contains("#EXT-X-TARGETDURATION:1")
        assertThat(playlist).contains("#EXT-X-ENDLIST")
        assertThat(playlist).doesNotContain("#EXTINF")
    }

    @Test
    fun `target duration rounds up to whole seconds`() {
        assertThat(buildHlsSnapshotMediaPlaylist(listOf(segment(1, 4_000L)))).contains("#EXT-X-TARGETDURATION:4\n")
        assertThat(buildHlsSnapshotMediaPlaylist(listOf(segment(1, 4_001L)))).contains("#EXT-X-TARGETDURATION:5\n")
        assertThat(buildHlsSnapshotMediaPlaylist(listOf(segment(1, 1L)))).contains("#EXT-X-TARGETDURATION:1\n")
    }

    @Test
    fun `extinf uses a dot decimal separator whatever the device locale is`() {
        val original = Locale.getDefault()
        try {
            Locale.setDefault(Locale.GERMANY)
            val playlist = buildHlsSnapshotMediaPlaylist(listOf(segment(1, 1_234L)))
            assertThat(playlist).contains("#EXTINF:1.234,")
        } finally {
            Locale.setDefault(original)
        }
    }

    @Test
    fun `forced discontinuity marks the boundary before the segment but never before the first`() {
        val playlist = buildHlsSnapshotMediaPlaylist(
            listOf(segment(1, force = true), segment(2), segment(3, force = true))
        ).lines()

        assertThat(playlist.count { it == "#EXT-X-DISCONTINUITY" }).isEqualTo(1)
        assertThat(playlist.indexOf("#EXT-X-DISCONTINUITY")).isEqualTo(playlist.indexOf("file:/c/v-3.ts") - 2)
    }

    @Test
    fun `leaving encryption writes a single method none and later clear segments add nothing`() {
        val key = HlsKeyInfo("AES-128", "file:/k", iv = "0x1", keyFormat = null, keyFormatVersions = null)
        val playlist = buildHlsSnapshotMediaPlaylist(
            listOf(segment(1, key = key), segment(2, key = key), segment(3), segment(4))
        ).lines()

        assertThat(playlist.count { it == "#EXT-X-KEY:METHOD=NONE" }).isEqualTo(1)
        assertThat(playlist.count { it.startsWith("#EXT-X-KEY:METHOD=AES-128") }).isEqualTo(1)
    }

    @Test
    fun `a new key uri writes a new key line and key format attributes are preserved`() {
        val first = HlsKeyInfo("SAMPLE-AES", "file:/k1", iv = "0xA", keyFormat = "identity", keyFormatVersions = "1")
        val second = first.copy(uri = "file:/k2")
        val playlist = buildHlsSnapshotMediaPlaylist(listOf(segment(1, key = first), segment(2, key = second))).lines()

        assertThat(playlist).contains(
            "#EXT-X-KEY:METHOD=SAMPLE-AES,URI=\"file:/k1\",IV=0xA,KEYFORMAT=\"identity\",KEYFORMATVERSIONS=\"1\""
        )
        assertThat(playlist).contains(
            "#EXT-X-KEY:METHOD=SAMPLE-AES,URI=\"file:/k2\",IV=0xA,KEYFORMAT=\"identity\",KEYFORMATVERSIONS=\"1\""
        )
    }

    @Test
    fun `discontinuity key and map are written in that order before the segment`() {
        val key = HlsKeyInfo("AES-128", "file:/k", iv = "0x1", keyFormat = null, keyFormatVersions = null)
        val lines = buildHlsSnapshotMediaPlaylist(
            listOf(
                segment(1),
                segment(2, discontinuity = 1L, key = key, map = "file:/c/init.mp4")
            )
        ).lines()

        val segmentIndex = lines.indexOf("file:/c/v-2.ts")
        assertThat(lines[segmentIndex - 1]).startsWith("#EXTINF")
        assertThat(lines[segmentIndex - 2]).startsWith("#EXT-X-MAP")
        assertThat(lines[segmentIndex - 3]).startsWith("#EXT-X-KEY")
        assertThat(lines[segmentIndex - 4]).isEqualTo("#EXT-X-DISCONTINUITY")
    }

    @Test
    fun `an init segment returning to an earlier one is declared again`() {
        val lines = buildHlsSnapshotMediaPlaylist(
            listOf(
                segment(1, map = "file:/c/a.mp4"),
                segment(2, map = "file:/c/b.mp4"),
                segment(3, map = "file:/c/a.mp4")
            )
        ).lines()

        assertThat(lines.count { it.startsWith("#EXT-X-MAP") }).isEqualTo(3)
    }

    @Test
    fun `snapshot always declares version six and starts its own sequence at zero`() {
        val playlist = buildHlsSnapshotMediaPlaylist(listOf(segment(900)))

        assertThat(playlist).contains("#EXT-X-VERSION:6")
        assertThat(playlist).contains("#EXT-X-MEDIA-SEQUENCE:0")
    }

    // ---- implicit IV and master snapshot ----

    @Test
    fun `implicit iv is the sequence as a 128 bit big endian hex number`() {
        assertThat(implicitHlsIv(0L)).isEqualTo("0x" + "0".repeat(32))
        assertThat(implicitHlsIv(255L)).isEqualTo("0x" + "0".repeat(30) + "ff")
        assertThat(implicitHlsIv(Long.MAX_VALUE)).isEqualTo("0x0000000000000000" + "7fffffffffffffff")
        assertThat(implicitHlsIv(1L)).hasLength(34)
    }

    private val variant = mapOf("BANDWIDTH" to "2500000", "CODECS" to "avc1.640028,mp4a.40.2", "RESOLUTION" to "1280x720", "FRAME-RATE" to "25")

    @Test
    fun `snapshot master carries variant attributes and falls back to defaults`() {
        val full = buildHlsSnapshotMasterPlaylist(
            "file:/s/v.m3u8", "file:/s/a.m3u8", variant, HlsAudioRendition("u", "English", "en", "2")
        )
        val sparse = buildHlsSnapshotMasterPlaylist(
            "file:/s/v.m3u8", "file:/s/a.m3u8", mapOf("BANDWIDTH" to "bad"), HlsAudioRendition("u", null, null, null)
        )

        assertThat(full).contains("BANDWIDTH=2500000,CODECS=\"avc1.640028,mp4a.40.2\",RESOLUTION=1280x720,FRAME-RATE=25,AUDIO=\"timeshift-audio\"")
        assertThat(full).contains("NAME=\"English\",LANGUAGE=\"en\",CHANNELS=\"2\",DEFAULT=YES,AUTOSELECT=YES")
        assertThat(sparse).contains("#EXT-X-STREAM-INF:BANDWIDTH=1,AUDIO=\"timeshift-audio\"")
        assertThat(sparse).contains("NAME=\"audio\"")
        assertThat(sparse).doesNotContain("LANGUAGE=")
        assertThat(sparse).doesNotContain("CHANNELS=")
    }

    @Test
    fun `audio name falls back to the language and blank values are ignored`() {
        val playlist = buildHlsSnapshotMasterPlaylist(
            "file:/s/v.m3u8", "file:/s/a.m3u8", variant, HlsAudioRendition("u", "  ", "de", " ")
        )

        assertThat(playlist).contains("NAME=\"de\",LANGUAGE=\"de\"")
        assertThat(playlist).doesNotContain("CHANNELS=")
    }

    @Test
    fun `quotes and line breaks in names cannot break the master playlist`() {
        val playlist = buildHlsSnapshotMasterPlaylist(
            "file:/s/v.m3u8", "file:/s/a.m3u8", variant, HlsAudioRendition("u", "He said \"hi\"\r\nbye", "en", null)
        )

        assertThat(playlist).contains("NAME=\"He said hi  bye\"")
        assertThat(playlist.lines().count { it.startsWith("#EXT-X-MEDIA") }).isEqualTo(1)
    }

    // ---- local extension ----

    @Test
    fun `local extension is lower cased, bounded and sanitised`() {
        assertThat(hlsLocalFileExtension("https://h/a/SEG.TS")).isEqualTo("ts")
        assertThat(hlsLocalFileExtension("https://h/a/seg.mpeg4")).isEqualTo("mpeg4")
        assertThat(hlsLocalFileExtension("https://h/a/seg.abcdef")).isEqualTo("ts")
        assertThat(hlsLocalFileExtension("https://h/a/seg.t-s")).isEqualTo("ts")
        assertThat(hlsLocalFileExtension("https://h/a/seg.")).isEqualTo("ts")
        assertThat(hlsLocalFileExtension("https://h/a/seg", fallback = "bin")).isEqualTo("bin")
        assertThat(hlsLocalFileExtension("https://h/a b/seg.aac")).isEqualTo("ts")
        assertThat(hlsLocalFileExtension("https://h/a/seg.m4s#frag.ts")).isEqualTo("m4s")
    }
}
