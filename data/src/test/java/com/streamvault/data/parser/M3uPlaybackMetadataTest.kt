package com.streamvault.data.parser

import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.DrmScheme
import com.streamvault.domain.model.StreamType
import org.junit.Test

class M3uPlaybackMetadataTest {

    @Test
    fun `widevine URL metadata normalizes Kodi directives`() {
        val builder = M3uPlaybackMetadataBuilder()
        builder.applyDirective("#KODIPROP:inputstream.adaptive.manifest_type=mpd")
        builder.applyDirective("#KODIPROP:inputstream.adaptive.license_type=com.widevine.alpha")
        builder.applyDirective("#KODIPROP:inputstream.adaptive.license_key=https://tv.example/live/key/144?q=high")

        val metadata = builder.build()!!

        assertThat(metadata.manifestType).isEqualTo(StreamType.DASH)
        assertThat(metadata.drmScheme).isEqualTo(DrmScheme.WIDEVINE)
        assertThat(metadata.licenseUrl).isEqualTo("https://tv.example/live/key/144?q=high")
        assertThat(metadata.staticClearKeyLicense).isNull()
    }

    @Test
    fun `static ClearKey hex pair normalizes to unpadded base64url`() {
        val builder = M3uPlaybackMetadataBuilder()
        builder.applyDirective("#KODIPROP:inputstream.adaptive.manifest_type=mpd")
        builder.applyDirective("#KODIPROP:inputstream.adaptive.license_type=clearkey")
        builder.applyDirective(
            "#KODIPROP:inputstream.adaptive.license_key=" +
                "00112233445566778899aabbccddeeff:ffeeddccbbaa99887766554433221100"
        )

        val key = builder.build()!!.staticClearKeyLicense!!.keys.single()

        assertThat(key.keyIdBase64Url).isEqualTo("ABEiM0RVZneImaq7zN3u_w")
        assertThat(key.keyBase64Url).isEqualTo("_-7dzLuqmYh3ZlVEMyIRAA")
    }

    @Test
    fun `headers and vlc properties are merged with later values winning`() {
        val builder = M3uPlaybackMetadataBuilder()
        builder.applyDirective(
            "#KODIPROP:inputstream.adaptive.common_headers=User-Agent=Kodi%2F21&Referer=https%3A%2F%2Fone.example%2F"
        )
        builder.applyDirective(
            "#KODIPROP:inputstream.adaptive.stream_headers=Referer=https%3A%2F%2Ftwo.example%2F"
        )
        builder.applyDirective("#EXTVLCOPT:http-user-agent=Mozilla/5.0")
        builder.applyDirective("#EXTVLCOPT:http-referrer=https://three.example/")

        val metadata = builder.build()!!

        assertThat(metadata.commonHeaders["User-Agent"]).isEqualTo("Kodi/21")
        assertThat(metadata.streamHeaders["Referer"]).isEqualTo("https://two.example/")
        assertThat(metadata.userAgent).isEqualTo("Mozilla/5.0")
        assertThat(metadata.referer).isEqualTo("https://three.example/")
    }

    @Test
    fun `pipe formatted remote license key keeps URL and license headers`() {
        val builder = M3uPlaybackMetadataBuilder()
        builder.applyDirective("#KODIPROP:inputstream.adaptive.license_type=widevine")
        builder.applyDirective(
            "#KODIPROP:inputstream.adaptive.license_key=" +
                "https://license.example/key|Authorization=Bearer%20token&Content-Type=application%2Fjson|R{SSM}"
        )

        val metadata = builder.build()!!

        assertThat(metadata.licenseUrl).isEqualTo("https://license.example/key")
        assertThat(metadata.licenseHeaders["Authorization"]).isEqualTo("Bearer token")
        assertThat(metadata.licenseHeaders["Content-Type"]).isEqualTo("application/json")
    }

    @Test
    fun `codec round trip keeps normalized metadata`() {
        val builder = M3uPlaybackMetadataBuilder()
        builder.applyDirective("#KODIPROP:inputstream.adaptive.manifest_type=mpd")
        builder.applyDirective("#KODIPROP:inputstream.adaptive.license_type=org.w3.clearkey")
        builder.applyDirective(
            "#KODIPROP:inputstream.adaptive.license_key=" +
                "00112233445566778899aabbccddeeff:ffeeddccbbaa99887766554433221100"
        )
        builder.applyDirective("#EXTVLCOPT:http-user-agent=Mozilla/5.0")

        val original = builder.build()!!
        val decoded = M3uPlaybackMetadataCodec.decode(M3uPlaybackMetadataCodec.encode(original))

        assertThat(decoded).isEqualTo(original)
    }

