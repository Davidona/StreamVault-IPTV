package com.streamvault.player.playback

import androidx.media3.common.Format
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.DecoderReuseEvaluation
import androidx.media3.exoplayer.mediacodec.MediaCodecInfo
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import com.streamvault.domain.model.AudioOutputPreference
import com.streamvault.domain.model.DecoderMode
import com.streamvault.domain.model.PlaybackCompatibilityRecord
import java.util.Locale

enum class ActiveDecoderPolicy {
    AUTO,
    HARDWARE_PREFERRED,
    HARDWARE_ONLY,
    SOFTWARE_PREFERRED,
    COMPATIBILITY
}

internal fun shouldUseManagedCodecSelector(
    requestedMode: DecoderMode,
    decoderPolicy: ActiveDecoderPolicy
): Boolean = requestedMode != DecoderMode.AUTO && decoderPolicy != ActiveDecoderPolicy.AUTO

internal fun buildDecoderReuseWorkaroundEvaluation(
    decoderName: String,
    oldFormat: Format,
    newFormat: Format
): DecoderReuseEvaluation = DecoderReuseEvaluation(
    decoderName,
    oldFormat,
    newFormat,
    DecoderReuseEvaluation.REUSE_RESULT_NO,
    DecoderReuseEvaluation.DISCARD_REASON_MAX_INPUT_SIZE_EXCEEDED
)

internal data class PlaybackRendererPlan(
    val useAudioVideoSyncSink: Boolean,
    val useVideoRendererWorkaround: Boolean,
    val useAudioManagedCodecSelector: Boolean,
    val useVideoManagedCodecSelector: Boolean,
    val audioExtensionRendererMode: PlaybackExtensionRendererMode,
    val videoExtensionRendererMode: PlaybackExtensionRendererMode,
    val renderPath: String,
    val hardwareOnlyVideo: Boolean = false
) {
    val useManagedCodecSelector: Boolean
        get() = useAudioManagedCodecSelector || useVideoManagedCodecSelector

    val extensionRendererMode: PlaybackExtensionRendererMode
        get() = videoExtensionRendererMode

    val useStockRenderersFactory: Boolean
        get() = !useAudioVideoSyncSink && !useVideoRendererWorkaround
}

internal enum class PlaybackExtensionRendererMode {
    PLATFORM_FIRST,
    EXTENSIONS_FIRST
}

internal data class PlaybackRendererFactorySettings(
    val audioExtensionRendererMode: Int,
    val videoExtensionRendererMode: Int,
    val enableDecoderFallback: Boolean
)

@UnstableApi
internal fun buildPlaybackRendererFactorySettings(
    plan: PlaybackRendererPlan
): PlaybackRendererFactorySettings = PlaybackRendererFactorySettings(
    audioExtensionRendererMode = plan.audioExtensionRendererMode.toMedia3RendererMode(),
    videoExtensionRendererMode = if (plan.hardwareOnlyVideo) {
        DefaultRenderersFactory.EXTENSION_RENDERER_MODE_OFF
    } else plan.videoExtensionRendererMode.toMedia3RendererMode(),
    // Strict hardware video filters the candidate list; another hardware codec is still allowed.
    enableDecoderFallback = true
)

@UnstableApi
internal fun resolveEffectiveAudioExtensionRendererMode(
    plan: PlaybackRendererPlan,
    audioOutputPreference: AudioOutputPreference,
    activeAudioDecoderMode: DecoderMode,
    hasBlockedAudioCodec: Boolean
): Int {
    if (activeAudioDecoderMode == DecoderMode.SOFTWARE ||
        activeAudioDecoderMode == DecoderMode.COMPATIBILITY ||
        hasBlockedAudioCodec
    ) {
        return PlaybackExtensionRendererMode.EXTENSIONS_FIRST.toMedia3RendererMode()
    }
    if (audioOutputPreference == AudioOutputPreference.PREFER_PASSTHROUGH) {
        return PlaybackExtensionRendererMode.PLATFORM_FIRST.toMedia3RendererMode()
    }
    return plan.audioExtensionRendererMode.toMedia3RendererMode()
}

