package com.streamvault.player.playback

import android.content.Context
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import androidx.media3.common.C
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import com.google.common.truth.Truth.assertThat
import java.time.Duration
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.AudioDeviceInfoBuilder

@UnstableApi
@RunWith(RobolectricTestRunner::class)
class AudioDeviceCapabilityProberTest {

    @Test
    fun `encodingToMimeType maps supported passthrough encodings and ignores unknown`() {
        assertThat(encodingToMimeType(C.ENCODING_AC3)).isEqualTo(MimeTypes.AUDIO_AC3)
        assertThat(encodingToMimeType(C.ENCODING_E_AC3)).isEqualTo(MimeTypes.AUDIO_E_AC3)
        assertThat(encodingToMimeType(C.ENCODING_E_AC3_JOC)).isEqualTo(MimeTypes.AUDIO_E_AC3_JOC)
        assertThat(encodingToMimeType(C.ENCODING_DTS)).isEqualTo(MimeTypes.AUDIO_DTS)
        assertThat(encodingToMimeType(C.ENCODING_DTS_HD)).isEqualTo(MimeTypes.AUDIO_DTS_HD)
        assertThat(encodingToMimeType(C.ENCODING_DTS_UHD_P2)).isEqualTo(MimeTypes.AUDIO_DTS_X)
        assertThat(encodingToMimeType(27)).isEqualTo(MimeTypes.AUDIO_DTS_X)
        assertThat(encodingToMimeType(C.ENCODING_DOLBY_TRUEHD)).isEqualTo(MimeTypes.AUDIO_TRUEHD)
        assertThat(encodingToMimeType(C.ENCODING_PCM_16BIT)).isNull()
    }

    @Test
    fun `audioRouteKindFromDeviceType maps known Android output types`() {
        assertThat(audioRouteKindFromDeviceType(29)).isEqualTo(AudioRouteKind.HDMI_EARC)
        assertThat(audioRouteKindFromDeviceType(AudioDeviceInfo.TYPE_HDMI_ARC))
            .isEqualTo(AudioRouteKind.HDMI_ARC)
        assertThat(audioRouteKindFromDeviceType(AudioDeviceInfo.TYPE_HDMI))
            .isEqualTo(AudioRouteKind.HDMI)
        assertThat(audioRouteKindFromDeviceType(AudioDeviceInfo.TYPE_LINE_DIGITAL))
            .isEqualTo(AudioRouteKind.SPDIF)
        assertThat(audioRouteKindFromDeviceType(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP))
            .isEqualTo(AudioRouteKind.BLUETOOTH)
        assertThat(audioRouteKindFromDeviceType(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER))
            .isEqualTo(AudioRouteKind.SPEAKER)
        assertThat(audioRouteKindFromDeviceType(AudioDeviceInfo.TYPE_UNKNOWN))
            .isEqualTo(AudioRouteKind.UNKNOWN)
    }

    @Test
    fun `selectPreferredRouteKind prioritizes HDMI eARC over ARC HDMI SPDIF Bluetooth and speaker`() {
        assertThat(
            selectPreferredRouteKind(
                listOf(
                    AudioDeviceInfo.TYPE_BUILTIN_SPEAKER,
                    AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
                    AudioDeviceInfo.TYPE_HDMI_ARC,
                    29
                )
            )
        ).isEqualTo(AudioRouteKind.HDMI_EARC)

        assertThat(
            selectPreferredRouteKind(
                listOf(
                    AudioDeviceInfo.TYPE_BUILTIN_SPEAKER,
                    AudioDeviceInfo.TYPE_HDMI,
                    AudioDeviceInfo.TYPE_HDMI_ARC
                )
            )
        ).isEqualTo(AudioRouteKind.HDMI_ARC)

        assertThat(selectPreferredRouteKind(emptyList())).isEqualTo(AudioRouteKind.UNKNOWN)
    }

    @Test
    fun `HDMI ARC limited to 2ch PCM requires stereo downmix`() {
        val capabilities = resolveAudioDeviceCapabilities(
            routeKind = AudioRouteKind.HDMI_ARC,
            passthroughEncodings = setOf(C.ENCODING_AC3, C.ENCODING_E_AC3),
            maxPcmChannelCount = 2,
            platformDecodedMimeTypes = setOf("AUDIO/EAC3"),
            ffmpegDecodedMimeTypes = setOf("AUDIO/AC3", "AUDIO/EAC3")
        )

        assertThat(capabilities.requiresStereoDownmix).isTrue()
        assertThat(capabilities.maxPcmChannelCount).isEqualTo(2)
        assertThat(capabilities.passthroughMimeTypes)
            .containsExactly(MimeTypes.AUDIO_AC3, MimeTypes.AUDIO_E_AC3)
        assertThat(capabilities.platformDecodedMimeTypes).containsExactly(MimeTypes.AUDIO_E_AC3)
        assertThat(capabilities.ffmpegDecodedMimeTypes)
            .containsExactly(MimeTypes.AUDIO_AC3, MimeTypes.AUDIO_E_AC3)
    }

