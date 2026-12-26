package com.streamvault.player.playback

import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.audio.AudioOutputProvider
import androidx.media3.exoplayer.audio.AudioOutputProvider.ConfigurationException
import androidx.media3.exoplayer.audio.AudioOutputProvider.FormatConfig
import androidx.media3.exoplayer.audio.AudioOutputProvider.FormatSupport
import androidx.media3.exoplayer.audio.AudioOutputProvider.OutputConfig
import androidx.media3.exoplayer.audio.ForwardingAudioOutputProvider
import java.util.Locale

@UnstableApi
class SelectivePassthroughAudioOutputProvider internal constructor(
    delegate: AudioOutputProvider,
    private val pcmOnly: Boolean = false,
    blockedMimeTypes: Collection<String> = emptySet(),
    supportedPassthroughMimeTypes: Set<String>? = null
) : ForwardingAudioOutputProvider(delegate) {

    private val normalizedBlocked: Set<String> = expandBlockedMimeTypes(blockedMimeTypes)
    private val normalizedSupported: Set<String>? =
        supportedPassthroughMimeTypes?.let(::expandSupportedPassthroughMimeTypes)

    fun isEncodedPassthroughAllowed(mimeType: String?): Boolean {
        val normalized = normalizeMimeType(mimeType) ?: return false
        if (normalized == MimeTypes.AUDIO_RAW) return true
        if (pcmOnly) return false
        if (normalized in normalizedBlocked) return false
        if (normalizedSupported != null && normalized !in normalizedSupported) return false
        return true
    }

    override fun getFormatSupport(formatConfig: FormatConfig): FormatSupport {
        val mimeType = formatConfig.format.sampleMimeType
        return if (mimeType == MimeTypes.AUDIO_RAW || isEncodedPassthroughAllowed(mimeType)) {
            super.getFormatSupport(formatConfig)
        } else {
            FormatSupport.UNSUPPORTED
        }
    }

    override fun getOutputConfig(formatConfig: FormatConfig): OutputConfig {
        val mimeType = formatConfig.format.sampleMimeType
        if (mimeType != MimeTypes.AUDIO_RAW && !isEncodedPassthroughAllowed(mimeType)) {
            throw ConfigurationException("Encoded audio passthrough is disabled for $mimeType.")
        }
        return super.getOutputConfig(formatConfig)
    }

    companion object {
        fun normalizeMimeType(mimeType: String?): String? =
            mimeType?.trim()?.lowercase(Locale.ROOT)?.takeIf { it.isNotEmpty() }

        fun expandSupportedPassthroughMimeTypes(supportedMimeTypes: Collection<String>): Set<String> {
            val normalized = supportedMimeTypes.mapNotNull(::normalizeMimeType).toMutableSet()
            if (MimeTypes.AUDIO_E_AC3 in normalized) {
                normalized.add(MimeTypes.AUDIO_E_AC3_JOC)
            }
            if (MimeTypes.AUDIO_DTS in normalized) {
                normalized.add(MimeTypes.AUDIO_DTS_HD)
            }
            return normalized
        }

        fun expandBlockedMimeTypes(blockedMimeTypes: Collection<String>): Set<String> {
            val normalized = blockedMimeTypes.mapNotNull(::normalizeMimeType).toMutableSet()
            if (MimeTypes.AUDIO_E_AC3 in normalized) {
                normalized.add(MimeTypes.AUDIO_E_AC3_JOC)
            }
            if (MimeTypes.AUDIO_DTS in normalized) {
                normalized.add(MimeTypes.AUDIO_DTS_HD)
                normalized.add(MimeTypes.AUDIO_DTS_EXPRESS)
                normalized.add(MimeTypes.AUDIO_DTS_X)
            }
            return normalized
        }

        fun isMimeTypeBlocked(mimeType: String?, blockedMimeTypes: Set<String>): Boolean {
            val normalized = normalizeMimeType(mimeType) ?: return false
            return normalized in expandBlockedMimeTypes(blockedMimeTypes)
        }

        fun unblockRelatedMimeTypes(mimeType: String): Set<String> {
            val normalized = normalizeMimeType(mimeType) ?: return emptySet()
            return buildSet {
                add(normalized)
                if (normalized == MimeTypes.AUDIO_E_AC3_JOC) {
                    add(MimeTypes.AUDIO_E_AC3)
                }
                if (normalized.startsWith("${MimeTypes.AUDIO_DTS}.")) {
                    add(MimeTypes.AUDIO_DTS)
                }
            }
        }

        fun isAnyBlocked(
            mimeTypes: Collection<String>,
            blockedMimeTypes: Collection<String>
        ): Boolean {
            val expanded = expandBlockedMimeTypes(blockedMimeTypes)
            if (expanded.isEmpty()) return false
            return mimeTypes.mapNotNull(::normalizeMimeType).any { it in expanded }
        }
    }
}

@OptIn(UnstableApi::class)
fun isPassthroughMimeTypeBlocked(mimeType: String?, blockedMimeTypes: Set<String>): Boolean =
    SelectivePassthroughAudioOutputProvider.isMimeTypeBlocked(mimeType, blockedMimeTypes)
