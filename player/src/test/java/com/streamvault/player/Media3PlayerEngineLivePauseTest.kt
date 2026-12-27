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
import com.streamvault.player.playback.LiveMpegTsEndRecovery
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf

/** A live MPEG-TS connection may not survive a pause, so each pause has its own reconnect. */
@RunWith(RobolectricTestRunner::class)
class Media3PlayerEngineLivePauseTest {

    private val context: Context = RuntimeEnvironment.getApplication()
    private val engine = Media3PlayerEngine(
        context = context,
        okHttpClient = OkHttpClient(),
        playbackCompatibilityRepository = object : PlaybackCompatibilityRepository {
            override suspend fun getKnownBadRecords(
                deviceFingerprint: String,
                streamType: String,
                videoMimeType: String,
                resolutionBucket: String
            ) = emptyList<PlaybackCompatibilityRecord>()
            override suspend fun recordFailure(key: PlaybackCompatibilityKey, failureType: String, at: Long) = Unit
            override suspend fun recordSuccess(key: PlaybackCompatibilityKey, at: Long) = Unit
            override suspend fun prune(maxRecords: Int, olderThanMs: Long) = Unit
        },
        audioCompatibilityMemoryStore = AudioCompatibilityMemoryStore(context),
        playbackSupportSnapshotStore = PlaybackSupportSnapshotStore(context)
    )
    private val recovery = Media3PlayerEngine::class.java.getDeclaredField("liveMpegTsEndRecovery")
        .apply { isAccessible = true }.get(engine) as LiveMpegTsEndRecovery

    @After
    fun tearDown() = engine.release()

    @Test
    fun `a stream that ends after a pause is reconnected again`() {
        startLive()
        useUpTheReconnect()

        // Playing on does not give another one, or a stream that keeps ending would reopen forever.
        engine.play()
        shadowOf(Looper.getMainLooper()).idle()
        assertThat(recovery.hasAttempted).isTrue()

        engine.pause()
        engine.play()
        shadowOf(Looper.getMainLooper()).idle()
        assertThat(recovery.onEnded(nowMs = 0L, eligible = true)).isTrue()
    }

    private fun startLive() {
        engine.prepare(
            StreamInfo(
                url = "https://provider.test/live/u/p/1.ts",
                streamType = StreamType.MPEG_TS,
                playbackContentKind = PlaybackContentKind.LIVE
            )
        )
        engine.play()
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun useUpTheReconnect() {
        assertThat(recovery.onEnded(nowMs = 0L, eligible = true)).isTrue()
        recovery.evaluate(nowMs = 0L, canResume = true, hasActiveTransfers = false)
        recovery.evaluate(nowMs = 10_000L, canResume = true, hasActiveTransfers = false)
        assertThat(recovery.isPending).isFalse()
    }
}
