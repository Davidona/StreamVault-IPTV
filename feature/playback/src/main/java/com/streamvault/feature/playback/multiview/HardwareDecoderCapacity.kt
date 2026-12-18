package com.streamvault.feature.playback.multiview

import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import android.os.Build
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Inject
import javax.inject.Singleton

/** How many video decoders the device can realistically run at once. */
interface HardwareDecoderCapacity {
    /** Conservative concurrent hardware decoder count; always at least 1. */
    fun maxConcurrentDecoders(): Int
}

/**
 * Tile capacity from the hardware instance limits of each codec. The tiles' codecs are not known
 * when slots are planned, and live IPTV is overwhelmingly H.264, so the AVC decoder's best limit
 * sets the cap; a scarce HEVC decoder (for example 8 AVC but 1 HEVC instance) must not shrink
 * four H.264 tiles to one. Without a hardware AVC decoder the HEVC limit is used. An empty list
 * means no hardware decoder for that codec. Null when nothing is known.
 */
internal fun decoderCapacityForCodecs(avcHardwareInstanceLimits: List<Int>, hevcHardwareInstanceLimits: List<Int>): Int? =
    (avcHardwareInstanceLimits.maxOrNull() ?: hevcHardwareInstanceLimits.maxOrNull())
        ?.coerceAtLeast(1)

/** Pre-API-29 heuristic: the platform's software codecs use these name prefixes. */
internal fun isHardwareDecoderName(name: String): Boolean {
    val lower = name.lowercase()
    return !lower.startsWith("omx.google.") && !lower.startsWith("c2.android.") && !lower.endsWith(".sw.dec")
}

@Singleton
class MediaCodecHardwareDecoderCapacity @Inject constructor() : HardwareDecoderCapacity {
    private val capacity: Int by lazy { query() }

    override fun maxConcurrentDecoders(): Int = capacity

    private fun query(): Int = try {
        val infos = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.filter { !it.isEncoder }
        decoderCapacityForCodecs(
            hardwareLimits(infos, MediaFormat.MIMETYPE_VIDEO_AVC),
            hardwareLimits(infos, MediaFormat.MIMETYPE_VIDEO_HEVC)
        ) ?: UNKNOWN_CAPACITY
    } catch (e: Exception) {
        UNKNOWN_CAPACITY
    }

    private fun hardwareLimits(infos: List<MediaCodecInfo>, mime: String): List<Int> =
        infos.filter { info ->
            info.supportedTypes.any { it.equals(mime, ignoreCase = true) } && isHardwareDecoder(info)
        }.mapNotNull { info ->
            runCatching { info.getCapabilitiesForType(mime).maxSupportedInstances }.getOrNull()
        }

    /**
     * isHardwareAccelerated/isSoftwareOnly exist from API 29 only (calling them earlier throws
     * NoSuchMethodError, an Error the query's catch does not see). Older releases name their
     * software decoders with the platform prefixes.
     */
    private fun isHardwareDecoder(info: MediaCodecInfo): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            !info.isSoftwareOnly && info.isHardwareAccelerated
        } else {
            isHardwareDecoderName(info.name)
        }

    private companion object {
        /** No usable answer from the platform: do not constrain beyond the memory tier. */
        const val UNKNOWN_CAPACITY = Int.MAX_VALUE
    }
}

@Module
@InstallIn(SingletonComponent::class)
abstract class HardwareDecoderCapacityModule {
    @Binds
    @Singleton
    abstract fun bindHardwareDecoderCapacity(impl: MediaCodecHardwareDecoderCapacity): HardwareDecoderCapacity
}
