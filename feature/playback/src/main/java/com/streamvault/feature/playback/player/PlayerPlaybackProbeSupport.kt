package com.streamvault.feature.playback.player

import com.streamvault.domain.model.ProviderType
import com.streamvault.feature.playback.R
import java.net.URI
import java.util.Locale

internal data class PlaybackProbeFailure(
    val message: UiMessage,
    val recoveryType: PlayerRecoveryType
)

internal fun resolvePlaybackProbeFailure(responseCode: Int): PlaybackProbeFailure? = when (responseCode) {
    204 -> PlaybackProbeFailure(
        message = UiMessage.of(R.string.player_probe_empty_link),
        recoveryType = PlayerRecoveryType.SOURCE
    )

    401, 403 -> PlaybackProbeFailure(
        message = UiMessage.of(R.string.player_probe_rejected, responseCode),
        recoveryType = PlayerRecoveryType.SOURCE
    )

    456 -> PlaybackProbeFailure(
        message = UiMessage.of(R.string.player_probe_mac_rejected),
        recoveryType = PlayerRecoveryType.SOURCE
    )

    404 -> PlaybackProbeFailure(
        message = UiMessage.of(R.string.player_probe_not_found),
        recoveryType = PlayerRecoveryType.SOURCE
    )

    in 500..599 -> PlaybackProbeFailure(
        message = UiMessage.of(R.string.player_probe_server_error, responseCode),
        recoveryType = PlayerRecoveryType.NETWORK
    )

    else -> null
}

internal fun shouldProbeProviderStreamUrl(
    providerType: ProviderType,
    url: String,
    hasInternalSource: Boolean,
    probeAlreadyPassed: Boolean
): Boolean {
    if (shouldSkipPlaybackProbe(providerType, url)) return false
    if (providerType != ProviderType.STALKER_PORTAL && probeAlreadyPassed) return false
    return hasInternalSource && (
        providerType == ProviderType.XTREAM_CODES || providerType == ProviderType.STALKER_PORTAL
        )
}

internal fun shouldSkipPlaybackProbe(
    providerType: ProviderType,
    url: String
): Boolean {
    val normalizedPath = runCatching {
        URI(url).path?.lowercase(Locale.ROOT).orEmpty()
    }.getOrDefault("")
    val normalizedQuery = runCatching {
        URI(url).query?.lowercase(Locale.ROOT).orEmpty()
    }.getOrDefault("")
    return when (providerType) {
        ProviderType.STALKER_PORTAL -> normalizedPath.endsWith("/play/live.php") ||
            normalizedPath.endsWith("/play/movie.php") ||
            "play_token=" in normalizedQuery

        ProviderType.XTREAM_CODES -> normalizedPath.contains("/live/")

        else -> false
    }
}
