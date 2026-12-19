package com.streamvault.player

import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.os.Looper
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.PlaybackCompatibilityKey
import com.streamvault.domain.model.StreamInfo
import com.streamvault.domain.model.StreamType
import com.streamvault.domain.repository.PlaybackCompatibilityRepository
import com.streamvault.domain.util.LivePlaybackByteTap
import kotlinx.coroutines.flow.MutableStateFlow
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf

@RunWith(RobolectricTestRunner::class)
class Media3PlayerEngineFocusAndSessionTest {

    private val context: Context = RuntimeEnvironment.getApplication()
    private val engine = Media3PlayerEngine(
        context = context,
        okHttpClient = OkHttpClient(),
        playbackCompatibilityRepository = NoOpPlaybackCompatibilityRepository,
        audioCompatibilityMemoryStore = AudioCompatibilityMemoryStore(context),
        playbackSupportSnapshotStore = PlaybackSupportSnapshotStore(context),
        livePlaybackByteTap = LivePlaybackByteTap()
    ).also { it.enableMediaSession = false }

    private val audioShadow get() = shadowOf(context.getSystemService(Context.AUDIO_SERVICE) as AudioManager)

    private val stream = StreamInfo(url = "https://provider.test/movie.mp4", streamType = StreamType.PROGRESSIVE)

    @After
    fun tearDown() = engine.release()

    private fun prepareInternal(autoPlay: Boolean) {
        val method = Media3PlayerEngine::class.java.getDeclaredMethod(
            "prepareInternal",
            StreamInfo::class.java,
            Boolean::class.javaPrimitiveType,
            Long::class.javaObjectType,
            Boolean::class.javaPrimitiveType
        ).apply { isAccessible = true }
        method.invoke(engine, stream, false, null, autoPlay)
    }

    @Suppress("UNCHECKED_CAST")
    private fun gateFlow() = Media3PlayerEngine::class.java.getDeclaredField("_playbackQualityGate")
        .apply { isAccessible = true }.get(engine) as MutableStateFlow<PlaybackQualityGateState?>

    private fun exo() = Media3PlayerEngine::class.java.getDeclaredField("exoPlayer")
        .apply { isAccessible = true }.get(engine) as ExoPlayer

    private fun intentField() = Media3PlayerEngine::class.java.getDeclaredField("qualityGateResumeIntent")
        .apply { isAccessible = true }

    private fun focusLossIntentField() = Media3PlayerEngine::class.java.getDeclaredField("focusLossResumeIntent")
        .apply { isAccessible = true }

    @Test
    fun `prepare without autoplay does not request audio focus`() {
        prepareInternal(autoPlay = false)

        assertThat(audioShadow.lastAudioFocusRequest).isNull()
        assertThat(exo().playWhenReady).isFalse()
    }

    @Test
    fun `prepare with autoplay requests audio focus`() {
        prepareInternal(autoPlay = true)

        assertThat(audioShadow.lastAudioFocusRequest).isNotNull()
    }

    @Test
    fun `focus regain during the quality gate records intent and does not play`() {
        prepareInternal(autoPlay = true)
        val player = exo()
        gateFlow().value = PlaybackQualityGateState(
            candidate = PlayerTrack("v", "1080p", null, TrackType.VIDEO, isSelected = false),
            limit = com.streamvault.domain.settings.PlaybackQualityLimit(maxVideoHeight = 720),
            issues = setOf(com.streamvault.domain.settings.VideoQualityIssue.EXCEEDS_HEIGHT_LIMIT)
        )
        player.playWhenReady = false
        focusLossIntentField().setBoolean(engine, true)
        intentField().setBoolean(engine, false)

        engine.resumeFromAudioFocus()

        assertThat(player.playWhenReady).isFalse()
        assertThat(intentField().getBoolean(engine)).isTrue()
    }

    @Test
    fun `focus regain after a pause intent does not resume`() {
        prepareInternal(autoPlay = true)
        val player = exo()
        player.playWhenReady = false
        focusLossIntentField().setBoolean(engine, false)

        engine.resumeFromAudioFocus()

        assertThat(player.playWhenReady).isFalse()
    }

    @Test
    fun `focus regain after a transient loss while playing resumes`() {
        prepareInternal(autoPlay = true)
        val player = exo()
        player.playWhenReady = false
        focusLossIntentField().setBoolean(engine, true)

        engine.resumeFromAudioFocus()

        assertThat(player.playWhenReady).isTrue()
    }

    @Test
    fun `audio becoming noisy pauses playback`() {
        prepareInternal(autoPlay = true)
        val player = exo()
        assertThat(player.playWhenReady).isTrue()
        // ExoPlayer registers its receiver on the playback thread, so an earlier broadcast is lost.
        awaitTrue { hasNoisyReceiver() }

        context.sendBroadcast(Intent(AudioManager.ACTION_AUDIO_BECOMING_NOISY))
        awaitTrue { !player.playWhenReady }

        assertThat(player.playWhenReady).isFalse()
        assertThat(player.playbackState).isNotEqualTo(Player.STATE_IDLE)
    }

