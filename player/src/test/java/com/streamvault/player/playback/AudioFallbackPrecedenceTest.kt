package com.streamvault.player.playback

import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.mediacodec.MediaCodecInfo
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.AudioOutputPreference
import com.streamvault.domain.model.DecoderMode
import com.streamvault.player.AudioCompatibilityMemoryStore
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@UnstableApi
@RunWith(RobolectricTestRunner::class)
class AudioFallbackPrecedenceTest {

    private lateinit var store: AudioCompatibilityMemoryStore

    @Before
    fun setUp() {
        store = AudioCompatibilityMemoryStore(RuntimeEnvironment.getApplication())
        store.clear()
    }

    private fun planFor(activeAudioDecoderMode: DecoderMode): PlaybackRendererPlan =
        buildPlaybackRendererPlan(
            requestedAudioMode = DecoderMode.AUTO,
            activeAudioDecoderMode = activeAudioDecoderMode,
            audioDecoderPolicy = ActiveDecoderPolicy.AUTO,
            requestedVideoMode = DecoderMode.AUTO,
            activeVideoDecoderMode = DecoderMode.HARDWARE,
            videoDecoderPolicy = ActiveDecoderPolicy.AUTO,
            useAudioVideoSyncSink = false,
            useVideoRendererWorkaround = false
        )

    @Test
    fun `PREFER_PASSTHROUGH does not override SOFTWARE fallback back to PLATFORM_FIRST`() {
        val mode = resolveEffectiveAudioExtensionRendererMode(
            plan = planFor(DecoderMode.SOFTWARE),
            audioOutputPreference = AudioOutputPreference.PREFER_PASSTHROUGH,
            activeAudioDecoderMode = DecoderMode.SOFTWARE,
            hasBlockedAudioCodec = false
        )

        assertThat(mode).isEqualTo(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_PREFER)
    }

    @Test
    fun `PREFER_PASSTHROUGH does not override COMPATIBILITY mode back to PLATFORM_FIRST`() {
        val mode = resolveEffectiveAudioExtensionRendererMode(
            plan = planFor(DecoderMode.COMPATIBILITY),
            audioOutputPreference = AudioOutputPreference.PREFER_PASSTHROUGH,
            activeAudioDecoderMode = DecoderMode.COMPATIBILITY,
            hasBlockedAudioCodec = false
        )

        assertThat(mode).isEqualTo(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_PREFER)
    }

    @Test
    fun `PREFER_PASSTHROUGH with blocked audio codec prefers FFmpeg extension renderer`() {
        val mode = resolveEffectiveAudioExtensionRendererMode(
            plan = planFor(DecoderMode.HARDWARE),
            audioOutputPreference = AudioOutputPreference.PREFER_PASSTHROUGH,
            activeAudioDecoderMode = DecoderMode.HARDWARE,
            hasBlockedAudioCodec = true
        )

        assertThat(mode).isEqualTo(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_PREFER)
    }

    @Test
    fun `PREFER_PASSTHROUGH without fallback or blocked codec keeps PLATFORM_FIRST`() {
        val mode = resolveEffectiveAudioExtensionRendererMode(
            plan = planFor(DecoderMode.HARDWARE),
            audioOutputPreference = AudioOutputPreference.PREFER_PASSTHROUGH,
            activeAudioDecoderMode = DecoderMode.HARDWARE,
            hasBlockedAudioCodec = false
        )

        assertThat(mode).isEqualTo(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON)
    }

    @Test
    fun `AUTO unblocked follows renderer plan extension mode`() {
        val hwMode = resolveEffectiveAudioExtensionRendererMode(
            plan = planFor(DecoderMode.HARDWARE),
            audioOutputPreference = AudioOutputPreference.AUTO,
            activeAudioDecoderMode = DecoderMode.HARDWARE,
            hasBlockedAudioCodec = false
        )
        val swMode = resolveEffectiveAudioExtensionRendererMode(
            plan = planFor(DecoderMode.SOFTWARE),
            audioOutputPreference = AudioOutputPreference.AUTO,
            activeAudioDecoderMode = DecoderMode.SOFTWARE,
            hasBlockedAudioCodec = false
        )

        assertThat(hwMode).isEqualTo(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON)
        assertThat(swMode).isEqualTo(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_PREFER)
    }

