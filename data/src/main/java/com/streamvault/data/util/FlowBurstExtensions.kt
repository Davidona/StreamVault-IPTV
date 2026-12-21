package com.streamvault.data.util

import kotlinx.coroutines.delay
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.flow

/**
 * Collapses bursts of upstream emissions. The first value is emitted immediately; after each
 * emission the collector rests for [windowMs] while the upstream keeps running and conflates to its
 * latest value, which is then emitted (the trailing value is never lost).
 *
 * Room invalidates by table, so a bulk import into `programs` re-runs every open query once per
 * committed batch. This keeps the UI from re-mapping and re-rendering the guide for each one.
 */
fun <T> Flow<T>.throttleLatest(windowMs: Long): Flow<T> {
    if (windowMs <= 0L) return this
    val upstream = this
    return flow {
        upstream.buffer(Channel.CONFLATED).collect { value ->
            emit(value)
            delay(windowMs)
        }
    }
}
