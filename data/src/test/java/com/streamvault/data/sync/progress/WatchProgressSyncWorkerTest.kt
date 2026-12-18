package com.streamvault.data.sync.progress

import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.manager.DriveSyncError
import org.junit.Test

class WatchProgressSyncWorkerTest {
    @Test
    fun `only network errors are retried`() {
        assertThat(WatchProgressSyncWorker.shouldRetry(DriveSyncError.NETWORK)).isTrue()
        assertThat(WatchProgressSyncWorker.shouldRetry(DriveSyncError.AUTH_FAILED)).isFalse()
        assertThat(WatchProgressSyncWorker.shouldRetry(DriveSyncError.NOT_SIGNED_IN)).isFalse()
        assertThat(WatchProgressSyncWorker.shouldRetry(null)).isFalse()
    }

    @Test
    fun `pull requests are throttled to one per minute`() {
        assertThat(WorkManagerWatchProgressScheduler.pullAllowed(0L, 1_000L)).isTrue()
        assertThat(WorkManagerWatchProgressScheduler.pullAllowed(1_000L, 30_000L)).isFalse()
        assertThat(WorkManagerWatchProgressScheduler.pullAllowed(1_000L, 61_000L)).isTrue()
    }

    @Test
    fun `a forced pull is never throttled and restarts the minute`() {
        var now = 1_000L
        var pulls = 0
        val scheduler = WorkManagerWatchProgressScheduler(
            context = org.mockito.kotlin.mock(),
            clock = { now },
            enqueuePull = { pulls++ },
        )
        scheduler.requestPull(force = false) // app came to the front, still signed out
        now = 7_000L
        scheduler.requestPull(force = false)
        assertThat(pulls).isEqualTo(1)
        scheduler.requestPull(force = true) // sign-in completed six seconds later
        assertThat(pulls).isEqualTo(2)
        now = 30_000L
        scheduler.requestPull(force = false)
        assertThat(pulls).isEqualTo(2)
    }
}
