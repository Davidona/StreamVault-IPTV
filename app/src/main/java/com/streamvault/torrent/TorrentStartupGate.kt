package com.streamvault.torrent

import java.util.concurrent.CompletableFuture
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/**
 * Coordinates callers waiting for the torrent service to come up. A timed-out or failed wait
 * always clears the pending future so the next caller starts the service again instead of
 * waiting forever on a dead future.
 */
internal class StartupGate<T : Any> {
    private val lock = Any()
    private var pending: CompletableFuture<T>? = null

    fun await(timeout: Long, unit: TimeUnit, ready: () -> T?, start: () -> Unit): T {
        val future: CompletableFuture<T>
        synchronized(lock) {
            ready()?.let { return it }
            val existing = pending
            future = if (existing != null) {
                existing
            } else {
                CompletableFuture<T>().also { created ->
                    pending = created
                    try {
                        start()
                    } catch (error: Throwable) {
                        pending = null
                        created.completeExceptionally(error)
                    }
                }
            }
        }
        try {
            return future.get(timeout, unit)
        } catch (timeout: TimeoutException) {
            clear(future)
            throw timeout
        } catch (failure: ExecutionException) {
            clear(future)
            throw failure
        }
    }

    fun complete(value: T) {
        val completed = synchronized(lock) { pending.also { pending = null } }
        completed?.complete(value)
    }

    fun fail(error: Throwable) {
        val failed = synchronized(lock) { pending.also { pending = null } }
        failed?.completeExceptionally(error)
    }

    private fun clear(future: CompletableFuture<T>) {
        synchronized(lock) { if (pending === future) pending = null }
    }
}

/** ABIs for which the bundled libtorrent4j artifacts ship native libraries. */
internal object TorrentAbiSupport {
    private val bundledAbis = setOf("armeabi-v7a", "arm64-v8a", "x86", "x86_64")

    fun isSupported(deviceAbis: Array<String>): Boolean = deviceAbis.any { it in bundledAbis }
}
