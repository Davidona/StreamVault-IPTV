package com.streamvault.feature.catalog.presentation.components

import android.content.Context
import android.content.Intent
import android.net.Uri

/** A provider trailer value (a YouTube id, a youtube.com or youtu.be link, or any http link) as a full link. */
internal fun resolveTrailerUrl(rawTrailer: String?): String? {
    val trailer = rawTrailer?.trim().orEmpty()
    if (trailer.isBlank()) return null
    return when {
        trailer.startsWith("http://", ignoreCase = true) || trailer.startsWith("https://", ignoreCase = true) -> trailer
        trailer.startsWith("youtu.be/", ignoreCase = true) -> "https://$trailer"
        trailer.startsWith("www.youtube.com/", ignoreCase = true) || trailer.startsWith("youtube.com/", ignoreCase = true) -> "https://$trailer"
        else -> "https://www.youtube.com/watch?v=$trailer"
    }
}

/** Opens the trailer in the app that handles the link, usually YouTube. Does nothing when no app can open it. */
internal fun openTrailer(context: Context, rawTrailer: String?) {
    val trailerUrl = resolveTrailerUrl(rawTrailer) ?: return
    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(trailerUrl))) }
}
