package com.streamvault.data.manager.recording

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.AlarmManagerCompat
import com.streamvault.domain.model.Result
import kotlinx.coroutines.CancellationException
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class RecordingAlarmScheduler @Inject constructor(
    @ApplicationContext private val context: Context
) {

    private val alarmManager: AlarmManager? by lazy {
        context.getSystemService(AlarmManager::class.java)
    }

    fun canScheduleExactAlarms(): Boolean {
        val manager = alarmManager ?: return false
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.S || manager.canScheduleExactAlarms()
    }

    fun scheduleStart(recordingId: String, whenMs: Long): Result<Unit> {
        return schedule(
            action = RecordingAlarmReceiver.ACTION_START_RECORDING,
            recordingId = recordingId,
            whenMs = whenMs,
            userVisibleStart = true
        )
    }

    /**
     * The stop alarm is only a backstop: capture engines end at the scheduled end time on their
     * own, so it is armed like any other alarm (exact when permitted, inexact otherwise).
     */
    fun scheduleStop(recordingId: String, whenMs: Long): Result<Unit> {
        return schedule(
            action = RecordingAlarmReceiver.ACTION_STOP_RECORDING,
            recordingId = recordingId,
            whenMs = whenMs
        )
    }

    fun cancel(recordingId: String) {
        alarmManager?.cancel(
            buildPendingIntent(
                action = RecordingAlarmReceiver.ACTION_START_RECORDING,
                recordingId = recordingId,
                flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        )
        alarmManager?.cancel(
            buildPendingIntent(
                action = RecordingAlarmReceiver.ACTION_STOP_RECORDING,
                recordingId = recordingId,
                flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        )
    }

    /**
     * Arms an exact alarm when Android allows it. Without exact-alarm access (the default on
     * Android 14+) it falls back to an inexact alarm that can fire late, so the recording is still
     * armed instead of being refused.
     */
    private fun schedule(
        action: String,
        recordingId: String,
        whenMs: Long,
        userVisibleStart: Boolean = false
    ): Result<Unit> {
        val pendingIntent = buildPendingIntent(
            action = action,
            recordingId = recordingId,
            flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val manager = alarmManager ?: return Result.error(ALARM_SERVICE_UNAVAILABLE_REASON)
        val exact = canScheduleExactAlarms()
        return try {
            if (exact && userVisibleStart) {
                // setExactAndAllowWhileIdle is rate-limited in Doze, so several recordings due
                // together could start minutes late. setAlarmClock is exempt from that limit.
                AlarmManagerCompat.setAlarmClock(manager, whenMs, buildShowIntent(), pendingIntent)
            } else if (exact) {
                AlarmManagerCompat.setExactAndAllowWhileIdle(manager, AlarmManager.RTC_WAKEUP, whenMs, pendingIntent)
            } else {
                AlarmManagerCompat.setAndAllowWhileIdle(manager, AlarmManager.RTC_WAKEUP, whenMs, pendingIntent)
            }
            Result.success(Unit)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (ex: Exception) {
            android.util.Log.w("RecordingAlarmScheduler", "Alarm scheduling failed for $recordingId (exact=$exact)", ex)
            Result.error(ALARM_SERVICE_UNAVAILABLE_REASON, ex)
        }
    }

    /**
     * Shown by the system when the user opens the next-alarm UI. The app exposes no external
     * deep link to the recordings screen, so this opens the launcher activity.
     */
    private fun buildShowIntent(): PendingIntent {
        val launchIntent = (context.packageManager.getLaunchIntentForPackage(context.packageName)
            ?: Intent(Intent.ACTION_MAIN)
                .addCategory(Intent.CATEGORY_LAUNCHER)
                .setPackage(context.packageName))
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        return PendingIntent.getActivity(
            context,
            SHOW_INTENT_REQUEST_CODE,
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun buildPendingIntent(action: String, recordingId: String, flags: Int): PendingIntent {
        val intent = Intent(context, RecordingAlarmReceiver::class.java)
            .setAction(action)
            .putExtra(RecordingAlarmReceiver.EXTRA_RECORDING_ID, recordingId)
        return PendingIntent.getBroadcast(
            context,
            requestCode(action, recordingId),
            intent,
            flags
        )
    }

    private fun requestCode(action: String, recordingId: String): Int {
        val uuid = runCatching { java.util.UUID.fromString(recordingId) }.getOrNull()
        val idHash = if (uuid != null) {
            (uuid.mostSignificantBits xor uuid.leastSignificantBits).toInt()
        } else {
            recordingId.hashCode()
        }
        return 31 * action.hashCode() + idHash
    }

    companion object {
        private const val SHOW_INTENT_REQUEST_CODE = 0x5256
        /** English diagnostic only; users see a localized, category-based message instead. */
        const val ALARM_SERVICE_UNAVAILABLE_REASON = "The system alarm service could not schedule the recording."
    }
}
