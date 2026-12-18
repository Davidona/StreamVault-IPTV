package com.streamvault.player.playback

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

/**
 * Runs [tick] every [intervalMs] forever. A tick that throws (for example an IllegalStateException from
 * touching a just-released player) is reported to [onError] and the loop keeps running, so one bad tick
 * cannot silently disable stall, startup and refresh recovery for the rest of the session.
 * [CancellationException] always propagates.
 */
internal suspend fun runGuardedTickLoop(
    intervalMs: Long,
    onError: (Throwable) -> Unit,
    tick: suspend () -> Unit
) {
    while (true) {
        delay(intervalMs)
        try {
            tick()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            if (e is VirtualMachineError) throw e
            try {
                onError(e)
            } catch (inner: CancellationException) {
                throw inner
            } catch (_: Throwable) {
                // Logging must never end the loop.
            }
        }
    }
}
