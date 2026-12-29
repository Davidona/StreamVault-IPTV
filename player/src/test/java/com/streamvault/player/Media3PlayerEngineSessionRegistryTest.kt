package com.streamvault.player

import android.content.Context
import android.os.Looper
import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.LivePlaybackIdentity
import com.streamvault.domain.model.PlaybackCompatibilityKey
import com.streamvault.domain.model.PlaybackContentKind
import com.streamvault.domain.model.StreamInfo
import com.streamvault.domain.model.StreamType
import com.streamvault.domain.repository.PlaybackCompatibilityRepository
import com.streamvault.domain.util.LivePlaybackByteTap
import com.streamvault.domain.util.LivePlaybackSessionRegistry
import com.streamvault.domain.util.LivePlaybackStreamKind
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf

/** The foreground engine publishes its live request so recordings can share its connection. */
@RunWith(RobolectricTestRunner::class)
class Media3PlayerEngineSessionRegistryTest {

    private val context: Context = RuntimeEnvironment.getApplication()
    private val registry = LivePlaybackSessionRegistry()
    private val engine = Media3PlayerEngine(
        context = context,
        okHttpClient = OkHttpClient(),
        playbackCompatibilityRepository = NoOpPlaybackCompatibilityRepository,
        audioCompatibilityMemoryStore = AudioCompatibilityMemoryStore(context),
        playbackSupportSnapshotStore = PlaybackSupportSnapshotStore(context),
        livePlaybackByteTap = LivePlaybackByteTap(),
        livePlaybackSessionRegistry = registry
    )

    private fun live(channelId: Long, url: String = "https://provider.test/live/u/p/$channelId.ts") = StreamInfo(
        url = url,
        headers = mapOf("Referer" to "https://provider.test"),
        userAgent = "UA/1",
        streamType = StreamType.MPEG_TS,
        playbackContentKind = PlaybackContentKind.LIVE,
        livePlaybackIdentity = LivePlaybackIdentity(1L, channelId)
    )

    @After
    fun tearDown() {
        engine.release()
    }

    @Test
    fun `prepare registers the live request and stop clears it`() {
        engine.prepare(live(101L))

        val session = registry.current.value
        assertThat(session?.identity).isEqualTo(LivePlaybackIdentity(1L, 101L))
        assertThat(session?.url).isEqualTo("https://provider.test/live/u/p/101.ts")
        assertThat(session?.userAgent).isEqualTo("UA/1")
        assertThat(session?.streamKind).isEqualTo(LivePlaybackStreamKind.MPEG_TS)

        engine.stop()
        assertThat(registry.current.value).isNull()
    }

    @Test
    fun `switching channel replaces the session and renewal keeps it current`() {
        engine.prepare(live(101L))
        engine.prepare(live(102L))
        assertThat(registry.current.value?.identity?.channelId).isEqualTo(102L)

        engine.renewStreamUrl(live(102L, url = "https://provider.test/live/u/p/102.ts?token=2"))
        assertThat(registry.current.value?.url).endsWith("token=2")
    }

    @Test
    fun `non live playback does not register and clears a previous live session`() {
        engine.prepare(live(101L))
        engine.prepare(
            StreamInfo(
                url = "https://provider.test/movie/1.mp4",
                streamType = StreamType.PROGRESSIVE,
                playbackContentKind = PlaybackContentKind.ON_DEMAND
            )
        )
        assertThat(registry.current.value).isNull()
    }

    @Test
    fun `release clears the session`() {
        engine.prepare(live(101L))
        engine.release()
        assertThat(registry.current.value).isNull()
    }

    @Test
    fun `a preview counts once while it becomes the player and goes back`() {
        engine.isSidePlayer = true
        engine.prepare(live(101L))
        assertThat(registry.current.value).isNull()
        assertThat(registry.playerConnections(1L)).isEqualTo(1)

        engine.setForegroundPlayback(true)
        assertThat(registry.current.value?.identity?.channelId).isEqualTo(101L)
        assertThat(registry.playerConnections(1L)).isEqualTo(1)

        engine.setForegroundPlayback(false)
        assertThat(registry.current.value).isNull()
        assertThat(registry.playerConnections(1L)).isEqualTo(1)

        engine.stop()
        assertThat(registry.playerConnections(1L)).isEqualTo(0)

        engine.prepare(live(101L))
        engine.release()
        assertThat(registry.playerConnections(1L)).isEqualTo(0)
    }

    @Test
    fun `a preview opened full screen leaves a running recording on its own connection`() {
        var released = false
        registry.registerDirectConnection(LivePlaybackIdentity(1L, 101L), LivePlaybackStreamKind.MPEG_TS) { released = true }
        engine.isSidePlayer = true
        engine.prepare(live(101L))

        engine.setForegroundPlayback(true)
        assertThat(released).isFalse()

        // A player that is about to open the channel does take the recording over.
        engine.prepare(live(101L))
        assertThat(released).isTrue()
    }

    @Test
    fun `a recording can see that the player is paused`() {
        val channel = LivePlaybackIdentity(1L, 101L)
        engine.prepare(live(101L))
        engine.play()
        shadowOf(Looper.getMainLooper()).idle()
        assertThat(registry.isPaused(channel)).isFalse()

        engine.pause()
        shadowOf(Looper.getMainLooper()).idle()
        assertThat(registry.isPaused(channel)).isTrue()

        engine.play()
        shadowOf(Looper.getMainLooper()).idle()
        assertThat(registry.isPaused(channel)).isFalse()

        engine.prepare(live(102L))
        shadowOf(Looper.getMainLooper()).idle()
        assertThat(registry.isPaused(channel)).isFalse()
    }

    @Test
    fun `an engine without a registry never registers`() {
        val auxiliary = Media3PlayerEngine(
            context = context,
            okHttpClient = OkHttpClient(),
            playbackCompatibilityRepository = NoOpPlaybackCompatibilityRepository,
            audioCompatibilityMemoryStore = AudioCompatibilityMemoryStore(context),
            playbackSupportSnapshotStore = PlaybackSupportSnapshotStore(context)
        )
        try {
            auxiliary.prepare(live(103L))
            assertThat(registry.current.value).isNull()
        } finally {
            auxiliary.release()
        }
    }

    private object NoOpPlaybackCompatibilityRepository : PlaybackCompatibilityRepository {
        override suspend fun getKnownBadRecords(
            deviceFingerprint: String,
            streamType: String,
            videoMimeType: String,
            resolutionBucket: String
        ) = emptyList<com.streamvault.domain.model.PlaybackCompatibilityRecord>()

        override suspend fun recordFailure(key: PlaybackCompatibilityKey, failureType: String, at: Long) = Unit

        override suspend fun recordSuccess(key: PlaybackCompatibilityKey, at: Long) = Unit

        override suspend fun prune(maxRecords: Int, olderThanMs: Long) = Unit
    }
}
