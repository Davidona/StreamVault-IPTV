@file:androidx.media3.common.util.UnstableApi

package com.streamvault.player.playback

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.exoplayer.hls.playlist.HlsMediaPlaylist
import androidx.media3.exoplayer.hls.playlist.HlsMultivariantPlaylist
import com.google.common.truth.Truth.assertThat
import java.io.ByteArrayInputStream
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class LenientHlsPlaylistParserFactoryTest {
    @Test
    fun `manual floor is added only when source target and window leave segment safety margin`() {
        val twelveSecondPlaylist = mediaPlaylist(
            targetDurationSeconds = 2,
            segmentCount = 6,
            serverControl = "CAN-BLOCK-RELOAD=YES,HOLD-BACK=6.0"
        )

        val playlist = parse(twelveSecondPlaylist, stabilityTargetOffsetMs = 10_000L)

        assertThat(playlist.startOffsetUs).isEqualTo(2_000_000L)
        assertThat(playlist.hasPositiveStartOffset).isFalse()
        assertThat(playlist.preciseStart).isFalse()
        assertThat(playlist.serverControl.holdBackUs).isEqualTo(6_000_000L)
        assertThat(playlist.durationUs).isEqualTo(12_000_000L)
    }

    @Test
    fun `short published window remains unchanged`() {
        val playlist = parse(
            mediaPlaylist(targetDurationSeconds = 2, segmentCount = 3, serverControl = "HOLD-BACK=6.0"),
            stabilityTargetOffsetMs = 10_000L
        )

        assertThat(playlist.startOffsetUs).isEqualTo(C.TIME_UNSET)
        assertThat(playlist.serverControl.holdBackUs).isEqualTo(6_000_000L)
    }

    @Test
    fun `window shorter than the request is clamped to keep one segment before the start`() {
        // 8 x 2 s = 16 s window; a 30 s request becomes 14 s, above the 6 s source target.
        val playlist = parse(
            mediaPlaylist(targetDurationSeconds = 2, segmentCount = 8),
            stabilityTargetOffsetMs = 30_000L
        )

        assertThat(playlist.durationUs).isEqualTo(16_000_000L)
        assertThat(playlist.startOffsetUs).isEqualTo(2_000_000L)
    }

    @Test
    fun `long window gets the full requested target`() {
        val playlist = parse(
            mediaPlaylist(targetDurationSeconds = 2, segmentCount = 30),
            stabilityTargetOffsetMs = 30_000L
        )

        assertThat(playlist.durationUs).isEqualTo(60_000_000L)
        assertThat(playlist.startOffsetUs).isEqualTo(30_000_000L)
    }

    @Test
    fun `clamped target that does not exceed the source target is not applied`() {
        // 5 x 2 s = 10 s window leaves 8 s; the 6 s source target stays, 8 s is still deeper.
        val deeper = parse(
            mediaPlaylist(targetDurationSeconds = 2, segmentCount = 5),
            stabilityTargetOffsetMs = 30_000L
        )
        assertThat(deeper.startOffsetUs).isEqualTo(2_000_000L)

        // 6 x 6 s = 36 s window leaves 30 s, but a 15 s request is below the 18 s source target.
        val shallower = parse(
            mediaPlaylist(targetDurationSeconds = 6, segmentCount = 6),
            stabilityTargetOffsetMs = 15_000L
        )
        assertThat(shallower.startOffsetUs).isEqualTo(C.TIME_UNSET)
    }

    @Test
    fun `larger normal three target duration reserve is not lowered`() {
        val playlist = parse(
            mediaPlaylist(targetDurationSeconds = 6, segmentCount = 6),
            stabilityTargetOffsetMs = 10_000L
        )

        assertThat(playlist.startOffsetUs).isEqualTo(C.TIME_UNSET)
        assertThat(playlist.durationUs).isEqualTo(36_000_000L)
    }

    @Test
    fun `larger explicit hold back is not lowered`() {
        val playlist = parse(
            mediaPlaylist(targetDurationSeconds = 2, segmentCount = 12, serverControl = "HOLD-BACK=18.0"),
            stabilityTargetOffsetMs = 10_000L
        )

        assertThat(playlist.startOffsetUs).isEqualTo(C.TIME_UNSET)
        assertThat(playlist.serverControl.holdBackUs).isEqualTo(18_000_000L)
    }

    @Test
    fun `explicit provider start offsets are preserved`() {
        for (offset in listOf("5.0", "-5.0")) {
            val input = mediaPlaylist(
                targetDurationSeconds = 2,
                segmentCount = 12,
                startOffsetSeconds = offset,
                serverControl = "HOLD-BACK=6.0"
            )
            val parsedProviderStart = parse(input, stabilityTargetOffsetMs = null).startOffsetUs
            val playlist = parse(
                input,
                stabilityTargetOffsetMs = 10_000L
            )

            assertThat(playlist.startOffsetUs).isEqualTo(parsedProviderStart)
        }
    }

    @Test
    fun `finite vod and event playlists remain unchanged`() {
        val vod = parse(
            mediaPlaylist(
                targetDurationSeconds = 2,
                segmentCount = 12,
                playlistType = "VOD",
                endList = true
            ),
            stabilityTargetOffsetMs = 10_000L
        )
        val event = parse(
            mediaPlaylist(targetDurationSeconds = 2, segmentCount = 12, playlistType = "EVENT"),
            stabilityTargetOffsetMs = 10_000L
        )

        assertThat(vod.startOffsetUs).isEqualTo(C.TIME_UNSET)
        assertThat(vod.hasEndTag).isTrue()
        assertThat(event.startOffsetUs).isEqualTo(C.TIME_UNSET)
        assertThat(event.playlistType).isEqualTo(HlsMediaPlaylist.PLAYLIST_TYPE_EVENT)
    }

    @Test
    fun `plain live playlist gets floor while absent server control remains absent`() {
        val playlist = parse(
            mediaPlaylist(targetDurationSeconds = 2, segmentCount = 6),
            stabilityTargetOffsetMs = 10_000L
        )

        assertThat(playlist.startOffsetUs).isEqualTo(2_000_000L)
        assertThat(playlist.serverControl.holdBackUs).isEqualTo(C.TIME_UNSET)
    }

    @Test
    fun `part hold back remains intact and controls the source target when valid`() {
        val playlist = parse(
            mediaPlaylist(
                targetDurationSeconds = 2,
                segmentCount = 6,
                partTargetSeconds = 0.5,
                serverControl = "HOLD-BACK=18.0,PART-HOLD-BACK=4.0"
            ),
            stabilityTargetOffsetMs = 10_000L
        )

        assertThat(playlist.startOffsetUs).isEqualTo(2_000_000L)
        assertThat(playlist.serverControl.holdBackUs).isEqualTo(18_000_000L)
        assertThat(playlist.serverControl.partHoldBackUs).isEqualTo(4_000_000L)
    }

    @Test
    fun `floor clone preserves playlist timeline and segment metadata`() {
        val originalText = mediaPlaylist(
            targetDurationSeconds = 2,
            segmentCount = 6,
            serverControl = "CAN-BLOCK-RELOAD=YES,HOLD-BACK=6.0",
            discontinuitySequence = 7,
            mediaSequence = 44
        )
        val original = parse(originalText, stabilityTargetOffsetMs = null)
        val floored = parse(originalText, stabilityTargetOffsetMs = 10_000L)

        assertThat(floored.startOffsetUs).isEqualTo(2_000_000L)
        assertThat(floored.baseUri).isEqualTo(original.baseUri)
        assertThat(floored.tags).containsExactlyElementsIn(original.tags)
        assertThat(floored.mediaSequence).isEqualTo(original.mediaSequence)
        assertThat(floored.discontinuitySequence).isEqualTo(original.discontinuitySequence)
        assertThat(floored.hasDiscontinuitySequence).isEqualTo(original.hasDiscontinuitySequence)
        assertThat(floored.durationUs).isEqualTo(original.durationUs)
        assertThat(floored.targetDurationUs).isEqualTo(original.targetDurationUs)
        assertThat(floored.serverControl.holdBackUs).isEqualTo(original.serverControl.holdBackUs)
        assertThat(floored.segments.map { it.url }).containsExactlyElementsIn(original.segments.map { it.url })
        assertThat(floored.segments.map { it.durationUs })
            .containsExactlyElementsIn(original.segments.map { it.durationUs })
        assertThat(floored.segments.map { it.relativeStartTimeUs })
            .containsExactlyElementsIn(original.segments.map { it.relativeStartTimeUs })
    }

    @Test
    fun `video only variant codecs are dropped so muxed audio is discovered from segments`() {
        // Playlist shape from GitHub #384: MP2 audio muxed in the segments, not declared.
        val playlist = parseMultivariant(
            """
            #EXTM3U
            #EXT-X-STREAM-INF:AVERAGE-BANDWIDTH=2210000,BANDWIDTH=2770000,RESOLUTION=1024x576,FRAME-RATE=25.000,CODECS="avc1.4d401e",CLOSED-CAPTIONS=NONE
            tracks-v1a1/mono.m3u8
            """.trimIndent()
        )

        val variant = playlist.variants.single()
        assertThat(variant.format.codecs).isNull()
        assertThat(variant.url.toString()).isEqualTo("https://example.test/tracks-v1a1/mono.m3u8")
        assertThat(variant.format.bitrate).isEqualTo(2_770_000)
        assertThat(variant.format.averageBitrate).isEqualTo(2_210_000)
        assertThat(variant.format.width).isEqualTo(1024)
        assertThat(variant.format.height).isEqualTo(576)
        assertThat(variant.format.frameRate).isEqualTo(25f)
        assertThat(playlist.muxedCaptionFormats).isEmpty()
    }

    @Test
    fun `codecs attribute is dropped wherever it sits in the attribute list`() {
        val playlist = parseMultivariant(
            """
            #EXTM3U
            #EXT-X-STREAM-INF:CODECS="avc1.64001f",BANDWIDTH=1500000
            first.m3u8
            #EXT-X-STREAM-INF:BANDWIDTH=800000, CODECS="hvc1.1.6.L93.B0"
            last.m3u8
            #EXT-X-STREAM-INF:BANDWIDTH=3000000,SUPPLEMENTAL-CODECS="dvh1.08.07/db4h",CODECS="hvc1.2.4.L150.B0",RESOLUTION=1920x1080
            dolby.m3u8
            """.trimIndent()
        )

        assertThat(playlist.variants.map { it.format.codecs }).containsExactly(null, null, null)
        assertThat(playlist.variants.map { it.format.bitrate }).containsExactly(1_500_000, 800_000, 3_000_000)
        assertThat(playlist.variants[2].format.height).isEqualTo(1080)
    }

    @Test
    fun `variants that declare an audio codec keep their codecs`() {
        val playlist = parseMultivariant(
            """
            #EXTM3U
            #EXT-X-STREAM-INF:BANDWIDTH=2770000,CODECS="avc1.4d401e,mp4a.40.2"
            av.m3u8
            #EXT-X-STREAM-INF:BANDWIDTH=128000,CODECS="mp4a.40.2"
            audio-only.m3u8
            """.trimIndent()
        )

        assertThat(playlist.variants.map { it.format.codecs })
            .containsExactly("avc1.4d401e,mp4a.40.2", "mp4a.40.2")
            .inOrder()
    }

    @Test
    fun `video only variants keep codecs when audio comes from separate renditions`() {
        val playlist = parseMultivariant(
            """
            #EXTM3U
            #EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="aud",NAME="English",DEFAULT=YES,URI="audio/en.m3u8"
            #EXT-X-STREAM-INF:BANDWIDTH=2770000,CODECS="avc1.4d401e",AUDIO="aud"
            video.m3u8
            """.trimIndent()
        )

        assertThat(playlist.variants.single().format.codecs).isEqualTo("avc1.4d401e")
        assertThat(playlist.audios).hasSize(1)
    }

    @Test
    fun `video only variant codecs are dropped when the audio rendition is muxed`() {
        val playlist = parseMultivariant(
            """
            #EXTM3U
            #EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="aud",NAME="Main",DEFAULT=YES
            #EXT-X-STREAM-INF:BANDWIDTH=2770000,CODECS="avc1.4d401e",AUDIO="aud"
            video.m3u8
            """.trimIndent()
        )

        assertThat(playlist.variants.single().format.codecs).isNull()
        assertThat(playlist.audios).isEmpty()
    }

    @Test
    fun `variants without codecs and media playlists are unchanged`() {
        val playlist = parseMultivariant(
            """
            #EXTM3U
            #EXT-X-STREAM-INF:BANDWIDTH=2770000,RESOLUTION=1280x720
            plain.m3u8
            """.trimIndent()
        )
        val mediaText = mediaPlaylist(targetDurationSeconds = 2, segmentCount = 3)

        assertThat(playlist.variants.single().format.codecs).isNull()
        assertThat(playlist.variants.single().format.height).isEqualTo(720)
        assertThat(parse(mediaText, stabilityTargetOffsetMs = null).segments).hasSize(3)
    }

    private fun parseMultivariant(text: String): HlsMultivariantPlaylist {
        val parser = LenientHlsPlaylistParserFactory().createPlaylistParser()
        return parser.parse(
            Uri.parse("https://example.test/index.m3u8"),
            ByteArrayInputStream(text.toByteArray(Charsets.UTF_8))
        ) as HlsMultivariantPlaylist
    }

    private fun parse(text: String, stabilityTargetOffsetMs: Long?): HlsMediaPlaylist {
        val parser = LenientHlsPlaylistParserFactory(stabilityTargetOffsetMs).createPlaylistParser()
        return parser.parse(
            Uri.parse("https://example.test/live.m3u8"),
            ByteArrayInputStream(text.toByteArray(Charsets.UTF_8))
        ) as HlsMediaPlaylist
    }

    private fun mediaPlaylist(
        targetDurationSeconds: Int,
        segmentCount: Int,
        serverControl: String? = null,
        playlistType: String? = null,
        startOffsetSeconds: String? = null,
        partTargetSeconds: Double? = null,
        endList: Boolean = false,
        discontinuitySequence: Int = 0,
        mediaSequence: Int = 0
    ): String = buildString {
        appendLine("#EXTM3U")
        appendLine("#EXT-X-VERSION:6")
        appendLine("#EXT-X-TARGETDURATION:$targetDurationSeconds")
        appendLine("#EXT-X-MEDIA-SEQUENCE:$mediaSequence")
        if (discontinuitySequence != 0) appendLine("#EXT-X-DISCONTINUITY-SEQUENCE:$discontinuitySequence")
        playlistType?.let { appendLine("#EXT-X-PLAYLIST-TYPE:$it") }
        startOffsetSeconds?.let { appendLine("#EXT-X-START:TIME-OFFSET=$it,PRECISE=YES") }
        partTargetSeconds?.let { appendLine("#EXT-X-PART-INF:PART-TARGET=$it") }
        serverControl?.let { appendLine("#EXT-X-SERVER-CONTROL:$it") }
        repeat(segmentCount) { index ->
            appendLine("#EXTINF:$targetDurationSeconds.0,")
            appendLine("segment${mediaSequence + index}.ts")
        }
        if (endList) appendLine("#EXT-X-ENDLIST")
    }
}
