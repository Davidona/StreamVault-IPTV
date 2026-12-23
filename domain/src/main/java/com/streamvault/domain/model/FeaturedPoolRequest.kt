package com.streamvault.domain.model

/** Which titles a featured card is picked from, so it never needs the whole library. */
data class FeaturedPoolRequest(
    val order: FeaturedPoolOrder,
    val excludedCategoryIds: Set<Long> = emptySet(),
    val excludeAdult: Boolean = false,
    /** Picks the sample for [FeaturedPoolOrder.SAMPLE]; the same seed gives the same titles. */
    val seed: Int = 0,
    val limit: Int = 500
) {
    /** Scatters ids over the sample order. Positive, and small enough not to overflow SQLite's integers. */
    val sampleMultiplier: Long
        get() = Math.floorMod(seed, 1_000_002) + 1L
}

enum class FeaturedPoolOrder { NEWEST, LATEST_RELEASE, SAMPLE }
