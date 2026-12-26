package com.streamvault.player

import android.app.Application
import android.os.Handler
import android.os.Looper
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.TrackGroup
import androidx.media3.common.Timeline
import androidx.media3.exoplayer.BaseRenderer
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.RendererCapabilities
import androidx.media3.exoplayer.audio.AudioRendererEventListener
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.audio.MediaCodecAudioRenderer
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.TrackGroupArray
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import androidx.media3.exoplayer.trackselection.TrackSelector
import androidx.media3.exoplayer.upstream.DefaultBandwidthMeter
import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.AudioOutputPreference
import com.streamvault.domain.model.DecoderMode
import com.streamvault.domain.model.PlaybackCompatibilityKey
import com.streamvault.domain.model.StreamInfo
import com.streamvault.domain.model.StreamType
import com.streamvault.domain.repository.PlaybackCompatibilityRepository
import com.streamvault.domain.util.LivePlaybackByteTap
import com.streamvault.player.playback.FfmpegExtensionSupport
import com.streamvault.player.playback.FormatLimitedRenderer
import com.streamvault.player.playback.PcmOnlyAudioOutputProvider
import com.streamvault.player.playback.ReflectiveFfmpegLibrary
import com.streamvault.player.tracks.PlayerTrackController
import kotlinx.coroutines.flow.MutableStateFlow
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf

@RunWith(RobolectricTestRunner::class)
class Media3PlayerEngineNoSoundTest {

    private val context: Application = RuntimeEnvironment.getApplication()
    private val store = AudioCompatibilityMemoryStore(context)
    /** The sinks handed to the extra renderer, in the order the renderers were built. */
    private val extraSinks = mutableListOf<AudioSink>()
    private val engine = Media3PlayerEngine(
        context = context,
        okHttpClient = OkHttpClient(),
        playbackCompatibilityRepository = NoOpPlaybackCompatibilityRepository,
        audioCompatibilityMemoryStore = store,
        playbackSupportSnapshotStore = PlaybackSupportSnapshotStore(context),
        livePlaybackByteTap = LivePlaybackByteTap()
    ).also {
        it.enableMediaSession = false
        it.ffmpegExtensionSupport = FfmpegExtensionSupport(
            reflectiveLibrary = ReflectiveFfmpegLibrary { FakeFfmpegLibrary::class.java },
            audioRendererFactory = { _, _, sink -> extraSinks.add(sink); AnyAudioRenderer() }
        )
    }

    @After
    fun tearDown() {
        engine.release()
        store.clear()
    }

    @Test
    fun `without a saved format no renderer is added`() {
        val plain = renderers()
        store.setAppDecodedFormat(AppDecodedAudioFormat.DOLBY_DIGITAL_PLUS, true)
        val saved = renderers()
        store.setAppDecodedFormat(AppDecodedAudioFormat.DOLBY_DIGITAL_PLUS, false)

        assertThat(plain.filterIsInstance<FormatLimitedRenderer>()).isEmpty()
        assertThat(saved.filterNot { it is FormatLimitedRenderer }.map { it.javaClass })
            .isEqualTo(plain.map { it.javaClass })
        assertThat(saved.size).isEqualTo(plain.size + 1)
    }

    @Test
    fun `only the saved format goes to the extra renderer`() {
        store.setAppDecodedFormat(AppDecodedAudioFormat.DOLBY_DIGITAL_PLUS, true)
        val built = renderers()
        val extra = built.filterIsInstance<FormatLimitedRenderer>().single()
        // The platform renderer comes after it, so a tie goes to the extra one.
        assertThat(built.indexOf(extra))
            .isLessThan(built.indexOfFirst { it is MediaCodecAudioRenderer })
        // Stands in for a platform renderer that plays every one of these formats too.
        val capabilities = arrayOf(extra.capabilities, AnyAudioRenderer().capabilities)
        val selector = DefaultTrackSelector(context).apply {
            init(TrackSelector.InvalidationListener { }, DefaultBandwidthMeter.Builder(context as android.content.Context).build())
        }
        fun rendererFor(mimeType: String): Int {
            val group = TrackGroup(Format.Builder().setSampleMimeType(mimeType).setChannelCount(6).build())
            val result = selector.selectTracks(
                capabilities, TrackGroupArray(group), MediaSource.MediaPeriodId(Any()), Timeline.EMPTY
            )
            return result.selections.indexOfFirst { it != null }
        }

        assertThat(rendererFor(MimeTypes.AUDIO_E_AC3)).isEqualTo(0)
        assertThat(rendererFor(MimeTypes.AUDIO_E_AC3_JOC)).isEqualTo(0)
        assertThat(rendererFor(MimeTypes.AUDIO_AAC)).isEqualTo(1)
        assertThat(rendererFor(MimeTypes.AUDIO_AC3)).isEqualTo(1)
        assertThat(rendererFor(MimeTypes.AUDIO_DTS)).isEqualTo(1)
    }

