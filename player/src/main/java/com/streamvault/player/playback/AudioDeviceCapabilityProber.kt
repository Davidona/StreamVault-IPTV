package com.streamvault.player.playback

import android.content.Context
import android.media.AudioAttributes as PlatformAudioAttributes
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.MediaCodecList
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.audio.AudioCapabilities
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale

enum class AudioRouteKind { HDMI_EARC, HDMI_ARC, HDMI, SPDIF, BLUETOOTH, SPEAKER, UNKNOWN }

data class AudioDeviceCapabilities(
    val routeKind: AudioRouteKind,
    val passthroughEncodings: Set<Int>,
    val passthroughMimeTypes: Set<String>,
    val maxPcmChannelCount: Int,
    val platformDecodedMimeTypes: Set<String>,
    val ffmpegDecodedMimeTypes: Set<String>,
    val requiresStereoDownmix: Boolean,
    val rawMaxPcmChannelCount: Int = maxPcmChannelCount
) {
    companion object {
        val UNKNOWN = AudioDeviceCapabilities(
            AudioRouteKind.UNKNOWN, emptySet(), emptySet(), 2, emptySet(), emptySet(), false, 2
        )
    }
}

private const val DEVICE_TYPE_HDMI_EARC = 29
private const val ENCODING_DTS_UHD_P1 = 27
internal const val DEVICE_CHANGE_DEBOUNCE_MS = 450L

internal val PROBED_PASSTHROUGH_ENCODINGS: List<Int> = listOf(
    C.ENCODING_AC3, C.ENCODING_E_AC3, C.ENCODING_E_AC3_JOC, C.ENCODING_DTS,
    C.ENCODING_DTS_HD, C.ENCODING_DTS_UHD_P2, C.ENCODING_DOLBY_TRUEHD
)

internal val PROBED_AUDIO_MIME_TYPES: List<String> = listOf(
    MimeTypes.AUDIO_AC3, MimeTypes.AUDIO_E_AC3, MimeTypes.AUDIO_E_AC3_JOC, MimeTypes.AUDIO_DTS,
    MimeTypes.AUDIO_DTS_HD, MimeTypes.AUDIO_DTS_X, MimeTypes.AUDIO_TRUEHD,
    MimeTypes.AUDIO_MPEG_L2, MimeTypes.AUDIO_MPEG
)

private val PCM_ENCODINGS: Set<Int> = setOf(
    C.ENCODING_PCM_16BIT, C.ENCODING_PCM_FLOAT, C.ENCODING_PCM_24BIT, C.ENCODING_PCM_32BIT
)

internal fun encodingToMimeType(encoding: Int): String? = when (encoding) {
    C.ENCODING_AC3 -> MimeTypes.AUDIO_AC3
    C.ENCODING_E_AC3 -> MimeTypes.AUDIO_E_AC3
    C.ENCODING_E_AC3_JOC -> MimeTypes.AUDIO_E_AC3_JOC
    C.ENCODING_DTS -> MimeTypes.AUDIO_DTS
    C.ENCODING_DTS_HD -> MimeTypes.AUDIO_DTS_HD
    C.ENCODING_DTS_UHD_P2, ENCODING_DTS_UHD_P1 -> MimeTypes.AUDIO_DTS_X
    C.ENCODING_DOLBY_TRUEHD -> MimeTypes.AUDIO_TRUEHD
    else -> null
}

internal fun audioRouteKindFromDeviceType(deviceType: Int): AudioRouteKind = when (deviceType) {
    DEVICE_TYPE_HDMI_EARC -> AudioRouteKind.HDMI_EARC
    AudioDeviceInfo.TYPE_HDMI_ARC -> AudioRouteKind.HDMI_ARC
    AudioDeviceInfo.TYPE_HDMI -> AudioRouteKind.HDMI
    AudioDeviceInfo.TYPE_LINE_DIGITAL -> AudioRouteKind.SPDIF
    AudioDeviceInfo.TYPE_BLUETOOTH_A2DP -> AudioRouteKind.BLUETOOTH
    AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> AudioRouteKind.SPEAKER
    else -> AudioRouteKind.UNKNOWN
}

private fun routePriority(kind: AudioRouteKind): Int = when (kind) {
    AudioRouteKind.HDMI_EARC -> 0
    AudioRouteKind.HDMI_ARC -> 1
    AudioRouteKind.HDMI -> 2
    AudioRouteKind.SPDIF -> 3
    AudioRouteKind.BLUETOOTH -> 4
    AudioRouteKind.SPEAKER -> 5
    AudioRouteKind.UNKNOWN -> 6
}

