package com.streamvault.domain.util

import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Per-key serialization without retaining every key for the process lifetime.
 *
 * Reference counting happens under [registryMutex], so an entry cannot be removed while another
 * caller is acquiring or using it. The final caller removes the idle mutex in `finally`.
 */
class KeyedMutexRegistry<K> {
    private data class Entry(val mutex: Mutex = Mutex(), var users: Int = 0)

    internal val registryMutex = Mutex()
    private val entries = mutableMapOf<K, Entry>()

    suspend fun <T> withLock(key: K, block: suspend () -> T): T {
        val entry = registryMutex.withLock {
            entries.getOrPut(key) { Entry() }.also { it.users++ }
        }
        return try {
            entry.mutex.withLock { block() }
        } finally {
            releaseEntry(key, entry)
        }
    }

    /** Runs [block] only if [key] is not locked right now; returns null without waiting otherwise. */
    suspend fun <T : Any> tryWithLock(key: K, block: suspend () -> T): T? {
        val entry = registryMutex.withLock {
            entries.getOrPut(key) { Entry() }.also { it.users++ }
        }
        return try {
            if (!entry.mutex.tryLock()) {
                null
            } else {
                try {
                    block()
                } finally {
                    entry.mutex.unlock()
                }
            }
        } finally {
            releaseEntry(key, entry)
        }
    }

    /**
     * Bookkeeping must survive cancellation: a cancelled caller that waits on a contended
     * [registryMutex] would otherwise throw before decrementing `users` and leak the entry.
     */
    private suspend fun releaseEntry(key: K, entry: Entry) {
        withContext(NonCancellable) {
            registryMutex.withLock {
                entry.users--
                if (entry.users == 0 && !entry.mutex.isLocked) entries.remove(key, entry)
            }
        }
    }

    suspend fun forget(key: K) {
        registryMutex.withLock {
            entries[key]?.takeIf { it.users == 0 && !it.mutex.isLocked }?.let { entries.remove(key, it) }
        }
    }

    internal suspend fun sizeForTests(): Int = registryMutex.withLock { entries.size }
}
