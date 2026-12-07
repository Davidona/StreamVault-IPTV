package com.streamvault.data.manager.reminder

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ProgramReminderAlarmReceiverTest {

    @Test
    fun `delivery failure enqueues the restore worker and does not throw`() = runBlocking {
        var enqueued = 0
        ProgramReminderAlarmReceiver.deliverOrScheduleRetry(
            deliver = { throw IllegalStateException("database is locked") },
            enqueueRetry = { enqueued++ }
        )
        assertThat(enqueued).isEqualTo(1)
    }

    @Test
    fun `successful delivery does not enqueue a retry`() = runBlocking {
        var enqueued = 0
        ProgramReminderAlarmReceiver.deliverOrScheduleRetry(
            deliver = { },
            enqueueRetry = { enqueued++ }
        )
        assertThat(enqueued).isEqualTo(0)
    }

    @Test
    fun `retry enqueue failure is swallowed`() = runBlocking {
        ProgramReminderAlarmReceiver.deliverOrScheduleRetry(
            deliver = { throw RuntimeException("boom") },
            enqueueRetry = { throw IllegalStateException("WorkManager not initialized") }
        )
    }

    @Test
    fun `cancellation is rethrown and does not enqueue`() {
        var enqueued = 0
        assertThrows(CancellationException::class.java) {
            runBlocking {
                ProgramReminderAlarmReceiver.deliverOrScheduleRetry(
                    deliver = { throw CancellationException("cancelled") },
                    enqueueRetry = { enqueued++ }
                )
            }
        }
        assertThat(enqueued).isEqualTo(0)
    }
}