internal fun selectPreferredRouteKind(deviceTypes: Collection<Int>): AudioRouteKind =
    deviceTypes.map(::audioRouteKindFromDeviceType).minByOrNull(::routePriority) ?: AudioRouteKind.UNKNOWN

internal fun resolveAudioDeviceCapabilities(
    routeKind: AudioRouteKind,
    passthroughEncodings: Set<Int>,
    maxPcmChannelCount: Int,
    platformDecodedMimeTypes: Set<String>,
    ffmpegDecodedMimeTypes: Set<String>
): AudioDeviceCapabilities {
    val normalizedEncodings = passthroughEncodings.filter { encodingToMimeType(it) != null }.toSet()
    val passthroughMimes = normalizedEncodings.mapNotNull(::encodingToMimeType).toSet()
    val rawNormalized = maxPcmChannelCount.coerceAtLeast(2)
    val isArcOrSpdif = routeKind == AudioRouteKind.HDMI_ARC || routeKind == AudioRouteKind.SPDIF
    // Physical ARC and S/PDIF carry at most 2ch LPCM regardless of lying TV HAL claims.
    val effectiveMaxPcm = if (isArcOrSpdif) rawNormalized.coerceAtMost(2) else rawNormalized
    return AudioDeviceCapabilities(
        routeKind = routeKind,
        passthroughEncodings = normalizedEncodings,
        passthroughMimeTypes = passthroughMimes,
        maxPcmChannelCount = effectiveMaxPcm,
        platformDecodedMimeTypes = platformDecodedMimeTypes.map { it.lowercase(Locale.ROOT) }.toSet(),
        ffmpegDecodedMimeTypes = ffmpegDecodedMimeTypes.map { it.lowercase(Locale.ROOT) }.toSet(),
        requiresStereoDownmix = isArcOrSpdif,
        rawMaxPcmChannelCount = rawNormalized
    )
}

fun formatAudioCodecDisplayName(mimeType: String): String = when (mimeType.trim().lowercase(Locale.ROOT)) {
    "audio/ac3" -> "AC-3"
    "audio/eac3" -> "E-AC-3"
    "audio/eac3-joc" -> "E-AC-3 JOC (Atmos)"
    "audio/vnd.dts" -> "DTS"
    "audio/vnd.dts.hd" -> "DTS-HD"
    "audio/vnd.dts.hd;profile=lbr" -> "DTS Express"
    "audio/vnd.dts.uhd;profile=p2", "audio/vnd.dts.uhd;profile=p1", "audio/vnd.dts.x" -> "DTS:X"
    "audio/true-hd" -> "TrueHD"
    "audio/mpeg-l2" -> "MP2"
    "audio/mpeg" -> "MP3"
    "audio/mp4a-latm", "audio/mp4a" -> "AAC"
    "audio/opus" -> "Opus"
    "audio/flac" -> "FLAC"
    else -> mimeType.substringAfter('/').uppercase(Locale.ROOT)
}

