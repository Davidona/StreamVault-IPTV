package com.streamvault.data.manager.recording

import android.content.ContentResolver
import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.RecordingSourceType
import com.streamvault.domain.model.LivePlaybackIdentity
import com.streamvault.domain.model.RecordingFailureCategory
import com.streamvault.domain.model.RecordingFailureReasonCodes
import com.streamvault.domain.util.FailedPlaybackLinks
import com.streamvault.domain.util.LivePlaybackByteTap
import com.streamvault.domain.util.LivePlaybackCaptureBackpressureException
import com.streamvault.domain.util.effectiveHttpRequestProperties
import com.streamvault.domain.util.livePlaybackRequestFingerprint
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeout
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

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class RecordingCaptureEngineTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun hlsCaptureRetriesTransientSegmentFailureOnNextPlaylistRefresh() {
        runTest {
            val playlistBodies = listOf(
                """
                    #EXTM3U
                    #EXT-X-VERSION:3
                    #EXT-X-TARGETDURATION:2
                    #EXTINF:2.0,
                    https://example.com/segment-1.ts
                """.trimIndent(),
                """
                    #EXTM3U
                    #EXT-X-VERSION:3
                    #EXT-X-TARGETDURATION:2
                    #EXTINF:2.0,
                    https://example.com/segment-1.ts
                    #EXT-X-ENDLIST
                """.trimIndent()
            )
            val playlistAttempts = AtomicInteger(0)
            val segmentAttempts = AtomicInteger(0)
            val client = OkHttpClient.Builder()
                .addInterceptor(Interceptor { chain ->
                    when (chain.request().url.toString()) {
                        "https://example.com/live.m3u8" -> {
                            val attempt = (playlistAttempts.incrementAndGet() - 1)
                                .coerceAtMost(playlistBodies.lastIndex)
                            response(chain, 200, playlistBodies[attempt])
                        }
                        "https://example.com/segment-1.ts" -> {
                            if (segmentAttempts.incrementAndGet() == 1) {
                                throw IOException("socket timeout")
                            }
                            response(chain, 200, "segment-payload")
                        }
                        else -> error("Unexpected URL ${chain.request().url}")
                    }
                })
                .build()
            val engine = HlsLiveCaptureEngine(client).apply { clock = { testScheduler.currentTime } }
            val outputFile = tempFolder.newFile("capture.ts")

            engine.capture(
                source = ResolvedRecordingSource(
                    url = "https://example.com/live.m3u8",
                    sourceType = RecordingSourceType.HLS
                ),
                outputTarget = RecordingOutputTarget.FileTarget(outputFile),
                contentResolver = mock<ContentResolver>(),
                scheduledEndMs = 60_000,
                onProgress = {}
            )

            assertThat(segmentAttempts.get()).isEqualTo(2)
            assertThat(outputFile.readText()).isEqualTo("segment-payload")
        }
    }

    @Test
    fun hlsCaptureDoesNotRepeatSegmentsWhoseLinksAreSignedAnewOnEveryRefresh() {
        runTest {
            val refreshes = AtomicInteger(0)
            val client = OkHttpClient.Builder()
                .addInterceptor(Interceptor { chain ->
                    val url = chain.request().url
                    if (url.encodedPath.endsWith(".m3u8")) {
                        val n = refreshes.incrementAndGet()
                        val end = if (n >= 3) "#EXT-X-ENDLIST\n" else ""
                        response(
                            chain,
                            200,
                            "#EXTM3U\n#EXT-X-TARGETDURATION:2\n#EXT-X-MEDIA-SEQUENCE:7\n" +
                                "#EXT-X-MAP:URI=\"https://example.com/init.mp4?t=$n\"\n" +
                                "#EXTINF:2,\nhttps://example.com/a.ts?t=$n\n" +
                                (if (n >= 2) "#EXTINF:2,\nhttps://example.com/b.ts?t=$n\n" else "") + end
                        )
                    } else {
                        response(chain, 200, url.encodedPath.substringAfter('/').substringBefore('.'))
                    }
                })
                .build()
            val engine = HlsLiveCaptureEngine(client).apply { clock = { testScheduler.currentTime } }
            val outputFile = tempFolder.newFile("resigned.ts")

            engine.capture(
                source = ResolvedRecordingSource("https://example.com/live.m3u8", RecordingSourceType.HLS),
                outputTarget = RecordingOutputTarget.FileTarget(outputFile),
                contentResolver = mock<ContentResolver>(),
                scheduledEndMs = 10_000,
                onProgress = {}
            )

            assertThat(outputFile.readText()).isEqualTo("initab")
        }
    }

    @Test
    fun hlsCaptureRecordsANumberedSegmentOnceWhenTheChangingPartIsInThePath() = runTest {
        val output = capturePathTokenPlaylists { n ->
            "#EXT-X-MEDIA-SEQUENCE:7\n#EXTINF:2,\n/hls/$n/a.ts\n" +
                (if (n >= 2) "#EXTINF:2,\n/hls/$n/b.ts\n" else "")
        }

        assertThat(output).isEqualTo("ab")
    }

    @Test
    fun hlsCaptureTellsUnnumberedSegmentsApartByTheirAddress() = runTest {
        // Without the sequence tag both refreshes call their only segment number 0.
        val output = capturePathTokenPlaylists { n ->
            "#EXTINF:2,\n" + (if (n == 1) "/hls/1/a.ts" else "/hls/2/b.ts") + "\n"
        }

        assertThat(output).isEqualTo("ab")
    }

    @Test
    fun hlsCaptureKeepsRecordingWhenTheServerNumbersFromTheStartAgain() = runTest {
        val output = capturePathTokenPlaylists { n ->
            if (n == 1) {
                "#EXT-X-MEDIA-SEQUENCE:7\n#EXTINF:2,\n/hls/old/a.ts\n"
            } else {
                "#EXT-X-MEDIA-SEQUENCE:0\n#EXTINF:2,\n/hls/new/b.ts\n"
            }
        }

        assertThat(output).isEqualTo("ab")
    }

    /** Three refreshes of a playlist; each segment is written as its file name. */
    private suspend fun kotlinx.coroutines.test.TestScope.capturePathTokenPlaylists(
        segments: (Int) -> String
    ): String {
        var refreshes = 0
        val client = scriptedClient { chain ->
            val path = chain.request().url.encodedPath
            val body = if (path.endsWith(".m3u8")) {
                val n = ++refreshes
                "#EXTM3U\n#EXT-X-TARGETDURATION:2\n" + segments(n) + if (n >= 3) "#EXT-X-ENDLIST\n" else ""
            } else {
                path.substringAfterLast('/').substringBefore('.')
            }
            response(chain, 200, body)
        }
        val output = tempFolder.newFile()
        HlsLiveCaptureEngine(client).apply { clock = { testScheduler.currentTime } }.capture(
            ResolvedRecordingSource("https://example.com/live.m3u8", RecordingSourceType.HLS),
            RecordingOutputTarget.FileTarget(output), mock<ContentResolver>(), 60_000, {}
        )
        return output.readText()
    }

    @Test
    fun tsCaptureRenewsARefusedLink() {
        runTest {
            val client = OkHttpClient.Builder()
                .addInterceptor(Interceptor { chain ->
                    if (chain.request().url.toString().endsWith("fresh.ts")) {
                        response(chain, 200, "payload")
                    } else {
                        response(chain, 403, "")
                    }
                })
                .build()
            val engine = TsPassThroughCaptureEngine(client).apply { clock = { testScheduler.currentTime } }
            val outputFile = tempFolder.newFile("renewed.ts")
            var renewals = 0

            engine.capture(
                source = ResolvedRecordingSource(
                    url = "https://example.com/stale.ts",
                    sourceType = RecordingSourceType.TS,
                    renew = {
                        renewals++
                        ResolvedRecordingSource("https://example.com/fresh.ts", RecordingSourceType.TS)
                    }
                ),
                outputTarget = RecordingOutputTarget.FileTarget(outputFile),
                contentResolver = mock<ContentResolver>(),
                scheduledEndMs = 1,
                onProgress = {}
            )

            assertThat(renewals).isEqualTo(1)
            assertThat(outputFile.readText()).startsWith("payload")
            // The resolver must not hand the refused link out again from its cache.
            assertThat(FailedPlaybackLinks.consume("https://example.com/stale.ts")).isTrue()
        }
    }

    @Test
    fun hlsCaptureRenewsAnExpiredLinkBeforeUsingIt() {
        runTest {
            val requested = mutableListOf<String>()
            val client = OkHttpClient.Builder()
                .addInterceptor(Interceptor { chain ->
                    val url = chain.request().url.toString()
                    requested += url
                    if (url.endsWith(".m3u8")) {
                        response(chain, 200, "#EXTM3U\n#EXTINF:2,\nhttps://example.com/a.ts\n#EXT-X-ENDLIST\n")
                    } else {
                        response(chain, 200, "A")
                    }
                })
                .build()
            val engine = HlsLiveCaptureEngine(client).apply { clock = { testScheduler.currentTime } }
            val outputFile = tempFolder.newFile("expired.ts")

            engine.capture(
                source = ResolvedRecordingSource(
                    url = "https://example.com/stale.m3u8",
                    sourceType = RecordingSourceType.HLS,
                    expirationTime = 0L,
                    renew = { ResolvedRecordingSource("https://example.com/fresh.m3u8", RecordingSourceType.HLS) }
                ),
                outputTarget = RecordingOutputTarget.FileTarget(outputFile),
                contentResolver = mock<ContentResolver>(),
                scheduledEndMs = 10_000,
                onProgress = {}
            )

            assertThat(requested.first()).isEqualTo("https://example.com/fresh.m3u8")
            assertThat(outputFile.readText()).isEqualTo("A")
        }
    }

    @Test
    fun aRefusedLinkThatStaysRefusedStillFailsAtOnce() {
        runTest {
            val attempts = AtomicInteger(0)
            val client = OkHttpClient.Builder()
                .addInterceptor(Interceptor { chain ->
                    attempts.incrementAndGet()
                    response(chain, 401, "")
                })
                .build()
            val engine = TsPassThroughCaptureEngine(client).apply { clock = { testScheduler.currentTime } }

            val failure = runCatching {
                engine.capture(
                    source = tsSource().copy(renew = { tsSource() }),
                    outputTarget = RecordingOutputTarget.FileTarget(tempFolder.newFile("denied.ts")),
                    contentResolver = mock<ContentResolver>(),
                    scheduledEndMs = 200_000,
                    onProgress = {}
                )
            }.exceptionOrNull()

            assertThat(failure).isInstanceOf(RecordingHttpStatusException::class.java)
            assertThat(attempts.get()).isEqualTo(2)
        }
    }

    @Test
    fun tsCaptureRetriesHttp5xxInsteadOfFailingTheRecording() {
        runTest {
            val attempts = AtomicInteger(0)
            val client = OkHttpClient.Builder()
                .addInterceptor(Interceptor { chain ->
                    if (attempts.incrementAndGet() == 1) {
                        response(chain, 503, "")
                    } else {
                        response(chain, 200, "payload")
                    }
                })
                .build()
            val engine = TsPassThroughCaptureEngine(client).apply { clock = { testScheduler.currentTime } }
            val outputFile = tempFolder.newFile("ts-capture.ts")

            engine.capture(
                source = tsSource(),
                outputTarget = RecordingOutputTarget.FileTarget(outputFile),
                contentResolver = mock<ContentResolver>(),
                scheduledEndMs = 200_000,
                onProgress = {}
            )

            // 503 at 0 s, then clean early closes at 15, 45, 105 and 165 s.
            assertThat(attempts.get()).isEqualTo(5)
            assertThat(outputFile.readText()).isEqualTo("payload".repeat(4))
        }
    }

    @Test
    fun retryBackoffIsCappedAtAMinuteAndStartsOverAfterHealthyData() {
        val backoff = RetryBackoff(healthyResetMs = 60_000L)
        assertThat(List(5) { backoff.nextDelayMs() })
            .containsExactly(15_000L, 30_000L, 60_000L, 60_000L, 60_000L)
            .inOrder()

        backoff.onData(1_000L)
        backoff.onData(30_000L)
        assertThat(backoff.retryCount).isEqualTo(5)

        backoff.onData(61_000L)
        assertThat(backoff.retryCount).isEqualTo(0)
        assertThat(backoff.nextDelayMs()).isEqualTo(15_000L)
    }

    @Test
    fun retryBackoffHealthyWindowRestartsAfterEachFailure() {
        val backoff = RetryBackoff(healthyResetMs = 60_000L)
        backoff.nextDelayMs()
        backoff.onData(0L)
        backoff.nextDelayMs()
        backoff.onData(59_000L)
        backoff.onData(100_000L)

        assertThat(backoff.retryCount).isEqualTo(2)
    }

    @Test
    fun onlyAStreamThatAlreadyWorkedRetriesARefusalFromTheServer() {
        listOf(401, 403, 404).forEach { code ->
            assertThat(isRetryableCaptureFailure(RecordingHttpStatusException(code), hasData = false)).isFalse()
            assertThat(isRetryableCaptureFailure(RecordingHttpStatusException(code), hasData = true)).isTrue()
        }
        val drm = UnsupportedRecordingException("DRM", RecordingFailureCategory.DRM_UNSUPPORTED)
        assertThat(isRetryableCaptureFailure(drm, hasData = true)).isFalse()
        assertThat(isRetryableCaptureFailure(LivePlaybackCaptureBackpressureException(), hasData = true)).isFalse()
        assertThat(isRetryableCaptureFailure(IllegalStateException("disk full"), hasData = true)).isFalse()
    }

    @Test
    fun tsCaptureOutlastsALongOutageAndAppendsAfterIt() = runTest {
        val client = scriptedClient { chain ->
            val now = testScheduler.currentTime
            when {
                now == 0L -> response(chain, 200, "before")
                now < 180_000L -> response(chain, 503, "")
                else -> response(chain, 200, "after")
            }
        }
        val output = tempFolder.newFile("ts-outage.ts")

        TsPassThroughCaptureEngine(client).apply { clock = { testScheduler.currentTime } }.capture(
            tsSource(), RecordingOutputTarget.FileTarget(output), mock<ContentResolver>(), 250_000, {}
        )

        assertThat(output.readText()).isEqualTo("beforeafter")
    }

    @Test
    fun tsCaptureKeepsWhatItHasWhenTheWindowEndsDuringAnOutage() = runTest {
        val attempts = AtomicInteger()
        val client = scriptedClient { chain ->
            if (attempts.incrementAndGet() == 1) response(chain, 200, "before") else response(chain, 403, "")
        }
        val output = tempFolder.newFile("ts-window-end.ts")

        TsPassThroughCaptureEngine(client).apply { clock = { testScheduler.currentTime } }.capture(
            tsSource(), RecordingOutputTarget.FileTarget(output), mock<ContentResolver>(), 300_000, {}
        )

        assertThat(output.readText()).isEqualTo("before")
        assertThat(testScheduler.currentTime).isEqualTo(300_000)
        assertThat(attempts.get()).isGreaterThan(4)
    }

    @Test
    fun tsCaptureThatNeverGotDataFailsWithItsLastErrorAtTheEnd() = runTest {
        val client = scriptedClient { chain -> response(chain, 503, "") }

        val failure = runCatching {
            TsPassThroughCaptureEngine(client).apply { clock = { testScheduler.currentTime } }.capture(
                tsSource(), RecordingOutputTarget.FileTarget(tempFolder.newFile("ts-empty.ts")),
                mock<ContentResolver>(), 300_000, {}
            )
        }.exceptionOrNull()

        assertThat(failure).isInstanceOf(RecordingHttpStatusException::class.java)
        assertThat(testScheduler.currentTime).isEqualTo(300_000)
    }

    @Test
    fun tsCaptureRefusedBeforeAnyDataFailsAtOnce() = runTest {
        val attempts = AtomicInteger()
        val client = scriptedClient { chain ->
            attempts.incrementAndGet()
            response(chain, 403, "")
        }

        val failure = runCatching {
            TsPassThroughCaptureEngine(client).apply { clock = { testScheduler.currentTime } }.capture(
                tsSource(), RecordingOutputTarget.FileTarget(tempFolder.newFile("ts-denied.ts")),
                mock<ContentResolver>(), 300_000, {}
            )
        }.exceptionOrNull()

        assertThat(failure).isInstanceOf(RecordingHttpStatusException::class.java)
        assertThat(attempts.get()).isEqualTo(1)
        assertThat(testScheduler.currentTime).isEqualTo(0)
    }

    @Test
    fun cancellingInterruptsTheBackOffWait() = runBlocking {
        val attempts = AtomicInteger()
        val client = scriptedClient { chain ->
            attempts.incrementAndGet()
            response(chain, 503, "")
        }
        val output = tempFolder.newFile("ts-cancel.ts")
        val job = launch(Dispatchers.IO) {
            TsPassThroughCaptureEngine(client).capture(
                tsSource(), RecordingOutputTarget.FileTarget(output), mock<ContentResolver>(),
                System.currentTimeMillis() + 600_000, {}
            )
        }
        withTimeout(5_000) { while (attempts.get() == 0) delay(10) }
        delay(200)

        withTimeout(2_000) { job.cancelAndJoin() }

        assertThat(attempts.get()).isEqualTo(1)
    }

    @Test
    fun hlsCaptureTreatsAStalledPlaylistAsAnOutageAndCarriesOn() = runTest {
        fun playlist(vararg names: String) = "#EXTM3U\n#EXT-X-TARGETDURATION:2\n" +
            names.joinToString("") { "#EXTINF:2,\n$it\n" }
        val client = scriptedClient { chain ->
            val url = chain.request().url.toString()
            val body = when {
                url.endsWith("a.ts") -> "A"
                url.endsWith("b.ts") -> "B"
                testScheduler.currentTime < 200_000L -> playlist("a.ts")
                else -> playlist("a.ts", "b.ts")
            }
            response(chain, 200, body)
        }
        val output = tempFolder.newFile("hls-stall.ts")

        HlsLiveCaptureEngine(client).apply { clock = { testScheduler.currentTime } }.capture(
            ResolvedRecordingSource("https://example.com/live.m3u8", RecordingSourceType.HLS),
            RecordingOutputTarget.FileTarget(output), mock<ContentResolver>(), 400_000, {}
        )

        assertThat(output.readText()).isEqualTo("AB")
    }

    @Test
    fun hlsCaptureRefusesAStreamWhoseSoundIsOnlyInASeparatePlaylist() = runTest {
        val master = """
            #EXTM3U
            #EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="aud",NAME="English",DEFAULT=YES,URI="audio.m3u8"
            #EXT-X-STREAM-INF:BANDWIDTH=2000000,RESOLUTION=1280x720,AUDIO="aud"
            video.m3u8
            #EXT-X-STREAM-INF:BANDWIDTH=128000,CODECS="mp4a.40.2"
            audio.m3u8
        """.trimIndent()
        val requested = mutableListOf<String>()
        val client = scriptedClient { chain ->
            requested += chain.request().url.toString()
            response(chain, 200, master)
        }
        val output = tempFolder.newFile("hls-separate-audio.ts")

        val failure = runCatching {
            HlsLiveCaptureEngine(client).apply { clock = { testScheduler.currentTime } }.capture(
                ResolvedRecordingSource("https://example.com/live.m3u8", RecordingSourceType.HLS),
                RecordingOutputTarget.FileTarget(output), mock<ContentResolver>(), 60_000, {}
            )
        }.exceptionOrNull()

        assertThat(failure).isInstanceOf(UnsupportedRecordingException::class.java)
        assertThat(failure).hasMessageThat().isEqualTo(RecordingFailureReasonCodes.SEPARATE_AUDIO)
        assertThat(requested).containsExactly("https://example.com/live.m3u8")
    }

    @Test
    fun hlsCaptureRecordsTheVariantThatCarriesItsOwnSound() = runTest {
        // The "muxed" group has a track without a playlist: that sound is inside the variant.
        val master = """
            #EXTM3U
            #EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="aud",NAME="English",URI="audio.m3u8"
            #EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="muxed",NAME="English",DEFAULT=YES
            #EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="muxed",NAME="French",URI="french.m3u8"
            #EXT-X-STREAM-INF:BANDWIDTH=5000000,RESOLUTION=1920x1080,AUDIO="aud"
            silent.m3u8
            #EXT-X-STREAM-INF:BANDWIDTH=2000000,RESOLUTION=1280x720,AUDIO="muxed"
            muxed.m3u8
        """.trimIndent()
        val client = scriptedClient { chain ->
            val url = chain.request().url.toString()
            response(
                chain,
                200,
                when {
                    url.endsWith("live.m3u8") -> master
                    url.endsWith("muxed.m3u8") -> "#EXTM3U\n#EXT-X-TARGETDURATION:2\n#EXTINF:2,\na.ts\n#EXT-X-ENDLIST\n"
                    url.endsWith("a.ts") -> "A"
                    else -> error("Unexpected URL $url")
                }
            )
        }
        val output = tempFolder.newFile("hls-muxed-audio.ts")

        HlsLiveCaptureEngine(client).apply { clock = { testScheduler.currentTime } }.capture(
            ResolvedRecordingSource("https://example.com/live.m3u8", RecordingSourceType.HLS),
            RecordingOutputTarget.FileTarget(output), mock<ContentResolver>(), 10_000, {}
        )

        assertThat(output.readText()).isEqualTo("A")
    }

    private fun tsSource() = ResolvedRecordingSource(
        url = "https://example.com/live.ts",
        sourceType = RecordingSourceType.TS
    )

    private fun scriptedClient(answer: (Interceptor.Chain) -> Response) =
        OkHttpClient.Builder().addInterceptor(Interceptor(answer)).build()

    @Test
    fun httpStatusClassificationTreatsServerErrorsAsTransient() {
        listOf(500, 502, 503, 504, 408, 429).forEach { code ->
            assertThat(isTransientFailure(RecordingHttpStatusException(code))).isTrue()
        }
        listOf(401, 403, 404, 410).forEach { code ->
            assertThat(isTransientFailure(RecordingHttpStatusException(code))).isFalse()
        }
        assertThat(isTransientSegmentFailure(RecordingHttpStatusException(404))).isTrue()
        assertThat(isTransientSegmentFailure(RecordingHttpStatusException(403))).isFalse()
        assertThat(RecordingHttpStatusException(503).message).isEqualTo("Recording stream failed with HTTP 503")
    }

    private fun response(chain: Interceptor.Chain, code: Int, body: String): Response =
        Response.Builder()
            .request(chain.request())
            .protocol(Protocol.HTTP_1_1)
            .code(code)
            .message("OK")
            .body(body.toResponseBody("application/vnd.apple.mpegurl".toMediaType()))
            .build()

    @Test
    fun sharedRecordingStartsAtAvailableNewSegmentWithoutWaitingForOldPlaylistEntries() = runTest {
        sharedStartupScenario(waitForMiddle = false)
    }

    @Test
    fun sharedRecordingWaitsForMissingSegmentAfterItsFirstWrite() = runTest {
        sharedStartupScenario(waitForMiddle = true)
    }

    @Test
    fun sharedRecordingKeepsWarmEncryptionKeyAndInitializationMap() = runTest {
        sharedStartupScenario(waitForMiddle = false, encrypted = true)
    }

    @Test
    fun sequentialSharedRecordingsReuseWarmHlsDependenciesWithoutUpstreamRequests() = runTest {
        val url = "https://fixture.invalid/live/index.m3u8"
        val identity = LivePlaybackIdentity(1, 2)
        val source = ResolvedRecordingSource(url, RecordingSourceType.HLS, livePlaybackIdentity = identity)
        val fingerprint = livePlaybackRequestFingerprint(
            url,
            effectiveHttpRequestProperties(source.headers, source.userAgent)
        )
        val tap = LivePlaybackByteTap()
        val key = ByteArray(16) { it.toByte() }
        val iv = ByteArray(16) { 1 }
        fun encrypt(value: String): ByteArray = javax.crypto.Cipher.getInstance("AES/CBC/PKCS5Padding")
            .apply {
                init(
                    javax.crypto.Cipher.ENCRYPT_MODE,
                    javax.crypto.spec.SecretKeySpec(key, "AES"),
                    javax.crypto.spec.IvParameterSpec(iv)
                )
            }
            .doFinal(value.toByteArray())
        fun publish(name: String, bytes: ByteArray, playlist: Boolean = false) {
            val resourceUrl = java.net.URI(url).resolve(name).toString()
            tap.beginHlsResource(identity, fingerprint, resourceUrl, resourceUrl, playlist).use { publisher ->
                publisher.publish(bytes, 0, bytes.size)
                publisher.complete()
            }
        }
        fun manifest(segments: List<String>, endList: Boolean = false): ByteArray = buildString {
            append("#EXTM3U\n#EXT-X-TARGETDURATION:2\n")
            append("#EXT-X-KEY:METHOD=AES-128,URI=\"key\",IV=0x")
            append(iv.joinToString("") { "%02x".format(it) })
            append("\n#EXT-X-MAP:URI=\"init\"\n")
            segments.forEach { append("#EXTINF:2,\n$it\n") }
            if (endList) append("#EXT-X-ENDLIST\n")
        }.toByteArray()

        publish("index.m3u8", manifest(listOf("old.ts")), playlist = true)
        publish("key", key)
        publish("init", encrypt("INIT"))
        publish("old.ts", encrypt("OLD"))

        val upstreamRequests = AtomicInteger()
        val client = OkHttpClient.Builder()
            .addInterceptor {
                upstreamRequests.incrementAndGet()
                throw IOException("Shared recording unexpectedly opened an upstream request")
            }
            .build()
        val engine = HlsLiveCaptureEngine(RecordingHttpClientFactory { client }, tap)
            .apply { clock = { testScheduler.currentTime } }
        val firstOutput = tempFolder.newFile("shared-first.ts")
        val firstSegmentWritten = CompletableDeferred<Unit>()
        val firstUpdater = launch {
            delay(100)
            publish("index.m3u8", manifest(listOf("old.ts", "first.ts")), playlist = true)
            publish("first.ts", encrypt("A"))
        }
        val firstCapture = launch {
            engine.capture(
                source,
                RecordingOutputTarget.FileTarget(firstOutput),
                mock<ContentResolver>(),
                testScheduler.currentTime + 60_000,
                onProgress = { firstSegmentWritten.complete(Unit) }
            )
        }
        withTimeout(5_000) { firstSegmentWritten.await() }
        firstCapture.cancelAndJoin()
        firstUpdater.join()
        assertThat(firstOutput.readText()).isEqualTo("INITA")

        val secondOutput = tempFolder.newFile("shared-second.ts")
        val secondUpdater = launch {
            delay(100)
            publish(
                "index.m3u8",
                manifest(listOf("old.ts", "first.ts", "second.ts"), endList = true),
                playlist = true
            )
            publish("second.ts", encrypt("B"))
        }
        withTimeout(10_000) {
            engine.capture(
                source,
                RecordingOutputTarget.FileTarget(secondOutput),
                mock<ContentResolver>(),
                testScheduler.currentTime + 5_000,
                onProgress = {}
            )
        }
        secondUpdater.join()

        assertThat(secondOutput.readText()).isEqualTo("INITB")
        assertThat(upstreamRequests.get()).isEqualTo(0)
    }

    @Test
    fun sharedRecordingFailsWhenThePlayerShowsAVariantWithoutItsSound() = runTest {
        val url = "https://fixture.invalid/live/index.m3u8"
        val identity = LivePlaybackIdentity(1, 2)
        val source = ResolvedRecordingSource(url, RecordingSourceType.HLS, livePlaybackIdentity = identity)
        val fingerprint = livePlaybackRequestFingerprint(url, effectiveHttpRequestProperties(source.headers, source.userAgent))
        val tap = LivePlaybackByteTap()
        fun publish(name: String, body: String) {
            val resourceUrl = java.net.URI(url).resolve(name).toString()
            tap.beginHlsResource(identity, fingerprint, resourceUrl, resourceUrl, true).use { publisher ->
                val bytes = body.toByteArray()
                publisher.publish(bytes, 0, bytes.size)
                publisher.complete()
            }
        }
        publish(
            "index.m3u8",
            "#EXTM3U\n#EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID=\"aud\",NAME=\"English\",URI=\"audio.m3u8\"\n" +
                "#EXT-X-STREAM-INF:BANDWIDTH=4000000,RESOLUTION=1920x1080,AUDIO=\"aud\"\nvideo.m3u8\n" +
                "#EXT-X-STREAM-INF:BANDWIDTH=900000,RESOLUTION=640x360\nmuxed.m3u8\n"
        )
        publish("video.m3u8", "#EXTM3U\n#EXT-X-TARGETDURATION:2\n#EXTINF:2,\nv.ts\n")
        val client = scriptedClient { throw IOException("A shared recording opens no connection") }
        val engine = HlsLiveCaptureEngine(RecordingHttpClientFactory { client }, tap).apply {
            clock = { testScheduler.currentTime }
            playerGoneAfterMs = 0L
        }

        val failure = runCatching {
            engine.capture(
                source, RecordingOutputTarget.FileTarget(tempFolder.newFile("silent.ts")),
                mock<ContentResolver>(), 60_000, {}
            )
        }.exceptionOrNull()

        assertThat(failure).hasMessageThat().isEqualTo(RecordingFailureReasonCodes.SEPARATE_AUDIO)
    }

    private suspend fun kotlinx.coroutines.test.TestScope.sharedStartupScenario(
        waitForMiddle: Boolean,
        encrypted: Boolean = false
    ) {
        val url = "https://fixture.invalid/live/index.m3u8"
        val identity = LivePlaybackIdentity(1, 2)
        val source = ResolvedRecordingSource(url, RecordingSourceType.HLS, livePlaybackIdentity = identity)
        val fingerprint = livePlaybackRequestFingerprint(url, effectiveHttpRequestProperties(source.headers, source.userAgent))
        val tap = LivePlaybackByteTap()
        val key = ByteArray(16) { it.toByte() }
        val iv = ByteArray(16) { 1 }
        fun publishBytes(name: String, bytes: ByteArray, playlist: Boolean = false) {
            val resourceUrl = java.net.URI(url).resolve(name).toString()
            tap.beginHlsResource(identity, fingerprint, resourceUrl, resourceUrl, playlist).use { publisher ->
                publisher.publish(bytes, 0, bytes.size)
                publisher.complete()
            }
        }
        fun publish(name: String, body: String, playlist: Boolean = false) {
            val bytes = if (encrypted && !playlist) {
                javax.crypto.Cipher.getInstance("AES/CBC/PKCS5Padding").apply {
                    init(javax.crypto.Cipher.ENCRYPT_MODE, javax.crypto.spec.SecretKeySpec(key, "AES"),
                        javax.crypto.spec.IvParameterSpec(iv))
                }.doFinal(body.toByteArray())
            } else body.toByteArray()
            publishBytes(name, bytes, playlist)
        }
        val encryption = if (encrypted) {
            "#EXT-X-KEY:METHOD=AES-128,URI=\"key\",IV=0x${iv.joinToString("") { "%02x".format(it) }}\n" +
                "#EXT-X-MAP:URI=\"init\"\n"
        } else ""
        val playlist = "#EXTM3U\n#EXT-X-TARGETDURATION:2\n" + encryption +
            listOf("old", "a", "b", "c").joinToString("") { "#EXTINF:2,\n$it.ts\n" }
        publish("index.m3u8", playlist, true)
        if (encrypted) {
            publishBytes("key", key)
            publish("init", "INIT")
        }
        publish("old.ts", "old")
        val outputFile = tempFolder.newFile()
        val client = OkHttpClient.Builder().addInterceptor { error("Recording opened a duplicate upstream request") }.build()
        launch {
            delay(100)
            publish("a.ts", "A")
            if (!waitForMiddle) publish("b.ts", "B")
            publish("c.ts", "C")
            if (waitForMiddle) {
                delay(1500)
                assertThat(outputFile.readText()).isEqualTo("A")
                publish("b.ts", "B")
            }
            publish("index.m3u8", playlist + "#EXT-X-ENDLIST\n", true)
        }
        HlsLiveCaptureEngine(RecordingHttpClientFactory { client }, tap)
            .apply { clock = { testScheduler.currentTime } }
            .capture(
                source, RecordingOutputTarget.FileTarget(outputFile), mock<ContentResolver>(),
                10_000, {}
            )
        assertThat(outputFile.readText()).isEqualTo(if (encrypted) "INITABC" else "ABC")
    }
}
