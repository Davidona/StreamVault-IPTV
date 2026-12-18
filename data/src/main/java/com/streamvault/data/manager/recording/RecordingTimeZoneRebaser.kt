package com.streamvault.data.manager.recording

import android.content.Context
import com.streamvault.data.local.dao.RecordingRunDao
import com.streamvault.domain.model.RecordingRecurrence
import com.streamvault.domain.model.RecordingStatus
import com.streamvault.domain.model.Result
import com.streamvault.domain.util.rethrowIfCancellation
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import androidx.core.content.edit

/** Remembers the zone the pending recurring runs' wall-clock times were last computed in. */
interface RecordingZoneStore {
    var lastZoneId: String?

    /**
     * Zone a pending run was already rebased into during a pass that has not finished (a cut-short
     * or failed pass). The next pass skips the shift for such a run so it is never moved twice.
     */
    fun rowZoneId(runId: String): String?
    fun setRowZoneId(runId: String, zoneId: String)
    fun clearRowZoneIds()
}

class PrefsRecordingZoneStore(context: Context) : RecordingZoneStore {
    private val prefs = context.applicationContext
        .getSharedPreferences("recording_time_zone", Context.MODE_PRIVATE)

    override var lastZoneId: String?
        get() = prefs.getString(KEY_ZONE_ID, null)
        set(value) {
            prefs.edit { putString(KEY_ZONE_ID, value) }
        }

    override fun rowZoneId(runId: String): String? = prefs.getString(ROW_PREFIX + runId, null)

    override fun setRowZoneId(runId: String, zoneId: String) {
        // Synchronous: the marker must survive a process death right after the row was moved.
        prefs.edit(commit = true) { putString(ROW_PREFIX + runId, zoneId) }
    }

    override fun clearRowZoneIds() {
        val rowKeys = prefs.all.keys.filter { it.startsWith(ROW_PREFIX) }
        prefs.edit(commit = true) { rowKeys.forEach { remove(it) } }
    }

    private companion object {
        const val KEY_ZONE_ID = "last_zone_id"
        const val ROW_PREFIX = "row_zone_"
    }
}

/**
 * Pending recurring occurrences are stored as epoch millis computed in the zone that was active
 * when the previous run spawned them. After a time-zone change they would fire at the old
 * wall-clock time, so this moves each pending occurrence to the same local time in the new zone
 * and re-arms its alarm. Started and finished runs are never touched.
 */
@Singleton
class RecordingTimeZoneRebaser internal constructor(
    private val recordingRunDao: RecordingRunDao,
    private val alarmScheduler: RecordingAlarmScheduler,
    private val zoneStore: RecordingZoneStore,
    private val currentZone: () -> ZoneId,
    private val nowMs: () -> Long
) {
    /** One pass at a time, shared by the zone worker and the reconcile worker. */
    private val passMutex = Mutex()

    @Inject
    constructor(
        @dagger.hilt.android.qualifiers.ApplicationContext context: Context,
        recordingRunDao: RecordingRunDao,
        alarmScheduler: RecordingAlarmScheduler
    ) : this(
        recordingRunDao,
        alarmScheduler,
        PrefsRecordingZoneStore(context),
        { ZoneId.systemDefault() },
        { System.currentTimeMillis() }
    )

    /** Records the current zone when none is known yet, so a later change can be diffed. */
    fun seedIfAbsent() {
        if (zoneStore.lastZoneId == null) zoneStore.lastZoneId = currentZone().id
    }

    /** Returns the number of runs moved. Safe to call at any time; a no-op when the zone is unchanged. */
    suspend fun rebaseIfZoneChanged(): Int = passMutex.withLock { rebasePass() }

    private suspend fun rebasePass(): Int {
        val newZone = currentZone()
        val oldZone = zoneStore.lastZoneId
            ?.let { runCatching { ZoneId.of(it) }.getOrNull() }
        if (oldZone == null) {
            zoneStore.lastZoneId = newZone.id
            zoneStore.clearRowZoneIds()
            return 0
        }
        if (oldZone.id == newZone.id) {
            zoneStore.clearRowZoneIds()
            return 0
        }
        var moved = 0
        var failed = false
        val now = nowMs()
        for (run in recordingRunDao.getAlarmManagedScheduledRuns()) {
            if (run.recurrence == RecordingRecurrence.NONE || run.recurringRuleId.isNullOrBlank()) continue
            // A run moved by an earlier cut-short or failed pass is already in the new zone: never shift it
            // again, only make sure its alarm is armed.
            val alreadyMoved = zoneStore.rowZoneId(run.id) == newZone.id
            val window = if (alreadyMoved) {
                run.scheduledStartMs to run.scheduledEndMs
            } else {
                rebaseRecurringWindow(
                    run.scheduledStartMs, run.scheduledEndMs, run.recurrence, oldZone, newZone, now
                ) ?: continue
            }
            if (!alreadyMoved && window.first == run.scheduledStartMs) continue
            try {
                // The row write and its marker must not be split by a cancellation (REPLACE of the worker).
                val rowMoved = withContext(NonCancellable) {
                    // Re-read: the run may have started or been cancelled while we iterated.
                    val fresh = recordingRunDao.getById(run.id)
                        ?.takeIf { it.status == RecordingStatus.SCHEDULED && it.scheduledStartMs == run.scheduledStartMs }
                        ?: return@withContext false
                    if (!alreadyMoved) {
                        recordingRunDao.update(
                            fresh.copy(
                                scheduledStartMs = window.first,
                                scheduledEndMs = window.second,
                                alarmStartAtMs = window.first,
                                updatedAt = now
                            )
                        )
                        zoneStore.setRowZoneId(fresh.id, newZone.id)
                    }
                    if (fresh.scheduleEnabled) {
                        when (alarmScheduler.scheduleStart(fresh.id, window.first)) {
                            is Result.Error -> failed = true
                            else -> recordingRunDao.setExactAlarmArmed(fresh.id, true)
                        }
                    }
                    !alreadyMoved
                }
                if (rowMoved) moved++
            } catch (error: Throwable) {
                error.rethrowIfCancellation()
                failed = true
            }
        }
        // Keep the old zone on failure so the next worker run retries (moved rows are marked and skipped).
        if (!failed) {
            zoneStore.lastZoneId = newZone.id
            zoneStore.clearRowZoneIds()
        }
        return moved
    }
}

/**
 * Re-expresses a pending occurrence's local wall-clock time from [oldZone] in [newZone], keeping
 * the duration. If that instant is already over, steps forward by the recurrence period (calendar
 * arithmetic, so DST is respected) until the window is in the future. Returns start to end millis.
 */
internal fun rebaseRecurringWindow(
    startMs: Long,
    endMs: Long,
    recurrence: RecordingRecurrence,
    oldZone: ZoneId,
    newZone: ZoneId,
    nowMs: Long
): Pair<Long, Long>? {
    if (endMs <= startMs || recurrence == RecordingRecurrence.NONE) return null
    val duration = Duration.ofMillis(endMs - startMs)
    var start: ZonedDateTime = Instant.ofEpochMilli(startMs).atZone(oldZone)
        .toLocalDateTime().atZone(newZone)
    var guard = 0
    while (start.plus(duration).toInstant().toEpochMilli() <= nowMs && guard++ < 400) {
        start = when (recurrence) {
            RecordingRecurrence.DAILY -> start.plusDays(1)
            RecordingRecurrence.WEEKLY -> start.plusWeeks(1)
            RecordingRecurrence.NONE -> return null
        }
    }
    return start.toInstant().toEpochMilli() to start.plus(duration).toInstant().toEpochMilli()
}
