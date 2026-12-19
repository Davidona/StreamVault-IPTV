package com.streamvault.domain.model

/** When the phone converts a stream's audio to AAC for a Cast receiver that cannot decode it. */
enum class CastAudioConversionPreference {
    /** Convert MP2, DTS, Dolby and other audio most Cast receivers cannot decode. */
    CONVERT_UNSUPPORTED,
    /** Convert MP2 and DTS, but send Dolby audio as it is, for TVs that pass it to a soundbar or AV receiver. */
    KEEP_DOLBY,
    /** Never convert. */
    OFF
}
