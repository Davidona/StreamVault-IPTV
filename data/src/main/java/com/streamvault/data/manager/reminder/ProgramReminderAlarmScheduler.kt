package com.streamvault.data.manager.reminder

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.core.app.AlarmManagerCompat
import com.streamvault.domain.model.Result
import kotlinx.coroutines.CancellationException
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class ProgramReminderAlarmScheduler @Inject constructor(
    @ApplicationContext private val context: Context
) {

    private val alarmManager: AlarmManager? by lazy {
        context.getSystemService(AlarmManager::class.java)
    }

    fun canScheduleExactAlarms(): Boolean {
        val manager = alarmManager ?: return false
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.S || manager.canScheduleExactAlarms()
    }

    /**
     * Arms an exact alarm when Android allows it; otherwise an inexact one that may fire late, so
     * the reminder is still armed instead of being refused.
     */
    fun schedule(reminderId: Long, whenMs: Long): Result<Unit> {
        val manager = alarmManager ?: return Result.error(ALARM_SERVICE_UNAVAILABLE_REASON)
        val pendingIntent = buildPendingIntent(
            reminderId = reminderId,
            flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val exact = canScheduleExactAlarms()
        return try {
            if (exact) {
                AlarmManagerCompat.setExactAndAllowWhileIdle(manager, AlarmManager.RTC_WAKEUP, whenMs, pendingIntent)
            } else {
                AlarmManagerCompat.setAndAllowWhileIdle(manager, AlarmManager.RTC_WAKEUP, whenMs, pendingIntent)
            }
            Result.success(Unit)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            android.util.Log.w("ProgramReminderScheduler", "Reminder alarm scheduling failed for $reminderId (exact=$exact)", error)
            Result.error(ALARM_SERVICE_UNAVAILABLE_REASON, error)
        }
    }

    fun cancel(reminderId: Long) {
        alarmManager?.cancel(
            buildPendingIntent(
                reminderId = reminderId,
                flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        )
    }

    private fun buildPendingIntent(reminderId: Long, flags: Int): PendingIntent {
        val intent = Intent(context, ProgramReminderAlarmReceiver::class.java)
            .setAction(ProgramReminderAlarmReceiver.ACTION_NOTIFY_REMINDER)
            .setData(reminderUri(reminderId))
            .putExtra(ProgramReminderAlarmReceiver.EXTRA_REMINDER_ID, reminderId)
        return PendingIntent.getBroadcast(
            context,
            0,
            intent,
            flags
        )
    }

    private fun reminderUri(reminderId: Long): Uri = Uri.Builder()
        .scheme("streamvault")
        .authority("program-reminder")
        .appendPath(reminderId.toString())
        .build()

    companion object {
        /** English diagnostic only; reminder failures are not shown to users verbatim. */
        const val ALARM_SERVICE_UNAVAILABLE_REASON = "The system alarm service could not schedule the reminder."
    }
}