    private fun hasNoisyReceiver() = shadowOf(RuntimeEnvironment.getApplication()).registeredReceivers
        .any { it.intentFilter.hasAction(AudioManager.ACTION_AUDIO_BECOMING_NOISY) }

    private fun awaitTrue(condition: () -> Boolean) {
        val deadline = System.nanoTime() + 5_000_000_000L
        shadowOf(Looper.getMainLooper()).idle()
        while (!condition() && System.nanoTime() < deadline) {
            Thread.sleep(5)
            shadowOf(Looper.getMainLooper()).idle()
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun playbackStateFlow() = Media3PlayerEngine::class.java.getDeclaredField("_playbackState")
        .apply { isAccessible = true }.get(engine) as MutableStateFlow<PlaybackState>

    @Test
    fun `play after a fatal error re-prepares the idle player`() {
        prepareInternal(autoPlay = true)
        val player = exo()
        player.stop()
        shadowOf(Looper.getMainLooper()).idle()
        assertThat(player.playbackState).isEqualTo(Player.STATE_IDLE)
        playbackStateFlow().value = PlaybackState.ERROR

        engine.play()

        assertThat(exo().playbackState).isNotEqualTo(Player.STATE_IDLE)
        assertThat(exo().playWhenReady).isTrue()
    }

    @Test
    fun `play while idle without an error does not re-prepare`() {
        prepareInternal(autoPlay = true)
        val player = exo()
        player.stop()
        shadowOf(Looper.getMainLooper()).idle()
        playbackStateFlow().value = PlaybackState.IDLE

        engine.play()

        assertThat(exo().playbackState).isEqualTo(Player.STATE_IDLE)
    }

    @Test
    fun `unmute after a focus denial resumes playback once focus is granted`() {
        audioShadow.setNextFocusRequestResponse(AudioManager.AUDIOFOCUS_REQUEST_FAILED)
        prepareInternal(autoPlay = true)
        assertThat(exo().playWhenReady).isFalse()
        engine.setMuted(true)
        audioShadow.setNextFocusRequestResponse(AudioManager.AUDIOFOCUS_REQUEST_GRANTED)

        engine.setMuted(false)

        assertThat(exo().playWhenReady).isTrue()
    }

    @Test
    fun `unmute after a denial does not resume a user pause`() {
        audioShadow.setNextFocusRequestResponse(AudioManager.AUDIOFOCUS_REQUEST_FAILED)
        prepareInternal(autoPlay = true)
        engine.pause()
        engine.setMuted(true)
        audioShadow.setNextFocusRequestResponse(AudioManager.AUDIOFOCUS_REQUEST_GRANTED)

        engine.setMuted(false)

        assertThat(exo().playWhenReady).isFalse()
    }

    @Test
    fun `play intent follows the quality gate and focus loss instead of raw playWhenReady`() {
        prepareInternal(autoPlay = true)
        val playIntent = Media3PlayerEngine::class.java.getDeclaredMethod("enginePlayIntent")
            .apply { isAccessible = true }
        exo().playWhenReady = false
        focusLossIntentField().setBoolean(engine, false)
        assertThat(playIntent.invoke(engine)).isEqualTo(false)

        focusLossIntentField().setBoolean(engine, true)
        assertThat(playIntent.invoke(engine)).isEqualTo(true)

        focusLossIntentField().setBoolean(engine, false)
        gateFlow().value = PlaybackQualityGateState(
            candidate = PlayerTrack("v", "1080p", null, TrackType.VIDEO, isSelected = false),
            limit = com.streamvault.domain.settings.PlaybackQualityLimit(maxVideoHeight = 720),
            issues = setOf(com.streamvault.domain.settings.VideoQualityIssue.EXCEEDS_HEIGHT_LIMIT)
        )
        intentField().setBoolean(engine, true)
        assertThat(playIntent.invoke(engine)).isEqualTo(true)
        intentField().setBoolean(engine, false)
        assertThat(playIntent.invoke(engine)).isEqualTo(false)
    }

    @Test
    fun `audio becoming noisy does not pause on a leanback device`() {
        shadowOf(context.packageManager).setSystemFeature(
            android.content.pm.PackageManager.FEATURE_LEANBACK,
            true
        )
        val tvEngine = Media3PlayerEngine(
            context = context,
            okHttpClient = OkHttpClient(),
            playbackCompatibilityRepository = NoOpPlaybackCompatibilityRepository,
            audioCompatibilityMemoryStore = AudioCompatibilityMemoryStore(context),
            playbackSupportSnapshotStore = PlaybackSupportSnapshotStore(context),
            livePlaybackByteTap = LivePlaybackByteTap()
        ).also { it.enableMediaSession = false }
        try {
            tvEngine.prepare(stream)
            val player = Media3PlayerEngine::class.java.getDeclaredField("exoPlayer")
                .apply { isAccessible = true }.get(tvEngine) as ExoPlayer
            assertThat(player.playWhenReady).isTrue()

            context.sendBroadcast(Intent(AudioManager.ACTION_AUDIO_BECOMING_NOISY))
            shadowOf(Looper.getMainLooper()).idle()

            assertThat(player.playWhenReady).isTrue()
        } finally {
            tvEngine.release()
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