    @Test
    fun `malformed static key is discarded without discarding headers`() {
        val builder = M3uPlaybackMetadataBuilder()
        builder.applyDirective("#KODIPROP:inputstream.adaptive.license_type=clearkey")
        builder.applyDirective("#KODIPROP:inputstream.adaptive.license_key=bad:key")
        builder.applyDirective("#EXTVLCOPT:http-user-agent=Mozilla/5.0")

        val metadata = builder.build()!!

        assertThat(metadata.staticClearKeyLicense).isNull()
        assertThat(metadata.userAgent).isEqualTo("Mozilla/5.0")
    }

    @Test
    fun `EXTHTTP JSON headers become request headers`() {
        val builder = M3uPlaybackMetadataBuilder()
        builder.applyDirective(
            "#EXTHTTP:{\"Cookie\":\"hdntl=exp=1~acl=%2f*~hmac=ab\",\"Origin\":\"https://www.example.com\"," +
                "\"Referer\":\"https://www.example.com/\",\"User-Agent\":\"Example/1.0\",\"X-Count\":3}"
        )

        val metadata = builder.build()!!

        assertThat(metadata.commonHeaders).containsExactly(
            "Cookie", "hdntl=exp=1~acl=%2f*~hmac=ab",
            "Origin", "https://www.example.com"
        )
        assertThat(metadata.referer).isEqualTo("https://www.example.com/")
        assertThat(metadata.userAgent).isEqualTo("Example/1.0")
    }

    @Test
    fun `malformed EXTHTTP is ignored`() {
        val builder = M3uPlaybackMetadataBuilder()
        builder.applyDirective("#EXTHTTP:{\"Cookie\":")
        builder.applyDirective("#EXTHTTP:[\"Cookie\"]")

        assertThat(builder.build()).isNull()
    }

    @Test
    fun `Kodi mimetype declares the stream type`() {
        mapOf(
            "application/dash+xml" to StreamType.DASH,
            "application/x-mpegURL" to StreamType.HLS,
            "application/vnd.apple.mpegurl; charset=utf-8" to StreamType.HLS,
            "application/vnd.ms-sstr+xml" to StreamType.SMOOTH_STREAMING,
            "video/mp2t" to StreamType.MPEG_TS
        ).forEach { (mime, expected) ->
            val builder = M3uPlaybackMetadataBuilder()
            builder.applyDirective("#KODIPROP:mimetype=$mime")
            assertThat(builder.build()?.manifestType).isEqualTo(expected)
        }
        val unknown = M3uPlaybackMetadataBuilder()
        unknown.applyDirective("#KODIPROP:mimetype=video/mp4")
        assertThat(unknown.build()).isNull()
    }

    @Test
    fun `explicit manifest_type wins over mimetype in either order`() {
        listOf(
            listOf("#KODIPROP:mimetype=application/x-mpegURL", "#KODIPROP:inputstream.adaptive.manifest_type=mpd"),
            listOf("#KODIPROP:inputstream.adaptive.manifest_type=mpd", "#KODIPROP:mimetype=application/x-mpegURL")
        ).forEach { lines ->
            val builder = M3uPlaybackMetadataBuilder()
            lines.forEach(builder::applyDirective)
            assertThat(builder.build()?.manifestType).isEqualTo(StreamType.DASH)
        }
    }

    @Test
    fun `codec round trip keeps smooth streaming and MPEG-TS stream types`() {
        listOf(StreamType.SMOOTH_STREAMING, StreamType.MPEG_TS).forEach { type ->
            val encoded = M3uPlaybackMetadataCodec.encode(M3uPlaybackMetadata(manifestType = type))
            assertThat(M3uPlaybackMetadataCodec.decode(encoded)?.manifestType).isEqualTo(type)
        }
    }

    @Test
    fun `vlc http-origin becomes an Origin header`() {
        val builder = M3uPlaybackMetadataBuilder()
        builder.applyDirective("#EXTVLCOPT:http-origin=https://www.example.com")

        assertThat(builder.build()!!.commonHeaders).containsExactly("Origin", "https://www.example.com")
    }

    @Test
    fun `Kodi 22 drm JSON gives the Widevine license URL and URL-encoded headers`() {
        val builder = M3uPlaybackMetadataBuilder()
        builder.applyDirective(
            "#KODIPROP:inputstream.adaptive.drm={\"com.widevine.alpha\":{\"license\":" +
                "{\"server_url\":\"https://license.example/acquire?id=1\"," +
                "\"req_headers\":\"User-Agent=Mozilla%2F5.0+%28TV%29&X-Token=a%2Bb\"}}}"
        )

        val metadata = builder.build()!!

        assertThat(metadata.drmScheme).isEqualTo(DrmScheme.WIDEVINE)
        assertThat(metadata.licenseUrl).isEqualTo("https://license.example/acquire?id=1")
        assertThat(metadata.licenseUrlFromManifest).isFalse()
        assertThat(metadata.licenseHeaders).containsExactly(
            "User-Agent", "Mozilla/5.0 (TV)",
            "X-Token", "a+b"
        )
    }

