package com.streamvault.player

import android.content.Context
import androidx.media3.exoplayer.ExoPlayer
import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.PlaybackCompatibilityKey
import com.streamvault.domain.model.PlaybackCompatibilityRecord
import com.streamvault.domain.model.StreamInfo
import com.streamvault.domain.model.StreamType
import com.streamvault.domain.repository.PlaybackCompatibilityRepository
import com.streamvault.player.timeshift.LiveTimeshiftBackend
import com.streamvault.player.timeshift.LiveTimeshiftManager
import com.streamvault.player.timeshift.LiveTimeshiftSnapshot
import com.streamvault.player.timeshift.LiveTimeshiftState
import com.streamvault.player.timeshift.LiveTimeshiftStatus
import com.streamvault.player.timeshift.TimeshiftConfig
import java.lang.reflect.Proxy
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/** The engine while it plays a rewind snapshot, with a scripted manager and player. */
@RunWith(RobolectricTestRunner::class)
class Media3PlayerEngineTimeshiftPlaybackTest {

    private val context: Context = RuntimeEnvironment.getApplication()
    private val engine = Media3PlayerEngine(
        context = context,
        okHttpClient = OkHttpClient(),
        playbackCompatibilityRepository = NoOpPlaybackCompatibilityRepository,
        audioCompatibilityMemoryStore = AudioCompatibilityMemoryStore(context),
        playbackSupportSnapshotStore = PlaybackSupportSnapshotStore(context)
    )
    private val manager = FakeTimeshiftManager()
    private val playerCalls = mutableListOf<String>()
    private var durationMs = 60_000L
    private var positionMs = 0L

    @Before
    fun setUp() {
        val player = Proxy.newProxyInstance(
            ExoPlayer::class.java.classLoader,
            arrayOf(ExoPlayer::class.java)
        ) { _, method, _ ->
            playerCalls += method.name
            when (method.name) {
                "getDuration" -> durationMs
                "getCurrentPosition" -> positionMs
                else -> when (method.returnType) {
                    java.lang.Boolean.TYPE -> false
                    java.lang.Integer.TYPE -> 0
                    java.lang.Long.TYPE -> 0L
                    java.lang.Float.TYPE -> 0f
                    else -> null
                }
            }
        }
        setPrivateField("liveTimeshiftManager", manager)
        setPrivateField("exoPlayer", player)
        setPrivateField(
            "activeLiveTimeshiftStreamInfo",
            StreamInfo(url = "https://provider.test/live/101.m3u8", streamType = StreamType.HLS)
        )
    }

    @After
    fun tearDown() {
        setPrivateField("exoPlayer", null)
        engine.release()
    }

    @Test
    fun `fast forward past the snapshot end stays in the buffer when newer media exists`() {
        playSnapshot(LiveTimeshiftSnapshot("file:///snapshot.m3u8", 60_000L, LiveTimeshiftBackend.DISK, 60_000L))
        manager.capturedMs = 660_000L
        positionMs = 50_000L

        engine.seekForward(30_000L)

        assertThat(manager.snapshotsRequested).isEqualTo(1)
        assertThat(playerCalls).doesNotContain("stop")
        assertThat(privateField("isPlayingTimeshiftSnapshot")).isEqualTo(true)
    }

    @Test
    fun `behind live keeps growing once the rewind window is full`() {
        // A full 5 minute window, then 10 minutes of capture while paused near its end.
        playSnapshot(LiveTimeshiftSnapshot("file:///snapshot.m3u8", 300_000L, LiveTimeshiftBackend.MEMORY, 300_000L))
        durationMs = 300_000L
        positionMs = 299_800L
        manager.capturedMs = 900_000L
        manager.state.value = LiveTimeshiftState(
            enabled = true,
            supported = true,
            status = LiveTimeshiftStatus.LIVE,
            liveEdgePositionMs = 300_000L
        )

        engine.pauseTimeshift()

        assertThat(engine.timeshiftState.value.currentOffsetFromLiveMs).isEqualTo(600_200L)
        assertThat(engine.timeshiftState.value.canSeekToLive).isTrue()
    }

    private fun playSnapshot(snapshot: LiveTimeshiftSnapshot) {
        setPrivateField("activeTimeshiftSnapshot", snapshot)
        setPrivateField("isPlayingTimeshiftSnapshot", true)
    }

    private fun privateField(name: String): Any? =
        Media3PlayerEngine::class.java.getDeclaredField(name).apply { isAccessible = true }.get(engine)

    private fun setPrivateField(name: String, value: Any?) {
        Media3PlayerEngine::class.java.getDeclaredField(name).apply { isAccessible = true }.set(engine, value)
    }

    private class FakeTimeshiftManager : LiveTimeshiftManager {
        override val state = MutableStateFlow(LiveTimeshiftState())
        var capturedMs = 0L
        var snapshotsRequested = 0

        override suspend fun startSession(streamInfo: StreamInfo, channelKey: String, config: TimeshiftConfig) = Unit
        override suspend fun stopSession() = Unit

        /** Never completes: these tests stop at the request for a fresh snapshot. */
        override suspend fun createSnapshot(): LiveTimeshiftSnapshot? {
            snapshotsRequested++
            awaitCancellation()
        }

        override suspend fun releaseRetiredSnapshots(playing: LiveTimeshiftSnapshot?) = Unit
        override suspend fun retireSnapshot(snapshot: LiveTimeshiftSnapshot) = Unit
        override fun capturedTotalMs(): Long = capturedMs
        override fun updatePlaybackSource(streamInfo: StreamInfo) = Unit
        override fun detachComponentCallbacks() = Unit
        override suspend fun close() = Unit
    }

    private object NoOpPlaybackCompatibilityRepository : PlaybackCompatibilityRepository {
        override suspend fun getKnownBadRecords(
            deviceFingerprint: String,
            streamType: String,
            videoMimeType: String,
            resolutionBucket: String
        ): List<PlaybackCompatibilityRecord> = emptyList()

        override suspend fun recordFailure(key: PlaybackCompatibilityKey, failureType: String, at: Long) = Unit

        override suspend fun recordSuccess(key: PlaybackCompatibilityKey, at: Long) = Unit

        override suspend fun prune(maxRecords: Int, olderThanMs: Long) = Unit
    }
}
