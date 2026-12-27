package com.streamvault.data.manager.recording

import android.content.Context
import android.net.wifi.WifiManager
import android.os.PowerManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** How long one acquisition lasts if nothing renews or releases it. */
internal const val RECORDING_LOCK_TIMEOUT_MS = 30L * 60L * 1000L
internal const val RECORDING_LOCK_RENEW_MS = 10L * 60L * 1000L

internal interface CaptureLock {
    fun acquire(timeoutMs: Long)
    fun release()
}

/**
 * Keeps the CPU and Wi-Fi awake while a capture is active: a foreground service does neither.
 * Recordings can run for many hours, so the safety timeout is renewed for as long as they do.
 */
internal class RecordingCaptureLocks(
    private val scope: CoroutineScope,
    private val locks: List<CaptureLock>
) {
    private var renewJob: Job? = null

    fun update(captureActive: Boolean) {
        if (!captureActive) {
            release()
        } else if (renewJob?.isActive != true) {
            renewJob = scope.launch {
                while (isActive) {
                    locks.forEach { lock -> runCatching { lock.acquire(RECORDING_LOCK_TIMEOUT_MS) } }
                    delay(RECORDING_LOCK_RENEW_MS)
                }
            }
        }
    }

    fun release() {
        renewJob?.cancel()
        renewJob = null
        locks.forEach { lock -> runCatching { lock.release() } }
    }
}

internal fun recordingCaptureLocks(context: Context, scope: CoroutineScope): RecordingCaptureLocks =
    RecordingCaptureLocks(scope, listOf(CpuCaptureLock(context), WifiCaptureLock(context)))

private class CpuCaptureLock(private val context: Context) : CaptureLock {
    private var wakeLock: PowerManager.WakeLock? = null

    override fun acquire(timeoutMs: Long) {
        val lock = wakeLock ?: context.getSystemService(PowerManager::class.java)
            ?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "StreamVault:Recording")
            ?.apply { setReferenceCounted(false) }
            ?.also { wakeLock = it }
        // Not reference counted: acquiring again restarts the timeout.
        lock?.acquire(timeoutMs)
    }

    override fun release() {
        wakeLock?.takeIf { it.isHeld }?.release()
        wakeLock = null
    }
}

private class WifiCaptureLock(private val context: Context) : CaptureLock {
    private var wifiLock: WifiManager.WifiLock? = null

    // Wi-Fi locks have no timeout of their own; release() is what ends this one.
    @Suppress("DEPRECATION")
    override fun acquire(timeoutMs: Long) {
        if (wifiLock != null) return
        // Not FULL_LOW_LATENCY: that mode only works while the app is on screen.
        wifiLock = (context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager)
            ?.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "StreamVault:Recording")
            ?.apply {
                setReferenceCounted(false)
                acquire()
            }
    }

    override fun release() {
        wifiLock?.takeIf { it.isHeld }?.release()
        wifiLock = null
    }
}
