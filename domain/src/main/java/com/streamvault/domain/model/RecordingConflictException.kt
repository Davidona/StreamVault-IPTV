package com.streamvault.domain.model

/**
 * A recording could not be scheduled because it overlaps existing active recordings beyond the
 * device's simultaneous-recording capacity or the provider's connection limit. Carried as the exception of a failed recording
 * `Result`, so callers can offer a conflict resolution without matching on message text.
 */
class RecordingConflictException(message: String) : IllegalStateException(message)
