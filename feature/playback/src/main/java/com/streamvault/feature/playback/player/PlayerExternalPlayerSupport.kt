package com.streamvault.feature.playback.player

import com.streamvault.feature.playback.R
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.ExternalPlaybackMode
import com.streamvault.domain.model.PlaybackHistory
import com.streamvault.domain.model.stremio.StremioPlaybackHistory
import com.streamvault.domain.model.StreamInfo
import com.streamvault.feature.playback.api.ExternalPlayerLaunchOutcome

/**
 * After an automatic handoff the internal engine holds no stream, so coming back would show a dead
 * black player. A launch from the player's own button stays and prepares the item again on return.
 */
internal fun leavesPlayerAfterExternalLaunch(
    outcome: ExternalPlayerLaunchOutcome,
    automaticHandoff: Boolean
): Boolean = automaticHandoff && outcome == ExternalPlayerLaunchOutcome.LAUNCHED

/**
 * Where a movie or episode closed for an external player starts again. Null when there is nothing to
 * restore; history also holds the position, but not for every item or in incognito mode.
 */
internal fun externalReturnPositionMs(
    contentType: ContentType,
    engineMediaIsCurrent: Boolean,
    positionMs: Long
): Long? = positionMs.takeIf { contentType != ContentType.LIVE && engineMediaIsCurrent && it > 0L }

/** [started] has no position, so a stored entry keeps its own and its watched mark. */
internal fun externalStartHistory(stored: PlaybackHistory?, started: PlaybackHistory): PlaybackHistory = when {
    stored == null -> started
    stored.contentId == started.contentId ->
        stored.copy(title = started.title, posterUrl = started.posterUrl, streamUrl = started.streamUrl)
    // Another copy of the same title: take its progress, but leave its row alone.
    else -> started.copy(
        resumePositionMs = stored.resumePositionMs,
        totalDurationMs = stored.totalDurationMs,
        watchedStatus = stored.watchedStatus
    )
}

/** [externalStartHistory] for a Stremio title. */
internal fun externalStartStremioHistory(
    stored: StremioPlaybackHistory?,
    started: StremioPlaybackHistory
): StremioPlaybackHistory = stored?.copy(
    title = started.title,
    posterUrl = started.posterUrl,
    lastWatchedAt = started.lastWatchedAt,
    dismissedAtMs = 0L
) ?: started

/** A resolved stream the screen should hand to an external player app. */
internal data class ExternalPlayerLaunchRequest(
    val url: String,
    val showChooser: Boolean,
    val requestVersion: Long,
    /** May hold credentials: handed to the chosen player, never logged. */
    val headers: Map<String, String> = emptyMap(),
    val title: String? = null
)

/** Another app gets no licence or keys, and cannot take over the proxy or certificate settings. */
internal fun canHandToExternalPlayer(streamInfo: StreamInfo): Boolean =
    externalPlayerKeptInternalMessage(streamInfo) == null && isExternalPlayerLaunchableUrl(streamInfo.url)

/** Why this stream has to play in the app, or null when another player may have it. */
internal fun externalPlayerKeptInternalMessage(streamInfo: StreamInfo): Int? = when {
    streamInfo.drmInfo != null -> R.string.player_external_player_drm_internal
    streamInfo.proxyHost.isNotBlank() && streamInfo.proxyPort != null ->
        R.string.player_external_player_connection_internal
    streamInfo.allowInvalidSsl && streamInfo.url.trim().startsWith("https://", ignoreCase = true) ->
        R.string.player_external_player_connection_internal
    else -> null
}

/** The request headers the internal player would send for [streamInfo]. */
internal fun externalPlayerHeaders(streamInfo: StreamInfo?): Map<String, String> {
    val headers = streamInfo?.headers.orEmpty()
    val userAgent = streamInfo?.userAgent?.takeIf(String::isNotBlank) ?: return headers
    return headers.filterKeys { !it.equals("User-Agent", ignoreCase = true) } + ("User-Agent" to userAgent)
}

/** Only plain http(s) streams are handed to other apps from the player. */
internal fun isExternalPlayerLaunchableUrl(url: String?): Boolean {
    val trimmed = url?.trim().orEmpty()
    return trimmed.startsWith("http://", ignoreCase = true) ||
        trimmed.startsWith("https://", ignoreCase = true)
}

/** Starting playback is delegated to an external app for both explicit modes. */
internal fun ExternalPlaybackMode.defersPlaybackToExternalPlayer(): Boolean =
    this != ExternalPlaybackMode.INTERNAL_PLAYER

/** ASK_EVERY_TIME shows the system app chooser; EXTERNAL_PLAYER uses the default handler. */
internal fun ExternalPlaybackMode.showsExternalPlayerChooser(): Boolean =
    this == ExternalPlaybackMode.ASK_EVERY_TIME
