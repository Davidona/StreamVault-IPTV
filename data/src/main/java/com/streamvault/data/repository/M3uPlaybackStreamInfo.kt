package com.streamvault.data.repository

import com.streamvault.data.parser.M3uPlaybackMetadataCodec
import com.streamvault.domain.model.DrmInfo
import com.streamvault.domain.model.StreamInfo
import com.streamvault.domain.model.StreamType

/**
 * [withM3uPlaybackMetadata] for a replay. Its address is not the live one, so a format the
 * resolver already recognised wins over the manifest type declared for the live stream.
 */
internal fun StreamInfo.withM3uReplayMetadata(rawMetadata: String?): StreamInfo {
    val merged = withM3uPlaybackMetadata(rawMetadata)
    return if (streamType == StreamType.UNKNOWN) merged else merged.copy(streamType = streamType)
}

/** Applies persisted, provider-neutral M3U playback metadata to a resolved stream. */
internal fun StreamInfo.withM3uPlaybackMetadata(rawMetadata: String?): StreamInfo {
    val metadata = M3uPlaybackMetadataCodec.decode(rawMetadata) ?: return this
    val mergedHeaders = linkedMapOf<String, String>().apply {
        putAll(headers)
        putAll(metadata.commonHeaders)
        putAll(metadata.manifestHeaders)
        putAll(metadata.streamHeaders)
        metadata.referer?.let { referer ->
            keys.firstOrNull { it.equals("Referer", ignoreCase = true) }?.let { remove(it) }
            put("Referer", referer)
        }
    }
    val drm = when {
        metadata.staticClearKeyLicense != null -> DrmInfo(
            scheme = metadata.drmScheme ?: com.streamvault.domain.model.DrmScheme.CLEARKEY,
            headers = metadata.licenseHeaders,
            staticClearKeyLicense = metadata.staticClearKeyLicense
        )
        metadata.drmScheme != null &&
            (!metadata.licenseUrl.isNullOrBlank() || metadata.licenseUrlFromManifest) -> DrmInfo(
            scheme = metadata.drmScheme,
            licenseUrl = metadata.licenseUrl.orEmpty(),
            headers = metadata.licenseHeaders,
            useManifestLicenseUrl = metadata.licenseUrlFromManifest
        )
        else -> drmInfo
    }
    val mergedUserAgent = metadata.userAgent ?: userAgent
    return copy(
        headers = mergedHeaders,
        userAgent = mergedUserAgent,
        streamType = metadata.manifestType ?: streamType,
        drmInfo = drm?.withStreamIdentity(mergedUserAgent, mergedHeaders)
    )
}