    @Test
    fun `the extra renderer and force stereo mix down in their own sinks`() {
        store.setAppDecodedFormat(AppDecodedAudioFormat.DOLBY_DIGITAL, true)
        val normal = renderers()

        assertThat(mixesToStereo(extraSinks.last())).isTrue()
        assertThat(mixesToStereo(platformSink(normal))).isFalse()
    }

    @Test
    fun `force stereo mixes down and blocks passthrough even when passthrough is preferred`() {
        engine.setAudioOutputPreference(AudioOutputPreference.PREFER_PASSTHROUGH)
        engine.setForceStereoAudio(true)
        val forced = platformSink(renderers())
        engine.setForceStereoAudio(false)
        val normal = platformSink(renderers())

        assertThat(mixesToStereo(forced)).isTrue()
        assertThat(outputProvider(forced)).isInstanceOf(PcmOnlyAudioOutputProvider::class.java)
        assertThat(mixesToStereo(normal)).isFalse()
        assertThat(outputProvider(normal)).isNotInstanceOf(PcmOnlyAudioOutputProvider::class.java)
    }

    @Test
    fun `the player is rebuilt for a new choice but not between items`() {
        store.setAppDecodedFormat(AppDecodedAudioFormat.DOLBY_DIGITAL_PLUS, true)
        prepare("first")
        val player = exo()

        prepare("second")
        assertThat(exo()).isSameInstanceAs(player)

        engine.setSoundFallback(AppDecodedAudioFormat.DOLBY_DIGITAL_PLUS, false)
        assertThat(exo()).isNotSameInstanceAs(player)
        val normal = exo()

        engine.setForceStereoAudio(true)
        assertThat(exo()).isNotSameInstanceAs(normal)
    }

    @Test
    fun `pressing saves the whole format family and pressing again undoes all of it`() {
        engine.setCompatibilityMemoryEnabled(false)
        val offered = engine.soundFallback(MimeTypes.AUDIO_E_AC3_JOC)!!
        assertThat(offered).isEqualTo(SoundFallback(AppDecodedAudioFormat.DOLBY_DIGITAL_PLUS, isSaved = false))

        engine.setSoundFallback(offered.format, true)
        assertThat(engine.soundFallback(MimeTypes.AUDIO_E_AC3)!!.isSaved).isTrue()
        assertThat(engine.soundFallback(MimeTypes.AUDIO_AC3)!!.isSaved).isFalse()

        engine.setSoundFallback(offered.format, false)
        assertThat(engine.soundFallback(MimeTypes.AUDIO_E_AC3_JOC)!!.isSaved).isFalse()
        assertThat(store.appDecodedFormats()).isEmpty()
    }

    @Test
    fun `nothing is offered for other formats, without ffmpeg support, or with force stereo`() {
        assertThat(engine.soundFallback(MimeTypes.AUDIO_AAC)).isNull()
        assertThat(engine.soundFallback(null)).isNull()
        for (mimeType in listOf(
            MimeTypes.AUDIO_AC3, MimeTypes.AUDIO_DTS_HD, MimeTypes.AUDIO_TRUEHD, MimeTypes.AUDIO_MPEG_L2
        )) {
            assertThat(engine.soundFallback(mimeType)).isNotNull()
        }
        // FakeFfmpegLibrary has no decoder for DTS Express.
        assertThat(engine.soundFallback(MimeTypes.AUDIO_DTS_EXPRESS)).isNull()

        engine.setForceStereoAudio(true)
        assertThat(engine.soundFallback(MimeTypes.AUDIO_AC3)).isNull()
    }

    @Test
    fun `a confirmed sink error on a surround track falls back to ffmpeg without remembering it`() {
        prepare("surround", autoPlay = true)
        selectAudioTrack(MimeTypes.AUDIO_E_AC3)

        confirmedSinkError()

        assertThat(field<DecoderMode>("activeAudioDecoderMode")).isEqualTo(DecoderMode.SOFTWARE)
        assertThat(field<Any?>("pendingLearnedAudioFallback")).isNull()
    }

