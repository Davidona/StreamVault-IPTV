package com.streamvault.feature.catalog.presentation.components

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import com.streamvault.feature.catalog.R

private val YouTubeVideoId = Regex("[A-Za-z0-9_-]{11}")

private val YouTubeLinkWithoutScheme = Regex(
    "(?:(?:www|m|music)\\.)?(?:youtube\\.com|youtube-nocookie\\.com|youtu\\.be)/.+",
    RegexOption.IGNORE_CASE
)

/**
 * A provider trailer value (a YouTube id, a YouTube link, or any http link) as a full link. Null for anything
 * else, such as the "0" some providers send for no trailer.
 */
internal fun resolveTrailerUrl(rawTrailer: String?): String? {
    val trailer = rawTrailer?.trim().orEmpty()
    if (trailer.isBlank()) return null
    return when {
        trailer.startsWith("http://", ignoreCase = true) || trailer.startsWith("https://", ignoreCase = true) -> trailer
        YouTubeLinkWithoutScheme.matches(trailer) -> "https://$trailer"
        YouTubeVideoId.matches(trailer) -> "https://www.youtube.com/watch?v=$trailer"
        else -> null
    }
}

/** Opens the trailer in the app that handles the link, usually YouTube, and says so when no app can. */
internal fun openTrailer(context: Context, rawTrailer: String?) {
    val trailerUrl = resolveTrailerUrl(rawTrailer) ?: return
    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(trailerUrl))) }
        .onFailure {
            Toast.makeText(context, R.string.movie_detail_trailer_unavailable, Toast.LENGTH_LONG).show()
        }
}
