package com.streamvault.domain.model

/** A recording could not be deleted because its file could not be reached or removed. */
class RecordingFileNotDeletedException : IllegalStateException("The recording file could not be deleted.")
