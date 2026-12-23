package com.streamvault.app.player.external

import android.content.ComponentName
import android.content.Intent
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ExternalPlayerLauncherTest {

    @Test
    fun `blank URL returns null`() {
        assertThat(ExternalPlayerLauncher.buildExternalPlayerIntent("")).isNull()
        assertThat(ExternalPlayerLauncher.buildExternalPlayerIntent("   ")).isNull()
        assertThat(ExternalPlayerLauncher.buildExternalPlayerIntent("\t")).isNull()
    }

    @Test
    fun `ftp URL returns null`() {
        assertThat(
            ExternalPlayerLauncher.buildExternalPlayerIntent("ftp://example.com/stream.m3u8")
        ).isNull()
    }

    @Test
    fun `logical internal URLs return null`() {
        assertThat(ExternalPlayerLauncher.buildExternalPlayerIntent("xtream://provider/movie/123")).isNull()
        assertThat(ExternalPlayerLauncher.buildExternalPlayerIntent("stalker://provider/channel/456")).isNull()
    }

    @Test
    fun `VLC compatible direct schemes return intents`() {
        listOf(
            "http://example.com/stream.ts",
            "https://example.com/stream.m3u8",
            "rtsp://example.com/live",
            "rtmp://example.com/live",
            "rtsps://example.com/live",
            "mms://example.com/live",
            "udp://@239.0.0.1:1234",
            "rtp://239.0.0.1:5000",
            "content://media/external/video/media/1",
            "file:///sdcard/Movies/video.mp4",
        ).forEach { url ->
            assertThat(ExternalPlayerLauncher.buildExternalPlayerIntent(url)).isNotNull()
        }
    }

    @Test
    fun `https m3u8 URL returns ACTION_VIEW intent with HLS MIME type`() {
        val intent = checkNotNull(ExternalPlayerLauncher.buildExternalPlayerIntent(
            "https://example.com/stream.m3u8"
        ))

        assertThat(intent.action).isEqualTo(Intent.ACTION_VIEW)
        assertThat(intent.data.toString()).isEqualTo("https://example.com/stream.m3u8")
        assertThat(intent.type).isEqualTo("application/x-mpegURL")
        // Players need not declare BROWSABLE, so asking for it would hide them.
        assertThat(intent.categories.orEmpty()).doesNotContain(Intent.CATEGORY_BROWSABLE)
    }

    @Test
    fun `https ts URL returns ACTION_VIEW intent with transport stream MIME type`() {
        val intent = checkNotNull(ExternalPlayerLauncher.buildExternalPlayerIntent(
            "https://example.com/stream.ts"
        ))

        assertThat(intent.action).isEqualTo(Intent.ACTION_VIEW)
        assertThat(intent.type).isEqualTo("video/mp2t")
        // Players need not declare BROWSABLE, so asking for it would hide them.
        assertThat(intent.categories.orEmpty()).doesNotContain(Intent.CATEGORY_BROWSABLE)
    }

    @Test
    fun `multicast udp and rtp URLs launch as transport streams`() {
        listOf("udp://@239.0.0.1:1234", "RTP://239.0.0.1:5000").forEach { url ->
            val intent = checkNotNull(ExternalPlayerLauncher.buildExternalPlayerIntent(url))
            assertThat(intent.type).isEqualTo("video/mp2t")
            assertThat(ExternalPlayerLauncher.isExternalPlayerLaunchUrl(url)).isTrue()
        }
    }

    @Test
    fun `headers and title travel as extras`() {
        val intent = checkNotNull(ExternalPlayerLauncher.buildExternalPlayerIntent(
            "http://example.com/stream.ts",
            headers = mapOf("User-Agent" to "Box/1", "Referer" to "http://example.com/"),
            title = "News",
        ))

        assertThat(intent.getStringArrayExtra("headers"))
            .asList().containsExactly("User-Agent", "Box/1", "Referer", "http://example.com/").inOrder()
        assertThat(intent.getStringExtra("User-Agent")).isEqualTo("Box/1")
        assertThat(intent.getStringExtra("title")).isEqualTo("News")
    }

    private val own = ComponentName("com.streamvault.app", "com.streamvault.app.MainActivity")
    private val vlc = ComponentName("org.videolan.vlc", "org.videolan.vlc.Player")
    private val mx = ComponentName("com.mxtech.videoplayer.ad", "com.mxtech.videoplayer.ad.Player")

    private fun route(handlers: List<ComponentName>, default: ComponentName?, chooser: Boolean = false) =
        planExternalPlayerRoute(handlers, default, own.packageName, chooser)

    @Test
    fun `only our own activity counts as no player`() {
        assertThat(route(listOf(own), own)).isNull()
        assertThat(route(listOf(own), own, chooser = true)).isNull()
        assertThat(route(emptyList(), null)).isNull()
    }

    @Test
    fun `direct mode never lands on our own activity`() {
        val resolver = ComponentName("android", "com.android.internal.app.ResolverActivity")

        assertThat(route(listOf(own, vlc), resolver)).isEqualTo(ExternalPlayerRoute.Direct(vlc))
        assertThat(route(listOf(own, vlc), own)).isEqualTo(ExternalPlayerRoute.Direct(vlc))
        assertThat(route(listOf(own, vlc, mx), own)).isEqualTo(ExternalPlayerRoute.Chooser(listOf(own)))
    }

    @Test
    fun `direct mode keeps the default player of the user`() {
        assertThat(route(listOf(own, vlc, mx), mx)).isEqualTo(ExternalPlayerRoute.AsIs)
        assertThat(route(listOf(vlc, mx), null)).isEqualTo(ExternalPlayerRoute.AsIs)
    }

    @Test
    fun `chooser leaves our own activity out`() {
        assertThat(route(listOf(own, vlc), vlc, chooser = true))
            .isEqualTo(ExternalPlayerRoute.Chooser(listOf(own)))
    }
}
