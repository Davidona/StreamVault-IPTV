package com.streamvault.app.player.external

import android.app.Activity
import android.content.ComponentName
import android.content.Intent
import android.os.Bundle
import com.streamvault.feature.playback.api.ExternalPlaybackReport

/*
 * How players take a start position and report where they stopped:
 * MX Player and Just Player: "return_result" and "position" in; "position", "duration" (int) and
 * "end_by" back. mpv-android: "position" in; "position" and "duration" back. VLC: "position" (long)
 * and "from_start" in; "extra_position" and "extra_duration" (long) back. Vimu: "startfrom" in; its
 * own result action and codes, with "position" and "duration". All times are milliseconds.
 */

private const val VLC_PACKAGE = "org.videolan.vlc"

/** MX Player only answers for http(s) streams when this activity is named. */
private val mxPlayerActivities = mapOf(
    "com.mxtech.videoplayer.ad" to "com.mxtech.videoplayer.ad.ActivityScreen",
    "com.mxtech.videoplayer.pro" to "com.mxtech.videoplayer.ActivityScreen"
)

internal fun mxPlayerResultComponent(packageName: String?): ComponentName? =
    mxPlayerActivities[packageName]?.let { ComponentName(checkNotNull(packageName), it) }

/**
 * Asks for a result and passes the start position: null sends none, so the player keeps its own
 * habit, and 0 starts from the beginning. [targetPackage] is null when a picker chooses the app.
 */
internal fun Intent.putResumeExtras(startPositionMs: Long?, targetPackage: String?) {
    putExtra("return_result", true)
    if (startPositionMs == null) return
    val position = startPositionMs.coerceIn(0L, Int.MAX_VALUE.toLong())
    if (targetPackage == VLC_PACKAGE) putExtra("position", position) else putExtra("position", position.toInt())
    putExtra("startfrom", position.toInt())
    if (position == 0L) putExtra("from_start", true)
}

/** Gives the apps that read another type their own extras when picked in a chooser. */
internal fun Intent.putChooserReplacementExtras(startPositionMs: Long?) {
    if (startPositionMs == null) return
    val vlc = Bundle().apply { putLong("position", startPositionMs.coerceAtLeast(0L)) }
    putExtra(Intent.EXTRA_REPLACEMENT_EXTRAS, Bundle().apply { putBundle(VLC_PACKAGE, vlc) })
}

private const val VIMU_RESULT_ACTION = "net.gtvbox.videoplayer.result"
private const val VIMU_RESULT_COMPLETED = Activity.RESULT_FIRST_USER
private const val VIMU_RESULT_INTERRUPTED = Activity.RESULT_CANCELED

/** What the player said on closing; null for a player that says nothing usable. */
internal fun parseExternalPlayerResult(resultCode: Int, data: Intent?): ExternalPlaybackReport? {
    if (data == null) return null
    // Extras come from another app and may not even unparcel.
    return runCatching<ExternalPlaybackReport?> {
        val vimu = data.action == VIMU_RESULT_ACTION
        if (vimu && resultCode == VIMU_RESULT_COMPLETED) {
            return@runCatching ExternalPlaybackReport(null, null, completed = true)
        }
        if (vimu && resultCode != VIMU_RESULT_INTERRUPTED) return@runCatching null
        val extras = data.extras ?: return@runCatching null
        @Suppress("DEPRECATION")
        fun time(vararg keys: String): Long? = keys.firstNotNullOfOrNull { key ->
            when (val value = extras.get(key)) {
                is Int -> value.toLong()
                is Long -> value
                else -> null
            }?.takeIf { it >= 0L }
        }
        val position = time("extra_position", "position")
        val duration = time("extra_duration", "duration")
        val completed = extras.getString("end_by") == "playback_completion"
        if (!completed && position == null) null else ExternalPlaybackReport(position, duration, completed)
    }.getOrNull()
}
