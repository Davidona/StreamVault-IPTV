package com.streamvault.player

import android.content.Context
import android.os.Looper
import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.LivePlaybackIdentity
import com.streamvault.domain.model.PlaybackCompatibilityKey
import com.streamvault.domain.model.PlaybackCompatibilityRecord
import com.streamvault.domain.model.PlaybackContentKind
import com.streamvault.domain.model.StreamInfo
import com.streamvault.domain.model.StreamType
import com.streamvault.domain.repository.PlaybackCompatibilityRepository
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf

/** Regression for review 05#3: leaving timeshift must never re-prepare the previous live channel. */
@RunWith(RobolectricTestRunner::class)
class Media3PlayerEngineTimeshiftTeardownTest {

    private val context: Context = RuntimeEnvironment.getApplication()
    private val engine = Media3PlayerEngine(
        context = context,
        okHttpClient = OkHttpClient(),
        playbackCompatibilityRepository = NoOpPlaybackCompatibilityRepository,
        audioCompatibilityMemoryStore = AudioCompatibilityMemoryStore(context),
        playbackSupportSnapshotStore = PlaybackSupportSnapshotStore(context)
    )

    private val oldChannel = StreamInfo(
        url = "https://provider.test/live/user/pass/101.ts",
        streamType = StreamType.MPEG_TS,
        playbackContentKind = PlaybackContentKind.LIVE,
        livePlaybackIdentity = LivePlaybackIdentity(providerId = 1L, channelId = 101L)
    )

    @After
    fun tearDown() {
        engine.release()
    }

    @Test
    fun `zapping away from a timeshift snapshot does not re-prepare the old channel`() {
        enterSnapshotPlayback()

        // PlayerZapActions: stop() then stopLiveTimeshift(), then the new channel is prepared.
        engine.stop()
        engine.stopLiveTimeshift()
        drainCleanup()

        assertThat(privateField("lastStreamInfo")).isNull()
        assertThat(privateField("isPlayingTimeshiftSnapshot")).isEqualTo(false)
    }

    @Test
    fun `leaving the player from a timeshift snapshot does not re-prepare the old channel`() {
        enterSnapshotPlayback()

        // Screen disposal: stopLiveTimeshift() without a preceding stop().
        engine.stopLiveTimeshift()
        drainCleanup()

        assertThat(privateField("lastStreamInfo")).isNull()
        assertThat(privateField("activeLiveTimeshiftStreamInfo")).isNull()
    }

    private fun enterSnapshotPlayback() {
        setPrivateField("activeLiveTimeshiftStreamInfo", oldChannel)
        setPrivateField("isPlayingTimeshiftSnapshot", true)
    }

    /** The old code re-prepared after the IO cleanup finished; give that path time to run. */
    private fun drainCleanup() {
        repeat(40) {
            Thread.sleep(25L)
            shadowOf(Looper.getMainLooper()).idle()
        }
    }

    private fun privateField(name: String): Any? =
        Media3PlayerEngine::class.java.getDeclaredField(name).apply { isAccessible = true }.get(engine)

    private fun setPrivateField(name: String, value: Any?) {
        Media3PlayerEngine::class.java.getDeclaredField(name).apply { isAccessible = true }.set(engine, value)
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
