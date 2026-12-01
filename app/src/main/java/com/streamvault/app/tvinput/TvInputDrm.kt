@file:androidx.media3.common.util.UnstableApi

package com.streamvault.app.tvinput

import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.drm.DefaultDrmSessionManager
import androidx.media3.exoplayer.drm.DrmSessionManager
import androidx.media3.exoplayer.drm.DrmSessionManagerProvider
import androidx.media3.exoplayer.drm.FrameworkMediaDrm
import androidx.media3.exoplayer.drm.LocalMediaDrmCallback
import androidx.media3.exoplayer.source.MediaSource
import com.streamvault.domain.model.DrmInfo
import com.streamvault.domain.model.DrmScheme
import com.streamvault.domain.model.StaticClearKeyLicense
import com.streamvault.domain.model.StreamInfo
import java.util.UUID

/**
 * DRM wiring for the TV input player, matching the in-app player: remote and manifest
 * license URLs go through the media item's DRM configuration (Media3's default session
 * manager), and static ClearKey keys are served by a local license callback.
 */
internal fun tvInputMediaItem(streamInfo: StreamInfo): MediaItem {
    val builder = MediaItem.Builder().setUri(streamInfo.url)
    streamInfo.drmInfo?.let { drmInfo -> builder.setDrmConfiguration(drmInfo.toDrmConfiguration()) }
    return builder.build()
}

internal fun DrmInfo.toDrmConfiguration(): MediaItem.DrmConfiguration =
    MediaItem.DrmConfiguration.Builder(scheme.toUuid())
        .apply {
            // Leaving the URI unset makes Media3 use the license URL from the manifest.
            if (licenseUrl.isNotBlank()) setLicenseUri(licenseUrl)
        }
        .setLicenseRequestHeaders(headers)
        .setMultiSession(multiSession)
        .setForceDefaultLicenseUri(forceDefaultLicenseUrl)
        .setPlayClearContentWithoutKey(playClearContentWithoutKey)
        .build()

/** Installs a local ClearKey session manager when the stream carries static keys. */
internal fun <T : MediaSource.Factory> T.applyTvInputStaticClearKey(streamInfo: StreamInfo): T {
    val license = streamInfo.drmInfo?.staticClearKeyLicense ?: return this
    val drmSessionManager = tvInputStaticClearKeyDrmSessionManager(license)
    setDrmSessionManagerProvider(DrmSessionManagerProvider { drmSessionManager })
    return this
}

internal fun staticClearKeyLicenseResponse(license: StaticClearKeyLicense): ByteArray = buildString {
    append("{\"keys\":[")
    license.keys.forEachIndexed { index, key ->
        if (index > 0) append(',')
        append("{\"kty\":\"oct\",\"kid\":\"")
        append(key.keyIdBase64Url.jsonEscape())
        append("\",\"k\":\"")
        append(key.keyBase64Url.jsonEscape())
        append("\"}")
    }
    append("],\"type\":\"temporary\"}")
}.toByteArray(Charsets.UTF_8)

private fun tvInputStaticClearKeyDrmSessionManager(license: StaticClearKeyLicense): DrmSessionManager =
    DefaultDrmSessionManager.Builder()
        .setUuidAndExoMediaDrmProvider(C.CLEARKEY_UUID, FrameworkMediaDrm.DEFAULT_PROVIDER)
        .build(LocalMediaDrmCallback(staticClearKeyLicenseResponse(license)))

private fun DrmScheme.toUuid(): UUID = when (this) {
    DrmScheme.WIDEVINE -> C.WIDEVINE_UUID
    DrmScheme.PLAYREADY -> C.PLAYREADY_UUID
    DrmScheme.CLEARKEY -> C.CLEARKEY_UUID
}

private fun String.jsonEscape(): String =
    replace("\\", "\\\\").replace("\"", "\\\"")
