package com.streamvault.player

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.Timeline
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSpec
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.source.LoadEventInfo
import androidx.media3.exoplayer.source.MediaLoadData
import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.PlaybackCompatibilityKey
import com.streamvault.domain.model.PlaybackCompatibilityRecord
import com.streamvault.domain.repository.PlaybackCompatibilityRepository
import com.streamvault.player.playback.VideoStallDetector
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * A live network outage leaves the player BUFFERING with an empty reserve. The engine must treat
 * that as a network wait: no video-stall report, so no compatibility failure and no DecoderError.
 */
@UnstableApi
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class Media3PlayerEngineNetworkWaitTest {
    private var nowMs = 0L
    private val repository = RecordingCompatibilityRepository()
    private val engine = Media3PlayerEngine(
        context = RuntimeEnvironment.getApplication(),
        okHttpClient = OkHttpClient(),
        playbackCompatibilityRepository = repository,
        audioCompatibilityMemoryStore = AudioCompatibilityMemoryStore(RuntimeEnvironment.getApplication()),
        playbackSupportSnapshotStore = PlaybackSupportSnapshotStore(RuntimeEnvironment.getApplication())
    )
    private val detector = VideoStallDetector(nowMs = { nowMs }).also { replacement ->
        Media3PlayerEngine::class.java.getDeclaredField("videoStallDetector")
            .apply { isAccessible = true }
            .set(engine, replacement)
    }

    @After
    fun tearDown() {
        engine.release()
    }

    @Test
    fun `outage with only playlist and audio loads is a network wait with no failure or error`() = runTest {
        val errors = mutableListOf<PlayerError?>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { engine.error.collect(errors::add) }
        val listener = analyticsListener()
        detector.reset()
        nowMs = 1_000L
        detector.onVideoFrameRendered(500L)

        var stallReports = 0
        for (second in 2..40) {
            nowMs = second * 1_000L
            // Playlist refreshes and an audio rendition still complete; video input does not.
            listener.onLoadCompleted(eventTime, loadEventInfo(), MediaLoadData(C.DATA_TYPE_MANIFEST))
            listener.onLoadCompleted(eventTime, loadEventInfo(), mediaLoad(C.TRACK_TYPE_AUDIO))
            if (evaluate(bufferMs = 200L)) stallReports++
        }

        assertThat(stallReports).isEqualTo(0)
        assertThat(detector.isWaitingForInput).isTrue()
        assertThat(repository.failures).isEmpty()
        assertThat(errors).isEmpty()
    }

    @Test
    fun `video chunk arriving without growing the reserve or rendering frames still reports`() {
        val listener = analyticsListener()
        detector.reset()
        nowMs = 1_000L
        detector.onVideoFrameRendered(500L)
        nowMs = 2_000L
        assertThat(evaluate(bufferMs = 200L)).isFalse()
        nowMs = 3_000L
        listener.onLoadCompleted(eventTime, loadEventInfo(), mediaLoad(C.TRACK_TYPE_DEFAULT))
        nowMs = 9_000L
        assertThat(evaluate(bufferMs = 200L)).isTrue()
    }

    private fun evaluate(bufferMs: Long): Boolean = detector.shouldReportStall(
        PlaybackState.BUFFERING, false, true, 500L, bufferMs,
        playWhenReady = true, recoverBufferingStalls = true
    )

    private fun mediaLoad(trackType: Int) =
        MediaLoadData(C.DATA_TYPE_MEDIA, trackType, null, C.SELECTION_REASON_UNKNOWN, null, 0L, 2_000L)

    private fun loadEventInfo() =
        LoadEventInfo(LoadEventInfo.getNewId(), DataSpec(Uri.parse("http://127.0.0.1/seg.ts")), 0L)

    private val eventTime = AnalyticsListener.EventTime(
        0L, Timeline.EMPTY, 0, null, 0L, Timeline.EMPTY, 0, null, 0L, 0L
    )

    private fun analyticsListener(): AnalyticsListener {
        val method = Media3PlayerEngine::class.java.getDeclaredMethod("createAnalyticsListener")
        method.isAccessible = true
        return method.invoke(engine) as AnalyticsListener
    }

    private class RecordingCompatibilityRepository : PlaybackCompatibilityRepository {
        val failures = mutableListOf<String>()

        override suspend fun getKnownBadRecords(
            deviceFingerprint: String,
            streamType: String,
            videoMimeType: String,
            resolutionBucket: String
        ) = emptyList<PlaybackCompatibilityRecord>()

        override suspend fun recordFailure(key: PlaybackCompatibilityKey, failureType: String, at: Long) {
            failures += failureType
        }

        override suspend fun recordSuccess(key: PlaybackCompatibilityKey, at: Long) = Unit

        override suspend fun prune(maxRecords: Int, olderThanMs: Long) = Unit
    }
}
