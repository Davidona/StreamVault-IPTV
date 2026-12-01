package com.streamvault.player.playback

import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.StreamInfo
import com.streamvault.domain.model.StreamType
import org.junit.Test

class StreamTypeResolverEdgeCasesTest {

    private fun resolve(url: String, mime: String? = null, live: Boolean = false) =
        StreamTypeResolver.resolve(url, mime, live)

    @Test
    fun `scheme decides rtsp and local files regardless of case`() {
        assertThat(resolve("RTSP://host/stream")).isEqualTo(ResolvedStreamType.RTSP)
        assertThat(resolve("rtsps://host/stream.m3u8")).isEqualTo(ResolvedStreamType.RTSP)
        assertThat(resolve("file:///sdcard/rec/show.m3u8")).isEqualTo(ResolvedStreamType.HLS)
        assertThat(resolve("file:///sdcard/rec/show.ts")).isEqualTo(ResolvedStreamType.PROGRESSIVE)
        assertThat(resolve("content://media/external/video/1")).isEqualTo(ResolvedStreamType.PROGRESSIVE)
    }

    @Test
    fun `mime type wins over a misleading url extension`() {
        assertThat(resolve("http://h/stream.mp4", "application/vnd.apple.mpegurl")).isEqualTo(ResolvedStreamType.HLS)
        assertThat(resolve("http://h/stream.mp4", "Application/X-MpegURL; charset=utf-8")).isEqualTo(ResolvedStreamType.HLS)
        assertThat(resolve("http://h/stream.m3u8", "application/dash+xml")).isEqualTo(ResolvedStreamType.DASH)
    }

    @Test
    fun `generic xml mime type is smooth streaming only for an ism path`() {
        assertThat(resolve("http://h/vod/video.ism/manifest", "text/xml")).isEqualTo(ResolvedStreamType.SMOOTH_STREAMING)
        assertThat(resolve("http://h/vod/video.xml", "text/xml")).isEqualTo(ResolvedStreamType.UNKNOWN)
    }

    @Test
    fun `uppercase urls and extensions are normalised`() {
        assertThat(resolve("HTTP://H/Live/CH.M3U8")).isEqualTo(ResolvedStreamType.HLS)
        assertThat(resolve("http://h/VOD/Movie.MKV")).isEqualTo(ResolvedStreamType.PROGRESSIVE)
        assertThat(resolve("http://h/manifest.MPD")).isEqualTo(ResolvedStreamType.DASH)
    }

    @Test
    fun `query and fragment never leak into the path decision`() {
        assertThat(resolve("http://h/vod/movie.mp4?redirect=/x.m3u8")).isEqualTo(ResolvedStreamType.PROGRESSIVE)
        assertThat(resolve("http://h/vod/movie.mp4#frag.m3u8")).isEqualTo(ResolvedStreamType.PROGRESSIVE)
    }

    @Test
    fun `query hints select the type for extensionless urls`() {
        assertThat(resolve("http://h/play?extension=m3u8")).isEqualTo(ResolvedStreamType.HLS)
        assertThat(resolve("http://h/play?output=m3u8&token=1")).isEqualTo(ResolvedStreamType.HLS)
        assertThat(resolve("http://h/play?type=ts")).isEqualTo(ResolvedStreamType.MPEG_TS_LIVE)
        assertThat(resolve("http://h/play?format=TS")).isEqualTo(ResolvedStreamType.MPEG_TS_LIVE)
        assertThat(resolve("http://h/play?extension=mp4")).isEqualTo(ResolvedStreamType.UNKNOWN)
    }

    @Test
    fun `an unparsable url falls back to the raw text`() {
        assertThat(resolve("http://h/my channel/stream.m3u8")).isEqualTo(ResolvedStreamType.HLS)
        assertThat(resolve("http://h/my channel/clip.mp4")).isEqualTo(ResolvedStreamType.PROGRESSIVE)
        assertThat(resolve("")).isEqualTo(ResolvedStreamType.UNKNOWN)
    }

    @Test
    fun `m3u8 anywhere in the path is hls`() {
        assertThat(resolve("http://h/hls/stream.m3u8/index")).isEqualTo(ResolvedStreamType.HLS)
    }