    @Test
    fun `Kodi 22 drm JSON ClearKey keyids become static keys`() {
        val builder = M3uPlaybackMetadataBuilder()
        builder.applyDirective(
            "#KODIPROP:inputstream.adaptive.drm={\"org.w3.clearkey\":{\"license\":{\"keyids\":" +
                "{\"00112233445566778899aabbccddeeff\":\"ffeeddccbbaa99887766554433221100\"}}}}"
        )

        val metadata = builder.build()!!
        val key = metadata.staticClearKeyLicense!!.keys.single()

        assertThat(metadata.drmScheme).isEqualTo(DrmScheme.CLEARKEY)
        assertThat(metadata.licenseUrl).isNull()
        assertThat(key.keyIdBase64Url).isEqualTo("ABEiM0RVZneImaq7zN3u_w")
        assertThat(key.keyBase64Url).isEqualTo("_-7dzLuqmYh3ZlVEMyIRAA")
    }

    @Test
    fun `Kodi 22 drm JSON without a license takes it from the manifest`() {
        val builder = M3uPlaybackMetadataBuilder()
        builder.applyDirective("#KODIPROP:inputstream.adaptive.drm={\"com.microsoft.playready\": {}}")

        val metadata = builder.build()!!

        assertThat(metadata.drmScheme).isEqualTo(DrmScheme.PLAYREADY)
        assertThat(metadata.licenseUrl).isNull()
        assertThat(metadata.licenseUrlFromManifest).isTrue()
    }

    @Test
    fun `Kodi 22 drm JSON picks the lowest priority supported key system`() {
        val builder = M3uPlaybackMetadataBuilder()
        builder.applyDirective(
            "#KODIPROP:inputstream.adaptive.drm={" +
                "\"com.huawei.wiseplay\":{\"priority\":1,\"license\":{\"server_url\":\"https://wiseplay.example\"}}," +
                "\"com.microsoft.playready\":{\"priority\":3,\"license\":{\"server_url\":\"https://playready.example\"}}," +
                "\"com.widevine.alpha\":{\"priority\":2,\"license\":{\"server_url\":\"https://widevine.example\"}}}"
        )

        val metadata = builder.build()!!

        assertThat(metadata.drmScheme).isEqualTo(DrmScheme.WIDEVINE)
        assertThat(metadata.licenseUrl).isEqualTo("https://widevine.example")
    }

    @Test
    fun `Kodi 22 drm JSON with only unsupported key systems or bad JSON adds nothing`() {
        val unsupported = M3uPlaybackMetadataBuilder()
        unsupported.applyDirective(
            "#KODIPROP:inputstream.adaptive.drm={\"none\":{\"license\":{\"req_headers\":\"A=b\"}}}"
        )
        val malformed = M3uPlaybackMetadataBuilder()
        malformed.applyDirective("#KODIPROP:inputstream.adaptive.drm={\"com.widevine.alpha\":")
        malformed.applyDirective("#KODIPROP:inputstream.adaptive.license_type=com.widevine.alpha")
        malformed.applyDirective("#KODIPROP:inputstream.adaptive.license_key=https://old.example/key")

        assertThat(unsupported.build()).isNull()
        assertThat(malformed.build()!!.licenseUrl).isEqualTo("https://old.example/key")
    }

    @Test
    fun `drm_legacy with only a key system takes the license from the manifest`() {
        val builder = M3uPlaybackMetadataBuilder()
        builder.applyDirective("#KODIPROP:inputstream.adaptive.drm_legacy=org.w3.clearkey")

        val metadata = builder.build()!!

        assertThat(metadata.drmScheme).isEqualTo(DrmScheme.CLEARKEY)
        assertThat(metadata.licenseUrlFromManifest).isTrue()
        assertThat(metadata.staticClearKeyLicense).isNull()
    }

    @Test
    fun `drm_legacy gives license URL and URL-encoded headers`() {
        val builder = M3uPlaybackMetadataBuilder()
        builder.applyDirective(
            "#KODIPROP:inputstream.adaptive.drm_legacy=com.widevine.alpha|" +
                "https://license.example/acquire|User-Agent=Mozilla%2F5.0+%28TV%29"
        )

        val metadata = builder.build()!!

        assertThat(metadata.drmScheme).isEqualTo(DrmScheme.WIDEVINE)
        assertThat(metadata.licenseUrl).isEqualTo("https://license.example/acquire")
        assertThat(metadata.licenseHeaders).containsExactly("User-Agent", "Mozilla/5.0 (TV)")
    }