    @Test
    fun `SPDIF limited to 2ch PCM requires stereo downmix`() {
        val capabilities = resolveAudioDeviceCapabilities(
            routeKind = AudioRouteKind.SPDIF,
            passthroughEncodings = setOf(C.ENCODING_AC3, C.ENCODING_DTS),
            maxPcmChannelCount = 1,
            platformDecodedMimeTypes = emptySet(),
            ffmpegDecodedMimeTypes = setOf(MimeTypes.AUDIO_AC3)
        )

        assertThat(capabilities.maxPcmChannelCount).isEqualTo(2)
        assertThat(capabilities.requiresStereoDownmix).isTrue()
    }

    @Test
    fun `HDMI ARC reporting raw 7_1 PCM caps maxPcmChannelCount to 2 and forces stereo downmix`() {
        val capabilities = resolveAudioDeviceCapabilities(
            routeKind = AudioRouteKind.HDMI_ARC,
            passthroughEncodings = setOf(C.ENCODING_AC3, C.ENCODING_E_AC3),
            maxPcmChannelCount = 8,
            platformDecodedMimeTypes = setOf(MimeTypes.AUDIO_E_AC3),
            ffmpegDecodedMimeTypes = setOf(MimeTypes.AUDIO_AC3, MimeTypes.AUDIO_E_AC3)
        )

        assertThat(capabilities.rawMaxPcmChannelCount).isEqualTo(8)
        assertThat(capabilities.maxPcmChannelCount).isEqualTo(2)
        assertThat(capabilities.requiresStereoDownmix).isTrue()
    }

    @Test
    fun `SPDIF reporting raw 5_1 PCM caps maxPcmChannelCount to 2 and forces stereo downmix`() {
        val capabilities = resolveAudioDeviceCapabilities(
            routeKind = AudioRouteKind.SPDIF,
            passthroughEncodings = setOf(C.ENCODING_AC3, C.ENCODING_DTS),
            maxPcmChannelCount = 6,
            platformDecodedMimeTypes = emptySet(),
            ffmpegDecodedMimeTypes = setOf(MimeTypes.AUDIO_AC3)
        )

        assertThat(capabilities.rawMaxPcmChannelCount).isEqualTo(6)
        assertThat(capabilities.maxPcmChannelCount).isEqualTo(2)
        assertThat(capabilities.requiresStereoDownmix).isTrue()
    }

    @Test
    fun `HDMI eARC with 8ch PCM does not require stereo downmix`() {
        val capabilities = resolveAudioDeviceCapabilities(
            routeKind = AudioRouteKind.HDMI_EARC,
            passthroughEncodings = setOf(C.ENCODING_E_AC3_JOC, C.ENCODING_DOLBY_TRUEHD, C.ENCODING_PCM_16BIT),
            maxPcmChannelCount = 8,
            platformDecodedMimeTypes = setOf(MimeTypes.AUDIO_E_AC3),
            ffmpegDecodedMimeTypes = setOf(MimeTypes.AUDIO_TRUEHD)
        )

        assertThat(capabilities.requiresStereoDownmix).isFalse()
        assertThat(capabilities.rawMaxPcmChannelCount).isEqualTo(8)
        assertThat(capabilities.maxPcmChannelCount).isEqualTo(8)
        assertThat(capabilities.passthroughEncodings)
            .containsExactly(C.ENCODING_E_AC3_JOC, C.ENCODING_DOLBY_TRUEHD)
        assertThat(capabilities.passthroughMimeTypes)
            .containsExactly(MimeTypes.AUDIO_E_AC3_JOC, MimeTypes.AUDIO_TRUEHD)
    }

    @Test
    fun `speaker route at 2ch does not set ARC stereo downmix flag`() {
        val capabilities = resolveAudioDeviceCapabilities(
            routeKind = AudioRouteKind.SPEAKER,
            passthroughEncodings = emptySet(),
            maxPcmChannelCount = 2,
            platformDecodedMimeTypes = emptySet(),
            ffmpegDecodedMimeTypes = emptySet()
        )

        assertThat(capabilities.requiresStereoDownmix).isFalse()
        assertThat(capabilities.passthroughMimeTypes).isEmpty()
    }

    @Test
    fun `equal capabilities compare structurally equal to guard hotplug re-prepare`() {
        val first = resolveAudioDeviceCapabilities(
            routeKind = AudioRouteKind.HDMI_ARC,
            passthroughEncodings = setOf(C.ENCODING_AC3),
            maxPcmChannelCount = 2,
            platformDecodedMimeTypes = setOf(MimeTypes.AUDIO_AC3),
            ffmpegDecodedMimeTypes = setOf(MimeTypes.AUDIO_AC3)
        )
        val second = resolveAudioDeviceCapabilities(
            routeKind = AudioRouteKind.HDMI_ARC,
            passthroughEncodings = setOf(C.ENCODING_AC3),
            maxPcmChannelCount = 2,
            platformDecodedMimeTypes = setOf("audio/ac3"),
            ffmpegDecodedMimeTypes = setOf("AUDIO/AC3")
        )

        assertThat(second).isEqualTo(first)
    }

