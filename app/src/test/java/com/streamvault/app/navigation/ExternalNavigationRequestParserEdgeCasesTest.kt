package com.streamvault.app.navigation

import android.app.SearchManager
import android.content.Intent
import android.net.Uri
import android.speech.RecognizerIntent
import com.google.common.truth.Truth.assertThat
import com.streamvault.app.MainActivity
import com.streamvault.core.navigation.AppDestination
import com.streamvault.core.navigation.ExternalItemAction
import com.streamvault.core.navigation.ExternalItemLink
import com.streamvault.core.navigation.ExternalItemType
import com.streamvault.core.navigation.ExternalNavigationRequest
import com.streamvault.core.navigation.PlayerNavigationRequest
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class ExternalNavigationRequestParserEdgeCasesTest {
    private val parser = ExternalNavigationRequestParser(RuntimeEnvironment.getApplication())
    private val home = ExternalNavigationRequest.Destination(AppDestination.Home)
    private val stremioExtra = "com.streamvault.app.extra.STREMIO_ITEM"

    private fun stremio(route: String) = parser.parse(Intent().putExtra(stremioExtra, route))

    @Test
    fun `stremio route with name only is accepted`() {
        val route = "addons/item/7/movie/tt123?name=Film"

        assertThat(stremio(route)).isEqualTo(ExternalNavigationRequest.StremioItem(route))
    }

    @Test
    fun `stremio replayRequiresOrigin accepts true and false only`() {
        val ok = "addons/item/7/movie/tt1?name=A&replayRequiresOrigin=false"
        assertThat(stremio(ok)).isEqualTo(ExternalNavigationRequest.StremioItem(ok))
        assertThat(stremio("addons/item/7/movie/tt1?name=A&replayRequiresOrigin=TRUE")).isEqualTo(home)
        assertThat(stremio("addons/item/7/movie/tt1?name=A&replayRequiresOrigin=")).isEqualTo(home)
    }

    @Test
    fun `stremio route with control characters or extra segments falls back home`() {
        assertThat(stremio("addons/item/7/movie/tt1?name=A\nB")).isEqualTo(home)
        assertThat(stremio("addons/item/7/movie/tt1/extra?name=A")).isEqualTo(home)
        assertThat(stremio("addons/item/-3/movie/tt1?name=A")).isEqualTo(home)
    }

    @Test
    fun `stremio type segment must be a short safe token`() {
        assertThat(stremio("addons/item/7/${"a".repeat(65)}/tt1?name=A")).isEqualTo(home)
        assertThat(stremio("addons/item/7/mo%vie/tt1?name=A")).isEqualTo(home)
        val longOk = "addons/item/7/${"a".repeat(64)}/tt1?name=A"
        assertThat(stremio(longOk)).isEqualTo(ExternalNavigationRequest.StremioItem(longOk))
    }

    @Test
    fun `oversized stremio route is rejected`() {
        val route = "addons/item/7/movie/tt1?name=" + "x".repeat(16_001)

        assertThat(stremio(route)).isEqualTo(home)
    }

    @Test
    fun `stremio extra wins over a player request`() {
        val request = PlayerNavigationRequest(streamUrl = "https://example.com/a.m3u8", title = "T")
        val route = "addons/item/7/movie/tt1?name=A"
        val intent = Intent()
            .putExtra(MainActivity.EXTRA_PLAYER_REQUEST, request)
            .putExtra(stremioExtra, route)

        assertThat(parser.parse(intent)).isEqualTo(ExternalNavigationRequest.StremioItem(route))
    }

    @Test
    fun `streamvault scheme with a valid link becomes an item request`() {
        val link = ExternalItemLink(ExternalItemType.MOVIE, 42L, 7L, ExternalItemAction.DETAILS)
        val intent = Intent(Intent.ACTION_VIEW).setData(ExternalItemLinkCodec.encode(link))

        assertThat(parser.parse(intent)).isEqualTo(ExternalNavigationRequest.Item(link))
    }

    @Test
    fun `streamvault scheme with a malformed link falls back home`() {
        listOf(
            "streamvault://movie/42",
            "streamvault://movie/42?provider=7&extra=1",
            "streamvault://unknown/42?provider=7",
            "streamvault://movie/0?provider=7",
            "streamvault://movie/42?provider=7&action=bogus",
            "streamvault://movie/42?provider=7#frag"
        ).forEach { uri ->
            val intent = Intent(Intent.ACTION_VIEW).setData(Uri.parse(uri))
            assertThat(parser.parse(intent)).isEqualTo(home)
        }
    }

    @Test
    fun `empty legacy route extra falls back home`() {
        assertThat(parser.parse(Intent().putExtra(MainActivity.EXTRA_EXTERNAL_ROUTE, ""))).isEqualTo(home)
    }

    @Test
    fun `legacy route that is not externally allowed falls back home`() {
        assertThat(parser.parse(Intent().putExtra(MainActivity.EXTRA_EXTERNAL_ROUTE, "settings"))).isEqualTo(home)
        assertThat(parser.parse(Intent().putExtra(MainActivity.EXTRA_EXTERNAL_ROUTE, "live_tv"))).isEqualTo(home)
    }

    @Test
    fun `playlist path match is case insensitive and ignores the query string`() {
        val upper = Uri.parse("file:///sdcard/LIST.M3U8")
        assertThat(parser.parse(Intent(Intent.ACTION_VIEW).setData(upper)))
            .isEqualTo(ExternalNavigationRequest.ImportM3u(upper.toString()))

        val withQuery = Uri.parse("content://example/list.m3u?token=1")
        assertThat(parser.parse(Intent(Intent.ACTION_VIEW).setData(withQuery)))
            .isEqualTo(ExternalNavigationRequest.ImportM3u(withQuery.toString()))
    }

    @Test
    fun `remote playlist urls are not imported and fall back home`() {
        val intent = Intent(Intent.ACTION_VIEW).setData(Uri.parse("https://example.com/list.m3u"))

        assertThat(parser.parse(intent)).isEqualTo(home)
    }

    @Test
    fun `playlist mime on a non local scheme is not imported, only offered as a single stream`() {
        val intent = Intent(Intent.ACTION_VIEW)
            .setDataAndType(Uri.parse("https://example.com/stream"), "application/x-mpegurl")

        assertThat(parser.parse(intent)).isEqualTo(
            ExternalNavigationRequest.Destination(AppDestination.SingleStream(prefillUrl = "https://example.com/stream"))
        )
    }

    @Test
    fun `voice search takes the first recognizer result when no query extra exists`() {
        val intent = Intent(RecognizerIntent.ACTION_VOICE_SEARCH_HANDS_FREE)
            .putStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS, arrayListOf("  football ", "soccer"))

        assertThat(parser.parse(intent)).isEqualTo(ExternalNavigationRequest.Search("football"))
    }

    @Test
    fun `query extra is preferred over recognizer results`() {
        val intent = Intent(Intent.ACTION_ASSIST)
            .putExtra(SearchManager.QUERY, "news")
            .putStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS, arrayListOf("other"))

        assertThat(parser.parse(intent)).isEqualTo(ExternalNavigationRequest.Search("news"))
    }

    @Test
    fun `unrelated intent without extras produces no request`() {
        assertThat(parser.parse(Intent(Intent.ACTION_MAIN))).isNull()
        assertThat(parser.parse(Intent())).isNull()
    }

    @Test
    fun `search action on a non search query extra type does not crash`() {
        val intent = Intent(Intent.ACTION_SEARCH).putExtra(SearchManager.QUERY, 42)

        assertThat(parser.parse(intent)).isNull()
    }

    @Test
    fun `parse off main thread matches the synchronous result`() = runTest {
        val intent = Intent(Intent.ACTION_SEARCH).putExtra(SearchManager.QUERY, "movies")

        assertThat(parser.parseOffMainThread(intent)).isEqualTo(parser.parse(intent))
        assertThat(parser.parseOffMainThread(Intent(Intent.ACTION_MAIN))).isNull()
    }

    @Test
    fun `parse off main thread also falls back home on malformed extras`() = runTest {
        val intent = object : Intent() {
            override fun getStringExtra(name: String?): String? =
                throw android.os.BadParcelableException("unknown class")
        }

        assertThat(parser.parseOffMainThread(intent)).isEqualTo(home)
    }

    @Test
    fun `launch from history flag alone blocks handling even with other flags`() {
        assertThat(
            shouldHandleLaunchIntent(false, Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        ).isTrue()
        assertThat(shouldHandleLaunchIntent(true, Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY)).isFalse()
    }
}
