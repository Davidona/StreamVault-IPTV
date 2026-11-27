package com.streamvault.app.service

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class DownloadHostLauncherTest {

    @Test
    fun `API 34 and newer host user-started downloads in a user-initiated job`() {
        val launcher = launcher(sdkInt = 34, jobScheduled = true)

        assertThat(launcher.startForUserAction("download-1")).isEqualTo(DownloadHost.USER_INITIATED_JOB)
        assertThat(jobRequests).isEqualTo(1)
        assertThat(serviceStarts).isEmpty()
    }

    @Test
    fun `below API 34 user-started downloads keep the dataSync foreground service`() {
        val launcher = launcher(sdkInt = 33, jobScheduled = true)

        assertThat(launcher.startForUserAction("download-1")).isEqualTo(DownloadHost.FOREGROUND_SERVICE)
        assertThat(jobRequests).isEqualTo(0)
        assertThat(serviceStarts).containsExactly("download-1")
    }

    @Test
    fun `rejected job for a user action falls back to the foreground service`() {
        val launcher = launcher(sdkInt = 35, jobScheduled = false)

        assertThat(launcher.startForUserAction(null)).isEqualTo(DownloadHost.FOREGROUND_SERVICE)
        assertThat(jobRequests).isEqualTo(1)
        assertThat(serviceStarts).containsExactly(null)
    }

    @Test
    fun `scheduler exception for a user action falls back to the foreground service`() {
        val launcher = DownloadHostLauncher(
            sdkInt = 35,
            scheduleUserInitiatedJob = { throw IllegalStateException("scheduler unavailable") },
            startForegroundService = { serviceStarts += it }
        )

        assertThat(launcher.startForUserAction("download-2")).isEqualTo(DownloadHost.FOREGROUND_SERVICE)
        assertThat(serviceStarts).containsExactly("download-2")
    }

    @Test
    fun `app-visible sweep schedules a job on API 34 and newer`() {
        val launcher = launcher(sdkInt = 34, jobScheduled = true)

        assertThat(launcher.startForVisibleApp()).isEqualTo(DownloadHost.USER_INITIATED_JOB)
        assertThat(serviceStarts).isEmpty()
    }

    @Test
    fun `app-visible sweep never starts a foreground service`() {
        assertThat(launcher(sdkInt = 35, jobScheduled = false).startForVisibleApp()).isEqualTo(DownloadHost.NONE)
        assertThat(launcher(sdkInt = 33, jobScheduled = true).startForVisibleApp()).isEqualTo(DownloadHost.NONE)
        assertThat(serviceStarts).isEmpty()
    }

    @Test
    fun `host selection policy`() {
        assertThat(selectDownloadHost(33, DownloadHostTrigger.USER_ACTION)).isEqualTo(DownloadHost.FOREGROUND_SERVICE)
        assertThat(selectDownloadHost(33, DownloadHostTrigger.APP_VISIBLE)).isEqualTo(DownloadHost.NONE)
        assertThat(selectDownloadHost(34, DownloadHostTrigger.USER_ACTION)).isEqualTo(DownloadHost.USER_INITIATED_JOB)
        assertThat(selectDownloadHost(36, DownloadHostTrigger.APP_VISIBLE)).isEqualTo(DownloadHost.USER_INITIATED_JOB)
        assertThat(fallbackDownloadHost(DownloadHostTrigger.USER_ACTION)).isEqualTo(DownloadHost.FOREGROUND_SERVICE)
        assertThat(fallbackDownloadHost(DownloadHostTrigger.APP_VISIBLE)).isEqualTo(DownloadHost.NONE)
    }

    @Test
    fun `background recovery on API 34 and newer tries the job and leaves hosting to the worker when refused`() {
        assertThat(launcher(sdkInt = 34, jobScheduled = true).startForBackgroundRecovery())
            .isEqualTo(DownloadHost.USER_INITIATED_JOB)
        assertThat(launcher(sdkInt = 35, jobScheduled = false).startForBackgroundRecovery())
            .isEqualTo(DownloadHost.NONE)
        assertThat(jobRequests).isEqualTo(2)
        assertThat(serviceStarts).isEmpty()
    }

    @Test
    fun `background recovery starts the service only where background starts are allowed`() {
        assertThat(launcher(sdkInt = 30, jobScheduled = false).startForBackgroundRecovery())
            .isEqualTo(DownloadHost.FOREGROUND_SERVICE)
        assertThat(launcher(sdkInt = 31, jobScheduled = false).startForBackgroundRecovery())
            .isEqualTo(DownloadHost.NONE)
        assertThat(launcher(sdkInt = 33, jobScheduled = false).startForBackgroundRecovery())
            .isEqualTo(DownloadHost.NONE)
        assertThat(serviceStarts).containsExactly(null)
        assertThat(jobRequests).isEqualTo(0)
    }

    @Test
    fun `boot recovery below API 34 starts the dataSync service`() {
        assertThat(launcher(sdkInt = 33, jobScheduled = false).startForBootRecovery())
            .isEqualTo(DownloadHost.FOREGROUND_SERVICE)
        assertThat(serviceStarts).containsExactly(null)
    }

    @Test
    fun `boot recovery on API 34 and newer never starts a foreground service`() {
        assertThat(launcher(sdkInt = 35, jobScheduled = false).startForBootRecovery()).isEqualTo(DownloadHost.NONE)
        assertThat(serviceStarts).isEmpty()
    }

    @Test
    fun `a refused background service start reports no host instead of throwing`() {
        val launcher = DownloadHostLauncher(
            sdkInt = 33,
            scheduleUserInitiatedJob = { true },
            startForegroundService = { throw IllegalStateException("not allowed") }
        )

        assertThat(launcher.startForBootRecovery()).isEqualTo(DownloadHost.NONE)
    }

    private var jobRequests = 0
    private val serviceStarts = mutableListOf<String?>()

    private fun launcher(sdkInt: Int, jobScheduled: Boolean) = DownloadHostLauncher(
        sdkInt = sdkInt,
        scheduleUserInitiatedJob = {
            jobRequests++
            jobScheduled
        },
        startForegroundService = { serviceStarts += it }
    )
}
