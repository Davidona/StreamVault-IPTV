package com.streamvault.data.manager.recording

import android.content.ContentResolver
import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.LivePlaybackIdentity
import com.streamvault.domain.model.RecordingFailureCategory
import com.streamvault.domain.model.RecordingSourceType
import com.streamvault.domain.util.LivePlaybackByteTap
import com.streamvault.domain.util.LivePlaybackSession
import com.streamvault.domain.util.LivePlaybackSessionRegistry
import com.streamvault.domain.util.LivePlaybackStreamKind
import com.streamvault.domain.util.effectiveHttpRequestProperties
import com.streamvault.domain.util.livePlaybackRequestFingerprint
import java.io.File
import java.io.IOException
import java.net.URI
import java.util.concurrent.AbstractExecutorService
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import okhttp3.Dispatcher
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.mockito.kotlin.mock

/** Which playlist address a recording keeps reading: redirects, reconnects, quality changes (#300). */
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class HlsRecordingPlaylistFollowingTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    private val portal = "https://portal.invalid/live/1.m3u8"
    private val identity = LivePlaybackIdentity(1, 2)
    private val tap = LivePlaybackByteTap()
    private var fingerprint = livePlaybackRequestFingerprint(portal, effectiveHttpRequestProperties(emptyMap(), null))

    private fun edge(token: Int) = "https://edge.invalid/live/1.m3u8?token=$token"
    private val low = "https://portal.invalid/live/low.m3u8"
    private val high = "https://portal.invalid/live/high.m3u8"
    private val twoQualities =
        "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=900000,RESOLUTION=640x360\nlow.m3u8\n" +
            "#EXT-X-STREAM-INF:BANDWIDTH=5000000,RESOLUTION=1920x1080\nhigh.m3u8\n"

    private fun numbered(prefix: String, last: Int) = Array(last) { "$prefix${it + 1}.ts" }

    // ---- While the channel is watched -------------------------------------------------------------

    @Test
    fun sharedRecordingFollowsThePlayerToTheRedirectedAddress() = runTest {
        playlist(portal, media(1, "s1.ts"), resolved = edge(1))
        launch {
            delay(100)
            // The player refreshes the redirected address and never asks for the first one again.
            (2..5).forEach { n ->
                playlist(edge(1), media(1, *Array(n) { "s${it + 1}.ts" }), resolved = edge(1))
                segment(edge(1), "s$n.ts", "$n")
                delay(2_000)
            }
        }

        assertThat(recordShared(endMs = 12_000).readText()).isEqualTo("2345")
    }

    @Test
    fun sharedRecordingFollowsANewRedirectAfterThePlayerReconnects() = runTest {
        playlist(portal, media(1, "s1.ts"), resolved = edge(1))
        launch {
            delay(100)
            playlist(edge(1), media(1, "s1.ts", "s2.ts"), resolved = edge(1))
            segment(edge(1), "s2.ts", "2")
            delay(4_000)
            playlist(portal, media(1, "s1.ts", "s2.ts", "s3.ts"), resolved = edge(2))
            segment(edge(2), "s3.ts", "3")
            delay(2_000)
            playlist(edge(2), media(1, "s1.ts", "s2.ts", "s3.ts", "s4.ts"), resolved = edge(2))
            segment(edge(2), "s4.ts", "4")
        }

        assertThat(recordShared(endMs = 12_000).readText()).isEqualTo("234")
    }

    @Test
    fun sharedRecordingReadsTheNewVariantLinksAfterThePlayerReconnects() = runTest {
        fun master(token: Int) = "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=900000,RESOLUTION=640x360\nlow.m3u8?token=$token\n"
        fun variant(token: Int) = "https://portal.invalid/live/low.m3u8?token=$token"
        playlist(portal, master(1))
        playlist(variant(1), media(1, "s1.ts"))
        launch {
            delay(1_000)
            playlist(variant(1), media(1, "s1.ts", "s2.ts"))
            segment(portal, "s2.ts", "2")
            delay(4_000)
            playlist(portal, master(2))
            playlist(variant(2), media(1, "s1.ts", "s2.ts", "s3.ts", "s4.ts"))
            // The player starts at the live edge again and leaves s3 out.
            segment(portal, "s4.ts", "4")
        }

        assertThat(recordShared(endMs = 12_000).readText()).isEqualTo("24")
    }

    @Test
    fun sharedRecordingGoesOnAfterAQualityChangeOnALongPlaylist() = runTest {
        playlist(portal, twoQualities)
        playlist(low, media(1, *numbered("l", 20)))
        launch {
            delay(1_100)
            playlist(low, media(1, *numbered("l", 21)))
            segment(low, "l21.ts", "[l21]")
            delay(2_000)
            // Both within one poll: the last low segment and the first high one.
            playlist(low, media(1, *numbered("l", 22)))
            segment(low, "l22.ts", "[l22]")
            playlist(high, media(1, *numbered("h", 23)))
            segment(high, "h23.ts", "[h23]")
            delay(2_000)
            playlist(high, media(1, *numbered("h", 24)))
            segment(high, "h24.ts", "[h24]")
        }

        // The older high segments stay in the playlist to the end, but the player never loads them.
        assertThat(recordShared(endMs = 10_000).readText()).isEqualTo("[l21][l22][h23][h24]")
    }

    @Test
    fun qualityChangeKeepsTheLastSegmentWhileThePlayerRefreshesBothPlaylists() = runTest {
        playlist(portal, twoQualities)
        playlist(low, media(1, *numbered("l", 1)))
        playlist(high, media(1, *numbered("h", 1)))
        launch {
            delay(1_100)
            // For a while the player refreshes the low playlist too, always last, but loads high.
            (2..4).forEach { n ->
                playlist(high, media(1, *numbered("h", n)))
                segment(high, "h$n.ts", "[h$n]")
                playlist(low, media(1, *numbered("l", n)))
                delay(2_000)
            }
            playlist(high, media(1, *numbered("h", 5)))
            playlist(low, media(1, *numbered("l", 5)))
            delay(1_500)
            segment(high, "h5.ts", "[h5]")
            (6..7).forEach { n ->
                playlist(low, media(1, *numbered("l", n)))
                segment(low, "l$n.ts", "[l$n]")
                if (n == 7) delay(2_000)
            }
        }

        assertThat(recordShared(endMs = 14_000).readText()).isEqualTo("[h2][h3][h4][h5][l6][l7]")
    }

    @Test
    fun ownConnectionAfterAQualityChangeDoesNotRepeatWhatIsInTheFile() = runTest {
        assertThat(recordLowThenOwnConnection(firstHighNumber = 1)).isEqualTo("[l2][l3][h4][h5]")
    }

    @Test
    fun ownConnectionRecordsAnotherQualityWithItsOwnNumbersFromTheStart() = runTest {
        // These numbers say nothing about what is in the file: better twice than missing.
        assertThat(recordLowThenOwnConnection(firstHighNumber = 900)).isEqualTo("[l2][l3][h1][h2][h3][h4][h5]")
    }

    @Test
    fun recordingFollowsTheLoadedQualityAgainInANewPlayerSession() = runTest {
        val registry = LivePlaybackSessionRegistry()
        val ownConnectionServed = AtomicBoolean()
        val ownConnectionWrote = CompletableDeferred<Unit>()
        val client = client { chain ->
            val url = chain.request().url.toString()
            if (url.endsWith("h9.ts")) ownConnectionServed.set(true)
            val body = when (url) {
                portal -> twoQualities
                high -> media(1, *numbered("h", 9))
                else -> "[${url.substringAfterLast('/').removeSuffix(".ts")}]"
            }
            answer(chain, body)
        }
        val output = tempFolder.newFile()
        val first = LivePlaybackSession(identity, "$portal?session=1", streamKind = LivePlaybackStreamKind.HLS)
        val owner = Any()
        registry.register(owner, first)
        fingerprint = first.requestFingerprint()
        playlist("$portal?session=1", twoQualities)
        playlist(low, media(1, *numbered("l", 8)))
        launch {
            delay(1_000)
            (2..8).forEach { n -> segment(low, "l$n.ts", "[l$n]") }
            delay(3_000)
            registry.clear(owner)
            ownConnectionWrote.await()

            val second = LivePlaybackSession(identity, "$portal?session=2", streamKind = LivePlaybackStreamKind.HLS)
            registry.register(Any(), second)
            fingerprint = second.requestFingerprint()
            playlist("$portal?session=2", twoQualities)
            playlist(low, media(1, *numbered("l", 10)))
            playlist(high, media(1, *numbered("h", 10)))
            delay(3_000)
            segment(low, "l10.ts", "[l10]")
        }

        HlsLiveCaptureEngine(RecordingHttpClientFactory { client }, tap, registry)
            .apply {
                clock = { testScheduler.currentTime }
                playerGoneAfterMs = 500L
            }
            .capture(
                ResolvedRecordingSource(portal, RecordingSourceType.HLS, livePlaybackIdentity = identity),
                RecordingOutputTarget.FileTarget(output), mock<ContentResolver>(), 60_000L,
                { if (ownConnectionServed.get()) ownConnectionWrote.complete(Unit) }
            )

        assertThat(output.readText()).isEqualTo("[l2][l3][l4][l5][l6][l7][l8][h9][l10]")
    }

    /** The player loads low segments 2 and 3 and is then paused; the recording's own connection takes high. */
    private suspend fun TestScope.recordLowThenOwnConnection(firstHighNumber: Int): String {
        playlist(portal, twoQualities)
        playlist(low, media(1, *numbered("l", 1)))
        launch {
            delay(1_100)
            playlist(low, media(1, *numbered("l", 3)))
            segment(low, "l2.ts", "[l2]")
            segment(low, "l3.ts", "[l3]")
        }
        val client = client { chain ->
            val url = chain.request().url.toString()
            answer(
                chain,
                when (url) {
                    portal -> twoQualities
                    high -> media(firstHighNumber, *numbered("h", 5))
                    else -> "[${url.substringAfterLast('/').removeSuffix(".ts")}]"
                }
            )
        }
        return recordShared(endMs = 80_000, client = client).readText()
    }

    @Test
    fun sharedRecordingGoesOnWhenThePlayerJumpsOverSegments() = runTest {
        fun names(last: Int) = Array(last) { "s${it + 1}.ts" }
        playlist(portal, media(1, *names(1)))
        launch {
            delay(100)
            playlist(portal, media(1, *names(2)))
            segment(portal, "s2.ts", "2")
            delay(2_000)
            // The viewer went back to live: s3 to s5 are never loaded.
            playlist(portal, media(1, *names(6)))
            segment(portal, "s6.ts", "6")
            delay(4_000)
            playlist(portal, media(1, *names(7)))
            segment(portal, "s7.ts", "7")
        }

        assertThat(recordShared(endMs = 12_000).readText()).isEqualTo("267")
    }

    @Test
    fun segmentsThePlayerLoadsAgainDoNotFillTheSharedBuffer() = runTest {
        playlist(portal, media(1, "s1.ts"))
        val large = "x".repeat(4 * 1024 * 1024)
        launch {
            delay(100)
            playlist(portal, media(1, "s1.ts", "s2.ts"))
            segment(portal, "s2.ts", "2")
            // The viewer goes back in the live window again and again: 48 MB for a 32 MB buffer.
            repeat(12) {
                delay(2_000)
                segment(portal, "s2.ts", large)
            }
            playlist(portal, media(1, "s1.ts", "s2.ts", "s3.ts"))
            segment(portal, "s3.ts", "3")
        }

        assertThat(recordShared(endMs = 30_000).readText()).isEqualTo("23")
    }

    // ---- While the viewer has paused: the player refreshes the playlist but its buffer is full --------

    @Test
    fun pausingCostsTheRecordingNothingAndOpensNoSecondSession() = runTest {
        playlist(portal, window(1))
        launch {
            delay(100)
            for (n in 2..60) {
                playlist(portal, window(n))
                when {
                    n <= 5 || n > 40 -> segment(portal, "s$n.ts", "s$n ")
                    // Playing again after 70 seconds: its place is gone, so it goes on at the live edge.
                    n == 40 -> (38..40).forEach { segment(portal, "s$it.ts", "s$it ") }
                }
                delay(2_000)
            }
        }
        val requests = mutableListOf<String>()

        val output = recordShared(endMs = 125_000, client = segmentClient(requests))

        assertThat(output.readText().trim().split(' ')).isEqualTo((2..60).map { "s$it" })
        assertThat(requests).containsNoDuplicates()
        assertThat(requests).doesNotContain("1.m3u8")
        assertThat(requests.first()).isEqualTo("s6.ts")
    }

    @Test
    fun recordingWaitsForAViewerWhoPlaysOnBehindLive() = runTest {
        playlist(portal, window(1, size = 60))
        launch {
            delay(100)
            for (n in 2..60) {
                playlist(portal, window(n, size = 60))
                when {
                    n <= 5 -> segment(portal, "s$n.ts", "s$n ")
                    // Paused for 40 seconds, then on from where it was.
                    n > 25 -> segment(portal, "s${n - 20}.ts", "s${n - 20} ")
                }
                delay(2_000)
            }
        }
        val requests = mutableListOf<String>()

        val output = recordShared(endMs = 120_000, client = segmentClient(requests))

        assertThat(output.readText().trim().split(' ')).isEqualTo((2..40).map { "s$it" })
        // Only what the player had no room for; the rest comes from the player again.
        assertThat(requests.map { it.removePrefix("s").removeSuffix(".ts").toInt() }.max()).isAtMost(26)
    }

    @Test
    fun recordingDoesNotLoadWhatASlowPlayerIsLoading() = runTest {
        playlist(portal, window(1))
        launch {
            delay(100)
            for (n in 2..5) {
                playlist(portal, window(n))
                segment(portal, "s$n.ts", "s$n ")
                delay(2_000)
            }
            // This one takes nine seconds. By then it is about to leave the playlist.
            val url = URI(portal).resolve("s6.ts").toString()
            val slow = tap.beginHlsResource(identity, fingerprint, url, url, isPlaylist = false)
            launch {
                delay(9_000)
                slow.publish("s6 ".toByteArray(), 0, 3)
                slow.complete()
                (7..10).forEach { segment(portal, "s$it.ts", "s$it ") }
            }
            for (n in 6..12) {
                playlist(portal, window(n))
                if (n > 10) segment(portal, "s$n.ts", "s$n ")
                delay(2_000)
            }
        }
        val requests = mutableListOf<String>()

        val output = recordShared(endMs = 22_000, client = segmentClient(requests))

        assertThat(requests).isEmpty()
        assertThat(output.readText().trim().split(' ')).isEqualTo((2..12).map { "s$it" })
    }

    @Test
    fun recordingStartedDuringAPauseBeginsNearTheLiveEdge() = runTest {
        playlist(portal, window(10))
        launch {
            delay(100)
            for (n in 11..30) {
                playlist(portal, window(n))
                delay(2_000)
            }
        }
        val requests = mutableListOf<String>()

        val output = recordShared(endMs = 41_000, client = segmentClient(requests))

        val numbers = output.readText().trim().split(' ').map { it.removePrefix("s").toInt() }
        assertThat(numbers).isEqualTo((numbers.first()..30).toList())
        assertThat(numbers.first()).isIn(10..13)
        assertThat(requests).doesNotContain("1.m3u8")
    }

    @Test
    fun recordingGetsTheKeyOfASegmentThePlayerSkips() = runTest {
        val key = "0123456789abcdef".toByteArray()
        fun encrypted(text: String): ByteArray = Cipher.getInstance("AES/CBC/PKCS5Padding").run {
            init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(ByteArray(16)))
            doFinal(text.toByteArray())
        }
        fun locked(n: Int) = window(n).replaceFirst(
            "#EXTINF", "#EXT-X-KEY:METHOD=AES-128,URI=\"k.key\",IV=0x00000000000000000000000000000000\n#EXTINF"
        )
        playlist(portal, window(1))
        launch {
            delay(100)
            playlist(portal, window(2))
            segment(portal, "s2.ts", "s2 ")
            // Paused before the provider starts to encrypt, so the player never asked for the key.
            for (n in 3..20) {
                delay(2_000)
                playlist(portal, if (n >= 8) locked(n) else window(n))
            }
        }
        val client = client { chain ->
            val name = chain.request().url.toString().substringAfterLast('/')
            answer(chain, "").newBuilder().body(
                when {
                    name == "k.key" -> key
                    name.removePrefix("s").removeSuffix(".ts").toInt() >= 3 -> encrypted("[$name]")
                    else -> error(name)
                }.toResponseBody()
            ).build()
        }

        val text = recordShared(endMs = 38_000, client = client).readText()

        assertThat(text).endsWith("[s18.ts][s19.ts][s20.ts]")
    }

    @Test
    fun recordingUsesItsOwnConnectionWhenNothingComesThroughThePlayerForAMinute() = runTest {
        // The player's session has run out, so its addresses are refused.
        playlist(portal, media(1, "s1.ts"))
        var askedPortalAt: Long? = null
        val client = client { chain ->
            val url = chain.request().url.toString()
            if (url == portal && askedPortalAt == null) askedPortalAt = currentTime
            when {
                url == portal -> answer(chain, media(1, "s1.ts", "s2.ts"))
                askedPortalAt == null -> answer(chain, "", code = 403)
                else -> answer(chain, url.substringAfterLast('/').removeSuffix(".ts"))
            }
        }

        val output = recordShared(endMs = 90_000, client = client)

        assertThat(output.readText()).isEqualTo("s1s2")
        assertThat(askedPortalAt).isIn(60_000L..63_000L)
    }

    @Test
    fun recordingReadsThePlayerAgainWhenItsOwnConnectionIsRefused() = runTest {
        val registry = LivePlaybackSessionRegistry()
        val session = LivePlaybackSession(identity, portal, streamKind = LivePlaybackStreamKind.HLS)
        registry.register(Any(), session)
        playlist(portal, window(1))
        launch {
            delay(100)
            segment(portal, "s1.ts", "s1 ")
            // For 80 seconds the provider refuses every segment, then the channel works again.
            for (n in 2..60) {
                playlist(portal, window(n))
                if (n > 40) segment(portal, "s$n.ts", "s$n ")
                delay(2_000)
            }
        }
        val portalRequests = mutableListOf<Long>()
        val client = client { chain ->
            if (chain.request().url.toString() == portal) portalRequests += currentTime
            answer(chain, "", code = 403)
        }
        val output = tempFolder.newFile()

        HlsLiveCaptureEngine(RecordingHttpClientFactory { client }, tap, registry)
            .apply { clock = { testScheduler.currentTime } }
            .capture(
                ResolvedRecordingSource(portal, RecordingSourceType.HLS, livePlaybackIdentity = identity),
                RecordingOutputTarget.FileTarget(output), mock<ContentResolver>(), 118_000L, {}
            )

        assertThat(output.readText().trim().split(' ')).isEqualTo(listOf("s1") + (41..60).map { "s$it" })
        assertThat(portalRequests).hasSize(1)
    }

    // ---- On the recording's own connection ----------------------------------------------------------

    @Test
    fun ownConnectionRefreshesTheRedirectedAddressInsteadOfOpeningANewSession() = runTest {
        val requests = mutableListOf<String>()
        val client = redirectingClient(requests) { token, url ->
            answer(url.chain, if (url.isPlaylist) live(currentTime) else url.name)
        }

        val output = recordDirect(client, endMs = 20_000)

        assertThat(output.segmentNumbers()).isEqualTo((1..14).toList())
        assertThat(requests.count { it == portal }).isEqualTo(1)
        assertThat(requests.count { it == edge(1) }).isGreaterThan(3)
    }

    @Test
    fun ownConnectionAsksTheProviderAgainAtOnceWhenTheRedirectedAddressRunsOut() = runTest {
        val requests = mutableListOf<String>()
        val client = redirectingClient(requests) { token, url ->
            // The first session is refused after five seconds.
            if (token == 1 && currentTime >= 5_000L) {
                answer(url.chain, "", code = 403)
            } else {
                answer(url.chain, if (url.isPlaylist) live(currentTime) else url.name)
            }
        }
        var renewals = 0

        val output = recordDirect(client, endMs = 20_000, renew = { renewals++; null })

        assertThat(output.segmentNumbers()).isEqualTo((1..14).toList())
        assertThat(requests.count { it == portal }).isEqualTo(2)
        assertThat(renewals).isEqualTo(0)
    }

    @Test
    fun ownConnectionKeepsAnExpiredLinkWhileTheRedirectedAddressWorks() = runTest {
        val client = redirectingClient(mutableListOf()) { _, url ->
            answer(url.chain, if (url.isPlaylist) live(currentTime) else url.name)
        }
        var renewals = 0

        recordDirect(client, endMs = 20_000, expirationTime = 5_000, renew = { renewals++; null })

        assertThat(renewals).isEqualTo(0)
    }

    @Test
    fun ownConnectionAsksTheProviderAgainWhenTheRedirectedPlaylistStandsStill() = runTest {
        val requests = mutableListOf<String>()
        val client = redirectingClient(requests) { token, url ->
            val body = when {
                !url.isPlaylist -> url.name
                token == 1 -> live(minOf(currentTime, 4_000L))
                else -> live(currentTime)
            }
            answer(url.chain, body)
        }

        val output = recordDirect(client, endMs = 30_000)

        assertThat(requests.count { it == portal }).isEqualTo(2)
        assertThat(output.segmentNumbers()).isEqualTo((1..19).toList())
    }

    // ---- Nothing is ever received -----------------------------------------------------------------

    @Test
    fun channelWithoutAStreamIsNotGivenANewSessionEveryFewSeconds() = runTest {
        val requests = mutableListOf<String>()
        val client = redirectingClient(requests) { _, request -> answer(request.chain, media(0)) }

        val result = runCatching { recordDirect(client, endMs = 10 * 60_000L) }

        assertThat(result.exceptionOrNull()).isInstanceOf(RecordingStalledException::class.java)
        assertThat(requests.count { it == portal }).isAtMost(30)
    }

    @Test
    fun hlsCaptureThatNeverGetsAnythingFailsInsteadOfRunningToTheEnd() = runTest {
        val failure = runCatching {
            recordDirect(client { chain -> answer(chain, media(1)) }, endMs = 4 * 3_600_000L)
        }.exceptionOrNull()

        assertThat(failure).isInstanceOf(RecordingStalledException::class.java)
        assertThat(inferFailureCategory(failure)).isEqualTo(RecordingFailureCategory.NETWORK)
        assertThat(currentTime).isIn(EMPTY_CAPTURE_LIMIT_MS..EMPTY_CAPTURE_LIMIT_MS + 3 * 60_000L)
    }

    @Test
    fun redirectedChannelThatNeverGetsAnythingFailsInsteadOfRunningToTheEnd() = runTest {
        val client = redirectingClient(mutableListOf()) { _, request -> answer(request.chain, media(0)) }

        val failure = runCatching { recordDirect(client, endMs = 4 * 3_600_000L) }.exceptionOrNull()

        assertThat(failure).isInstanceOf(RecordingStalledException::class.java)
        assertThat(currentTime).isIn(EMPTY_CAPTURE_LIMIT_MS..EMPTY_CAPTURE_LIMIT_MS + 3 * 60_000L)
    }

    @Test
    fun tsCaptureThatNeverGetsAnythingFailsInsteadOfRunningToTheEnd() = runTest {
        val failure = runCatching {
            TsPassThroughCaptureEngine(client { chain -> answer(chain, "", code = 503) })
                .apply { clock = { testScheduler.currentTime } }
                .capture(
                    ResolvedRecordingSource("https://portal.invalid/live/1.ts", RecordingSourceType.TS),
                    RecordingOutputTarget.FileTarget(tempFolder.newFile()), mock<ContentResolver>(),
                    4 * 3_600_000L, {}
                )
        }.exceptionOrNull()

        assertThat(failure).isInstanceOf(RecordingHttpStatusException::class.java)
        assertThat(currentTime).isIn(EMPTY_CAPTURE_LIMIT_MS..EMPTY_CAPTURE_LIMIT_MS + 60_000L)
    }

    @Test
    fun tsCaptureThatOnlyGetsAMessageFailsAndSavesNothing() = runTest {
        val messages = listOf(
            "\uFEFF<!DOCTYPE html><html><body>Channel is offline</body></html>",
            "\r\n<html><head><title>Kan\u00e4le</title></head></html>",
            "{\"error\":\"channel is offline\"}",
            media(0)
        )
        for (message in messages) {
            val output = tempFolder.newFile()
            val startedAt = currentTime

            val failure = runCatching {
                TsPassThroughCaptureEngine(client { chain -> answer(chain, message) })
                    .apply { clock = { testScheduler.currentTime } }
                    .capture(
                        ResolvedRecordingSource("https://portal.invalid/live/1.ts", RecordingSourceType.TS),
                        RecordingOutputTarget.FileTarget(output), mock<ContentResolver>(),
                        startedAt + 4 * 3_600_000L, {}
                    )
            }.exceptionOrNull()

            assertThat(failure).isInstanceOf(UnexpectedRecordingStreamEndException::class.java)
            assertThat(currentTime - startedAt)
                .isIn(EMPTY_CAPTURE_LIMIT_MS..EMPTY_CAPTURE_LIMIT_MS + 60_000L)
            assertThat(output.length()).isEqualTo(0L)
        }
    }

    @Test
    fun hlsCaptureStillWaitsForAChannelThatStartsLate() = runTest {
        val comesOnAt = EMPTY_CAPTURE_LIMIT_MS - 5 * 60_000L
        val client = client { chain ->
            val url = chain.request().url.toString()
            when {
                currentTime < comesOnAt -> answer(chain, "", code = 503)
                url == portal -> answer(chain, media(1, "s1.ts"))
                else -> answer(chain, "on")
            }
        }

        assertThat(recordDirect(client, endMs = EMPTY_CAPTURE_LIMIT_MS).readText()).isEqualTo("on")
    }

    // ---- Fixtures ---------------------------------------------------------------------------------

    private fun media(first: Int, vararg segments: String) =
        "#EXTM3U\n#EXT-X-TARGETDURATION:2\n#EXT-X-MEDIA-SEQUENCE:$first\n" +
            segments.joinToString("") { "#EXTINF:2,\n$it\n" }

    /** The playlist of a channel with two-second segments when number [newest] has just been added. */
    private fun window(newest: Int, size: Int = 6): String =
        (maxOf(1, newest - size + 1)..newest).let { numbers ->
            media(numbers.first, *numbers.map { "s$it.ts" }.toTypedArray())
        }

    private fun segmentClient(requests: MutableList<String>) = client { chain ->
        val name = chain.request().url.toString().substringAfterLast('/')
        requests += name
        answer(chain, name.removeSuffix(".ts") + " ")
    }

    /** Five segments, a new one every two seconds. */
    private fun live(nowMs: Long): String {
        val first = (nowMs / 2_000L).toInt() + 1
        return media(first, *Array(5) { "${first + it}.ts" })
    }

    private fun publish(requested: String, resolved: String, body: String, isPlaylist: Boolean) {
        tap.beginHlsResource(identity, fingerprint, requested, resolved, isPlaylist).use {
            it.publish(body.toByteArray(), 0, body.length)
            it.complete()
        }
    }

    private fun playlist(requested: String, body: String, resolved: String = requested) =
        publish(requested, resolved, body, isPlaylist = true)

    private fun segment(base: String, name: String, body: String) {
        val url = URI(base).resolve(name).toString()
        publish(url, url, body, isPlaylist = false)
    }

    private fun File.segmentNumbers(): List<Int> =
        Regex("""\[(\d+)]""").findAll(readText()).map { it.groupValues[1].toInt() }.toList()

    private fun client(answer: (Interceptor.Chain) -> Response) =
        OkHttpClient.Builder().dispatcher(Dispatcher(answersAtOnce)).addInterceptor(Interceptor(answer)).build()

    /** Runs requests on the calling thread, or virtual time would go on while one is answered. */
    private val answersAtOnce = object : AbstractExecutorService() {
        override fun execute(command: Runnable) = command.run()
        override fun shutdown() = Unit
        override fun shutdownNow(): List<Runnable> = emptyList()
        override fun isShutdown() = false
        override fun isTerminated() = false
        override fun awaitTermination(timeout: Long, unit: TimeUnit) = true
    }

    private class EdgeRequest(val chain: Interceptor.Chain, val isPlaylist: Boolean) {
        val name = "[${chain.request().url.pathSegments.last().removeSuffix(".ts")}]"
    }

    /** A provider that opens session 1, 2, ... for each request of [portal] and redirects to it. */
    private fun redirectingClient(
        requests: MutableList<String>,
        answer: (token: Int, request: EdgeRequest) -> Response
    ): OkHttpClient {
        var token = 0
        return client { chain ->
            val url = chain.request().url
            requests += url.toString()
            if (url.toString() == portal) {
                token++
                val response = answer(token, EdgeRequest(chain, isPlaylist = true))
                response.newBuilder().request(chain.request().newBuilder().url(edge(token)).build()).build()
            } else {
                val isPlaylist = url.encodedPath.endsWith(".m3u8")
                answer(if (isPlaylist) url.queryParameter("token")!!.toInt() else token, EdgeRequest(chain, isPlaylist))
            }
        }
    }

    private fun answer(chain: Interceptor.Chain, body: String, code: Int = 200): Response =
        Response.Builder()
            .request(chain.request())
            .protocol(Protocol.HTTP_1_1)
            .code(code)
            .message("OK")
            .body(body.toResponseBody("application/vnd.apple.mpegurl".toMediaType()))
            .build()

    private suspend fun TestScope.recordShared(
        endMs: Long,
        client: OkHttpClient = client { throw IOException("A shared recording opens no connection") }
    ): File = tempFolder.newFile().also { output ->
        HlsLiveCaptureEngine(RecordingHttpClientFactory { client }, tap)
            .apply { clock = { testScheduler.currentTime } }
            .capture(
                ResolvedRecordingSource(portal, RecordingSourceType.HLS, livePlaybackIdentity = identity),
                RecordingOutputTarget.FileTarget(output), mock<ContentResolver>(), endMs, {}
            )
    }

    private suspend fun TestScope.recordDirect(
        client: OkHttpClient,
        endMs: Long,
        expirationTime: Long? = null,
        renew: (suspend () -> ResolvedRecordingSource?)? = null
    ): File = tempFolder.newFile().also { output ->
        HlsLiveCaptureEngine(client)
            .apply { clock = { testScheduler.currentTime } }
            .capture(
                ResolvedRecordingSource(portal, RecordingSourceType.HLS, expirationTime = expirationTime, renew = renew),
                RecordingOutputTarget.FileTarget(output), mock<ContentResolver>(), endMs, {}
            )
    }
}
