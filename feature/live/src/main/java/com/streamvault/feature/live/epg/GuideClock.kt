package com.streamvault.feature.live.epg

import javax.inject.Inject
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay

/**
 * Time source for the guide window. Open so tests can supply a deterministic clock and a manually
 * driven tick instead of waiting on real time.
 */
open class GuideClock @Inject constructor() {
    open fun nowMs(): Long = System.currentTimeMillis()

    /**
     * Context for the follow-now ticker. Real time runs off the main dispatcher so a periodic
     * delay never keeps a virtual-time test scheduler busy.
     */
    open val tickContext: CoroutineContext = Dispatchers.Default

    /** Suspends until the next time the guide should check whether "now" left its window. */
    open suspend fun awaitTick() {
        delay(TICK_PERIOD_MS)
    }

    companion object {
        const val TICK_PERIOD_MS = 60_000L
    }
}
