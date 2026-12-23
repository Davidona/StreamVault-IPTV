package com.streamvault.domain.manager

import com.streamvault.domain.model.LivePlaybackIdentity

/** A recording that is capturing now and therefore (unless shared with playback) holds a provider connection. */
data class ActiveRecordingConnection(
    val recordingId: String,
    val providerId: Long,
    val channelId: Long,
    val channelName: String
)

/** A change the UI wants to make and needs a connection-limit answer for. */
sealed interface ConnectionChange {
    /** The player switches to live channel [channelId] of [providerId]. */
    data class PlayChannel(val providerId: Long, val channelId: Long) : ConnectionChange

    /** A recording of [channelId] of [providerId] starts now. */
    data class StartRecording(val providerId: Long, val channelId: Long) : ConnectionChange
}

/** What occupies the provider connections that make a change exceed the limit. */
enum class ConnectionBlocker {
    /** The change fits (or the provider limit is unknown). */
    NONE,

    /** Other running recordings alone fill the limit; stopping playback would not help. */
    RECORDINGS,

    /** Current playback of the provider (a different channel) is what fills the limit. */
    PLAYBACK
}

data class ConnectionCheck(
    val allowed: Boolean,
    /** Provider limit, or null when the provider never reported one (never treated as full). */
    val limit: Int?,
    /** Provider connections in use once the change is applied. */
    val connectionsInUse: Int,
    val blockedBy: ConnectionBlocker = ConnectionBlocker.NONE,
    /**
     * Running recordings of the provider that hold their own connection after the change (i.e. not
     * sharing the player's channel). Name these to the user when [allowed] is false: for
     * [ConnectionChange.PlayChannel] they are the recordings that would have to stop.
     */
    val connectionHoldingRecordings: List<ActiveRecordingConnection> = emptyList(),
    /** For [ConnectionBlocker.PLAYBACK]: the other playing channel the user would have to leave. */
    val playingChannelId: Long? = null
)

/**
 * Pure provider connection accounting.
 *
 * Rules: a recording of the channel currently being played shares the player's upstream and uses no
 * extra connection; every other running recording of the provider uses one; current playback of the
 * provider uses one; [providerMaxConnections] == null (never reported) is never full.
 *
 * @param activeRecordings all running recordings (any provider; others are ignored)
 * @param currentPlayback the foreground live playback before the change, or null
 * @param playbackShareable false when a recording cannot read [currentPlayback]'s bytes (a converted
 * cast), so even a recording of the same channel needs its own connection
 */
fun connectionsInUseAfter(
    change: ConnectionChange,
    activeRecordings: List<ActiveRecordingConnection>,
    currentPlayback: LivePlaybackIdentity?,
    providerMaxConnections: Int?,
    playbackShareable: Boolean = true
): ConnectionCheck {
    val providerId = when (change) {
        is ConnectionChange.PlayChannel -> change.providerId
        is ConnectionChange.StartRecording -> change.providerId
    }
    val recordings = activeRecordings.filter { it.providerId == providerId }
    // Playback of the provider once the change is applied.
    val playedChannelId: Long? = when (change) {
        is ConnectionChange.PlayChannel -> change.channelId
        is ConnectionChange.StartRecording ->
            currentPlayback?.takeIf { it.providerId == providerId }?.channelId
    }
    val sharedChannelId = playedChannelId.takeIf { playbackShareable }
    val holding = recordings.filter { it.channelId != sharedChannelId }
    val newRecordingConnections = (change as? ConnectionChange.StartRecording)
        ?.let { if (it.channelId == sharedChannelId) 0 else 1 } ?: 0
    val playbackConnections = if (playedChannelId != null) 1 else 0
    val recordingConnections = holding.size + newRecordingConnections
    val inUse = recordingConnections + playbackConnections

    val limit = providerMaxConnections
    val allowed = limit == null || inUse <= limit
    val blocker = when {
        allowed -> ConnectionBlocker.NONE
        recordingConnections > limit!! -> ConnectionBlocker.RECORDINGS
        // Recordings fit on their own, so the playing channel is the part that overflows.
        change is ConnectionChange.StartRecording -> ConnectionBlocker.PLAYBACK
        else -> ConnectionBlocker.RECORDINGS
    }
    return ConnectionCheck(
        allowed = allowed,
        limit = limit,
        connectionsInUse = inUse,
        blockedBy = blocker,
        connectionHoldingRecordings = holding,
        // Recording the cast channel itself: there is no other channel to switch from.
        playingChannelId = playedChannelId.takeIf {
            blocker == ConnectionBlocker.PLAYBACK &&
                it != (change as? ConnectionChange.StartRecording)?.channelId
        }
    )
}
