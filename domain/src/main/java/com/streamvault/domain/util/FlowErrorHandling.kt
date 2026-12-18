package com.streamvault.domain.util

import kotlinx.coroutines.CancellationException

/**
 * Only cancellation and JVM [Error]s (OOM, linkage failures, ...) must propagate out of a domain flow.
 * Every other [Exception] (SQLite, Room state, JSON, IO) degrades the result instead of crashing collectors.
 */
fun Throwable.shouldRethrowDomainFlowFailure(): Boolean = when (this) {
    is CancellationException -> true
    is Error -> true
    else -> false
}
