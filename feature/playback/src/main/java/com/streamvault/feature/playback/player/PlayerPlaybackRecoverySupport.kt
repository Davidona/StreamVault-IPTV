package com.streamvault.feature.playback.player

import com.streamvault.feature.playback.R
import com.streamvault.player.PlayerError
import com.streamvault.player.PlayerErrorReason

internal fun classifyPlaybackError(error: PlayerError): PlayerRecoveryType = when (error) {
    is PlayerError.NetworkError -> {
        if (error.reason == PlayerErrorReason.TIMEOUT || error.message.contains("timeout", ignoreCase = true)) {
            PlayerRecoveryType.BUFFER_TIMEOUT
        } else if (
            error.reason == PlayerErrorReason.ACCESS_DENIED ||
            error.reason == PlayerErrorReason.PROVIDER_LIMIT ||
            error.message.contains("HTTP 456", ignoreCase = true) ||
            error.message.contains("HTTP 509", ignoreCase = true) ||
            error.message.contains("access denied", ignoreCase = true) ||
            error.message.contains("temporary link", ignoreCase = true) ||
            error.message.contains("playback path", ignoreCase = true)
        ) {
            PlayerRecoveryType.SOURCE
        } else {
            PlayerRecoveryType.NETWORK
        }
    }

    is PlayerError.SourceError -> PlayerRecoveryType.SOURCE
    is PlayerError.DecoderError -> PlayerRecoveryType.DECODER
    is PlayerError.DrmError -> PlayerRecoveryType.DRM
    is PlayerError.UnknownError -> {
        if (error.message.contains("timeout", ignoreCase = true)) {
            PlayerRecoveryType.BUFFER_TIMEOUT
        } else {
            PlayerRecoveryType.UNKNOWN
        }
    }
}

internal fun resolvePlaybackErrorMessage(error: PlayerError): UiMessage = when (classifyPlaybackError(error)) {
    PlayerRecoveryType.NETWORK -> UiMessage.of(R.string.player_recovery_network)
    PlayerRecoveryType.SOURCE -> when {
        error.reason == PlayerErrorReason.NOT_FOUND || error.message.contains("HTTP 404", ignoreCase = true) ->
            UiMessage.of(R.string.player_recovery_http_404)

        error.reason == PlayerErrorReason.ACCESS_DENIED ||
            error.message.contains("HTTP 456", ignoreCase = true) ||
            error.message.contains("access denied", ignoreCase = true) ->
            UiMessage.of(R.string.player_recovery_provider_rejected)

        error.reason == PlayerErrorReason.PROVIDER_LIMIT || error.message.contains("HTTP 509", ignoreCase = true) ->
            UiMessage.of(R.string.player_recovery_http_509)

        error.message.contains("temporary link", ignoreCase = true) ->
            UiMessage.of(R.string.player_recovery_temporary_link)

        error.message.contains("playback path", ignoreCase = true) ->
            UiMessage.of(R.string.player_recovery_playback_path)

        else -> UiMessage.of(R.string.player_recovery_source_generic)
    }

    PlayerRecoveryType.DECODER -> UiMessage.of(R.string.player_recovery_decoder)
    PlayerRecoveryType.DRM -> UiMessage.of(R.string.player_recovery_drm)
    PlayerRecoveryType.BUFFER_TIMEOUT -> UiMessage.of(R.string.player_recovery_buffer_timeout)
    PlayerRecoveryType.CATCH_UP -> UiMessage.of(R.string.player_catchup_unavailable_now)
    PlayerRecoveryType.UNKNOWN ->
        if (error.message.isBlank()) UiMessage.of(R.string.player_error_unknown) else UiMessage.raw(error.message)
}
