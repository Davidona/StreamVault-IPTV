package com.streamvault.data.manager.recording

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import dagger.hilt.android.EntryPointAccessors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class RecordingAlarmReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val recordingId = intent.getStringExtra(EXTRA_RECORDING_ID).orEmpty()
        if (recordingId.isBlank()) return
        try {
            when (intent.action) {
                ACTION_START_RECORDING -> startCaptureOrFallBack(context, recordingId)
                ACTION_STOP_RECORDING -> stopWithoutForegroundService(context, recordingId)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            // A receiver must never crash the process; reconciliation repairs the run later.
            Log.e(TAG, "Recording alarm handling failed (${error.javaClass.simpleName})")
        }
    }

    /**
     * Exact start alarms may start the foreground service. An inexact alarm (no exact-alarm access)
     * is not exempt from the Android 12+ background foreground-service start ban, so a refusal there
     * fails the run once with a notification: re-arming the same past alarm would only be refused
     * again until the window expires. If an exact alarm is refused anyway (for example the exemption
     * was lost), hand the work to the reconcile worker.
     */
    private fun startCaptureOrFallBack(context: Context, recordingId: String) {
        try {
            RecordingForegroundService.startCapture(context, recordingId)
        } catch (error: IllegalStateException) {
            // ForegroundServiceStartNotAllowedException extends IllegalStateException.
            Log.w(TAG, "Recording start refused (${error.javaClass.simpleName})")
            handleRefusedStart(context, recordingId)
        } catch (error: SecurityException) {
            Log.w(TAG, "Recording start refused (${error.javaClass.simpleName})")
            handleRefusedStart(context, recordingId)
        }
    }

    private fun handleRefusedStart(context: Context, recordingId: String) {
        val pendingResult = goAsync()
        val appContext = context.applicationContext
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                val manager = EntryPointAccessors.fromApplication(
                    appContext,
                    RecordingReconcileWorker.RecordingWorkerEntryPoint::class.java
                ).recordingManager()
                if (manager.canScheduleExactAlarms()) {
                    enqueueReconcile(appContext)
                } else {
                    manager.failScheduledRecordingBackgroundStartRefused(recordingId)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                Log.e(TAG, "Recording refused-start handling failed (${error.javaClass.simpleName})")
                runCatching { enqueueReconcile(appContext) }
            } finally {
                pendingResult.finish()
            }
        }
    }

    /**
     * Stopping needs no foreground service, and the inexact backstop alarm may not start one from
     * the background on Android 12+. Run the stop directly against the recording manager.
     */
    private fun stopWithoutForegroundService(context: Context, recordingId: String) {
        val pendingResult = goAsync()
        val appContext = context.applicationContext
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                val manager = EntryPointAccessors.fromApplication(
                    appContext,
                    RecordingReconcileWorker.RecordingWorkerEntryPoint::class.java
                ).recordingManager()
                manager.stopRecording(recordingId)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                Log.e(TAG, "Recording stop alarm failed (${error.javaClass.simpleName})")
                runCatching { enqueueReconcile(appContext) }
            } finally {
                pendingResult.finish()
            }
        }
    }

    private fun enqueueReconcile(context: Context) {
        RecordingReconcileWorker.enqueueOneShot(context)
    }

    companion object {
        private const val TAG = "RecordingAlarmReceiver"
        const val ACTION_START_RECORDING = "com.streamvault.data.recording.action.START"
        const val ACTION_STOP_RECORDING = "com.streamvault.data.recording.action.STOP"
        const val EXTRA_RECORDING_ID = "recording_id"
    }
}