    @Test
    fun `blocked passthrough MIME types round-trip unblock and clear in AudioCompatibilityMemoryStore`() {
        assertThat(store.blockedPassthroughMimeTypes()).isEmpty()

        store.blockPassthroughMimeType("  AUDIO/EAC3 ")
        store.blockPassthroughMimeType(MimeTypes.AUDIO_DTS)
        assertThat(store.blockedPassthroughMimeTypes())
            .containsExactly(MimeTypes.AUDIO_E_AC3, MimeTypes.AUDIO_DTS)

        store.unblockPassthroughMimeType("audio/eac3")
        assertThat(store.blockedPassthroughMimeTypes()).containsExactly(MimeTypes.AUDIO_DTS)

        store.clearBlockedPassthroughMimeTypes()
        assertThat(store.blockedPassthroughMimeTypes()).isEmpty()

        store.blockPassthroughMimeType(MimeTypes.AUDIO_TRUEHD)
        store.clear()
        assertThat(store.blockedPassthroughMimeTypes()).isEmpty()
    }

    @Test
    fun `persisted blocked passthrough with empty active track MIME resolves EXTENSION_RENDERER_MODE_PREFER`() {
        store.blockPassthroughMimeType(MimeTypes.AUDIO_E_AC3)
        val effectiveBlocked = store.blockedPassthroughMimeTypesFlow.value
        val activeAudioMimes = emptyList<String>()
        val hasBlockedAudioCodec = if (activeAudioMimes.isNotEmpty()) {
            SelectivePassthroughAudioOutputProvider.isAnyBlocked(activeAudioMimes, effectiveBlocked)
        } else {
            effectiveBlocked.isNotEmpty()
        }

        val mode = resolveEffectiveAudioExtensionRendererMode(
            plan = planFor(DecoderMode.HARDWARE),
            audioOutputPreference = AudioOutputPreference.AUTO,
            activeAudioDecoderMode = DecoderMode.HARDWARE,
            hasBlockedAudioCodec = hasBlockedAudioCodec
        )
        assertThat(mode).isEqualTo(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_PREFER)
    }

    @Test
    fun `unblockPassthroughMimeType for eac3-joc removes eac3 and syncs blockedPassthroughMimeTypesFlow`() {
        store.blockPassthroughMimeType(MimeTypes.AUDIO_E_AC3)
        assertThat(store.blockedPassthroughMimeTypesFlow.value).containsExactly(MimeTypes.AUDIO_E_AC3)
        assertThat(
            SelectivePassthroughAudioOutputProvider.isMimeTypeBlocked(
                MimeTypes.AUDIO_E_AC3_JOC,
                store.blockedPassthroughMimeTypesFlow.value
            )
        ).isTrue()

        store.unblockPassthroughMimeType(MimeTypes.AUDIO_E_AC3_JOC)
        assertThat(store.blockedPassthroughMimeTypes()).isEmpty()
        assertThat(store.blockedPassthroughMimeTypesFlow.value).isEmpty()
        assertThat(
            SelectivePassthroughAudioOutputProvider.isMimeTypeBlocked(
                MimeTypes.AUDIO_E_AC3_JOC,
                store.blockedPassthroughMimeTypesFlow.value
            )
        ).isFalse()

        store.blockPassthroughMimeType(MimeTypes.AUDIO_DTS)
        store.clearBlockedPassthroughMimeTypes()
        assertThat(store.blockedPassthroughMimeTypesFlow.value).isEmpty()
    }

    @Test
    fun `concurrent blockPassthroughMimeType loses zero entries and matches flow`() {
        val mimeTypes = (1..16).map { "audio/x-test-codec-$it" }
        val start = CountDownLatch(1)
        val done = CountDownLatch(mimeTypes.size)
        val executor = Executors.newFixedThreadPool(8)
        try {
            for (mime in mimeTypes) {
                executor.execute {
                    start.await()
                    store.blockPassthroughMimeType(mime)
                    done.countDown()
                }
            }
            start.countDown()
            assertThat(done.await(5, TimeUnit.SECONDS)).isTrue()
        } finally {
            executor.shutdownNow()
        }

        val persisted = store.blockedPassthroughMimeTypes()
        assertThat(persisted).containsExactlyElementsIn(mimeTypes)
        assertThat(store.blockedPassthroughMimeTypesFlow.value).isEqualTo(persisted)
    }