    @Test
    fun `formatAudioCodecDisplayName formats dts express`() {
        assertThat(formatAudioCodecDisplayName("audio/vnd.dts.hd;profile=lbr")).isEqualTo("DTS Express")
    }

    @Test
    fun `rapid HDMI_ARC bounce within debounce window emits zero callbacks`() {
        val context = RuntimeEnvironment.getApplication()
        val audioShadow = shadowOf(context.getSystemService(Context.AUDIO_SERVICE) as AudioManager)
        val looper = shadowOf(Looper.getMainLooper())
        val arc = deviceOfType(AudioDeviceInfo.TYPE_HDMI_ARC)
        val speaker = deviceOfType(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER)
        val emitted = mutableListOf<AudioDeviceCapabilities>()
        audioShadow.setOutputDevices(listOf(arc))

        val prober = AudioDeviceCapabilityProber(
            context = context,
            ffmpegExtensionSupport = FfmpegExtensionSupport(),
            handler = Handler(Looper.getMainLooper()),
            onCapabilitiesChanged = { emitted.add(it) }
        )
        prober.start()
        val callback = prober.callbackForTest()

        audioShadow.setOutputDevices(emptyList())
        callback.onAudioDevicesRemoved(arrayOf(arc))
        looper.idleFor(Duration.ofMillis(100))

        audioShadow.setOutputDevices(listOf(speaker))
        callback.onAudioDevicesAdded(arrayOf(speaker))
        looper.idleFor(Duration.ofMillis(100))

        audioShadow.setOutputDevices(listOf(arc))
        callback.onAudioDevicesAdded(arrayOf(arc))
        looper.idleFor(Duration.ofMillis(DEVICE_CHANGE_DEBOUNCE_MS + 100L))

        assertThat(emitted).isEmpty()
        assertThat(prober.capabilities.value.routeKind).isEqualTo(AudioRouteKind.HDMI_ARC)
        prober.stop()
    }

    @Test
    fun `settled route change emits once after debounce window`() {
        val context = RuntimeEnvironment.getApplication()
        val audioShadow = shadowOf(context.getSystemService(Context.AUDIO_SERVICE) as AudioManager)
        val looper = shadowOf(Looper.getMainLooper())
        val arc = deviceOfType(AudioDeviceInfo.TYPE_HDMI_ARC)
        val speaker = deviceOfType(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER)
        val emitted = mutableListOf<AudioDeviceCapabilities>()
        audioShadow.setOutputDevices(listOf(arc))

        val prober = AudioDeviceCapabilityProber(
            context = context,
            ffmpegExtensionSupport = FfmpegExtensionSupport(),
            handler = Handler(Looper.getMainLooper()),
            onCapabilitiesChanged = { emitted.add(it) }
        )
        prober.start()
        val callback = prober.callbackForTest()

        audioShadow.setOutputDevices(listOf(speaker))
        callback.onAudioDevicesRemoved(arrayOf(arc))
        callback.onAudioDevicesAdded(arrayOf(speaker))
        looper.idleFor(Duration.ofMillis(DEVICE_CHANGE_DEBOUNCE_MS - 50L))
        assertThat(emitted).isEmpty()

        looper.idleFor(Duration.ofMillis(100L))
        assertThat(emitted).hasSize(1)
        assertThat(emitted.single().routeKind).isEqualTo(AudioRouteKind.SPEAKER)
        prober.stop()
    }

    @Test
    fun `stop cancels pending debounced capability refresh`() {
        val context = RuntimeEnvironment.getApplication()
        val audioShadow = shadowOf(context.getSystemService(Context.AUDIO_SERVICE) as AudioManager)
        val looper = shadowOf(Looper.getMainLooper())
        val arc = deviceOfType(AudioDeviceInfo.TYPE_HDMI_ARC)
        val speaker = deviceOfType(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER)
        val emitted = mutableListOf<AudioDeviceCapabilities>()
        audioShadow.setOutputDevices(listOf(arc))

        val prober = AudioDeviceCapabilityProber(
            context = context,
            ffmpegExtensionSupport = FfmpegExtensionSupport(),
            handler = Handler(Looper.getMainLooper()),
            onCapabilitiesChanged = { emitted.add(it) }
        )
        prober.start()
        val callback = prober.callbackForTest()

        audioShadow.setOutputDevices(listOf(speaker))
        callback.onAudioDevicesAdded(arrayOf(speaker))
        looper.idleFor(Duration.ofMillis(100))

        prober.stop()
        looper.idleFor(Duration.ofMillis(DEVICE_CHANGE_DEBOUNCE_MS + 100L))

        assertThat(emitted).isEmpty()
    }

    private fun deviceOfType(type: Int): AudioDeviceInfo =
        AudioDeviceInfoBuilder.newBuilder().setType(type).build()

    private fun AudioDeviceCapabilityProber.callbackForTest(): AudioDeviceCallback {
        val field = AudioDeviceCapabilityProber::class.java.getDeclaredField("audioDeviceCallback")
        field.isAccessible = true
        return field.get(this) as AudioDeviceCallback
    }
}