@UnstableApi
internal fun PlaybackExtensionRendererMode.toMedia3RendererMode(): Int = when (this) {
    PlaybackExtensionRendererMode.PLATFORM_FIRST -> DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON
    PlaybackExtensionRendererMode.EXTENSIONS_FIRST -> DefaultRenderersFactory.EXTENSION_RENDERER_MODE_PREFER
}

internal fun extensionRendererModeFor(activeDecoderMode: DecoderMode): PlaybackExtensionRendererMode {
    return when (activeDecoderMode) {
        DecoderMode.AUTO,
        DecoderMode.HARDWARE -> PlaybackExtensionRendererMode.PLATFORM_FIRST
        DecoderMode.SOFTWARE,
        DecoderMode.COMPATIBILITY -> PlaybackExtensionRendererMode.EXTENSIONS_FIRST
    }
}

internal fun buildPlaybackRendererPlan(
    requestedMode: DecoderMode,
    activeDecoderMode: DecoderMode,
    decoderPolicy: ActiveDecoderPolicy,
    useAudioVideoSyncSink: Boolean,
    useVideoRendererWorkaround: Boolean
): PlaybackRendererPlan = buildPlaybackRendererPlan(
    requestedAudioMode = requestedMode,
    activeAudioDecoderMode = activeDecoderMode,
    audioDecoderPolicy = decoderPolicy,
    requestedVideoMode = requestedMode,
    activeVideoDecoderMode = activeDecoderMode,
    videoDecoderPolicy = decoderPolicy,
    useAudioVideoSyncSink = useAudioVideoSyncSink,
    useVideoRendererWorkaround = useVideoRendererWorkaround
)

internal fun buildPlaybackRendererPlan(
    requestedAudioMode: DecoderMode,
    activeAudioDecoderMode: DecoderMode,
    audioDecoderPolicy: ActiveDecoderPolicy,
    requestedVideoMode: DecoderMode,
    activeVideoDecoderMode: DecoderMode,
    videoDecoderPolicy: ActiveDecoderPolicy,
    useAudioVideoSyncSink: Boolean,
    useVideoRendererWorkaround: Boolean
): PlaybackRendererPlan {
    val useAudioManagedCodecSelector = shouldUseManagedCodecSelector(requestedAudioMode, audioDecoderPolicy)
    val useVideoManagedCodecSelector = shouldUseManagedCodecSelector(requestedVideoMode, videoDecoderPolicy)
    val useExplicitVideoRendererWorkaround = useVideoRendererWorkaround && requestedVideoMode != DecoderMode.AUTO
    val audioExtensionRendererMode = extensionRendererModeFor(activeAudioDecoderMode)
    val videoExtensionRendererMode = extensionRendererModeFor(activeVideoDecoderMode)
    val renderPath = buildList {
        if (useAudioVideoSyncSink) add("av-sync-sink")
        if (useExplicitVideoRendererWorkaround) add("decoder-reuse-workaround")
        when {
            useAudioManagedCodecSelector && useVideoManagedCodecSelector -> add("managed-codec-selector")
            useAudioManagedCodecSelector -> add("audio-managed-codec-selector")
            useVideoManagedCodecSelector -> add("video-managed-codec-selector")
        }
        if (audioExtensionRendererMode == PlaybackExtensionRendererMode.PLATFORM_FIRST) {
            add("platform-first-extension-audio-fallback")
        }
    }.ifEmpty { listOf("stock-media3") }.joinToString("+")
    return PlaybackRendererPlan(
        useAudioVideoSyncSink = useAudioVideoSyncSink,
        useVideoRendererWorkaround = useExplicitVideoRendererWorkaround,
        useAudioManagedCodecSelector = useAudioManagedCodecSelector,
        useVideoManagedCodecSelector = useVideoManagedCodecSelector,
        audioExtensionRendererMode = audioExtensionRendererMode,
        videoExtensionRendererMode = videoExtensionRendererMode,
        renderPath = renderPath,
        hardwareOnlyVideo = requestedVideoMode == DecoderMode.HARDWARE
    )
}

