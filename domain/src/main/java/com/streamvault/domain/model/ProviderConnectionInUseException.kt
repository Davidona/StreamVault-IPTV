package com.streamvault.domain.model

/**
 * A recording could not start because the provider's connection limit is used by current playback of
 * another channel. The UI can offer to switch playback to the recorded channel (which shares one
 * connection) and record. Delivered as the exception of a failed `RecordingManager.startManualRecording`.
 */
class ProviderConnectionInUseException(
    val providerId: Long,
    /** The channel being played that holds the connection. */
    val playingChannelId: Long,
    val limit: Int,
    message: String
) : IllegalStateException(message)
