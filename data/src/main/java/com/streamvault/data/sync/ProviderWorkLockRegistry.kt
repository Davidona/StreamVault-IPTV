package com.streamvault.data.sync

import com.streamvault.domain.util.KeyedMutexRegistry
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Serializes catalog work per provider. Stalker guide work has its own lane so a long
 * catalog import cannot prevent guide downloads. Both lanes participate in maintenance admission.
 */
@Singleton
class ProviderWorkLockRegistry @Inject constructor() {
    private val admissionMutex = Mutex()
    private val providerMutexes = KeyedMutexRegistry<Long>()
    private val stalkerGuideMutexes = KeyedMutexRegistry<Long>()
    private val admittedCount = AtomicInteger(0)
    private val mutableWorkActive = MutableStateFlow(false)

    /** [isAnyWorkActiveOrWaiting] for observers. */
    val workActive: StateFlow<Boolean> get() = mutableWorkActive

    /**
     * True while maintenance runs. The admission mutex is only held to flip this flag, so a
     * long DELETE/VACUUM never blocks callers on the mutex; provider work suspends on the flag instead.
     */
    private val maintenanceActive = MutableStateFlow(false)
    private val waitingForMaintenance = AtomicInteger(0)

    /** True when provider work is queued behind running maintenance; maintenance should yield. */
    fun isProviderWorkWaitingForMaintenance(): Boolean = waitingForMaintenance.get() > 0

    fun isAnyWorkActiveOrWaiting(): Boolean = admittedCount.get() > 0

    suspend fun <T> withProviderLock(providerId: Long, block: suspend () -> T): T =
        withAdmission(providerMutexes, providerId, block)

    suspend fun <T> withStalkerGuideLock(providerId: Long, block: suspend () -> T): T =
        withAdmission(stalkerGuideMutexes, providerId, block)

    private suspend fun <T> withAdmission(
        mutexes: KeyedMutexRegistry<Long>, providerId: Long, block: suspend () -> T
    ): T {
        require(providerId > 0L) { "Provider work requires a positive provider ID." }
        awaitAdmission()
        return try {
            mutexes.withLock(providerId, block)
        } finally {
            withContext(NonCancellable) {
                admissionMutex.withLock { mutableWorkActive.value = admittedCount.decrementAndGet() > 0 }
            }
        }
    }

    private suspend fun awaitAdmission() {
        while (true) {
            if (maintenanceActive.value) {
                waitingForMaintenance.incrementAndGet()
                try {
                    maintenanceActive.first { !it }
                } finally {
                    waitingForMaintenance.decrementAndGet()
                }
            }
            val admitted = admissionMutex.withLock {
                if (maintenanceActive.value) {
                    false
                } else {
                    admittedCount.incrementAndGet()
                    mutableWorkActive.value = true
                    true
                }
            }
            if (admitted) return
        }
    }

    /**
     * Runs [block] only when no provider work is active or queued. Provider work requested while
     * [block] runs waits (suspended) until it finishes; the flag is always cleared, including on cancellation.
     */
    suspend fun runWhenNoWorkActive(block: suspend () -> Boolean): Boolean {
        val admitted = admissionMutex.withLock {
            if (admittedCount.get() > 0 || maintenanceActive.value) {
                false
            } else {
                maintenanceActive.value = true
                true
            }
        }
        if (!admitted) return false
        try {
            return block()
        } finally {
            maintenanceActive.value = false
        }
    }

    /** Removes idle provider state after durable provider deletion. */
    suspend fun forgetProvider(providerId: Long) {
        admissionMutex.withLock {
            providerMutexes.forget(providerId)
            stalkerGuideMutexes.forget(providerId)
        }
    }
}
