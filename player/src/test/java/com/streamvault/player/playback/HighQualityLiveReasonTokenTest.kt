package com.streamvault.player.playback

import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.PlaybackContentKind
import com.streamvault.domain.model.StreamInfo
import com.streamvault.domain.model.StreamType
import org.junit.Test

/** Whole-token matching for the large live buffer selection (review finding: substring matches on ids and tokens). */
class HighQualityLiveReasonTokenTest {

    private fun reason(title: String?, url: String, ext: String? = null): String? =
        PlaybackBufferPolicies.highQualityLiveHlsReason(
            StreamInfo(
                url = url,
                title = title,
                containerExtension = ext,
                streamType = StreamType.HLS,
                playbackContentKind = PlaybackContentKind.LIVE
            )
        )

    @Test
    fun `no stream info means no reason`() {
        assertThat(PlaybackBufferPolicies.highQualityLiveHlsReason(null)).isNull()
    }

    @Test
    fun `plain metadata yields no reason`() {
        assertThat(reason(null, "https://h.invalid/live/1.m3u8")).isNull()
        assertThat(reason("Sports HD", "https://h.invalid/live/1.m3u8")).isNull()
        assertThat(reason("Movies 1080p", "https://h.invalid/live/1.m3u8")).isNull()
    }

    @Test
    fun `reasons are reported in priority order`() {
        assertThat(reason("4K HDR UHD 2160p 2160", "https://h.invalid/live/1.m3u8")).isEqualTo("metadata-2160p")
        assertThat(reason("4K HDR UHD 2160", "https://h.invalid/live/1.m3u8")).isEqualTo("metadata-2160")
        assertThat(reason("4K HDR UHD", "https://h.invalid/live/1.m3u8")).isEqualTo("metadata-uhd")
        assertThat(reason("4K HDR", "https://h.invalid/live/1.m3u8")).isEqualTo("metadata-4k")
        assertThat(reason("HDR", "https://h.invalid/live/1.m3u8")).isEqualTo("metadata-hdr")
    }

    @Test
    fun `punctuation and case around a token still match`() {
        assertThat(reason("[4K] Sport", "https://h.invalid/live/1.m3u8")).isEqualTo("metadata-4k")
        assertThat(reason("Sport (UHD)", "https://h.invalid/live/1.m3u8")).isEqualTo("metadata-uhd")
        assertThat(reason("HDR-10 feed", "https://h.invalid/live/1.m3u8")).isEqualTo("metadata-hdr")
        assertThat(reason("4k_sport", "https://h.invalid/live/1.m3u8")).isEqualTo("metadata-4k")
        assertThat(reason("|UHD| Channel", "https://h.invalid/live/1.m3u8")).isEqualTo("metadata-uhd")
    }

    @Test
    fun `tokens glued to other letters or digits do not match`() {
        assertThat(reason("HDR10 feed", "https://h.invalid/live/1.m3u8")).isNull()
        assertThat(reason("Ultra-HD", "https://h.invalid/live/1.m3u8")).isNull()
        assertThat(reason("Sport 2160i", "https://h.invalid/live/1.m3u8")).isNull()
        assertThat(reason("Sport 12160", "https://h.invalid/live/1.m3u8")).isNull()
        assertThat(reason("Sport4K", "https://h.invalid/live/1.m3u8")).isNull()
    }

    @Test
    fun `a numeric token alone matches the bare resolution`() {
        assertThat(reason("Sport 2160", "https://h.invalid/live/1.m3u8")).isEqualTo("metadata-2160")
    }

    @Test
    fun `path segments count but query and fragment are ignored`() {
        assertThat(reason("Sport", "https://h.invalid/live/4K/ch1.m3u8")).isEqualTo("metadata-4k")
        assertThat(reason("Sport", "https://h.invalid/live/ch1.m3u8?quality=2160p")).isNull()
        assertThat(reason("Sport", "https://h.invalid/live/ch1.m3u8#hdr")).isNull()
        assertThat(reason("Sport", "https://h.invalid/live/ch1.m3u8?x=1#frag?uhd")).isNull()
    }

    @Test
    fun `container extension is searched as a token`() {
        assertThat(reason("Sport", "https://h.invalid/live/1", ext = "hdr")).isEqualTo("metadata-hdr")
        assertThat(reason("Sport", "https://h.invalid/live/1", ext = "m3u8")).isNull()
    }

    @Test
    fun `an empty title with an opaque path has no tokens of interest`() {
        assertThat(reason("", "https://h.invalid/")).isNull()
    }
}
