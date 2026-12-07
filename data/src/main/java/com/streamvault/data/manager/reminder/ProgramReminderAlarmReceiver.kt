package com.streamvault.data.manager.reminder

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.streamvault.data.manager.ProgramReminderManagerImpl
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class ProgramReminderAlarmReceiver : BroadcastReceiver() {

    @EntryPoint
    @InstallIn(SingletonComponent::class)
    interface ProgramReminderAlarmReceiverEntryPoint {
        fun reminderManager(): ProgramReminderManagerImpl
    }

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_NOTIFY_REMINDER) return
        val reminderId = intent.getLongExtra(EXTRA_REMINDER_ID, 0L)
        if (reminderId <= 0L) return
        val pendingResult = goAsync()
        val appContext = context.applicationContext
        // Last resort: anything that escapes the guarded block must not crash the process.
        val lastResortHandler = CoroutineExceptionHandler { _, error ->
            Log.e(TAG, "Unhandled reminder delivery error (${error.javaClass.simpleName})")
        }
        CoroutineScope(SupervisorJob() + Dispatchers.IO + lastResortHandler).launch {
            try {
                deliverOrScheduleRetry(
                    deliver = {
                        EntryPointAccessors.fromApplication(
                            appContext,
                            ProgramReminderAlarmReceiverEntryPoint::class.java
                        ).reminderManager().deliverReminder(reminderId)
                    },
                    enqueueRetry = { ProgramReminderRestoreWorker.enqueueOneShot(appContext) }
                )
            } finally {
                pendingResult.finish()
            }
        }
    }

    companion object {
        private const val TAG = "ProgramReminderAlarm"

        /**
         * Runs [deliver]; on any non-cancellation failure logs without personal data and calls
         * [enqueueRetry]. The restore worker re-delivers rows left in a non-PENDING state
         * (including an interrupted DELIVERING attempt) via `restoreScheduledReminders`.
         * Never throws except for [CancellationException].
         */
        internal suspend fun deliverOrScheduleRetry(
            deliver: suspend () -> Unit,
            enqueueRetry: () -> Unit
        ) {
            try {
                deliver()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.w(TAG, "Reminder delivery failed (${error.javaClass.simpleName}); scheduling retry")
                try {
                    enqueueRetry()
                } catch (enqueueError: Exception) {
                    Log.e(TAG, "Unable to schedule reminder retry (${enqueueError.javaClass.simpleName})")
                }
            }
        }

        const val ACTION_NOTIFY_REMINDER = "com.streamvault.data.reminder.action.NOTIFY"
        const val EXTRA_REMINDER_ID = "reminder_id"
    }
}