    @Test
    fun `a confirmed sink error on another track only rebuilds the player`() {
        prepare("stereo", autoPlay = true)
        selectAudioTrack(MimeTypes.AUDIO_AAC)
        val player = exo()

        confirmedSinkError()

        assertThat(exo()).isNotSameInstanceAs(player)
        assertThat(field<DecoderMode>("activeAudioDecoderMode")).isEqualTo(DecoderMode.HARDWARE)
    }

    private fun renderers(): List<Renderer> {
        val method = Media3PlayerEngine::class.java.getDeclaredMethod("buildRenderersFactory")
        method.isAccessible = true
        val factory = method.invoke(engine) as DefaultRenderersFactory
        return factory.createRenderers(
            Handler(Looper.getMainLooper()),
            object : androidx.media3.exoplayer.video.VideoRendererEventListener {},
            object : AudioRendererEventListener {},
            { },
            { }
        ).toList()
    }

    private fun platformSink(renderers: List<Renderer>): AudioSink {
        val renderer = renderers.filterIsInstance<MediaCodecAudioRenderer>().single()
        return read(renderer, "audioSink") as AudioSink
    }

    /** Through the engine's wrappers to the sink that writes the audio. */
    private fun defaultSink(sink: AudioSink): DefaultAudioSink =
        sink as? DefaultAudioSink ?: defaultSink(read(sink, "delegate") as AudioSink)

    private fun mixesToStereo(sink: AudioSink): Boolean {
        val chain = read(defaultSink(sink), "audioProcessorChain") as androidx.media3.common.audio.AudioProcessorChain
        return chain.audioProcessors.any { it is androidx.media3.common.audio.ChannelMixingAudioProcessor }
    }

    private fun outputProvider(sink: AudioSink): Any = read(defaultSink(sink), "audioOutputProvider")!!

    private fun read(target: Any, name: String): Any? {
        var type: Class<*>? = target.javaClass
        while (type != null) {
            type.declaredFields.firstOrNull { it.name == name }?.let {
                it.isAccessible = true
                return it.get(target)
            }
            type = type.superclass
        }
        error("No field $name on ${target.javaClass}")
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T> field(name: String): T = read(engine, name) as T

    private fun exo(): ExoPlayer = field("exoPlayer")

    private fun prepare(name: String, autoPlay: Boolean = false) {
        val method = Media3PlayerEngine::class.java.getDeclaredMethod(
            "prepareInternal",
            StreamInfo::class.java,
            Boolean::class.javaPrimitiveType,
            Long::class.javaObjectType,
            Boolean::class.javaPrimitiveType
        ).apply { isAccessible = true }
        val stream = StreamInfo(url = "https://provider.test/$name.mp4", streamType = StreamType.PROGRESSIVE)
        method.invoke(engine, stream, false, null, autoPlay)
    }

    @Suppress("UNCHECKED_CAST")
    private fun selectAudioTrack(mimeType: String) {
        val controller = field<PlayerTrackController>("trackController")
        (read(controller, "_availableAudioTracks") as MutableStateFlow<List<PlayerTrack>>).value = listOf(
            PlayerTrack("audio", "Audio", null, TrackType.AUDIO, isSelected = true, mimeType = mimeType)
        )
    }

    private fun confirmedSinkError() {
        val method = Media3PlayerEngine::class.java.getDeclaredMethod(
            "handleAudioRendererIssue", Exception::class.java, String::class.java
        ).apply { isAccessible = true }
        method.invoke(engine, IllegalStateException("write failed"), "audio-sink-confirmed")
        shadowOf(Looper.getMainLooper()).idle()
    }

    private class AnyAudioRenderer : BaseRenderer(C.TRACK_TYPE_AUDIO) {
        override fun getName() = "AnyAudioRenderer"
        override fun supportsFormat(format: Format): Int = RendererCapabilities.create(
            if (MimeTypes.isAudio(format.sampleMimeType)) C.FORMAT_HANDLED else C.FORMAT_UNSUPPORTED_TYPE
        )
        override fun render(positionUs: Long, elapsedRealtimeUs: Long) = Unit
        override fun isReady() = true
        override fun isEnded() = false
    }

    object FakeFfmpegLibrary {
        @JvmStatic fun isAvailable() = true
        @JvmStatic fun getVersion() = "test"
        @JvmStatic fun supportsFormat(mimeType: String) = mimeType != MimeTypes.AUDIO_DTS_EXPRESS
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