    @Test
    fun `newest DRM form wins whatever the line order`() {
        val builder = M3uPlaybackMetadataBuilder()
        builder.applyDirective(
            "#KODIPROP:inputstream.adaptive.drm={\"com.widevine.alpha\":{\"license\":" +
                "{\"server_url\":\"https://new.example/key\"}}}"
        )
        builder.applyDirective("#KODIPROP:inputstream.adaptive.drm_legacy=com.microsoft.playready|https://legacy.example/key")
        builder.applyDirective("#KODIPROP:inputstream.adaptive.license_type=clearkey")
        builder.applyDirective("#KODIPROP:inputstream.adaptive.license_key=https://old.example/key|X-Old=1")

        val metadata = builder.build()!!

        assertThat(metadata.drmScheme).isEqualTo(DrmScheme.WIDEVINE)
        assertThat(metadata.licenseUrl).isEqualTo("https://new.example/key")
        assertThat(metadata.licenseHeaders).isEmpty()
    }

    @Test
    fun `drm_legacy wins over the old license properties`() {
        val builder = M3uPlaybackMetadataBuilder()
        builder.applyDirective("#KODIPROP:inputstream.adaptive.drm_legacy=com.widevine.alpha|https://legacy.example/key")
        builder.applyDirective("#KODIPROP:inputstream.adaptive.license_type=com.microsoft.playready")
        builder.applyDirective("#KODIPROP:inputstream.adaptive.license_key=https://old.example/key")

        val metadata = builder.build()!!

        assertThat(metadata.drmScheme).isEqualTo(DrmScheme.WIDEVINE)
        assertThat(metadata.licenseUrl).isEqualTo("https://legacy.example/key")
    }

    @Test
    fun `codec round trip keeps DRM from the Kodi 22 drm JSON`() {
        val builder = M3uPlaybackMetadataBuilder()
        builder.applyDirective(
            "#KODIPROP:inputstream.adaptive.drm={\"com.widevine.alpha\":{\"license\":" +
                "{\"server_url\":\"https://license.example/acquire\",\"req_headers\":\"X-Token=abc\"}}}"
        )
        val metadata = builder.build()!!

        val decoded = M3uPlaybackMetadataCodec.decode(M3uPlaybackMetadataCodec.encode(metadata))

        assertThat(decoded).isEqualTo(metadata)
    }

    @Test
    fun `a header value HTTP does not allow is skipped and the others still apply`() {
        val builder = M3uPlaybackMetadataBuilder()
        builder.applyDirective("#EXTVLCOPT:http-user-agent=Player\u2019s Agent")
        builder.applyDirective("#EXTVLCOPT:http-referrer=https://example.com/caf\u00e9")
        builder.applyDirective("#EXTVLCOPT:http-origin=https://caf\u00e9.example")
        builder.applyDirective("#EXTHTTP:{\"Cookie\":\"name=Jos\u00e9\",\"X-Token\":\"abc\"}")
        builder.applyDirective("#KODIPROP:inputstream.adaptive.stream_headers=X-Bad=%E2%80%99&X-Good=1")

        val metadata = builder.build()!!

        assertThat(metadata.userAgent).isNull()
        assertThat(metadata.referer).isNull()
        assertThat(metadata.commonHeaders).containsExactly("X-Token", "abc")
        assertThat(metadata.streamHeaders).containsExactly("X-Good", "1")
    }

    @Test
    fun `a skipped value does not remove a valid one set before`() {
        val builder = M3uPlaybackMetadataBuilder()
        builder.applyHeader("User-Agent", "PlaylistAgent/1.0")
        builder.applyDirective("#EXTVLCOPT:http-referrer=https://example.com/")
        builder.applyDirective("#EXTVLCOPT:http-user-agent=Agent\u2019")
        builder.applyDirective("#EXTVLCOPT:http-referrer=https://example.com/\u2019")

        val metadata = builder.build()!!

        assertThat(metadata.userAgent).isEqualTo("PlaylistAgent/1.0")
        assertThat(metadata.referer).isEqualTo("https://example.com/")
    }

    @Test
    fun `an invalid value saved by an older version is skipped when read back`() {
        val saved = M3uPlaybackMetadataCodec.encode(
            M3uPlaybackMetadata(
                commonHeaders = mapOf("Cookie" to "a=\u2019", "Origin" to "https://example.com"),
                userAgent = "Agent\u2019",
                referer = "https://example.com/"
            )
        )

        val metadata = M3uPlaybackMetadataCodec.decode(saved)!!

        assertThat(metadata.userAgent).isNull()
        assertThat(metadata.referer).isEqualTo("https://example.com/")
        assertThat(metadata.commonHeaders).containsExactly("Origin", "https://example.com")
    }
}
