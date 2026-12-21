package com.streamvault.domain.util

import kotlinx.coroutines.CancellationException

/**
 * Like [runCatching], but rethrows coroutine cancellation so a cancelled caller stops instead of
 * receiving a failure. Use it for any block that calls suspend functions.
 */
suspend inline fun <T> runSuspendCatching(block: () -> T): Result<T> = try {
    Result.success(block())
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (error: Throwable) {
    Result.failure(error)
}

/** Rethrows [this] when it is coroutine cancellation; call first in a broad `catch` block. */
fun Throwable.rethrowIfCancellation() {
    if (this is CancellationException) throw this
}