    @Test
    fun `smooth streaming manifests are recognised by path`() {
        assertThat(resolve("http://h/a.isml/manifest")).isEqualTo(ResolvedStreamType.SMOOTH_STREAMING)
        assertThat(resolve("http://h/a.ism")).isEqualTo(ResolvedStreamType.SMOOTH_STREAMING)
    }

    @Test
    fun `an on demand ts file still resolves as mpeg ts at this layer`() {
        // The engine uses the playback content kind to treat it as a seekable file.
        assertThat(resolve("http://h/movie/1.ts")).isEqualTo(ResolvedStreamType.MPEG_TS_LIVE)
    }

    @Test
    fun `live paths without an extension are mpeg ts only when marked live`() {
        assertThat(resolve("http://h/live/user/pass/123", live = true)).isEqualTo(ResolvedStreamType.MPEG_TS_LIVE)
        assertThat(resolve("http://h/live/user/pass/123", live = false)).isEqualTo(ResolvedStreamType.UNKNOWN)
    }

    @Test
    fun `live paths with a progressive extension stay progressive`() {
        assertThat(resolve("http://h/live/user/pass/123.mp4", live = true)).isEqualTo(ResolvedStreamType.PROGRESSIVE)
    }

    @Test
    fun `live alias segments resolve to hls regardless of case`() {
        assertThat(resolve("http://h/live/user/pass/index", live = true)).isEqualTo(ResolvedStreamType.HLS)
        assertThat(resolve("http://h/live/user/pass/HD", live = true)).isEqualTo(ResolvedStreamType.HLS)
        assertThat(resolve("http://h/live/user/pass/4k", live = true)).isEqualTo(ResolvedStreamType.HLS)
        assertThat(resolve("http://h/live/user/pass/hd", live = false)).isEqualTo(ResolvedStreamType.UNKNOWN)
    }

    @Test
    fun `declared stream type overrides url inspection`() {
        fun info(type: StreamType, url: String = "http://h/anything.mp4") = StreamInfo(url = url, streamType = type)

        assertThat(StreamTypeResolver.resolve(info(StreamType.HLS))).isEqualTo(ResolvedStreamType.HLS)
        assertThat(StreamTypeResolver.resolve(info(StreamType.DASH))).isEqualTo(ResolvedStreamType.DASH)
        assertThat(StreamTypeResolver.resolve(info(StreamType.SMOOTH_STREAMING))).isEqualTo(ResolvedStreamType.SMOOTH_STREAMING)
        assertThat(StreamTypeResolver.resolve(info(StreamType.MPEG_TS))).isEqualTo(ResolvedStreamType.MPEG_TS_LIVE)
        assertThat(StreamTypeResolver.resolve(info(StreamType.PROGRESSIVE, "http://h/x.m3u8"))).isEqualTo(ResolvedStreamType.PROGRESSIVE)
        assertThat(StreamTypeResolver.resolve(info(StreamType.RTSP, "http://h/x"))).isEqualTo(ResolvedStreamType.RTSP)
    }

    @Test
    fun `undeclared stream info with a live path or catch up url is treated as live`() {
        val live = StreamInfo(url = "http://h/live/u/p/55")
        val catchUp = StreamInfo(url = "http://h/timeshift/u/p/55", catchUpUrl = "http://h/catchup")
        val vod = StreamInfo(url = "http://h/movie/u/p/55")

        assertThat(StreamTypeResolver.resolve(live)).isEqualTo(ResolvedStreamType.MPEG_TS_LIVE)
        // A catch-up url alone does not add a /live/ path, so extensionless stays unknown.
        assertThat(StreamTypeResolver.resolve(catchUp)).isEqualTo(ResolvedStreamType.UNKNOWN)
        assertThat(StreamTypeResolver.resolve(vod)).isEqualTo(ResolvedStreamType.UNKNOWN)
    }

    @Test
    fun `stream info mime type is applied for an undeclared stream`() {
        val info = StreamInfo(url = "http://h/play/abc")

        assertThat(StreamTypeResolver.resolve(info, "application/x-mpegURL")).isEqualTo(ResolvedStreamType.HLS)
    }
}
