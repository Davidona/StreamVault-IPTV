package com.streamvault.player

import android.content.Context
import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.PlaybackCompatibilityKey
import com.streamvault.domain.model.PlaybackCompatibilityRecord
import com.streamvault.domain.model.StreamInfo
import com.streamvault.domain.model.StreamType
import com.streamvault.domain.repository.PlaybackCompatibilityRepository
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/** PLAYER-05: after a stall-stop the engine schedules exactly one re-prepare, then reports ERROR. */
@RunWith(RobolectricTestRunner::class)
class Media3PlayerEngineVideoStallStopTest {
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
    private val info = StreamInfo(url = "https://provider.test/live/1.ts", streamType = StreamType.MPEG_TS)

    @After
    fun tearDown() = engine.release()

    @Test
    fun `first stall stop schedules one bounded retry and the second ends in error`() {
        set("lastMediaId", "media-1")
        schedule()
        assertThat(engine.retryStatus.value?.attempt).isEqualTo(1)
        assertThat(engine.retryStatus.value?.maxAttempts).isEqualTo(1)
        assertThat(engine.playbackState.value).isNotEqualTo(PlaybackState.ERROR)

        schedule()
        assertThat(engine.retryStatus.value).isNull()
        assertThat(engine.isPlaying.value).isFalse()
        assertThat(engine.playbackState.value).isEqualTo(PlaybackState.ERROR)
    }

    private fun schedule() {
        val m = Media3PlayerEngine::class.java.getDeclaredMethod(
            "scheduleVideoStallStopRecovery", StreamInfo::class.java, Boolean::class.javaPrimitiveType
        ).apply { isAccessible = true }
        m.invoke(engine, info, true)
    }

    private fun set(name: String, value: Any?) {
        Media3PlayerEngine::class.java.getDeclaredField(name).apply { isAccessible = true }.set(engine, value)
    }
}
