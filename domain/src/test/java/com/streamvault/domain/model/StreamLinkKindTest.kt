package com.streamvault.domain.model

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class StreamLinkKindTest {

    private val iptvList = """
        #EXTM3U url-tvg="http://epg.example/guide.xml"
        #EXTINF:-1 tvg-id="bbc1" tvg-name="BBC One" tvg-logo="http://logo.example/bbc1.png" group-title="UK",BBC One
        http://provider.example:8080/live/user/pass/101.ts
        #EXTINF:-1 tvg-id="bbc2" tvg-name="BBC Two" group-title="UK",BBC Two
        http://provider.example:8080/live/user/pass/102.ts
    """.trimIndent()

    private val plainList = """
        #EXTM3U
        #EXTINF:-1,News
        http://a.example/news
        #EXTINF:-1,Sport
        https://b.example/sport/index.m3u8
        #EXTINF:-1,Movies
        http://c.example/movies
    """.trimIndent()

    private val hlsMaster = """
        #EXTM3U
        #EXT-X-STREAM-INF:BANDWIDTH=800000,RESOLUTION=640x360
        low/index.m3u8
        #EXT-X-STREAM-INF:BANDWIDTH=2400000,RESOLUTION=1280x720
        high/index.m3u8
    """.trimIndent()

    private val hlsMedia = """
        #EXTM3U
        #EXT-X-VERSION:3
        #EXT-X-TARGETDURATION:6
        #EXT-X-MEDIA-SEQUENCE:100
        #EXTINF:6.0,
        http://cdn.example/seg100.ts
        #EXTINF:6.0,
        http://cdn.example/seg101.ts
    """.trimIndent()

    private fun latin1(vararg bytes: Int): String =
        String(ByteArray(bytes.size) { bytes[it].toByte() }, Charsets.ISO_8859_1)

    @Test
    fun `iptv list with attributes is a provider playlist`() {
        assertThat(classifyStreamLinkHead("audio/x-mpegurl", iptvList)).isEqualTo(StreamLinkKind.PROVIDER_PLAYLIST)
        assertThat(classifyStreamLinkHead(null, iptvList)).isEqualTo(StreamLinkKind.PROVIDER_PLAYLIST)
    }

    @Test
    fun `plain list of several absolute urls is a provider playlist`() {
        assertThat(classifyStreamLinkHead("text/plain; charset=utf-8", plainList))
            .isEqualTo(StreamLinkKind.PROVIDER_PLAYLIST)
    }

    @Test
    fun `bom and leading whitespace are tolerated`() {
        assertThat(classifyStreamLinkHead(null, "﻿\n  $iptvList")).isEqualTo(StreamLinkKind.PROVIDER_PLAYLIST)
        // A UTF-8 BOM decoded as Latin-1.
        assertThat(classifyStreamLinkHead(null, latin1(0xEF, 0xBB, 0xBF) + iptvList))
            .isEqualTo(StreamLinkKind.PROVIDER_PLAYLIST)
    }

    @Test
    fun `a head cut off mid-file still classifies and a half-read last entry is ignored`() {
        val cut = iptvList.substring(0, iptvList.indexOf("102.ts") + 2)
        assertThat(classifyStreamLinkHead(null, cut)).isEqualTo(StreamLinkKind.PROVIDER_PLAYLIST)
        val cutInTag = "#EXTM3U\n#EXTINF:-1 tvg-id=\"a\" group-title=\"UK\",Chan\nhttp://p.example/1\n#EXTINF:-1 tvg-i"
        assertThat(classifyStreamLinkHead(null, cutInTag)).isEqualTo(StreamLinkKind.PROVIDER_PLAYLIST)
    }

    @Test
    fun `hls master and media playlists are streams`() {
        assertThat(classifyStreamLinkHead("application/vnd.apple.mpegurl", hlsMaster)).isEqualTo(StreamLinkKind.STREAM)
        assertThat(classifyStreamLinkHead(null, hlsMedia)).isEqualTo(StreamLinkKind.STREAM)
    }

    @Test
    fun `any hls marker wins over iptv attributes`() {
        val mixed = hlsMedia.replace("#EXTINF:6.0,\nhttp://cdn.example/seg100.ts", "#EXTINF:-1 group-title=\"x\",a\nhttp://cdn.example/seg100.ts")
        assertThat(classifyStreamLinkHead(null, mixed)).isEqualTo(StreamLinkKind.STREAM)
    }

    @Test
    fun `segment lists without hls tags and single entry lists are not providers`() {
        val segments = "#EXTM3U\n#EXTINF:6.0,\nhttp://cdn.example/a.ts\n#EXTINF:6.0,\nhttp://cdn.example/b.ts\n"
        assertThat(classifyStreamLinkHead(null, segments)).isNotEqualTo(StreamLinkKind.PROVIDER_PLAYLIST)
        val single = "#EXTM3U\n#EXTINF:-1,One\nhttp://a.example/live\n"
        assertThat(classifyStreamLinkHead(null, single)).isNotEqualTo(StreamLinkKind.PROVIDER_PLAYLIST)
    }

    @Test
    fun `mpeg-ts bytes are a stream`() {
        val ts = StringBuilder()
        repeat(3) {
            ts.append('G')
            repeat(187) { ts.append(latin1(0x00, 0x11, 0x22)[it % 3]) }
        }
        assertThat(classifyStreamLinkHead("application/octet-stream", ts.toString())).isEqualTo(StreamLinkKind.STREAM)
    }

    @Test
    fun `mp4 ftyp is a stream`() {
        val mp4 = latin1(0, 0, 0, 0x18) + "ftypisom" + latin1(0, 0, 2, 0) + "isomiso2avc1mp41"
        assertThat(classifyStreamLinkHead(null, mp4)).isEqualTo(StreamLinkKind.STREAM)
    }

    @Test
    fun `media content types and dash are streams`() {
        assertThat(classifyStreamLinkHead("video/mp2t", "")).isEqualTo(StreamLinkKind.STREAM)
        assertThat(classifyStreamLinkHead("audio/aacp", "ICY")).isEqualTo(StreamLinkKind.STREAM)
        assertThat(classifyStreamLinkHead("application/dash+xml", "")).isEqualTo(StreamLinkKind.STREAM)
        assertThat(classifyStreamLinkHead("text/xml", "<?xml version=\"1.0\"?>\n<MPD type=\"dynamic\">"))
            .isEqualTo(StreamLinkKind.STREAM)
    }

    @Test
    fun `html, errors and empty bodies are unknown`() {
        assertThat(classifyStreamLinkHead("text/html", "<!DOCTYPE html><html><body>Login</body></html>"))
            .isEqualTo(StreamLinkKind.UNKNOWN)
        assertThat(classifyStreamLinkHead("application/json", "{\"error\":\"forbidden\"}")).isEqualTo(StreamLinkKind.UNKNOWN)
        assertThat(classifyStreamLinkHead(null, "")).isEqualTo(StreamLinkKind.UNKNOWN)
        assertThat(classifyStreamLinkHead("audio/x-mpegurl", "")).isEqualTo(StreamLinkKind.UNKNOWN)
        assertThat(classifyStreamLinkHead(null, "#EXTM3U\n")).isEqualTo(StreamLinkKind.UNKNOWN)
    }
}
