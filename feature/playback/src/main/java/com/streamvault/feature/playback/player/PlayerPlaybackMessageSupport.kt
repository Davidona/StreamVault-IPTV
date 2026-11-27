package com.streamvault.feature.playback.player

import com.streamvault.domain.playback.archivePlaybackCapability
import com.streamvault.domain.model.Channel
import com.streamvault.feature.playback.R
import java.util.Locale

internal fun isAuthExpiryPlaybackError(message: String?): Boolean {
    val normalized = message.orEmpty().lowercase(Locale.ROOT)
    return "401" in normalized ||
        "403" in normalized ||
        "unauthorized" in normalized ||
        "forbidden" in normalized ||
        "authentication" in normalized ||
        "token" in normalized ||
        "expired" in normalized
}

internal fun resolveCatchUpFailureMessage(
    channel: Channel?,
    archiveRequested: Boolean,
    programHasArchive: Boolean
): UiMessage {
    if (!archiveRequested || channel == null) {
        return UiMessage.of(R.string.player_catchup_needs_channel)
    }
    val archiveCapability = channel.archivePlaybackCapability()
    return when {
        !archiveCapability.advertisedByProvider && !programHasArchive ->
            UiMessage.of(R.string.player_catchup_no_archive)
        !archiveCapability.canBuildReplayCandidate ->
            UiMessage.of(R.string.player_catchup_missing_metadata)
        else ->
            UiMessage.of(R.string.player_catchup_unavailable_now)
    }
}

internal fun resolvePlaybackFormatLabel(
    currentResolvedPlaybackUrl: String,
    currentStreamUrl: String
): String? {
    val url = currentResolvedPlaybackUrl.ifBlank { currentStreamUrl }.lowercase(Locale.ROOT)
    return when {
        url.contains("ext=m3u8") || url.endsWith(".m3u8") -> "HLS"
        url.contains("ext=ts") || url.endsWith(".ts") -> "TS"
        else -> null
    }
}
