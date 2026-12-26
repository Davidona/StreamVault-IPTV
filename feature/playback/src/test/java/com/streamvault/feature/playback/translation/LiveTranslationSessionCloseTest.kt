package com.streamvault.feature.playback.translation

import com.google.common.truth.Truth.assertThat
import com.streamvault.player.PlayerEngine
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.mock
import org.mockito.kotlin.timeout
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import org.robolectric.RobolectricTestRunner

// The session id is read with org.json, which needs Robolectric.
@RunWith(RobolectricTestRunner::class)
class LiveTranslationSessionCloseTest {
    private val startRequested = CountDownLatch(1)
    private val startAnswered = CountDownLatch(1)
    private val deleted = CountDownLatch(1)

    private val httpClient = OkHttpClient.Builder().addInterceptor { chain ->
        val request = chain.request()
        if (request.method == "DELETE") {
            deleted.countDown()
        } else {
            startRequested.countDown()
            startAnswered.await(5, TimeUnit.SECONDS)
        }
        Response.Builder()
            .request(request)
            .protocol(Protocol.HTTP_1_1)
            .code(200)
            .message("OK")
            .body("""{"sessionId":"s1"}""".toResponseBody("application/json".toMediaType()))
            .build()
    }.build()

    private val engine: PlayerEngine = mock<PlayerEngine>().also {
        whenever(it.currentPosition).thenReturn(MutableStateFlow(0L))
    }

    private val scope = CoroutineScope(Job() + Dispatchers.Unconfined)

    private val session = LiveTranslationSession(
        scope = scope,
        playerEngine = engine,
        client = LiveTranslationClient(httpClient, "https://translate.example.test"),
        logicalUrl = "logical",
        providerId = 1L,
        contentId = 2L,
        onSourceLanguageDetected = {},
        onError = {},
        onPassthroughAudio = {}
    )

    @Test
    fun `the server session is closed after the playback scope was cancelled`() {
        startAnswered.countDown()
        session.start()
        // The upload loop reads the position once the session id is stored.
        verify(engine, timeout(5_000)).currentPosition

        scope.cancel()
        session.stop()

        assertThat(deleted.await(5, TimeUnit.SECONDS)).isTrue()
    }

    @Test
    fun `a session that is still starting is closed once the server answers`() {
        session.start()
        assertThat(startRequested.await(5, TimeUnit.SECONDS)).isTrue()

        scope.cancel()
        session.stop()
        startAnswered.countDown()

        assertThat(deleted.await(5, TimeUnit.SECONDS)).isTrue()
    }
}