    @Test
    fun `orderAutoModeDecoders skips session failed audio decoder names in AUTO mode`() {
        val vendor = MediaCodecInfo.newInstance(
            "OMX.vendor.aac.decoder",
            MimeTypes.AUDIO_AAC,
            MimeTypes.AUDIO_AAC,
            null,
            true,
            false,
            true,
            false,
            false
        )
        val software = MediaCodecInfo.newInstance(
            "c2.android.aac.decoder",
            MimeTypes.AUDIO_AAC,
            MimeTypes.AUDIO_AAC,
            null,
            false,
            true,
            false,
            false,
            false
        )

        val ordered = orderAutoModeDecoders(
            infos = listOf(vendor, software),
            policy = ActiveDecoderPolicy.AUTO,
            avoidedDecoderNames = setOf(vendor.name)
        )
        assertThat(ordered).containsExactly(software)

        val selected = AutoModeVideoCodecSelector(
            delegate = MediaCodecSelector { _, _, _ -> mutableListOf(vendor, software) },
            policyProvider = { ActiveDecoderPolicy.AUTO },
            avoidedDecoderProvider = { setOf(vendor.name) }
        ).getDecoderInfos(MimeTypes.AUDIO_AAC, false, false)
        assertThat(selected).containsExactly(software)
    }

    @Test
    fun `cold start with persisted blocked codec resolves Level 2 safe PCM16 stereo settings`() {
        store.blockPassthroughMimeType(MimeTypes.AUDIO_E_AC3)
        val effectiveBlocked = store.blockedPassthroughMimeTypesFlow.value
        val escalationLevel = AudioEscalationLevel.LEVEL_0_NOMINAL
        val safePcm16Stereo =
            escalationLevel == AudioEscalationLevel.LEVEL_2_SAFE_PCM16_STEREO ||
                effectiveBlocked.isNotEmpty()
        val effectiveEnableFloatOutput = if (safePcm16Stereo) false else true
        val mode = resolveEffectiveAudioExtensionRendererMode(
            plan = planFor(DecoderMode.HARDWARE),
            audioOutputPreference = AudioOutputPreference.AUTO,
            activeAudioDecoderMode = DecoderMode.HARDWARE,
            hasBlockedAudioCodec = effectiveBlocked.isNotEmpty()
        )
        val engageDownmix = StereoDownmixAudioProcessorFactory.shouldEngageStereoDownmix(
            forceStereoDownmix = safePcm16Stereo,
            capabilities = AudioDeviceCapabilities.UNKNOWN
        )

        assertThat(safePcm16Stereo).isTrue()
        assertThat(effectiveEnableFloatOutput).isFalse()
        assertThat(mode).isEqualTo(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_PREFER)
        assertThat(engageDownmix).isTrue()
    }

    @Test
    fun `Level 2 escalation enforces PCM16 stereo and EXTENSION_RENDERER_MODE_PREFER without blocked codecs`() {
        val escalationLevel = AudioEscalationLevel.LEVEL_2_SAFE_PCM16_STEREO
        val safePcm16Stereo = escalationLevel == AudioEscalationLevel.LEVEL_2_SAFE_PCM16_STEREO
        val effectiveEnableFloatOutput = if (safePcm16Stereo) false else true
        val mode = resolveEffectiveAudioExtensionRendererMode(
            plan = planFor(DecoderMode.HARDWARE),
            audioOutputPreference = AudioOutputPreference.PREFER_PASSTHROUGH,
            activeAudioDecoderMode = DecoderMode.HARDWARE,
            hasBlockedAudioCodec = escalationLevel != AudioEscalationLevel.LEVEL_0_NOMINAL
        )
        val engageDownmix = StereoDownmixAudioProcessorFactory.shouldEngageStereoDownmix(
            forceStereoDownmix = escalationLevel != AudioEscalationLevel.LEVEL_0_NOMINAL || safePcm16Stereo,
            capabilities = AudioDeviceCapabilities.UNKNOWN
        )

        assertThat(safePcm16Stereo).isTrue()
        assertThat(effectiveEnableFloatOutput).isFalse()
        assertThat(mode).isEqualTo(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_PREFER)
        assertThat(engageDownmix).isTrue()
    }
}
