package com.streamvault.data.manager.reminder

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.streamvault.data.R
import com.streamvault.core.navigation.ExternalItemAction
import com.streamvault.core.navigation.ExternalItemLink
import com.streamvault.core.navigation.ExternalItemLinkUri
import com.streamvault.core.navigation.ExternalItemType
import com.streamvault.data.local.dao.ChannelDao
import com.streamvault.data.local.dao.ChannelEpgMappingDao
import com.streamvault.data.local.entity.ProgramReminderEntity
import com.streamvault.domain.model.ProgramReminderFailureReasonCodes
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import androidx.core.net.toUri

internal sealed interface ReminderNotificationResult {
    data object Accepted : ReminderNotificationResult
    data class Blocked(val reason: String) : ReminderNotificationResult
    data class Failed(val reason: String, val cause: Throwable? = null) : ReminderNotificationResult
}

@Singleton
class ProgramReminderNotifier @Inject constructor(
    @ApplicationContext private val context: Context,
    private val channelDao: ChannelDao,
    private val channelEpgMappingDao: ChannelEpgMappingDao
) {

    internal suspend fun showReminder(reminder: ProgramReminderEntity): ReminderNotificationResult {
        return try {
            val notificationManager = NotificationManagerCompat.from(context)
            createChannelIfNeeded()
            val channelImportance = reminderChannelImportance()
            reminderNotificationBlockedReason(
                notificationsEnabled = notificationManager.areNotificationsEnabled(),
                channelImportance = channelImportance,
                hasPostNotificationsPermission =
                    Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
                        context.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) ==
                        PackageManager.PERMISSION_GRANTED
            )?.let { reason ->
                return ReminderNotificationResult.Blocked(reason)
            }
            val now = System.currentTimeMillis()
            val minutesUntilStart = ((reminder.programStartTime - now) / 60000L).coerceAtLeast(0L)
            val contentText = if (minutesUntilStart <= 0L) {
                context.getString(R.string.reminder_notification_starting_now, reminder.channelName)
            } else {
                context.getString(R.string.reminder_notification_starts_in, reminder.channelName, minutesUntilStart)
            }
            val notification = NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle(context.getString(R.string.reminder_notification_title, reminder.programTitle))
                .setContentText(contentText)
                .setStyle(NotificationCompat.BigTextStyle().bigText(contentText))
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                .setCategory(NotificationCompat.CATEGORY_REMINDER)
                .setAutoCancel(true)
                .setContentIntent(buildContentPendingIntent(reminder))
                .build()
            notificationManager.notify(reminderNotificationTag(reminder.id), 0, notification)
            ReminderNotificationResult.Accepted
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            ReminderNotificationResult.Failed("Unable to show program reminder.", error)
        }
    }

    internal fun isReminderVisible(reminderId: Long): Boolean = runCatching {
        val manager = context.getSystemService(NotificationManager::class.java)
            ?: return@runCatching false
        manager.activeNotifications.any { notification ->
            notification.tag == reminderNotificationTag(reminderId)
        }
    }.getOrDefault(false)

    private fun reminderNotificationTag(reminderId: Long): String = "program-reminder:$reminderId"

    /**
     * Tapping the reminder opens the live player for the reminded channel using the public
     * `streamvault://live/<id>?provider=<id>&action=play` contract that MainActivity already
     * routes. The request code is unique per reminder. Falls back to the plain launcher intent
     * when the local channel cannot be resolved (for example the playlist was re-synced).
     */
    private suspend fun buildContentPendingIntent(reminder: ProgramReminderEntity): PendingIntent? {
        val intent = resolveChannelId(reminder)
            ?.let { channelId -> buildLiveChannelIntent(context.packageName, reminder.providerId, channelId) }
            ?: context.packageManager.getLaunchIntentForPackage(context.packageName)?.apply {
                addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            }
            ?: return null
        return PendingIntent.getActivity(
            context,
            reminderRequestCode(reminder.id),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    /** The reminder stores the guide channel id; map it to the local channel row id. */
    private suspend fun resolveChannelId(reminder: ProgramReminderEntity): Long? {
        if (reminder.providerId <= 0L || reminder.channelId.isBlank()) return null
        return try {
            channelDao.findIdByEpgChannelId(reminder.providerId, reminder.channelId)
                ?: channelEpgMappingDao.findChannelIdByXmltvId(reminder.providerId, reminder.channelId)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
    }

    private fun createChannelIfNeeded() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        val channel = NotificationChannel(
            CHANNEL_ID,
            context.getString(R.string.reminder_channel_name),
            NotificationManager.IMPORTANCE_DEFAULT
        ).apply {
            description = context.getString(R.string.reminder_channel_description)
        }
        manager.createNotificationChannel(channel)
    }

    private fun reminderChannelImportance(): Int? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return null
        val manager = context.getSystemService(NotificationManager::class.java) ?: return null
        return manager.getNotificationChannel(CHANNEL_ID)?.importance
    }

    companion object {
        internal const val CHANNEL_ID = "program-reminders"
        internal const val NOTIFICATIONS_DISABLED_REASON =
            ProgramReminderFailureReasonCodes.NOTIFICATIONS_DISABLED
        internal const val CHANNEL_DISABLED_REASON =
            ProgramReminderFailureReasonCodes.CHANNEL_DISABLED
    }
}

internal fun reminderRequestCode(reminderId: Long): Int = reminderId.hashCode()

/** Public so the app module can verify the intent round-trips through its parser. */
fun buildLiveChannelIntent(packageName: String, providerId: Long, channelId: Long): Intent? {
    if (providerId <= 0L || channelId <= 0L) return null
    val link = ExternalItemLink(ExternalItemType.LIVE, channelId, providerId, ExternalItemAction.PLAY)
    return Intent(Intent.ACTION_VIEW, ExternalItemLinkUri.build(link).toUri())
        .setPackage(packageName)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
}

internal fun reminderNotificationBlockedReason(
    notificationsEnabled: Boolean,
    channelImportance: Int?,
    hasPostNotificationsPermission: Boolean = true
): String? = when {
    !notificationsEnabled || !hasPostNotificationsPermission ->
        ProgramReminderNotifier.NOTIFICATIONS_DISABLED_REASON
    channelImportance == NotificationManager.IMPORTANCE_NONE ->
        ProgramReminderNotifier.CHANNEL_DISABLED_REASON
    else -> null
}