class AudioDeviceCapabilityProber internal constructor(
    private val context: Context,
    private val ffmpegExtensionSupport: FfmpegExtensionSupport,
    private val handler: Handler? = null,
    private val onCapabilitiesChanged: ((AudioDeviceCapabilities) -> Unit)? = null
) {
    constructor(context: Context) : this(context.applicationContext ?: context, FfmpegExtensionSupport())
    private val _capabilities = MutableStateFlow(AudioDeviceCapabilities.UNKNOWN)
    val capabilities: StateFlow<AudioDeviceCapabilities> = _capabilities.asStateFlow()

    private val platformDecoders: Set<String> by lazy { probePlatformDecodedMimeTypes() }
    private var started = false
    private var activeHandler: Handler? = null
    private val debouncedRefreshRunnable = Runnable { if (started) refresh(notifyOnChange = true) }

    private fun scheduleDebouncedRefresh() {
        val callbackHandler = activeHandler
        if (callbackHandler != null) {
            callbackHandler.removeCallbacks(debouncedRefreshRunnable)
            callbackHandler.postDelayed(debouncedRefreshRunnable, DEVICE_CHANGE_DEBOUNCE_MS)
        } else if (started) {
            refresh(notifyOnChange = true)
        }
    }

    private val audioDeviceCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>?) = scheduleDebouncedRefresh()
        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) = scheduleDebouncedRefresh()
    }

    fun start() {
        if (started) return
        started = true
        refresh(notifyOnChange = false)
        val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
        val resolvedHandler = handler ?: runCatching { Looper.getMainLooper()?.let(::Handler) }.getOrNull()
        activeHandler = resolvedHandler
        runCatching { audioManager.registerAudioDeviceCallback(audioDeviceCallback, resolvedHandler) }
    }

    fun stop() {
        if (!started) return
        started = false
        activeHandler?.removeCallbacks(debouncedRefreshRunnable)
        activeHandler = null
        val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
        runCatching { audioManager.unregisterAudioDeviceCallback(audioDeviceCallback) }
    }

    fun refresh(notifyOnChange: Boolean = false): AudioDeviceCapabilities {
        val updated = runCatching { probeCurrentCapabilities() }
            .getOrDefault(AudioDeviceCapabilities.UNKNOWN)
        if (updated != _capabilities.value) {
            _capabilities.value = updated
            if (notifyOnChange) onCapabilitiesChanged?.invoke(updated)
        }
        return _capabilities.value
    }

    @OptIn(UnstableApi::class)
    private fun probeCurrentCapabilities(): AudioDeviceCapabilities {
        val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            ?: return AudioDeviceCapabilities.UNKNOWN
        val outputDevices = audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS).orEmpty()
        val routedDevice = outputDevices.minByOrNull { routePriority(audioRouteKindFromDeviceType(it.type)) }
        val routeKind = routedDevice?.let { audioRouteKindFromDeviceType(it.type) } ?: AudioRouteKind.UNKNOWN

        val encodings = mutableSetOf<Int>()
        var directMaxPcm = 0

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val attrs = PlatformAudioAttributes.Builder()
                .setUsage(PlatformAudioAttributes.USAGE_MEDIA)
                .setContentType(PlatformAudioAttributes.CONTENT_TYPE_MOVIE)
                .build()
            val directProfiles = runCatching { audioManager.getDirectProfilesForAttributes(attrs) }
                .getOrDefault(emptyList())
            for (profile in directProfiles) {
                val format = profile.format
                if (format in PROBED_PASSTHROUGH_ENCODINGS) {
                    encodings.add(format)
                }
                if (format in PCM_ENCODINGS) {
                    val profileMax = profile.channelMasks.maxOfOrNull { Integer.bitCount(it) } ?: 0
                    if (profileMax > directMaxPcm) directMaxPcm = profileMax
                }
            }
        }

        val audioCapabilities = runCatching {
            AudioCapabilities.getCapabilities(
                context, AudioAttributes.DEFAULT, routedDevice.takeIf { Build.VERSION.SDK_INT >= Build.VERSION_CODES.M }
            )
        }.getOrNull()

        if (audioCapabilities != null) {
            for (encoding in PROBED_PASSTHROUGH_ENCODINGS) {
                if (audioCapabilities.supportsEncoding(encoding)) {
                    encodings.add(encoding)
                }
            }
        }

        val deviceMaxChannels = runCatching { routedDevice?.channelCounts?.maxOrNull() }.getOrNull() ?: 0
        val capMaxChannels = audioCapabilities?.maxChannelCount ?: 2
        val maxPcm = if (directMaxPcm > 0) {
            directMaxPcm
        } else if (routeKind == AudioRouteKind.HDMI_ARC && deviceMaxChannels in 1..2) {
            deviceMaxChannels
        } else {
            maxOf(capMaxChannels, deviceMaxChannels)
        }

        val ffmpegDecoders = ffmpegExtensionSupport.supportedAudioMimeTypes(PROBED_AUDIO_MIME_TYPES).toSet()

        return resolveAudioDeviceCapabilities(
            routeKind = routeKind,
            passthroughEncodings = encodings,
            maxPcmChannelCount = maxPcm,
            platformDecodedMimeTypes = platformDecoders,
            ffmpegDecodedMimeTypes = ffmpegDecoders
        )
    }

    private fun probePlatformDecodedMimeTypes(): Set<String> = runCatching {
        val supported = mutableSetOf<String>()
        val probedSet = PROBED_AUDIO_MIME_TYPES.map { it.lowercase(Locale.ROOT) }.toSet()
        for (codecInfo in MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos) {
            if (codecInfo.isEncoder) continue
            for (type in codecInfo.supportedTypes) {
                val normalized = type.lowercase(Locale.ROOT)
                if (normalized in probedSet) supported.add(normalized)
            }
        }
        supported
    }.getOrDefault(emptySet())
}
