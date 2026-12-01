package com.streamvault.data.manager.recording

import android.content.ContentResolver
import com.google.common.truth.Truth.assertThat
import com.streamvault.data.local.dao.ChannelDao
import com.streamvault.data.local.dao.ProviderDao
import com.streamvault.data.remote.xtream.ResolvedStreamUrl
import com.streamvault.data.remote.xtream.XtreamStreamUrlResolver
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.LivePlaybackIdentity
import com.streamvault.domain.model.RecordingSourceType
import com.streamvault.domain.util.LivePlaybackByteTap
import com.streamvault.domain.util.LivePlaybackSession
import com.streamvault.domain.util.LivePlaybackSessionRegistry
import com.streamvault.domain.util.LivePlaybackStreamKind
import com.streamvault.domain.util.effectiveHttpRequestProperties
import com.streamvault.domain.util.livePlaybackRequestFingerprint
import java.io.File
import java.io.IOException
import java.util.Collections
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.Call
import okhttp3.EventListener
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.mockito.kotlin.mock
import org.mockito.kotlin.verifyNoInteractions
import org.mockito.kotlin.whenever

/** Connection sharing between the foreground player and a recording of the same channel. */
class RecordingHandoverTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    private val identity = LivePlaybackIdentity(1L, 2L)

    private suspend fun <T : Any> eventually(timeoutMs: Long = 15_000L, block: suspend () -> T?): T {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (true) {
            block()?.let { return it }
            check(System.currentTimeMillis() < deadline) { "Condition not met within ${timeoutMs}ms" }
            delay(25)
        }
    }

    // ---- Resolver ---------------------------------------------------------------------------------

    @Test
    fun resolverRecordsThePlayersExactRequestWithoutResolvingOrProbing() = runBlocking {
        val registry = LivePlaybackSessionRegistry()
        val session = LivePlaybackSession(
            identity = LivePlaybackIdentity(1L, 123L),
            url = "https://cdn.example/live/123.ts?token=player",
            headers = mapOf("X-Custom" to "1"),
            userAgent = "Player/1",
            allowInvalidSsl = true,
            proxyHost = "proxy.example",
            proxyPort = 8080,
            streamKind = LivePlaybackStreamKind.MPEG_TS,
            expirationTime = 99L
        )
        registry.register(Any(), session)
        val xtream: XtreamStreamUrlResolver = mock()
        val requests = AtomicInteger()
        val client = OkHttpClient.Builder().addInterceptor {
            requests.incrementAndGet()
            throw IOException("no request expected")
        }.build()
        val resolver = RecordingSourceResolver(
            RecordingHttpClientFactory { client }, mock<ProviderDao>(), xtream, mock<ChannelDao>(), registry
        )

        val source = resolver.resolveLiveSource(1L, 123L, "logical-url")

        assertThat(source.url).isEqualTo(session.url)
        assertThat(source.sourceType).isEqualTo(RecordingSourceType.TS)
        assertThat(source.livePlaybackIdentity).isEqualTo(session.identity)
        assertThat(source.networkProfile.allowInvalidSsl).isTrue()
        assertThat(source.networkProfile.proxyHost).isEqualTo("proxy.example")
        assertThat(source.networkProfile.proxyPort).isEqualTo(8080)
        assertThat(source.expirationTime).isEqualTo(99L)
        assertThat(
            livePlaybackRequestFingerprint(source.url, effectiveHttpRequestProperties(source.headers, source.userAgent))
        ).isEqualTo(session.requestFingerprint())
        verifyNoInteractions(xtream)
        assertThat(requests.get()).isEqualTo(0)
    }

    @Test
    fun resolverReportsHlsForAnHlsPlayerSession() = runBlocking {
        val registry = LivePlaybackSessionRegistry()
        registry.register(
            Any(),
            LivePlaybackSession(
                LivePlaybackIdentity(1L, 123L), "https://cdn.example/live/123", streamKind = LivePlaybackStreamKind.HLS
            )
        )
        val resolver = RecordingSourceResolver(
            RecordingHttpClientFactory { OkHttpClient() }, mock<ProviderDao>(), mock<XtreamStreamUrlResolver>(),
            mock<ChannelDao>(), registry
        )
        assertThat(resolver.resolveLiveSource(1L, 123L, "x").sourceType).isEqualTo(RecordingSourceType.HLS)
    }

    @Test
    fun resolverKeepsResolvingNormallyWhenAnotherChannelIsPlaying() = runBlocking {
        val registry = LivePlaybackSessionRegistry()
        registry.register(
            Any(),
            LivePlaybackSession(
                LivePlaybackIdentity(1L, 999L), "https://cdn.example/live/999.ts", streamKind = LivePlaybackStreamKind.MPEG_TS
            )
        )
        val xtream: XtreamStreamUrlResolver = mock()
        whenever(
            xtream.resolveAndCommitMetadata(
                url = "logical-url",
                fallbackProviderId = 1L,
                fallbackStreamId = 123L,
                fallbackContentType = ContentType.LIVE,
                preferStableUrl = false
            )
        ).thenReturn(ResolvedStreamUrl("https://fresh.example/live/123.m3u8", containerExtension = "m3u8"))
        val resolver = RecordingSourceResolver(
            RecordingHttpClientFactory { OkHttpClient() }, mock<ProviderDao>(), xtream, mock<ChannelDao>(), registry
        )

        val source = resolver.resolveLiveSource(1L, 123L, "logical-url")

        assertThat(source.url).isEqualTo("https://fresh.example/live/123.m3u8")
        assertThat(source.sourceType).isEqualTo(RecordingSourceType.HLS)
    }

    // ---- MPEG-TS hand-over ------------------------------------------------------------------------

    @Test
    fun tsRecordingClosesItsOwnConnectionBeforePlayerPublishesThenFallsBackWhenPlayerLeaves() = runBlocking {
        val events = Collections.synchronizedList(mutableListOf<String>())
        MockWebServer().use { server ->
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse =
                    MockResponse()
                        .setBody(Buffer().write(ByteArray(188 * 400) { 0x47 }))
                        .throttleBody(188, 100, TimeUnit.MILLISECONDS)
            }
            server.start()
            val client = OkHttpClient.Builder()
                .eventListenerFactory {
                    object : EventListener() {
                        override fun canceled(call: Call) {
                            events.add("direct-canceled")
                        }
                    }
                }
                .build()
            val registry = LivePlaybackSessionRegistry()
            val tap = LivePlaybackByteTap()
            val engine = TsPassThroughCaptureEngine(RecordingHttpClientFactory { client }, tap, registry)
            val source = ResolvedRecordingSource(
                url = server.url("/own.ts").toString(),
                sourceType = RecordingSourceType.TS,
                livePlaybackIdentity = identity
            )
            val output = tempFolder.newFile("ts-handover.ts")
            val firstBytes = CompletableDeferred<Unit>()
            val job = launch(Dispatchers.IO) {
                engine.capture(
                    source,
                    RecordingOutputTarget.FileTarget(output),
                    mock<ContentResolver>(),
                    System.currentTimeMillis() + 60_000L,
                    onProgress = { firstBytes.complete(Unit) }
                )
            }
            try {
                withTimeout(10_000L) { firstBytes.await() }
                assertThat(server.requestCount).isEqualTo(1)

                // The player opens the same channel (with its own tokenised URL).
                val owner = Any()
                val session = LivePlaybackSession(
                    identity = identity,
                    url = server.url("/player.ts?token=1").toString(),
                    streamKind = LivePlaybackStreamKind.MPEG_TS
                )
                registry.register(owner, session)
                // register() ran the recording's release callback synchronously: its upstream is closed
                // before the player gets to open one.
                assertThat(events).contains("direct-canceled")
                events.add("tap-begin")
                val publisher = tap.begin(identity, session.requestFingerprint())
                val packet = ByteArray(188) { 0x01 }
                eventually {
                    publisher.publish(packet, 0, packet.size)
                    output.readBytes().contains(0x01.toByte()).takeIf { it }
                }
                assertThat(server.requestCount).isEqualTo(1)
                assertThat(events.indexOf("direct-canceled")).isLessThan(events.indexOf("tap-begin"))

                // The player leaves the channel: the recording continues over its own connection.
                publisher.close()
                registry.clear(owner)
                val resumed = eventually { (server.requestCount == 2).takeIf { it } }
                assertThat(resumed).isTrue()
            } finally {
                job.cancelAndJoin()
            }
        }
    }

    @Test
    fun tsRecordingWaitsForPlayerToPublishInsteadOfOpeningAConnection() = runBlocking {
        val registry = LivePlaybackSessionRegistry()
        val tap = LivePlaybackByteTap()
        val session = LivePlaybackSession(
            identity = identity,
            url = "https://player.invalid/live/2.ts?token=p",
            streamKind = LivePlaybackStreamKind.MPEG_TS
        )
        registry.register(Any(), session)
        val requests = AtomicInteger()
        val client = OkHttpClient.Builder().addInterceptor {
            requests.incrementAndGet()
            throw IOException("no request expected")
        }.build()
        val engine = TsPassThroughCaptureEngine(RecordingHttpClientFactory { client }, tap, registry)
        // The recording's own resolution differs from the player's; the player's request wins.
        val source = ResolvedRecordingSource(
            url = "https://stale.invalid/live/2.ts?token=old",
            sourceType = RecordingSourceType.TS,
            livePlaybackIdentity = identity
        )
        val output = tempFolder.newFile("ts-wait.ts")
        val job = launch(Dispatchers.IO) {
            engine.capture(
                source,
                RecordingOutputTarget.FileTarget(output),
                mock<ContentResolver>(),
                System.currentTimeMillis() + 60_000L,
                onProgress = {}
            )
        }
        try {
            delay(700)
            assertThat(requests.get()).isEqualTo(0)
            val publisher = tap.begin(identity, session.requestFingerprint())
            val packet = ByteArray(188) { 0x02 }
            eventually {
                publisher.publish(packet, 0, packet.size)
                (output.length() > 0L).takeIf { it }
            }
            assertThat(requests.get()).isEqualTo(0)
        } finally {
            job.cancelAndJoin()
        }
    }

    // ---- HLS hand-over ----------------------------------------------------------------------------

    @Test
    fun hlsRecordingStopsDirectRequestsWhenPlayerTakesTheChannelAndFallsBackWhenItLeaves() = runBlocking {
        val playlistUrl = "https://fixture.invalid/live/index.m3u8"
        val directPlaylist = AtomicReference("#EXTM3U\n#EXT-X-TARGETDURATION:2\n#EXTINF:2,\nd1.ts\n")
        val directRequests = AtomicInteger()
        val client = OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain ->
                // A cancelled call never reaches the network.
                if (chain.call().isCanceled()) throw IOException("Canceled")
                directRequests.incrementAndGet()
                when (chain.request().url.encodedPath) {
                    "/live/index.m3u8" -> hlsResponse(chain, directPlaylist.get())
                    "/live/d1.ts" -> hlsResponse(chain, "D1")
                    "/live/d2.ts" -> hlsResponse(chain, "D2")
                    else -> error("Unexpected direct request ${chain.request().url}")
                }
            })
            .build()
        val registry = LivePlaybackSessionRegistry()
        val tap = LivePlaybackByteTap()
        val engine = HlsLiveCaptureEngine(RecordingHttpClientFactory { client }, tap, registry).apply {
            playerGoneAfterMs = 500L
        }
        val source = ResolvedRecordingSource(playlistUrl, RecordingSourceType.HLS, livePlaybackIdentity = identity)
        val output = tempFolder.newFile("hls-handover.ts")
        val job = launch(Dispatchers.IO) {
            engine.capture(
                source,
                RecordingOutputTarget.FileTarget(output),
                mock<ContentResolver>(),
                System.currentTimeMillis() + 120_000L,
                onProgress = {}
            )
        }
        try {
            eventually { output.textOrEmpty().takeIf { it == "D1" } }

            val owner = Any()
            val session = LivePlaybackSession(identity, playlistUrl, streamKind = LivePlaybackStreamKind.HLS)
            registry.register(owner, session)
            delay(300)
            val requestsAtHandover = directRequests.get()

            fun publish(name: String, body: String, playlist: Boolean = false) {
                val resourceUrl = java.net.URI(playlistUrl).resolve(name).toString()
                tap.beginHlsResource(identity, session.requestFingerprint(), resourceUrl, resourceUrl, playlist)
                    .use { publisher ->
                        publisher.publish(body.toByteArray(), 0, body.length)
                        publisher.complete()
                    }
            }
            publish(
                "index.m3u8",
                "#EXTM3U\n#EXT-X-TARGETDURATION:2\n#EXTINF:2,\nd1.ts\n#EXTINF:2,\ns1.ts\n",
                playlist = true
            )
            // Give the recording time to attach before the segment is published.
            delay(1_500)
            publish("s1.ts", "S1")
            eventually { output.textOrEmpty().takeIf { it == "D1S1" } }
            assertThat(directRequests.get()).isEqualTo(requestsAtHandover)

            // The player leaves: stale shared data triggers the fallback to the recording's own requests.
            registry.clear(owner)
            directPlaylist.set("#EXTM3U\n#EXT-X-TARGETDURATION:2\n#EXTINF:2,\nd1.ts\n#EXTINF:2,\nd2.ts\n")
            val finished = eventually { output.textOrEmpty().takeIf { it == "D1S1D2" } }
            assertThat(finished).isEqualTo("D1S1D2")
        } finally {
            job.cancelAndJoin()
        }
    }

    private fun File.textOrEmpty(): String = if (exists()) readText() else ""

    private fun hlsResponse(chain: Interceptor.Chain, body: String): Response =
        Response.Builder()
            .request(chain.request())
            .protocol(Protocol.HTTP_1_1)
            .code(200)
            .message("OK")
            .body(body.toResponseBody("application/vnd.apple.mpegurl".toMediaType()))
            .build()
}
