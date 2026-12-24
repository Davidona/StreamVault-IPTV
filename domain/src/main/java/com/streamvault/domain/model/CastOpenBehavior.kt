package com.streamvault.domain.model

/** What happens to a title opened while the TV plays something this device cast earlier. */
enum class CastOpenBehavior {
    /** Ask where to play it. */
    ASK,
    /** Play it on the TV instead of what is there. */
    ON_TV,
    /** Play it on this device and leave the TV alone. */
    ON_PHONE
}
