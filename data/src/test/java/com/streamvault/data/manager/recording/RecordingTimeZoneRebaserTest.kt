package com.streamvault.data.manager.recording

import com.google.common.truth.Truth.assertThat
import com.streamvault.data.local.dao.RecordingRunDao
import com.streamvault.data.local.entity.RecordingRunEntity
import com.streamvault.domain.model.RecordingFailureCategory
import com.streamvault.domain.model.RecordingRecurrence
import com.streamvault.domain.model.RecordingSourceType
import com.streamvault.domain.model.RecordingStatus
import com.streamvault.domain.model.Result
import java.time.LocalDateTime
import java.time.ZoneId
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.argumentCaptor
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever

class RecordingTimeZoneRebaserTest {
    private val tokyo = ZoneId.of("Asia/Tokyo")
    private val london = ZoneId.of("Europe/London")
    private val hour = 3_600_000L

    private fun ms(zone: ZoneId, y: Int, m: Int, d: Int, h: Int) =
        LocalDateTime.of(y, m, d, h, 0).atZone(zone).toInstant().toEpochMilli()

    @Test
    fun `daily 2000 Tokyo moves to 2000 London`() {
        val now = ms(tokyo, 2026, 1, 1, 0)
        val start = ms(tokyo, 2026, 1, 10, 20)
        val window = rebaseRecurringWindow(start, start + hour, RecordingRecurrence.DAILY, tokyo, london, now)!!
        assertThat(window.first).isEqualTo(ms(london, 2026, 1, 10, 20))
        assertThat(window.second - window.first).isEqualTo(hour)
    }

    @Test
    fun `window already over in the new zone steps forward by the recurrence`() {
        // 20:00 London on 10 Jan = 05:00 Tokyo on 11 Jan; "now" is 21:30 London so that is over.
        val start = ms(london, 2026, 1, 10, 20)
        val now = ms(london, 2026, 1, 10, 21) + hour / 2
        val window = rebaseRecurringWindow(start, start + hour, RecordingRecurrence.DAILY, london, london, now)!!
        assertThat(window.first).isEqualTo(ms(london, 2026, 1, 11, 20))
        val weekly = rebaseRecurringWindow(start, start + hour, RecordingRecurrence.WEEKLY, london, london, now)!!
        assertThat(weekly.first).isEqualTo(ms(london, 2026, 1, 17, 20))
    }

    @Test
    fun `new zone across DST keeps wall clock time`() {
        // 20:00 in Tokyo on 28 March becomes 20:00 London (GMT); on 30 March London is on BST.
        val now = ms(tokyo, 2026, 3, 1, 0)
        val start = ms(tokyo, 2026, 3, 30, 20)
        val window = rebaseRecurringWindow(start, start + hour, RecordingRecurrence.DAILY, tokyo, london, now)!!
        assertThat(window.first).isEqualTo(ms(london, 2026, 3, 30, 20))
        assertThat(window.first).isEqualTo(ms(london, 2026, 3, 30, 19) + hour)
    }

    @Test
    fun `non recurring or invalid window is ignored`() {
        assertThat(rebaseRecurringWindow(1, 2, RecordingRecurrence.NONE, tokyo, london, 0)).isNull()
        assertThat(rebaseRecurringWindow(5, 5, RecordingRecurrence.DAILY, tokyo, london, 0)).isNull()
    }

    private class FakeStore(override var lastZoneId: String?) : RecordingZoneStore {
        val rows = mutableMapOf<String, String>()
        override fun rowZoneId(runId: String): String? = rows[runId]
        override fun setRowZoneId(runId: String, zoneId: String) { rows[runId] = zoneId }
        override fun clearRowZoneIds() = rows.clear()
    }

    private fun run(id: String, start: Long, recurrence: RecordingRecurrence = RecordingRecurrence.DAILY,
                    status: RecordingStatus = RecordingStatus.SCHEDULED) = RecordingRunEntity(
        id = id, scheduleId = 1L, providerId = 1L, channelId = 1L, channelName = "c",
        streamUrl = "u", scheduledStartMs = start, scheduledEndMs = start + hour,
        recurrence = recurrence, recurringRuleId = if (recurrence == RecordingRecurrence.NONE) null else "rule",
        status = status, sourceType = RecordingSourceType.UNKNOWN, headersJson = "{}",
        failureCategory = RecordingFailureCategory.NONE, scheduleEnabled = true, alarmStartAtMs = start
    )

    @Test
    fun `zone change rebases pending recurring run and re-arms its alarm`() = runBlocking<Unit> {
        val now = ms(tokyo, 2026, 1, 1, 0)
        val pending = run("a", ms(tokyo, 2026, 1, 10, 20))
        val oneOff = run("b", ms(tokyo, 2026, 1, 10, 20), RecordingRecurrence.NONE)
        val dao = mock<RecordingRunDao>()
        whenever(dao.getAlarmManagedScheduledRuns()).thenReturn(listOf(pending, oneOff))
        whenever(dao.getById("a")).thenReturn(pending)
        val alarms = mock<RecordingAlarmScheduler>()
        whenever(alarms.scheduleStart(any(), any())).thenReturn(Result.success(Unit))
        val store = FakeStore(tokyo.id)

        val moved = RecordingTimeZoneRebaser(dao, alarms, store, { london }, { now }).rebaseIfZoneChanged()

        val expected = ms(london, 2026, 1, 10, 20)
        assertThat(moved).isEqualTo(1)
        val captor = argumentCaptor<RecordingRunEntity>()
        verify(dao).update(captor.capture())
        assertThat(captor.firstValue.id).isEqualTo("a")
        assertThat(captor.firstValue.scheduledStartMs).isEqualTo(expected)
        assertThat(captor.firstValue.scheduledEndMs).isEqualTo(expected + hour)
        assertThat(captor.firstValue.alarmStartAtMs).isEqualTo(expected)
        verify(alarms).scheduleStart("a", expected)
        verify(alarms, never()).scheduleStart(eq("b"), any())
        assertThat(store.lastZoneId).isEqualTo(london.id)
    }

