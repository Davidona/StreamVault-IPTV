package com.streamvault.app.tvinput

import android.net.Uri
import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.StreamType
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class TvInputChannelUriTest {
    @Test
    fun `stream type is read from the path so a query or fragment does not hide it`() {
        assertThat(inferTvInputStreamType("http://h/ch1/index.m3u8?token=abc")).isEqualTo(StreamType.HLS)
        assertThat(inferTvInputStreamType("http://h/live/1.ts?u=x#t")).isEqualTo(StreamType.MPEG_TS)
        assertThat(inferTvInputStreamType("https://h/manifest.MPD?x=1")).isEqualTo(StreamType.DASH)
        assertThat(inferTvInputStreamType("http://h/a.isml/Manifest?x=1")).isEqualTo(StreamType.SMOOTH_STREAMING)
        assertThat(inferTvInputStreamType("rtsp://h/stream")).isEqualTo(StreamType.RTSP)
        assertThat(inferTvInputStreamType("http://h/play?file=index.m3u8x")).isEqualTo(StreamType.PROGRESSIVE)
        assertThat(inferTvInputStreamType("http://h/ch1/index.m3u8")).isEqualTo(StreamType.HLS)
    }

    @Test
    fun `numeric channel uri yields its row id`() {
        assertThat(parseTvInputChannelId(Uri.parse("content://android.media.tv/channel/42"))).isEqualTo(42L)
    }

    @Test
    fun `non numeric last segment yields null instead of throwing`() {
        assertThat(parseTvInputChannelId(Uri.parse("content://android.media.tv/channel/passthrough"))).isNull()
    }

    @Test
    fun `opaque and path less uris yield null instead of throwing`() {
        assertThat(parseTvInputChannelId(Uri.parse("mailto:someone@example.com"))).isNull()
        assertThat(parseTvInputChannelId(Uri.parse("content://android.media.tv"))).isNull()
    }

    @Test
    fun `zero and negative ids are rejected`() {
        assertThat(parseTvInputChannelId(Uri.parse("content://android.media.tv/channel/0"))).isNull()
        assertThat(parseTvInputChannelId(Uri.parse("content://android.media.tv/channel/-5"))).isNull()
    }
}
