package com.streamvault.player.playback

import android.graphics.Bitmap
import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.DrmInfo
import com.streamvault.domain.model.DrmScheme
import com.streamvault.domain.model.StreamInfo
import com.streamvault.domain.model.StreamType
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/** Lifecycle of the scrubbing session that [Media3FrameThumbnailExtractor] reuses between requests. */
@RunWith(RobolectricTestRunner::class)
class Media3FrameThumbnailSessionReuseTest {

    private val bitmap: Bitmap = Bitmap.createBitmap(320, 180, Bitmap.Config.ARGB_8888)

    private fun movie(name: String) = FrameThumbnailRequest(
        streamInfo = StreamInfo(url = "https://example.test/$name.mp4", streamType = StreamType.PROGRESSIVE),
        isLive = false
    )

    private class ScriptedSession(private val onFrame: suspend (Long) -> Bitmap?) : FrameThumbnailSession {
        val positions = mutableListOf<Long>()
        var closeCount = 0

        override suspend fun frameAt(positionMs: Long): Bitmap? {
            positions += positionMs
            return onFrame(positionMs)
        }

        override fun close() {
            closeCount++
        }
    }

    private class ScriptedFactory(private val build: (Int) -> FrameThumbnailSession) : FrameThumbnailSessionFactory {
        val sessions = mutableListOf<FrameThumbnailSession>()
        var attempts = 0

        override fun create(request: FrameThumbnailRequest): FrameThumbnailSession {
            attempts++
            return build(attempts).also { sessions += it }
        }
    }

    private fun extractor(factory: FrameThumbnailSessionFactory) = Media3FrameThumbnailExtractor(
        context = RuntimeEnvironment.getApplication(),
        okHttpClient = OkHttpClient(),
        sessionFactory = factory
    )

    @Test
    fun `switching to another media closes the previous session before opening a new one`() = runTest {
        val factory = ScriptedFactory { ScriptedSession { bitmap } }
        val extractor = extractor(factory)

        extractor.loadFrame(movie("a"), 0L)
        extractor.loadFrame(movie("b"), 0L)

        assertThat(factory.attempts).isEqualTo(2)
        assertThat((factory.sessions[0] as ScriptedSession).closeCount).isEqualTo(1)
        assertThat((factory.sessions[1] as ScriptedSession).closeCount).isEqualTo(0)
        extractor.closeIdleSession()
        assertThat((factory.sessions[1] as ScriptedSession).closeCount).isEqualTo(1)
    }

    @Test
    fun `a failed frame on a reused session closes it and the next request starts a fresh one`() = runTest {
        val factory = ScriptedFactory { attempt ->
            ScriptedSession { position -> if (attempt == 1 && position >= 20_000L) null else bitmap }
        }
        val extractor = extractor(factory)

        assertThat(extractor.loadFrame(movie("a"), 10_000L)).isNotNull()
        assertThat(extractor.loadFrame(movie("a"), 20_000L)).isNull()
        assertThat((factory.sessions[0] as ScriptedSession).closeCount).isEqualTo(1)
        assertThat(extractor.loadFrame(movie("a"), 20_000L)).isNotNull()

        assertThat(factory.attempts).isEqualTo(2)
        extractor.closeIdleSession()
    }

    @Test
    fun `a session that throws is closed and not reused`() = runTest {
        val factory = ScriptedFactory { attempt ->
            ScriptedSession { if (attempt == 1) throw IllegalStateException("decoder died") else bitmap }
        }
        val extractor = extractor(factory)

        assertThat(extractor.loadFrame(movie("a"), 0L)).isNull()
        assertThat((factory.sessions[0] as ScriptedSession).closeCount).isEqualTo(1)
        assertThat(extractor.loadFrame(movie("a"), 10_000L)).isNotNull()

        assertThat(factory.attempts).isEqualTo(2)
        extractor.closeIdleSession()
    }

