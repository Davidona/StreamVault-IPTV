package com.streamvault.feature.playback.player

import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.ProviderType
import com.streamvault.player.PlayerError
import com.streamvault.player.PlayerErrorReason
import java.util.Locale

/** Pure recovery decisions shared by notices, retry handling, and preload protection. */
internal object PlayerRecoveryPolicy {
    fun buildActions(
        hasAlternateStream: Boolean,
        hasLastChannel: Boolean,
        shouldOfferGuide: Boolean
    ): List<PlayerNoticeAction> = buildList {
        add(PlayerNoticeAction.RETRY)
        if (hasAlternateStream) add(PlayerNoticeAction.ALTERNATE_STREAM)
        if (hasLastChannel) add(PlayerNoticeAction.LAST_CHANNEL)
        if (shouldOfferGuide) add(PlayerNoticeAction.OPEN_GUIDE)
    }

    fun shouldAttemptProviderAuthRetry(
        providerType: ProviderType,
        contentType: ContentType
    ): Boolean = contentType == ContentType.LIVE &&
        (providerType == ProviderType.XTREAM_CODES || providerType == ProviderType.STALKER_PORTAL)

    fun shouldCooldownLivePreloadAfterError(message: String?): Boolean {
        val normalized = message.orEmpty().lowercase(Locale.ROOT)
        return "401" in normalized ||
            "403" in normalized ||
            "429" in normalized ||
            "509" in normalized ||
            "forbidden" in normalized ||
            "unauthorized" in normalized ||
            "too many" in normalized ||
            "max connection" in normalized ||
            "provider limit" in normalized ||
            "connection limit" in normalized
    }

    /**
     * M3U playlists carry static URLs whose query tokens or short-lived paths fail with
     * 401/403/404 after expiry. Refresh the provider playlist once and retry with the new URL.
     */
    fun shouldRefreshM3uPlaylistForError(providerType: ProviderType, error: PlayerError): Boolean =
        providerType == ProviderType.M3U && isM3uTokenPlaybackFailure(error)

    fun isM3uTokenPlaybackFailure(error: PlayerError): Boolean {
        val reason = error.reason
        val authOrNotFoundReason = reason == PlayerErrorReason.ACCESS_DENIED ||
            reason == PlayerErrorReason.NOT_FOUND
        if (authOrNotFoundReason) return true
        if (error !is PlayerError.NetworkError && error !is PlayerError.SourceError) return false
        val normalized = error.message.lowercase(Locale.ROOT)
        return Regex("""\b(401|403|404)\b""").containsMatchIn(normalized) ||
            "unauthorized" in normalized ||
            "forbidden" in normalized ||
            "not found" in normalized ||
            "token expired" in normalized ||
            "expired token" in normalized ||
            "link expired" in normalized ||
            "stream expired" in normalized
    }
}
