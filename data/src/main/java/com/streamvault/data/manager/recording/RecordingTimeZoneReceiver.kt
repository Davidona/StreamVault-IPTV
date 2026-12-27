package com.streamvault.data.manager.recording

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.streamvault.data.sync.progress.WatchProgressSyncWorker

/** Re-bases pending recurring recordings when the device time zone or clock changes, and tells Drive sync. */
class RecordingTimeZoneReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_TIMEZONE_CHANGED -> RecordingTimeZoneWorker.enqueue(context)
            Intent.ACTION_TIME_CHANGED -> {
                RecordingTimeZoneWorker.enqueue(context)
                // Drive sync corrects watch times by how far this clock was off.
                WatchProgressSyncWorker.requestClockReset(context)
            }
        }
    }
}
