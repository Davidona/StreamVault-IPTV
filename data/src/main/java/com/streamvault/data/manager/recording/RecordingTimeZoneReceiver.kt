package com.streamvault.data.manager.recording

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Re-bases pending recurring recordings when the device time zone or clock changes. */
class RecordingTimeZoneReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_TIMEZONE_CHANGED,
            Intent.ACTION_TIME_CHANGED -> RecordingTimeZoneWorker.enqueue(context)
        }
    }
}