@UnstableApi
class PlaybackCodecSelector(
    private val delegate: MediaCodecSelector = MediaCodecSelector.DEFAULT,
    private val policyProvider: () -> ActiveDecoderPolicy,
    private val knownBadProvider: () -> Set<String>
) : MediaCodecSelector {
    override fun getDecoderInfos(
        mimeType: String,
        requiresSecureDecoder: Boolean,
        requiresTunnelingDecoder: Boolean
    ): MutableList<MediaCodecInfo> {
        val infos = delegate.getDecoderInfos(mimeType, requiresSecureDecoder, requiresTunnelingDecoder)
        val knownBad = knownBadProvider().map { it.lowercase(Locale.ROOT) }.toSet()
        val policy = policyProvider()
        return infos.filter { info ->
            policy != ActiveDecoderPolicy.HARDWARE_ONLY ||
                (info.hardwareAccelerated && !info.softwareOnly && !isSoftwareCodec(info.name))
        }.sortedWith(
            compareBy<MediaCodecInfo> { info ->
                if (info.name.lowercase(Locale.ROOT) in knownBad) 1 else 0
            }.thenBy { info ->
                when (policy) {
                    ActiveDecoderPolicy.AUTO, ActiveDecoderPolicy.HARDWARE_ONLY -> 0
                    ActiveDecoderPolicy.HARDWARE_PREFERRED -> if (isSoftwareCodec(info.name)) 1 else 0
                    ActiveDecoderPolicy.SOFTWARE_PREFERRED,
                    ActiveDecoderPolicy.COMPATIBILITY -> if (isSoftwareCodec(info.name)) 0 else 1
                }
            }
        ).toMutableList()
    }

    companion object {
        fun isSoftwareCodec(name: String): Boolean {
            val normalized = name.lowercase(Locale.ROOT)
            return normalized.startsWith("omx.google.") ||
                normalized.startsWith("c2.android.") ||
                normalized.contains("ffmpeg") ||
                normalized.contains("avcodec")
        }

        fun knownBadDecoderNames(records: List<PlaybackCompatibilityRecord>): Set<String> =
            records.filter(PlaybackCompatibilityRecord::isKnownBad)
                .map { it.key.decoderName }
                .filter { it.isNotBlank() }
                .toSet()
    }
}


/**
 * Video codec selector for AUTO decoder mode. Media3's default order is kept, except that decoders
 * recorded as known-bad on this device (compatibility history) or that already failed in this
 * session are skipped, and a software fallback policy moves software decoders to the front.
 * It never returns an empty list when the platform offers decoders: if every candidate is avoided,
 * the original list is kept so playback can still try.
 */
@UnstableApi
class AutoModeVideoCodecSelector(
    private val delegate: MediaCodecSelector = MediaCodecSelector.DEFAULT,
    private val policyProvider: () -> ActiveDecoderPolicy,
    private val avoidedDecoderProvider: () -> Set<String>
) : MediaCodecSelector {
    override fun getDecoderInfos(
        mimeType: String,
        requiresSecureDecoder: Boolean,
        requiresTunnelingDecoder: Boolean
    ): MutableList<MediaCodecInfo> = orderAutoModeDecoders(
        infos = delegate.getDecoderInfos(mimeType, requiresSecureDecoder, requiresTunnelingDecoder),
        policy = policyProvider(),
        avoidedDecoderNames = avoidedDecoderProvider()
    ).toMutableList()
}

@UnstableApi
internal fun orderAutoModeDecoders(
    infos: List<MediaCodecInfo>,
    policy: ActiveDecoderPolicy,
    avoidedDecoderNames: Set<String>
): List<MediaCodecInfo> {
    val avoided = avoidedDecoderNames.map { it.lowercase(Locale.ROOT) }.toSet()
    val candidates = infos.filterNot { it.name.lowercase(Locale.ROOT) in avoided }.ifEmpty { infos }
    return when (policy) {
        ActiveDecoderPolicy.SOFTWARE_PREFERRED,
        ActiveDecoderPolicy.COMPATIBILITY ->
            candidates.sortedBy { if (PlaybackCodecSelector.isSoftwareCodec(it.name)) 0 else 1 }
        else -> candidates
    }
}
