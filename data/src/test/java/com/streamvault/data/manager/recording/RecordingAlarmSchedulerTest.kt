package com.streamvault.data.manager.recording

import android.app.AlarmManager
import android.content.Context
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf

@RunWith(RobolectricTestRunner::class)
class RecordingAlarmSchedulerTest {
    private val context: Context = RuntimeEnvironment.getApplication()
    private val manager get() = context.getSystemService(AlarmManager::class.java)

    @Test
    fun `start alarm is an alarm clock with a show intent`() {
        val scheduler = RecordingAlarmScheduler(context)
        scheduler.scheduleStart("rec-1", 5_000_000_000_000L)

        val alarm = shadowOf(manager).nextScheduledAlarm!!
        assertThat(alarm).isNotNull()
        assertThat(alarm.showIntent).isNotNull()
        assertThat(alarm.triggerAtMs).isEqualTo(5_000_000_000_000L)
    }

    @Test
    fun `stop backstop stays a plain exact allow-while-idle alarm`() {
        val scheduler = RecordingAlarmScheduler(context)
        scheduler.scheduleStop("rec-1", 5_000_000_000_000L)

        val alarm = shadowOf(manager).nextScheduledAlarm!!
        assertThat(alarm).isNotNull()
        assertThat(alarm.showIntent).isNull()
        assertThat(alarm.isAllowWhileIdle).isTrue()
    }

    @Test
    fun `cancel removes the alarm clock start alarm`() {
        val scheduler = RecordingAlarmScheduler(context)
        scheduler.scheduleStart("rec-1", 5_000_000_000_000L)
        scheduler.cancel("rec-1")
        assertThat(shadowOf(manager).nextScheduledAlarm).isNull()
    }
}
