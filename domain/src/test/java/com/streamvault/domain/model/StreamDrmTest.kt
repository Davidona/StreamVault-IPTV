package com.streamvault.domain.model

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class StreamDrmTest {

    private val kidHex = "00112233445566778899aabbccddeeff"
    private val keyHex = "ffeeddccbbaa99887766554433221100"
    private val kidB64Url = "ABEiM0RVZneImaq7zN3u_w"
    private val keyB64Url = "_-7dzLuqmYh3ZlVEMyIRAA"

    @Test
    fun `scheme names accept enum names and kodi key systems`() {
        assertThat(StreamDrm.schemeFromName("clearkey")).isEqualTo(DrmScheme.CLEARKEY)
        assertThat(StreamDrm.schemeFromName(" org.w3.clearkey ")).isEqualTo(DrmScheme.CLEARKEY)
        assertThat(StreamDrm.schemeFromName("WIDEVINE")).isEqualTo(DrmScheme.WIDEVINE)
        assertThat(StreamDrm.schemeFromName("com.microsoft.playready")).isEqualTo(DrmScheme.PLAYREADY)
        assertThat(StreamDrm.schemeFromName("fairplay")).isNull()
        assertThat(StreamDrm.schemeFromName(null)).isNull()
        DrmScheme.entries.forEach { scheme ->
            assertThat(StreamDrm.schemeFromName(StreamDrm.kodiKeySystem(scheme))).isEqualTo(scheme)
        }
    }

    @Test
    fun `clearkey hex pairs become base64url static keys`() {
        val license = StreamDrm.parseClearKeyPairs("$kidHex:$keyHex")!!

        assertThat(license.keys).containsExactly(StaticClearKey(kidB64Url, keyB64Url))
        assertThat(license.fingerprint).hasLength(64)
    }

    @Test
    fun `hex and base64 forms of the same key give the same license`() {
        val hex = StreamDrm.parseClearKeyPairs("$kidHex:$keyHex")
        val base64 = StreamDrm.parseClearKeyPairs(" $kidB64Url : $keyB64Url ")

        assertThat(base64).isEqualTo(hex)
    }

    @Test
    fun `several pairs are kept and bad pairs are skipped`() {
        val license = StreamDrm.parseClearKeyPairs("$kidHex:$keyHex,$keyHex:$kidHex,nope:alsonope")!!
        assertThat(license.keys).hasSize(2)

        assertThat(StreamDrm.parseClearKeyPairs("abc:def")).isNull()
        assertThat(StreamDrm.parseClearKeyPairs("$kidHex")).isNull()
        assertThat(StreamDrm.parseClearKeyPairs("")).isNull()
    }

    @Test
    fun `license validity depends on the scheme`() {
        assertThat(StreamDrm.isValidLicense(DrmScheme.CLEARKEY, "$kidHex:$keyHex")).isTrue()
        assertThat(StreamDrm.isValidLicense(DrmScheme.WIDEVINE, "$kidHex:$keyHex")).isFalse()
        assertThat(StreamDrm.isValidLicense(DrmScheme.WIDEVINE, "https://license.example/wv")).isTrue()
        assertThat(StreamDrm.isValidLicense(DrmScheme.PLAYREADY, "")).isTrue()
        assertThat(StreamDrm.isValidLicense(DrmScheme.WIDEVINE, "ftp://license.example/wv")).isFalse()
        assertThat(StreamDrm.isValidLicense(DrmScheme.WIDEVINE, "https://license.example/a b")).isFalse()
        assertThat(StreamDrm.isValidLicense(DrmScheme.CLEARKEY, "$kidHex:$keyHex\n")).isTrue()
        assertThat(StreamDrm.isValidLicense(DrmScheme.CLEARKEY, "$kidHex:\n$keyHex")).isFalse()
    }

    @Test
    fun `drm info uses static keys, a license url or the manifest`() {
        val keys = StreamDrm.toDrmInfo(DrmScheme.CLEARKEY, "$kidHex:$keyHex")!!
        assertThat(keys.staticClearKeyLicense!!.keys.single().keyIdBase64Url).isEqualTo(kidB64Url)
        assertThat(keys.licenseUrl).isEmpty()

        val server = StreamDrm.toDrmInfo(DrmScheme.WIDEVINE, " https://license.example/wv ")!!
        assertThat(server.licenseUrl).isEqualTo("https://license.example/wv")
        assertThat(server.staticClearKeyLicense).isNull()

        val manifest = StreamDrm.toDrmInfo(DrmScheme.PLAYREADY, "")!!
        assertThat(manifest.useManifestLicenseUrl).isTrue()

        assertThat(StreamDrm.toDrmInfo(DrmScheme.WIDEVINE, "$kidHex:$keyHex")).isNull()
    }

    @Test
    fun `settings and entries never print the license`() {
        assertThat(StreamDrmSettings(DrmScheme.CLEARKEY, "$kidHex:$keyHex").toString()).doesNotContain(kidHex)
        val entry = ManagedPlaylistEntry(name = "a", url = "https://h/x", drmScheme = DrmScheme.CLEARKEY, drmLicense = "$kidHex:$keyHex")
        assertThat(entry.toString()).doesNotContain(keyHex)
    }

    @Test
    fun `a pasted iptv link fills headers and clearkey drm`() {
        val raw = "https://cdn.example/live/cenc.mpd|User-Agent=Mozilla/5.0 (Windows NT 10.0; Win64; x64) Chrome/149.0" +
            "&Referer=https%3A%2F%2Fsite.example%2F&drmScheme=clearkey&drmLicense=$kidHex:$keyHex"

        val link = PastedStreamLink.parse(raw)!!

        assertThat(link.url).isEqualTo("https://cdn.example/live/cenc.mpd")
        assertThat(link.userAgent).isEqualTo("Mozilla/5.0 (Windows NT 10.0; Win64; x64) Chrome/149.0")
        assertThat(link.referer).isEqualTo("https://site.example/")
        assertThat(link.drmScheme).isEqualTo(DrmScheme.CLEARKEY)
        assertThat(link.drmLicense).isEqualTo("$kidHex:$keyHex")
    }

    @Test
    fun `kodi option names work and keys alone mean clearkey`() {
        val kodi = PastedStreamLink.parse(
            "https://h/x.mpd|license_type=com.widevine.alpha&license_key=https://lic.example/wv?a=1"
        )!!
        assertThat(kodi.drmScheme).isEqualTo(DrmScheme.WIDEVINE)
        assertThat(kodi.drmLicense).isEqualTo("https://lic.example/wv?a=1")

        val keysOnly = PastedStreamLink.parse("https://h/x.mpd|drmLicense=$kidHex:$keyHex")!!
        assertThat(keysOnly.drmScheme).isEqualTo(DrmScheme.CLEARKEY)
    }

    @Test
    fun `a plus in a value is kept`() {
        val link = PastedStreamLink.parse("https://h/x.mpd|drmLicense=a+b%3D:c+d&User-Agent=A+B")!!
        assertThat(link.drmLicense).isEqualTo("a+b=:c+d")
        assertThat(link.userAgent).isEqualTo("A+B")
    }

    @Test
    fun `links without options are left alone`() {
        assertThat(PastedStreamLink.parse("https://h/x.m3u8")).isNull()
        assertThat(PastedStreamLink.parse("https://h/x?k=a|b")).isNull()
        assertThat(PastedStreamLink.parse("https://h/x.m3u8|")).isNull()
        assertThat(PastedStreamLink.parse("|User-Agent=x")).isNull()
        assertThat(PastedStreamLink.parse("https://h/x.mpd|drmScheme=clearkey&nope")).isNull()
        assertThat(PastedStreamLink.parse("https://h/x.mpd|Bad Name=x")).isNull()
    }

    @Test
    fun `other names in a pasted link are kept as headers`() {
        val link = PastedStreamLink.parse(
            "https://h/x.m3u8|Cookie=SESSIONID=abcd1234&Origin=https%3A%2F%2Fsite.example&X-Token=a+b&User-Agent=UA"
        )!!

        assertThat(link.userAgent).isEqualTo("UA")
        assertThat(link.headers).containsExactly(
            "Cookie", "SESSIONID=abcd1234",
            "Origin", "https://site.example",
            "X-Token", "a+b"
        ).inOrder()
        assertThat(link.hasOptions).isTrue()
        assertThat(link.toString()).doesNotContain("abcd1234")
    }

    @Test
    fun `header lists parse, format and refuse what cannot be sent`() {
        val headers = ManagedPlaylists.parseHeaderList(" X-A=1 & X-B = two=2 &")!!
        assertThat(headers).containsExactly("X-A", "1", "X-B", "two=2").inOrder()
        assertThat(ManagedPlaylists.formatHeaderList(headers)).isEqualTo("X-A=1&X-B=two=2")
        assertThat(ManagedPlaylists.parseHeaderList("")).isEmpty()

        assertThat(ManagedPlaylists.parseHeaderList("novalue")).isNull()
        assertThat(ManagedPlaylists.parseHeaderList("X-A=")).isNull()
        assertThat(ManagedPlaylists.parseHeaderList("Host=evil")).isNull()
        assertThat(ManagedPlaylists.parseHeaderList("User-Agent=x")).isNull()
        assertThat(ManagedPlaylists.parseHeaderList("X-A=a\nb")).isNull()
        assertThat(ManagedPlaylists.isValidHeaderName("Cookie")).isTrue()
        assertThat(ManagedPlaylists.isValidHeaderName("Bad Name")).isFalse()
    }
}