    @Test
    fun `a session factory failure returns null and is retried on the next request`() = runTest {
        var attempts = 0
        val sessions = mutableListOf<ScriptedSession>()
        val extractor = extractor(FrameThumbnailSessionFactory {
            attempts++
            if (attempts == 1) throw IllegalStateException("cannot open") else ScriptedSession { bitmap }.also(sessions::add)
        })

        assertThat(extractor.loadFrame(movie("a"), 0L)).isNull()
        assertThat(extractor.loadFrame(movie("a"), 0L)).isNotNull()

        assertThat(attempts).isEqualTo(2)
        extractor.closeIdleSession()
        assertThat(sessions.single().closeCount).isEqualTo(1)
    }

    @Test
    fun `a cancelled request leaves the session open for the next scrub position`() = runTest {
        val started = CompletableDeferred<Unit>()
        val factory = ScriptedFactory {
            ScriptedSession { position ->
                if (position == 10_000L) {
                    started.complete(Unit)
                    awaitCancellation()
                }
                bitmap
            }
        }
        val extractor = extractor(factory)

        val job = launch(Dispatchers.Default) { extractor.loadFrame(movie("a"), 10_000L) }
        started.await()
        job.cancelAndJoin()
        assertThat((factory.sessions.single() as ScriptedSession).closeCount).isEqualTo(0)

        assertThat(extractor.loadFrame(movie("a"), 20_000L)).isNotNull()
        assertThat(factory.attempts).isEqualTo(1)
        extractor.closeIdleSession()
        assertThat((factory.sessions.single() as ScriptedSession).closeCount).isEqualTo(1)
    }

    @Test
    fun `clearing the cache drops cached frames and closes the session`() = runTest {
        val factory = ScriptedFactory { ScriptedSession { bitmap } }
        val extractor = extractor(factory)
        extractor.loadFrame(movie("a"), 10_000L)

        extractor.clearCache()
        extractor.loadFrame(movie("a"), 10_000L)

        assertThat(factory.attempts).isEqualTo(2)
        assertThat((factory.sessions[0] as ScriptedSession).closeCount).isEqualTo(1)
        assertThat((factory.sessions[0] as ScriptedSession).positions).containsExactly(10_000L)
        assertThat((factory.sessions[1] as ScriptedSession).positions).containsExactly(10_000L)
        extractor.closeIdleSession()
    }

    @Test
    fun `closing an idle extractor twice is harmless`() = runTest {
        val factory = ScriptedFactory { ScriptedSession { bitmap } }
        val extractor = extractor(factory)
        extractor.loadFrame(movie("a"), 0L)

        extractor.closeIdleSession()
        extractor.closeIdleSession()

        assertThat((factory.sessions.single() as ScriptedSession).closeCount).isEqualTo(1)
    }

    @Test
    fun `live and drm requests never open a session`() = runTest {
        val factory = ScriptedFactory { ScriptedSession { bitmap } }
        val extractor = extractor(factory)
        val live = movie("a").copy(isLive = true)
        val drm = FrameThumbnailRequest(
            streamInfo = StreamInfo(
                url = "https://example.test/a.mp4",
                streamType = StreamType.PROGRESSIVE,
                drmInfo = DrmInfo(DrmScheme.WIDEVINE, "https://example.test/license")
            ),
            isLive = false
        )

        assertThat(extractor.loadFrame(live, 0L)).isNull()
        assertThat(extractor.loadFrame(drm, 0L)).isNull()

        assertThat(factory.attempts).isEqualTo(0)
    }

    @Test
    fun `negative positions use the first bucket`() = runTest {
        val factory = ScriptedFactory { ScriptedSession { bitmap } }
        val extractor = extractor(factory)

        extractor.loadFrame(movie("a"), -5_000L)

        assertThat((factory.sessions.single() as ScriptedSession).positions).containsExactly(0L)
        extractor.closeIdleSession()
    }
}
