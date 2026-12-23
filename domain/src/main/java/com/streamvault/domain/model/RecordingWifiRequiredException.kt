package com.streamvault.domain.model

/** A recording was not started because it is limited to Wi-Fi and the device is not on Wi-Fi. */
class RecordingWifiRequiredException(message: String) : IllegalStateException(message)
