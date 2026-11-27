package com.streamvault.app.service

import android.content.Context
import android.os.Build
import android.util.Log
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/** Why a download host (the component that keeps the process alive while transfers run) is requested. */
internal enum class DownloadHostTrigger {
    /** The user just started or resumed a download from a visible screen. */
    USER_ACTION,

    /** The app became visible and finds queued, running or retrying downloads without a host. */
    APP_VISIBLE
}

enum class DownloadHost {
    /** JobScheduler user-initiated data transfer job: no dataSync 6 h/24 h cap (API 34+). */
    USER_INITIATED_JOB,

    /** The pre-existing dataSync foreground service. */
    FOREGROUND_SERVICE,

    /** Nothing is started; the path keeps its previous behaviour. */
    NONE
}

/**
 * First choice of host for a trigger. API 34+ always tries a UIDT job, which Android only accepts
 * while the app is visible; that holds for both triggers. Below API 34 only an explicit user action
 * starts the foreground service, exactly as before; the app-visible sweep is new and API 34+ only.
 */
internal fun selectDownloadHost(sdkInt: Int, trigger: DownloadHostTrigger): DownloadHost = when {
    sdkInt >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE -> DownloadHost.USER_INITIATED_JOB
    trigger == DownloadHostTrigger.USER_ACTION -> DownloadHost.FOREGROUND_SERVICE
    else -> DownloadHost.NONE
}

/**
 * Host used when JobScheduler rejects the UIDT job (RESULT_FAILURE because the app is not visible,
 * or a scheduler error). A user action keeps today's dataSync service so the download still gets a
 * host; the app-visible sweep starts nothing, since a background FGS start would be refused anyway.
 */
internal fun fallbackDownloadHost(trigger: DownloadHostTrigger): DownloadHost = when (trigger) {
    DownloadHostTrigger.USER_ACTION -> DownloadHost.FOREGROUND_SERVICE
    DownloadHostTrigger.APP_VISIBLE -> DownloadHost.NONE
}

/** Starts the right host for downloads; see [selectDownloadHost] and [fallbackDownloadHost]. */
@Singleton
class DownloadHostLauncher internal constructor(
    private val sdkInt: Int,
    private val scheduleUserInitiatedJob: () -> Boolean,
    private val startForegroundService: (downloadId: String?) -> Unit,
    private val logWarning: (String) -> Unit = {}
) {
    @Inject
    constructor(@ApplicationContext context: Context) : this(
        sdkInt = Build.VERSION.SDK_INT,
        scheduleUserInitiatedJob = {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE &&
                DownloadTransferJobService.schedule(context)
        },
        startForegroundService = { downloadId -> DownloadForegroundService.startDownload(context, downloadId) },
        logWarning = { message -> Log.w(TAG, message) }
    )

    fun startForUserAction(downloadId: String?): DownloadHost = start(DownloadHostTrigger.USER_ACTION, downloadId)

    fun startForVisibleApp(): DownloadHost = start(DownloadHostTrigger.APP_VISIBLE, downloadId = null)

    internal fun start(trigger: DownloadHostTrigger, downloadId: String?): DownloadHost {
        var host = selectDownloadHost(sdkInt, trigger)
        if (host == DownloadHost.USER_INITIATED_JOB) {
            val scheduled = runCatching(scheduleUserInitiatedJob).getOrElse { error ->
                logWarning("User-initiated download job rejected (${error.javaClass.simpleName})")
                false
            }
            if (scheduled) return host
            host = fallbackDownloadHost(trigger)
            logWarning("User-initiated download job not scheduled for $trigger; fallback=$host")
        }
        if (host == DownloadHost.FOREGROUND_SERVICE) {
            startForegroundService(downloadId)
        }
        return host
    }

    private companion object {
        const val TAG = "DownloadHostLauncher"
    }
}
