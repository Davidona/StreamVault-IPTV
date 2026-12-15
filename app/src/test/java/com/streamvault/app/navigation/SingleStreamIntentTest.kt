package com.streamvault.app.navigation

import android.content.Intent
import android.net.Uri
import com.google.common.truth.Truth.assertThat
import com.streamvault.core.navigation.AppDestination
import com.streamvault.core.navigation.ExternalNavigationRequest
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class SingleStreamIntentTest {
    private val parser = ExternalNavigationRequestParser(RuntimeEnvironment.getApplication())

    @Test
    fun `a network stream link opens the Single stream dialog prefilled, without playing`() {
        listOf(
            Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse("https://cdn.example/live/index.m3u8"), "application/x-mpegurl"),
            Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse("http://cdn.example/movie.mp4"), "video/mp4"),
            Intent(Intent.ACTION_VIEW, Uri.parse("rtsp://cam.local:554/live")),
        ).forEach { intent ->
            assertThat(parser.parse(intent)).isEqualTo(
                ExternalNavigationRequest.Destination(AppDestination.SingleStream(prefillUrl = intent.dataString))
            )
        }
    }

    @Test
    fun `local playlist files still import as providers and other links go home`() {
        val local = Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse("content://files/list.m3u"), "audio/x-mpegurl")
        assertThat(parser.parse(local)).isInstanceOf(ExternalNavigationRequest.ImportM3u::class.java)

        val web = Intent(Intent.ACTION_VIEW, Uri.parse("javascript:alert(1)"))
        assertThat(parser.parse(web)).isEqualTo(ExternalNavigationRequest.Destination(AppDestination.Home))

        val page = Intent(Intent.ACTION_VIEW, Uri.parse("https://example.com/watch/42"))
        assertThat(parser.parse(page)).isEqualTo(ExternalNavigationRequest.Destination(AppDestination.Home))

        val html = Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse("https://example.com/a"), "text/html")
        assertThat(parser.parse(html)).isEqualTo(ExternalNavigationRequest.Destination(AppDestination.Home))
    }

    @Test
    fun `the single stream route round-trips through the route codec`() {
        val destination = AppDestination.SingleStream(prefillUrl = "https://h.example/a b?x=1&y=2")
        assertThat(AppRouteCodec.decode(AppRouteCodec.encode(destination))).isEqualTo(destination)
        assertThat(AppRouteCodec.decode(AppRouteCodec.encode(AppDestination.SingleStream())))
            .isEqualTo(AppDestination.SingleStream())
    }
}
