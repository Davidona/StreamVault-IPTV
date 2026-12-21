package com.streamvault.feature.live.sports

/**
 * Orders the two progressive publishes of one sports load. The API-only (provisional) list has no
 * guide broadcasts, so once the guide-assembled list has started publishing, a provisional publish
 * that is still suspended must be dropped instead of replacing it.
 */
internal class SportsPublishOrder {
    @Volatile
    private var assembledStarted = false

    fun markAssembledStarted() {
        assembledStarted = true
    }

    fun isProvisionalSuperseded(): Boolean = assembledStarted
}
