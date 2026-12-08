package com.streamvault.feature.live.presentation.time

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import java.time.LocalDate
import java.time.ZoneId
import java.util.TimeZone
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * One process-wide receiver for time zone, wall-clock and date changes. Guide cells read the zone
 * through it, so it must not register a receiver per composable; it is registered once on the
 * application context and lives as long as the process.
 */
private object SystemClockChanges {
    private val changeCount = MutableStateFlow(0)

    @Volatile
    private var registered = false

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            // The framework refreshes the default zone asynchronously; make sure ZoneId.systemDefault()
            // already reflects the new zone when the guide recomposes.
            if (intent?.action == Intent.ACTION_TIMEZONE_CHANGED) {
                TimeZone.setDefault(null)
            }
            changeCount.update { it + 1 }
        }
    }

    fun observe(context: Context): StateFlow<Int> {
        if (!registered) {
            synchronized(this) {
                if (!registered) {
                    val filter = IntentFilter().apply {
                        addAction(Intent.ACTION_TIMEZONE_CHANGED)
                        addAction(Intent.ACTION_TIME_CHANGED)
                        addAction(Intent.ACTION_DATE_CHANGED)
                    }
                    ContextCompat.registerReceiver(
                        context.applicationContext,
                        receiver,
                        filter,
                        ContextCompat.RECEIVER_NOT_EXPORTED
                    )
                    registered = true
                }
            }
        }
        return changeCount.asStateFlow()
    }
}

/** Increments whenever the system time zone, wall clock or date changes, for keying `remember`. */
@Composable
private fun rememberSystemClockChangeCount(): Int {
    val context = LocalContext.current
    val changes = remember(context) { SystemClockChanges.observe(context) }
    val count by changes.collectAsState()
    return count
}

/** Current system [ZoneId] as Compose state; updates on time zone changes. */
@Composable
fun rememberSystemZoneId(): ZoneId {
    val changeCount = rememberSystemClockChangeCount()
    return remember(changeCount) { ZoneId.systemDefault() }
}

/** Today's date in [zoneId] as Compose state; updates on date, time and time zone changes. */
@Composable
fun rememberTodayDate(zoneId: ZoneId = rememberSystemZoneId()): LocalDate {
    val changeCount = rememberSystemClockChangeCount()
    return remember(changeCount, zoneId) { LocalDate.now(zoneId) }
}