    @Test
    fun `run that started meanwhile is left untouched`() = runBlocking<Unit> {
        val pending = run("a", ms(tokyo, 2026, 1, 10, 20))
        val dao = mock<RecordingRunDao>()
        whenever(dao.getAlarmManagedScheduledRuns()).thenReturn(listOf(pending))
        whenever(dao.getById("a")).thenReturn(pending.copy(status = RecordingStatus.RECORDING))
        val alarms = mock<RecordingAlarmScheduler>()

        val moved = RecordingTimeZoneRebaser(
            dao, alarms, FakeStore(tokyo.id), { london }, { ms(tokyo, 2026, 1, 1, 0) }
        ).rebaseIfZoneChanged()

        assertThat(moved).isEqualTo(0)
        verify(dao, never()).update(any())
        verify(alarms, never()).scheduleStart(any(), any())
    }

    @Test
    fun `unchanged or unknown previous zone does nothing but records the zone`() = runBlocking<Unit> {
        val dao = mock<RecordingRunDao>()
        val alarms = mock<RecordingAlarmScheduler>()
        val same = FakeStore(london.id)
        assertThat(RecordingTimeZoneRebaser(dao, alarms, same, { london }, { 0L }).rebaseIfZoneChanged()).isEqualTo(0)
        val unknown = FakeStore(null)
        assertThat(RecordingTimeZoneRebaser(dao, alarms, unknown, { london }, { 0L }).rebaseIfZoneChanged()).isEqualTo(0)
        assertThat(unknown.lastZoneId).isEqualTo(london.id)
        verify(dao, never()).getAlarmManagedScheduledRuns()
    }

    @Test
    fun `alarm failure keeps old zone so a retry happens`() = runBlocking<Unit> {
        val pending = run("a", ms(tokyo, 2026, 1, 10, 20))
        val dao = mock<RecordingRunDao>()
        whenever(dao.getAlarmManagedScheduledRuns()).thenReturn(listOf(pending))
        whenever(dao.getById("a")).thenReturn(pending)
        val alarms = mock<RecordingAlarmScheduler>()
        whenever(alarms.scheduleStart(any(), any())).thenReturn(Result.error("nope"))
        val store = FakeStore(tokyo.id)
        RecordingTimeZoneRebaser(dao, alarms, store, { london }, { ms(tokyo, 2026, 1, 1, 0) }).rebaseIfZoneChanged()
        assertThat(store.lastZoneId).isEqualTo(tokyo.id)
    }

    @Test
    fun `retry after a failed pass does not shift an already moved run again`() = runBlocking<Unit> {
        val now = ms(tokyo, 2026, 1, 1, 0)
        val first = run("a", ms(tokyo, 2026, 1, 10, 20))
        val second = run("b", ms(tokyo, 2026, 1, 10, 20))
        val moved = first.copy(scheduledStartMs = ms(london, 2026, 1, 10, 20), scheduledEndMs = ms(london, 2026, 1, 10, 20) + hour)
        val dao = mock<RecordingRunDao>()
        val alarms = mock<RecordingAlarmScheduler>()
        // Pass one moves "a" and then fails on "b"'s alarm.
        whenever(dao.getAlarmManagedScheduledRuns()).thenReturn(listOf(first, second))
        whenever(dao.getById("a")).thenReturn(first)
        whenever(dao.getById("b")).thenReturn(second)
        whenever(alarms.scheduleStart(eq("a"), any())).thenReturn(Result.success(Unit))
        whenever(alarms.scheduleStart(eq("b"), any())).thenReturn(Result.error("nope"))
        val store = FakeStore(tokyo.id)
        val rebaser = RecordingTimeZoneRebaser(dao, alarms, store, { london }, { now })
        rebaser.rebaseIfZoneChanged()
        assertThat(store.lastZoneId).isEqualTo(tokyo.id)

        // Pass two sees "a" at its already-moved time and must leave it there.
        whenever(dao.getAlarmManagedScheduledRuns()).thenReturn(listOf(moved, second))
        whenever(dao.getById("a")).thenReturn(moved)
        whenever(alarms.scheduleStart(eq("b"), any())).thenReturn(Result.success(Unit))
        val movedAgain = rebaser.rebaseIfZoneChanged()

        // Both runs were already moved by pass one; pass two only re-arms the alarm of "b".
        assertThat(movedAgain).isEqualTo(0)
        val captor = argumentCaptor<RecordingRunEntity>()
        verify(dao, org.mockito.kotlin.times(2)).update(captor.capture())
        assertThat(captor.allValues.count { it.id == "a" }).isEqualTo(1)
        verify(alarms, org.mockito.kotlin.times(2)).scheduleStart(eq("b"), any())
        assertThat(store.lastZoneId).isEqualTo(london.id)
        assertThat(store.rows).isEmpty()
    }
}
