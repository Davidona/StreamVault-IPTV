package com.streamvault.feature.settings.presentation

import com.streamvault.domain.model.RecordingItem

public fun RecordingItem.playbackUrl(recordingProviderAuthority: String? = null): String? {
    val persistedUri = outputUri?.trim()?.takeIf { it.isNotBlank() }
    if (persistedUri != null) {
        if (persistedUri.startsWith("smb://", ignoreCase = true)) {
            val authority = recordingProviderAuthority?.trim()?.takeIf { it.isNotBlank() } ?: return null
            return android.net.Uri.Builder()
                .scheme("content")
                .authority(authority)
                .appendPath("recording")
                .appendPath("$id.ts")
                .build()
                .toString()
        }
        return persistedUri
    }
    val localPath = outputPath?.trim()?.takeIf { it.isNotBlank() } ?: return null
    val parsed = runCatching { android.net.Uri.parse(localPath) }.getOrNull()
    return if (parsed?.scheme.isNullOrBlank()) {
        android.net.Uri.fromFile(java.io.File(localPath)).toString()
    } else {
        localPath
    }
}
