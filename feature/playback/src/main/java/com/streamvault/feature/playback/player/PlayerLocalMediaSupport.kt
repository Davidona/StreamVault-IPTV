package com.streamvault.feature.playback.player

import android.content.Context
import android.net.Uri
import com.streamvault.domain.util.runSuspendCatching
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** True for a file on the device, such as a finished download or a recording. */
internal fun isLocalMediaUrl(url: String): Boolean =
    url.startsWith("content://", ignoreCase = true) || url.startsWith("file://", ignoreCase = true)

/** True when [url] is a local file that can still be opened. */
internal suspend fun isReadableLocalMedia(context: Context, url: String): Boolean {
    if (!isLocalMediaUrl(url)) return false
    return withContext(Dispatchers.IO) {
        runSuspendCatching {
            context.contentResolver.openAssetFileDescriptor(Uri.parse(url), "r")?.use { true } == true
        }.getOrDefault(false)
    }
}
