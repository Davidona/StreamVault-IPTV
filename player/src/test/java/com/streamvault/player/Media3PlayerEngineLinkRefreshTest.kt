package com.streamvault.player

import android.content.Context
import android.os.Looper
import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.PlaybackCompatibilityKey
import com.streamvault.domain.model.PlaybackCompatibilityRecord
import com.streamvault.domain.model.PlaybackContentKind
import com.streamvault.domain.model.StreamInfo
import com.streamvault.domain.model.StreamType
import com.streamvault.domain.repository.PlaybackCompatibilityRepository
import java.time.Duration
import kotlinx.coroutines.CompletableDeferred
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf

/** The engine's own retry asks for a new link first, and stays the same playback. */
@RunWith(RobolectricTestRunner::class)
class Media3PlayerEngineLinkRefreshTest {
    private val context: Context = RuntimeEnvironment.getApplication()
    private val engine = Media3PlayerEngine(
        context = context,
        okHttpClient = OkHttpClient(),
        playbackCompatibilityRepository = object : PlaybackCompatibilityRepository {
            override suspend fun getKnownBadRecords(
                deviceFingerprint: String, streamType: String, videoMimeType: String, resolutionBucket: String
            ): List<PlaybackCompatibilityRecord> = emptyList()
            override suspend fun recordFailure(key: PlaybackCompatibilityKey, failureType: String, at: Long) = Unit
            override suspend fun recordSuccess(key: PlaybackCompatibilityKey, at: Long) = Unit
            override suspend fun prune(maxRecords: Int, olderThanMs: Long) = Unit
        },
        audioCompatibilityMemoryStore = AudioCompatibilityMemoryStore(context),
        playbackSupportSnapshotStore = PlaybackSupportSnapshotStore(context)
    )

    private fun link(name: String, kind: PlaybackContentKind = PlaybackContentKind.LIVE) = StreamInfo(
        url = "https://provider.test/play/$name.ts",
        streamType = StreamType.MPEG_TS,
        playbackContentKind = kind
    )

    @After
    fun tearDown() = engine.release()

    @Test
    fun `a retry plays the new link and keeps the media id and attempt count`() {
        engine.prepare(link("used", PlaybackContentKind.CATCH_UP))
        val mediaId = field("lastMediaId")
        engine.setStreamLinkRefresher { link("new", PlaybackContentKind.LIVE) }

        retryAfterStall()

        val playing = field("lastStreamInfo") as StreamInfo
        assertThat(playing.url).endsWith("new.ts")
        // A replay stays a replay.
        assertThat(playing.playbackContentKind).isEqualTo(PlaybackContentKind.CATCH_UP)
        assertThat(field("lastMediaId")).isEqualTo(mediaId)
        assertThat(field("retryAttempt") as Int).isAtLeast(1)
    }

    @Test
    fun `a retry without a new link uses the old one`() {
        engine.prepare(link("used"))
        engine.setStreamLinkRefresher { null }

        retryAfterStall()

        assertThat((field("lastStreamInfo") as StreamInfo).url).endsWith("used.ts")
    }

    @Test
    fun `a link that arrives after a channel change is dropped`() {
        val answer = CompletableDeferred<StreamInfo?>()
        engine.prepare(link("used"))
        engine.setStreamLinkRefresher { answer.await() }
        retryAfterStall()

        engine.prepare(link("other"))
        answer.complete(link("new"))
        shadowOf(Looper.getMainLooper()).idle()

        assertThat((field("lastStreamInfo") as StreamInfo).url).endsWith("other.ts")
    }

    @Test
    fun `reopening a live connection that ended plays the new link`() {
        engine.prepare(link("used"))
        val mediaId = field("lastMediaId")
        engine.setStreamLinkRefresher { link("new") }

        Media3PlayerEngine::class.java.getDeclaredMethod("reprepareAfterDrain")
            .apply { isAccessible = true }.invoke(engine)
        shadowOf(Looper.getMainLooper()).idle()

        assertThat((field("lastStreamInfo") as StreamInfo).url).endsWith("new.ts")
        assertThat(field("lastMediaId")).isEqualTo(mediaId)
    }

    private fun retryAfterStall() {
        Media3PlayerEngine::class.java.getDeclaredMethod(
            "scheduleVideoStallStopRecovery", StreamInfo::class.java, Boolean::class.javaPrimitiveType
        ).apply { isAccessible = true }.invoke(engine, field("lastStreamInfo"), true)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(2))
    }

    private fun field(name: String): Any? =
        Media3PlayerEngine::class.java.getDeclaredField(name).apply { isAccessible = true }.get(engine)
}
