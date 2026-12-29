package com.streamvault.data.manager

import android.content.Context
import android.database.sqlite.SQLiteException
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.util.Log
import androidx.annotation.StringRes
import androidx.core.net.toUri
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import com.streamvault.data.local.dao.ChannelDao
import com.streamvault.data.R
import com.streamvault.domain.settings.PlaybackConnectionType
import com.streamvault.domain.settings.PlaybackQualityLimit
import com.streamvault.domain.settings.PlaybackQualityPolicyInput
import com.streamvault.domain.settings.PlaybackQualityPolicyResolver
import com.streamvault.domain.settings.PlaybackQualityPreferenceScope
import com.streamvault.domain.settings.getPlaybackQualityPreference
import com.streamvault.data.local.DatabaseTransactionRunner
import com.streamvault.data.local.dao.ProviderDao
import com.streamvault.data.local.dao.ProviderSnapshotDao
import com.streamvault.data.local.dao.RecordingRunDao
import com.streamvault.data.local.dao.RecordingScheduleDao
import com.streamvault.data.local.dao.RecordingStorageDao
import com.streamvault.data.local.entity.RecordingRunEntity
import com.streamvault.data.local.entity.RecordingScheduleEntity
import com.streamvault.data.local.entity.RecordingStorageEntity
import com.streamvault.data.manager.recording.CaptureProgress
import com.streamvault.data.manager.recording.HlsLiveCaptureEngine
import com.streamvault.data.manager.recording.InsufficientRecordingStorageException
import com.streamvault.data.manager.recording.RecordingStorageMonitor
import com.streamvault.data.manager.recording.availableBytesFor
import com.streamvault.data.manager.recording.RecordingAlarmScheduler
import com.streamvault.data.manager.recording.RecordingForegroundService
import com.streamvault.data.manager.recording.RecordingOutputTarget
import com.streamvault.data.manager.recording.RecordingProgressThrottle
import com.streamvault.data.manager.recording.RecordingServiceLauncher
import com.streamvault.data.manager.recording.RecordingSourceResolver
import com.streamvault.data.manager.recording.RecordingNetworkProfile
import com.streamvault.data.manager.recording.ResolvedRecordingSource
import com.streamvault.data.manager.recording.SmbRecordingCredentials
import com.streamvault.data.manager.recording.SmbRecordingStorage
import com.streamvault.data.manager.recording.TsPassThroughCaptureEngine
import com.streamvault.data.manager.recording.UnexpectedRecordingStreamEndException
import com.streamvault.data.manager.recording.UnsupportedRecordingException
import com.streamvault.data.manager.recording.reportsConnectionLimit
import com.streamvault.data.manager.recording.SKIPPED_BY_USER_REASON
import com.streamvault.data.manager.recording.REPLACED_BY_REASON_PREFIX
import com.streamvault.data.manager.recording.recordingMessageText
import com.streamvault.data.manager.recording.displayedRecordingFailureReason
import com.streamvault.data.platform.DataSyncInterval
import com.streamvault.data.platform.DataSyncQuotaOwner
import com.streamvault.data.platform.DataSyncTimeAllowance
import com.streamvault.data.preferences.PreferencesRepository
import com.streamvault.data.security.AndroidKeystoreCredentialCrypto
import com.streamvault.data.security.CredentialCrypto
import com.streamvault.data.util.runSuspendCatching
import com.streamvault.data.manager.recording.asPersistenceValues
import com.streamvault.data.manager.recording.createOutputTarget
import com.streamvault.data.manager.recording.decodeSmbCredentials
import com.streamvault.data.manager.recording.deleteOutputTarget
import com.streamvault.data.manager.recording.encodeEncrypted
import com.streamvault.data.manager.recording.encryptedSmbCredentials
import com.streamvault.data.manager.recording.headersFromJson
import com.streamvault.data.manager.recording.headersToJson
import com.streamvault.data.manager.recording.BACKGROUND_START_REFUSED_REASON
import com.streamvault.data.manager.recording.STREAM_ENDED_EARLY_REASON
import com.streamvault.data.manager.recording.isFileSizeLimitFailure
import com.streamvault.data.manager.recording.inferFailureCategory
import com.streamvault.data.manager.recording.recordingFailureNotificationTextRes
import com.streamvault.data.manager.recording.resolveStorageDetails
import com.streamvault.data.manager.recording.sanitizeRecordingFileName
import com.streamvault.data.manager.recording.toEntity
import com.streamvault.data.manager.recording.isShareUnreachable
import com.streamvault.data.manager.recording.smbShareOf
import com.streamvault.data.manager.recording.toDomain
import com.streamvault.domain.manager.ActiveRecordingConnection
import com.streamvault.domain.manager.ConnectionBlocker
import com.streamvault.domain.manager.ConnectionChange
import com.streamvault.domain.manager.RecordingManager
import com.streamvault.domain.manager.SCHEDULED_CONFLICT_DECISION_TIMEOUT_MS
import com.streamvault.domain.manager.ScheduledRecordingConflict
import com.streamvault.domain.manager.connectionsInUseAfter
import com.streamvault.domain.model.ProviderConnectionInUseException
import com.streamvault.domain.model.ExactRecordingAlarmAccessException
import com.streamvault.domain.model.RecordingConflictException
import com.streamvault.domain.util.LivePlaybackSessionRegistry
import com.streamvault.domain.model.RecordingFailureCategory
import com.streamvault.domain.model.RecordingFileNotDeletedException
import com.streamvault.domain.model.RecordingItem
import com.streamvault.domain.model.RecordingRecurrence
import com.streamvault.domain.model.RecordingReconciliationResult
import com.streamvault.domain.model.RecordingReconciliationRowFailure
import com.streamvault.domain.model.RecordingReconciliationSummary
import com.streamvault.domain.model.RecordingRequest
import com.streamvault.domain.model.RecordingSmbStorageConfig
import com.streamvault.domain.model.RecordingSourceType
import com.streamvault.domain.model.RecordingStatus
import com.streamvault.domain.model.RecordingStorageConfig
import com.streamvault.domain.model.RecordingStorageState
import com.streamvault.domain.model.RecordingWifiRequiredException
import com.streamvault.domain.model.RecordingFailureReasonCodes
import com.streamvault.domain.model.LivePlaybackIdentity
import com.streamvault.domain.model.Result
import com.streamvault.domain.util.LivePlaybackCaptureBackpressureException
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

private const val TAG = "RecordingManager"
private const val MIN_FREE_SPACE_BYTES = 512L * 1024L * 1024L // 512 MB

internal fun isTransientRecordingReconciliationFailure(error: Throwable): Boolean = when (error) {
    is IOException -> true
    is SQLiteException -> {
        val message = error.message.orEmpty()
        message.contains("locked", ignoreCase = true) ||
            message.contains("busy", ignoreCase = true)
    }
    else -> false
}
internal const val SCHEDULED_CONFLICT_SKIPPED_MESSAGE =
    "Skipped: you chose to keep watching another channel on your only connection."
internal const val WINDOW_ALREADY_ENDED_REASON = "The scheduled recording window had already ended when the recording was due to start."
internal const val PROVIDER_CONNECTION_LIMIT_MESSAGE = "Recording exceeds the provider connection limit for this account."
internal const val WIFI_REQUIRED_REASON = "Recording requires Wi-Fi but device is not on Wi-Fi."
private const val FAILURE_NOTIFICATION_CHANNEL_ID = "streamvault_recording_failure"
private const val FAILURE_NOTIFICATION_ID_BASE = 5000
private const val FAILURE_NOTIFICATION_SUMMARY_ID = 5001
private const val FAILURE_NOTIFICATION_GROUP = "streamvault_recording_failures"
private const val FOREGROUND_SERVICE_TIMEOUT_REASON = RecordingFailureReasonCodes.FOREGROUND_SERVICE_TIME_LIMIT
private const val TIME_LIMIT_NOTIFICATION_ID_BASE = 5100
internal const val INTERRUPTED_RESUMED_REASON =
    "Recording was interrupted after the app process stopped. The rest of the recording continues in a new part."
/** An interrupted recording is resumed only when at least this much of its window remains. */
private const val MIN_RESUME_WINDOW_MS = 60_000L
/** Waits between attempts to start a scheduled recording: about 14 minutes in all. */
private val START_RETRY_DELAYS_MS = listOf(15_000L, 30_000L) + List(13) { 60_000L }

/** Something that may well be in order a little later stops a scheduled recording from starting. */
private class RecordingStartBlockedException(
    message: String,
    val category: RecordingFailureCategory
) : IOException(message)

internal class ActiveCapture(private val job: Job) {
    private val cancellationRequested = AtomicBoolean(false)

    val isActive: Boolean
        get() = job.isActive

    suspend fun cancelAndJoin() {
        if (cancellationRequested.compareAndSet(false, true)) {
            job.cancel()
        }
        job.join()
    }
}

@Singleton
class RecordingManagerImpl @Inject constructor(
    @ApplicationContext private val context: Context,
    private val gson: Gson,
    private val transactionRunner: DatabaseTransactionRunner,
    private val providerDao: ProviderDao,
    private val recordingScheduleDao: RecordingScheduleDao,
    private val recordingRunDao: RecordingRunDao,
    private val recordingStorageDao: RecordingStorageDao,
    private val recordingSourceResolver: RecordingSourceResolver,
    private val tsPassThroughCaptureEngine: TsPassThroughCaptureEngine,
    private val hlsLiveCaptureEngine: HlsLiveCaptureEngine,
    private val alarmScheduler: RecordingAlarmScheduler,
    private val preferencesRepository: PreferencesRepository,
    private val recordingServiceLauncher: RecordingServiceLauncher,
    private val providerSnapshotDao: ProviderSnapshotDao? = null,
    private val dataSyncQuotaOwner: DataSyncQuotaOwner? = null,
    private val credentialCrypto: CredentialCrypto = AndroidKeystoreCredentialCrypto(context),
    private val livePlaybackSessionRegistry: LivePlaybackSessionRegistry = LivePlaybackSessionRegistry(),
    private val channelDao: ChannelDao? = null
) : RecordingManager {

    private val scopeExceptionHandler = CoroutineExceptionHandler { _, error ->
        Log.e(TAG, "Unhandled recording failure (${error.javaClass.simpleName})")
    }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO + scopeExceptionHandler)
    private val activeJobs = mutableMapOf<String, ActiveCapture>()
    private val activeJobsMutex = Mutex()
    private val foregroundServiceTimeoutRecordingIds = ConcurrentHashMap.newKeySet<String>()
    private val promotingRecordingIds = ConcurrentHashMap.newKeySet<String>()
    /**
     * Runs whose capture was started by this process. A RECORDING row outside this set was left by
     * a previous process, and starting capture for it would reopen (truncate) the partial output.
     */
    private val runsStartedThisProcess = ConcurrentHashMap.newKeySet<String>()
    /** Runs ended because their provider is being deleted; no capture may start for them any more. */
    private val releasedRunIds = ConcurrentHashMap.newKeySet<String>()
    private val recordingMutex = Mutex()
    private val scheduledConflictEvents = MutableSharedFlow<ScheduledRecordingConflict>(extraBufferCapacity = 4)
    /** How long a due scheduled recording waits for the player's answer; tests shorten it. */
    internal var scheduledConflictTimeoutMs: Long = SCHEDULED_CONFLICT_DECISION_TIMEOUT_MS
    private val pendingScheduledConflicts = ConcurrentHashMap<String, CompletableDeferred<Boolean>>()
    /** Tests shorten these. */
    internal var startRetryDelaysMs: List<Long> = START_RETRY_DELAYS_MS
    /** Deletes the file of an expired recording; tests replace it. */
    internal var expiredOutputDeleter: (RecordingRunEntity, (Throwable) -> Unit) -> Boolean =
        { run, onSmbFailure -> deleteRunOutput(run, onSmbFailure) }
    private val legacyStateFile by lazy { File(File(context.filesDir, "recordings"), "recordings_state.json") }

    init {
        scope.launch {
            migrateLegacyStateIfNeeded()
            ensureStorageState()
            reconcileRecordingState()
        }
    }

    private fun isOnWifi(): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        return caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
    }

    /** The limits playback of this channel would use, so a recording gets the same quality. */
    private suspend fun resolveRecordingQualityLimit(providerId: Long, channelId: Long): PlaybackQualityLimit {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        val caps = cm?.activeNetwork?.let { cm.getNetworkCapabilities(it) }
        val connection = when {
            caps?.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) == true -> PlaybackConnectionType.ETHERNET
            caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true -> PlaybackConnectionType.WIFI
            else -> PlaybackConnectionType.UNCLASSIFIED
        }
        val channel = channelDao?.getById(channelId)?.takeIf { it.providerId == providerId }
        return PlaybackQualityPolicyResolver.resolve(
            PlaybackQualityPolicyInput(
                preferences = preferencesRepository.playbackQualityPreferences.first(),
                connection = connection,
                providerDefault = providerId.takeIf { it > 0L }?.let { id ->
                    preferencesRepository
                        .getPlaybackQualityPreference(PlaybackQualityPreferenceScope.providerDefault(id))
                        .first()
                },
                contentPreference = channel?.let {
                    preferencesRepository.getPlaybackQualityPreference(
                        scope = PlaybackQualityPreferenceScope.liveChannel(providerId, it.streamId),
                        fallback = PlaybackQualityPreferenceScope.liveChannelGroup(providerId, it.logicalGroupId)
                    ).first()
                }
            )
        ).limit
    }

    override fun observeRecordingItems(): Flow<List<RecordingItem>> =
        recordingRunDao.observeAll().map { runs -> runs.map { it.toDomain().withDisplayedFailureReason() } }

    // Progress writes re-emit every run; only a count change should re-post the service notification.
    override fun observeActiveRecordingCount(): Flow<Int> =
        recordingRunDao.observeAll()
            .map { runs -> runs.count { it.status == RecordingStatus.RECORDING } }
            .distinctUntilChanged()

    override fun observeStorageState(): Flow<RecordingStorageState> =
        recordingStorageDao.observe().map { entity ->
            (entity ?: ensureStorageStateSync()).toDomain(credentialCrypto)
        }

    override suspend fun startManualRecording(request: RecordingRequest): Result<RecordingItem> = withContext(Dispatchers.IO) {
        // Do not log exception messages here: source and storage errors can contain credentials.
        var failureStage = "storage"
        runSuspendCatching {
            val storage = ensureStorageStateSync()
            if (!storage.isWritable) {
                Log.w(TAG, "Manual recording failed at storage validation")
                return@withContext userError("Recording storage is not writable.")
            }
            // The setting is checked at the start only; a running capture outlives a network change.
            if (preferencesRepository.recordingWifiOnly.first() && !isOnWifi()) {
                return@withContext userError(WIFI_REQUIRED_REASON, RecordingWifiRequiredException(WIFI_REQUIRED_REASON))
            }
            // A manual recording needs no exact alarm: the capture ends itself at the scheduled
            // end, and the stop alarm is only a backstop that falls back to an inexact alarm.
            failureStage = "recording_window"
            validateRecordingWindowOrThrow(
                request.scheduledStartMs,
                request.scheduledEndMs,
                request.providerId,
                startsNowChannelId = request.channelId
            )
            failureStage = "source_resolution"
            val source = resolveRecordableSource(request.providerId, request.channelId, request.streamUrl)
            failureStage = "output_creation"
            val outputTarget = createOutputTarget(
                context = context,
                storage = storage,
                fileName = sanitizeRecordingFileName(
                    channelName = request.channelName,
                    programTitle = request.programTitle,
                    startMs = request.scheduledStartMs,
                    pattern = storage.fileNamePattern
                ),
                credentialCrypto = credentialCrypto
            )
            failureStage = "persistence"
            val run = try {
                persistManualRun(request, source, outputTarget)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                val (outputUri, outputDisplayPath) = outputTarget.asPersistenceValues()
                deleteOutputTarget(
                    context,
                    outputUri,
                    outputDisplayPath,
                    outputTarget.encryptedSmbCredentials(credentialCrypto),
                    credentialCrypto
                )
                throw error
            }

            runsStartedThisProcess.add(run.id)
            failureStage = "stop_alarm"
            scheduleStopAlarmOrFail(run.id, request.scheduledEndMs)
            failureStage = "service_start"
            try {
                recordingServiceLauncher.startCapture(context, run.id)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                markRunFailed(run.id, error.message ?: "Capture failed to start.", inferFailureCategory(error))
                throw IllegalStateException(error.message ?: "Capture failed to start.", error)
            }
            run.toStandaloneDomain()
        }.fold(
            onSuccess = { Result.success(it) },
            onFailure = { error ->
                Log.w(TAG, "Manual recording failed at $failureStage")
                userError(error.message, error)
            }
        )
    }

    override suspend fun scheduleRecording(request: RecordingRequest): Result<RecordingItem> = withContext(Dispatchers.IO) {
        runSuspendCatching {
            val storage = ensureStorageStateSync()
            if (!storage.isWritable) {
                return@withContext userError("Recording storage is not writable.")
            }

            val recurringRuleId = request.recurringRuleId
                ?: request.recurrence.takeIf { it != RecordingRecurrence.NONE }?.let { UUID.randomUUID().toString() }
            val (run, isNew) = persistScheduledRun(request, recurringRuleId)

            // A run that was already there keeps its own alarm.
            if (isNew) scheduleStartAlarmOrFail(run.id, run.scheduledStartMs)
            run.toStandaloneDomain()
        }.fold(
            onSuccess = { Result.success(it) },
            onFailure = { error -> userError(error.message, error) }
        )
    }

    override suspend fun stopRecording(recordingId: String): Result<Unit> = withContext(Dispatchers.IO) {
        val initialRun = recordingRunDao.getById(recordingId)
            ?: return@withContext userError("Recording not found")
        if (initialRun.status != RecordingStatus.RECORDING && initialRun.status != RecordingStatus.SCHEDULED) {
            alarmScheduler.cancel(recordingId)
            return@withContext Result.success(Unit)
        }

        cancelActiveJob(recordingId)
        val run = recordingRunDao.getById(recordingId)
            ?: return@withContext userError("Recording not found")
        if (run.status != RecordingStatus.RECORDING && run.status != RecordingStatus.SCHEDULED) {
            alarmScheduler.cancel(recordingId)
            return@withContext Result.success(Unit)
        }

        alarmScheduler.cancel(recordingId)
        val now = System.currentTimeMillis()
        if (run.status == RecordingStatus.RECORDING && run.bytesWritten <= 0L) {
            // Nothing to call completed. A stop before the end is the user's own, so no notification.
            val windowEnded = now >= run.scheduledEndMs
            markRunFailed(
                recordingId = recordingId,
                reason = if (windowEnded) {
                    STREAM_ENDED_EARLY_REASON
                } else {
                    RecordingFailureReasonCodes.STOPPED_BEFORE_DATA
                },
                category = if (windowEnded) RecordingFailureCategory.NETWORK else RecordingFailureCategory.UNKNOWN,
                notifyFailure = windowEnded
            )
            return@withContext Result.success(Unit)
        }
        // Left behind by a previous process (a power cut, for example): the file stops where that did.
        val interrupted = run.status == RecordingStatus.RECORDING && recordingId !in runsStartedThisProcess
        val newStatus = when (run.status) {
            RecordingStatus.RECORDING -> RecordingStatus.COMPLETED
            RecordingStatus.SCHEDULED -> RecordingStatus.CANCELLED
            else -> return@withContext Result.success(Unit)
        }
        recordingRunDao.update(
            run.copy(
                status = newStatus,
                failureReason = if (interrupted) RecordingFailureReasonCodes.INTERRUPTED else run.failureReason,
                endedAtMs = now,
                terminalAtMs = now,
                updatedAt = now
            )
        )
        // A run that never started has not scheduled the rest of its series yet.
        if (run.status == RecordingStatus.SCHEDULED) spawnNextOccurrenceSafely(run)
        Result.success(Unit)
    }

    override suspend fun stopRecordingForForegroundServiceTimeout(recordingId: String): Result<Unit> = withContext(Dispatchers.IO) {
        val initialRun = recordingRunDao.getById(recordingId)
            ?: return@withContext userError("Recording not found")
        if (initialRun.status != RecordingStatus.RECORDING) {
            alarmScheduler.cancel(recordingId)
            return@withContext Result.success(Unit)
        }

        foregroundServiceTimeoutRecordingIds.add(recordingId)
        try {
            cancelActiveJob(recordingId)
            val run = recordingRunDao.getById(recordingId)
                ?: return@withContext userError("Recording not found")
            if (run.status != RecordingStatus.RECORDING) {
                alarmScheduler.cancel(recordingId)
                return@withContext Result.success(Unit)
            }

            alarmScheduler.cancel(recordingId)
            // The capture job has been joined: its output is closed and its final progress flushed,
            // so this read sees the bytes that actually reached the file.
            val stoppedRun = recordingRunDao.getById(recordingId) ?: run
            val now = System.currentTimeMillis()
            val keptPart = stoppedRun.bytesWritten > 0L
            if (!keptPart) {
                deleteOutputTarget(
                    context,
                    stoppedRun.outputUri,
                    stoppedRun.outputDisplayPath,
                    stoppedRun.outputCredentialsEncrypted,
                    credentialCrypto
                )
            }
            recordingRunDao.update(
                stoppedRun.copy(
                    // Stopped by the system: the recorded part is a usable (shorter) recording, so it
                    // is COMPLETED with the diagnostic note. A run with nothing recorded stays FAILED.
                    status = if (keptPart) RecordingStatus.COMPLETED else RecordingStatus.FAILED,
                    failureCategory = if (keptPart) RecordingFailureCategory.NONE else RecordingFailureCategory.UNKNOWN,
                    failureReason = FOREGROUND_SERVICE_TIMEOUT_REASON,
                    endedAtMs = now,
                    terminalAtMs = now,
                    updatedAt = now
                )
            )
            postTimeLimitNotification(stoppedRun.id, stoppedRun.channelName, stoppedRun.programTitle, keptPart)
        } finally {
            foregroundServiceTimeoutRecordingIds.remove(recordingId)
        }
        Result.success(Unit)
    }

    override fun canScheduleExactAlarms(): Boolean = alarmScheduler.canScheduleExactAlarms()

    override suspend fun failScheduledRecordingForegroundUnavailable(recordingId: String): Result<Unit> =
        withContext(Dispatchers.IO) {
            val run = recordingRunDao.getById(recordingId)
                ?: return@withContext userError("Recording not found")
            // Only a run still waiting for its start can be failed this way; a RECORDING run keeps going.
            if (run.status != RecordingStatus.SCHEDULED || recordingId in promotingRecordingIds) {
                return@withContext Result.success(Unit)
            }
            // Fail the run and spawn the next recurring occurrence, then tell the user why it never started.
            markRunFailedGuarded(
                recordingId = recordingId,
                reason = FOREGROUND_SERVICE_TIMEOUT_REASON,
                category = RecordingFailureCategory.UNKNOWN,
                notifyFailure = false
            )
            postTimeLimitNotification(run.id, run.channelName, run.programTitle, keptPart = false)
            Result.success(Unit)
        }

    override suspend fun failPendingStartsForForegroundServiceTimeout(): Result<Unit> =
        withContext(Dispatchers.IO) {
            promotingRecordingIds.toList().forEach { recordingId ->
                // A start that is under way finishes first, and is then stopped as a running recording.
                recordingMutex.withLock {
                    val run = recordingRunDao.getById(recordingId)
                        ?.takeIf { it.status == RecordingStatus.SCHEDULED && it.scheduleEnabled }
                        ?: return@withLock
                    markRunFailedGuarded(
                        recordingId = recordingId,
                        reason = FOREGROUND_SERVICE_TIMEOUT_REASON,
                        category = RecordingFailureCategory.UNKNOWN,
                        notifyFailure = false
                    )
                    postTimeLimitNotification(run.id, run.channelName, run.programTitle, keptPart = false)
                }
            }
            Result.success(Unit)
        }

    override suspend fun failScheduledRecordingBackgroundStartRefused(recordingId: String): Result<Unit> =
        withContext(Dispatchers.IO) {
            val run = recordingRunDao.getById(recordingId)
                ?: return@withContext userError("Recording not found")
            if (run.status != RecordingStatus.SCHEDULED || recordingId in promotingRecordingIds) {
                return@withContext Result.success(Unit)
            }
            markRunFailedGuarded(
                recordingId = recordingId,
                reason = BACKGROUND_START_REFUSED_REASON,
                category = RecordingFailureCategory.UNKNOWN
            )
            Result.success(Unit)
        }

    override suspend fun cancelRecording(recordingId: String): Result<Unit> = withContext(Dispatchers.IO) {
        val initialRun = recordingRunDao.getById(recordingId) ?: return@withContext userError("Recording not found")
        cancelActiveJob(recordingId)
        // Re-read after the capture stopped so its final progress and output are not rolled back.
        val run = recordingRunDao.getById(recordingId) ?: initialRun
        alarmScheduler.cancel(recordingId)
        val now = System.currentTimeMillis()
        recordingRunDao.update(
            run.copy(
                status = RecordingStatus.CANCELLED,
                terminalAtMs = now,
                endedAtMs = now,
                scheduleEnabled = false,
                updatedAt = now
            )
        )
        recordingScheduleDao.getById(run.scheduleId)?.let { schedule ->
            recordingScheduleDao.update(schedule.copy(enabled = false, updatedAt = now))
        }
        run.recurringRuleId?.let { ruleId ->
            recordingRunDao.getScheduledByRecurringRuleId(ruleId).forEach { pendingRun ->
                if (pendingRun.id != recordingId) {
                    alarmScheduler.cancel(pendingRun.id)
                    recordingRunDao.update(
                        pendingRun.copy(
                            status = RecordingStatus.CANCELLED,
                            terminalAtMs = now,
                            endedAtMs = now,
                            scheduleEnabled = false,
                            updatedAt = now
                        )
                    )
                }
            }
        }
        Result.success(Unit)
    }

    override suspend fun skipOccurrence(recordingId: String): Result<Unit> = withContext(Dispatchers.IO) {
        val run = recordingRunDao.getById(recordingId) ?: return@withContext userError("Recording not found")
        if (run.status != RecordingStatus.SCHEDULED) {
            return@withContext userError("Only scheduled recordings can be skipped.", fallback = R.string.recording_failure_unknown)
        }
        cancelActiveJob(recordingId)
        alarmScheduler.cancel(recordingId)
        val now = System.currentTimeMillis()
        recordingRunDao.update(
            run.copy(
                status = RecordingStatus.CANCELLED,
                failureReason = SKIPPED_BY_USER_REASON,
                terminalAtMs = now,
                endedAtMs = now,
                updatedAt = now
            )
        )
        // Skipping one airing must keep the recurring series alive.
        spawnNextOccurrenceSafely(run)
        Result.success(Unit)
    }

    override suspend fun mayExceedBackgroundTimeAllowance(recordingId: String): Boolean =
        mayExceedBackgroundTimeAllowance(recordingId, android.os.Build.VERSION.SDK_INT, System.currentTimeMillis())

    internal suspend fun mayExceedBackgroundTimeAllowance(
        recordingId: String,
        sdkInt: Int,
        nowMs: Long
    ): Boolean = withContext(Dispatchers.IO) {
        if (!DataSyncTimeAllowance.appliesTo(sdkInt)) return@withContext false
        runSuspendCatching {
            val target = recordingRunDao.getById(recordingId) ?: return@runSuspendCatching false
            val others = (recordingRunDao.getByStatus(RecordingStatus.SCHEDULED) + recordingRunDao.getRecordingRuns())
                .asSequence()
                .filter { it.id != target.id }
                .filter { it.status == RecordingStatus.RECORDING || it.scheduleEnabled }
                .distinctBy { it.id }
                .map { it.toDataSyncInterval() }
                .toList()
            DataSyncTimeAllowance.wouldExceed(
                target = target.toDataSyncInterval(),
                others = others,
                nowMs = nowMs,
                ledger = runCatching { dataSyncQuotaOwner?.snapshot(nowMs) }.getOrNull()
            )
        }.getOrElse { error ->
            Log.w(TAG, "Unable to project the background time allowance (${error.javaClass.simpleName})")
            false
        }
    }

    private fun RecordingRunEntity.toDataSyncInterval(): DataSyncInterval =
        DataSyncInterval(
            startMs = minOf(alarmStartAtMs ?: scheduledStartMs, scheduledStartMs),
            endMs = scheduledEndMs
        )

    override suspend fun getConflictingRecordings(startMs: Long, endMs: Long, providerId: Long): List<RecordingItem> = withContext(Dispatchers.IO) {
        // Only what forceScheduleRecording would cancel, so the replace dialog names no more than that.
        runsToReplace(providerId, startMs, endMs).map { it.toStandaloneDomain() }
    }

    private suspend fun plannedRunsOverlapping(startMs: Long, endMs: Long): List<RecordingRunEntity> =
        recordingRunDao.getOverlapping(startMs, endMs)
            .filter { it.status == RecordingStatus.SCHEDULED || it.status == RecordingStatus.RECORDING }
            .filter { it.scheduleEnabled }

    /**
     * The runs whose programme overlaps the programme from [startMs] to [endMs]. Padding does not
     * count: where only that collides, [makeRoomForProgramme] sorts it out when the start is due.
     */
    private suspend fun runsWithProgrammeOverlapping(startMs: Long, endMs: Long): List<RecordingRunEntity> =
        plannedRunsOverlapping(startMs, endMs).filter { run ->
            val (programmeStartMs, programmeEndMs) = programmeWindow(run)
            programmeStartMs < endMs && programmeEndMs > startMs
        }

    /** The run's window without its padding. */
    private suspend fun programmeWindow(run: RecordingRunEntity): Pair<Long, Long> {
        val schedule = recordingScheduleDao.getById(run.scheduleId)
            ?: return run.scheduledStartMs to run.scheduledEndMs
        val window = recordingBackupWindow(
            requestedStartMs = schedule.requestedStartMs,
            requestedEndMs = schedule.requestedEndMs,
            runStartMs = run.scheduledStartMs,
            runEndMs = run.scheduledEndMs,
            recurrence = schedule.recurrence,
            nowMs = System.currentTimeMillis()
        )
        return window.requestedStartMs to window.requestedEndMs
    }

    /**
     * When every slot or connection is taken as a scheduled run is due, recordings whose programme
     * is over before this one's begins give up the rest of their padding. Returns how long to wait
     * while such a programme is still on, or null when the start can go ahead.
     */
    private suspend fun makeRoomForProgramme(recordingId: String): Long? {
        val run = recordingRunDao.getById(recordingId)
            ?.takeIf { it.status == RecordingStatus.SCHEDULED } ?: return null
        var running = recordingRunDao.getRecordingRuns().filter { it.id != recordingId }
        if (running.isEmpty()) return null
        val slots = ensureStorageStateSync().maxSimultaneousRecordings
        val connections = providerDao.getById(run.providerId)?.let { provider ->
            connectionLimitFor(provider.reportsConnectionLimit(), run.providerId)
        }
        fun slotsFull() = running.size >= slots
        fun connectionsFull() =
            connections != null && running.count { it.providerId == run.providerId } >= connections
        if (!slotsFull() && !connectionsFull()) return null

        val programmeStartMs = programmeWindow(run).first
        val earlier = running.map { it to programmeWindow(it).second }
            .filter { (_, programmeEndMs) -> programmeEndMs <= programmeStartMs }
            .sortedBy { (_, programmeEndMs) -> programmeEndMs }
        for ((other, programmeEndMs) in earlier) {
            if (!slotsFull() && !connectionsFull()) break
            if (!slotsFull() && other.providerId != run.providerId) continue
            val waitMs = programmeEndMs - System.currentTimeMillis()
            if (waitMs > 0L) return waitMs
            stopRecording(other.id)
            running = running - other
        }
        return null
    }

    private suspend fun runsToReplace(providerId: Long, startMs: Long, endMs: Long): List<RecordingRunEntity> {
        val overlapping = runsWithProgrammeOverlapping(startMs, endMs)
        val windows = overlapping.associate { it.id to programmeWindow(it) }
        return recordingsToReplace(
            overlapping = overlapping,
            providerId = providerId,
            maxSimultaneousRecordings = ensureStorageStateSync().maxSimultaneousRecordings,
            providerMaxConnections = providerDao.getById(providerId)?.let { provider ->
                connectionLimitFor(provider.reportsConnectionLimit(), providerId)
            },
            startMs = startMs,
            endMs = endMs,
            window = { windows.getValue(it.id) }
        )
    }

    override suspend fun forceScheduleRecording(request: RecordingRequest): Result<RecordingItem> = withContext(Dispatchers.IO) {
        runSuspendCatching {
            val storage = ensureStorageStateSync()
            if (!storage.isWritable) {
                return@withContext userError("Recording storage is not writable.")
            }

            val recurringRuleId = request.recurringRuleId
                ?: request.recurrence.takeIf { it != RecordingRecurrence.NONE }?.let { UUID.randomUUID().toString() }
            val run = recordingMutex.withLock {
                val replaced = runsToReplace(request.providerId, request.scheduledStartMs, request.scheduledEndMs)
                for (conflict in replaced) {
                    cancelActiveJob(conflict.id)
                    alarmScheduler.cancel(conflict.id)
                    // Re-read: the stopped capture has just saved its progress.
                    val current = recordingRunDao.getById(conflict.id) ?: continue
                    if (current.status != RecordingStatus.SCHEDULED && current.status != RecordingStatus.RECORDING) {
                        continue
                    }
                    val now = System.currentTimeMillis()
                    recordingRunDao.update(
                        current.copy(
                            status = RecordingStatus.CANCELLED,
                            failureReason = REPLACED_BY_REASON_PREFIX + (request.programTitle ?: request.channelName),
                            terminalAtMs = now,
                            endedAtMs = now,
                            updatedAt = now
                        )
                    )
                }
                val newRun = insertScheduledRun(request, recurringRuleId)
                // Only a run that never started still has to schedule the rest of its series.
                replaced.filter { it.status == RecordingStatus.SCHEDULED }
                    .forEach { spawnNextOccurrenceSafely(it) }
                newRun
            }

            scheduleStartAlarmOrFail(run.id, run.scheduledStartMs)
            run.toStandaloneDomain()
        }.fold(
            onSuccess = { Result.success(it) },
            onFailure = { error -> userError(error.message, error) }
        )
    }

    override suspend fun deleteRecording(recordingId: String): Result<Unit> = withContext(Dispatchers.IO) {
        val run = recordingRunDao.getById(recordingId) ?: return@withContext userError("Recording not found")
        if (run.status == RecordingStatus.SCHEDULED || run.status == RecordingStatus.RECORDING) {
            return@withContext userError("Only finished recordings can be deleted.", fallback = R.string.recording_failure_unknown)
        }
        // The row is the only way back to the file, so it stays while the file does.
        if (!deleteRunOutput(run)) {
            val failure = RecordingFileNotDeletedException()
            return@withContext userError(failure.message, failure, R.string.recording_failure_storage)
        }
        deleteRun(recordingId)
        Result.success(Unit)
    }

    override suspend fun removeRecordingFromList(recordingId: String): Result<Unit> = withContext(Dispatchers.IO) {
        val run = recordingRunDao.getById(recordingId) ?: return@withContext userError("Recording not found")
        if (run.status == RecordingStatus.SCHEDULED || run.status == RecordingStatus.RECORDING) {
            return@withContext userError("Only finished recordings can be removed.", fallback = R.string.recording_failure_unknown)
        }
        deleteRun(recordingId)
        Result.success(Unit)
    }

    private suspend fun deleteRun(recordingId: String) {
        recordingRunDao.delete(recordingId)
        preferencesRepository.removeProtectedRecordingId(recordingId)
    }

    /** False when [run] recorded something and its file could not be deleted. */
    private fun deleteRunOutput(run: RecordingRunEntity, onSmbFailure: (Throwable) -> Unit = {}): Boolean {
        val deleted = deleteOutputTarget(
            context,
            run.outputUri,
            run.outputDisplayPath,
            run.outputCredentialsEncrypted,
            credentialCrypto,
            onSmbFailure
        )
        return deleted || run.bytesWritten <= 0L
    }

    override suspend fun releaseProviderRecordings(providerId: Long): Unit = withContext(Dispatchers.IO) {
        // Captures first, and without recordingMutex: a job that is just finishing needs it to end.
        recordingRunDao.getRecordingRuns()
            .filter { it.providerId == providerId }
            .forEach { keepStoppedCapture(it) }
        // Holds off promotions, so no scheduled run can start while they are being removed. Read after
        // the captures stopped, so that a next run one of them created is removed too.
        recordingMutex.withLock {
            recordingRunDao.getByStatus(RecordingStatus.SCHEDULED)
                .filter { it.providerId == providerId }
                .forEach { run ->
                    releasedRunIds.add(run.id)
                    alarmScheduler.cancel(run.id)
                    deleteRun(run.id)
                }
        }
    }

    /** Stops a capture and keeps what it wrote as a finished recording; an empty one is removed. */
    private suspend fun keepStoppedCapture(run: RecordingRunEntity) {
        releasedRunIds.add(run.id)
        alarmScheduler.cancel(run.id)
        cancelActiveJob(run.id)
        // The joined job has flushed its last progress.
        val stopped = recordingRunDao.getById(run.id) ?: return
        if (stopped.status == RecordingStatus.RECORDING && stopped.bytesWritten > 0L) {
            val now = System.currentTimeMillis()
            recordingRunDao.update(
                stopped.copy(status = RecordingStatus.COMPLETED, endedAtMs = now, terminalAtMs = now, updatedAt = now)
            )
        } else if (stopped.bytesWritten <= 0L) {
            deleteOutputTarget(
                context,
                stopped.outputUri,
                stopped.outputDisplayPath,
                stopped.outputCredentialsEncrypted,
                credentialCrypto
            )
            deleteRun(run.id)
        }
    }

    override suspend fun retryRecording(recordingId: String): Result<Unit> = withContext(Dispatchers.IO) {
        runSuspendCatching {
            val run = recordingRunDao.getById(recordingId) ?: return@withContext userError("Recording not found")
            if (run.providerId <= 0L) return@withContext userError("Recording provider no longer exists.")
            val schedule = recordingScheduleDao.getById(run.scheduleId) ?: return@withContext userError("Recording schedule not found")
            val now = System.currentTimeMillis()
            // Retry the failed run's own window: for a recurring series the schedule row holds the
            // first occurrence's window. The run's window already includes padding.
            val retryStartMs = maxOf(now + 2_000L, run.scheduledStartMs)
            val retryEndMs = if (run.scheduledEndMs <= now) {
                val originalDuration = run.scheduledEndMs - run.scheduledStartMs
                retryStartMs + originalDuration.coerceAtLeast(60_000L)
            } else {
                maxOf(run.scheduledEndMs, retryStartMs + 60_000L)
            }
            // A retry is a one-off: the series keeps its own next occurrence, so the retry must
            // not spawn a second, shifted chain of occurrences.
            val retriedRun = createPendingRun(
                scheduleId = schedule.id,
                request = RecordingRequest(
                    providerId = schedule.providerId,
                    channelId = schedule.channelId,
                    channelName = schedule.channelName,
                    streamUrl = schedule.streamUrl,
                    scheduledStartMs = retryStartMs,
                    scheduledEndMs = retryEndMs,
                    programTitle = run.programTitle ?: schedule.programTitle,
                    recurrence = RecordingRecurrence.NONE,
                    recurringRuleId = null,
                    priority = schedule.priority
                )
            ).copy(
                scheduledStartMs = retryStartMs,
                scheduledEndMs = retryEndMs,
                alarmStartAtMs = retryStartMs
            )
            recordingMutex.withLock {
                val (programmeStartMs, programmeEndMs) = programmeWindow(retriedRun)
                validateRecordingWindowOrThrow(programmeStartMs, programmeEndMs, retriedRun.providerId)
                recordingRunDao.insert(retriedRun)
            }
            scheduleStartAlarmOrFail(retriedRun.id, retriedRun.scheduledStartMs)
        }.fold(
            onSuccess = { Result.success(Unit) },
            onFailure = { error -> userError(error.message, error) }
        )
    }

    override suspend fun setScheduleEnabled(recordingId: String, enabled: Boolean): Result<Unit> = withContext(Dispatchers.IO) {
        val run = recordingRunDao.getById(recordingId) ?: return@withContext userError("Recording not found")
        val schedule = recordingScheduleDao.getById(run.scheduleId) ?: return@withContext userError("Recording schedule not found")
        val now = System.currentTimeMillis()
        recordingScheduleDao.update(schedule.copy(enabled = enabled, updatedAt = now))
        recordingRunDao.update(run.copy(scheduleEnabled = enabled, updatedAt = now))
        if (enabled && run.status == RecordingStatus.SCHEDULED && run.scheduledEndMs <= now) {
            closeAiringThatPassedWhileOff(run.copy(scheduleEnabled = true))
        } else if (enabled && run.status == RecordingStatus.SCHEDULED) {
            scheduleStartAlarmOrFail(run.id, run.scheduledStartMs)
        } else {
            alarmScheduler.cancel(run.id)
        }
        if (!enabled) {
            run.recurringRuleId?.let { ruleId ->
                recordingRunDao.getScheduledByRecurringRuleId(ruleId).forEach { pendingRun ->
                    if (pendingRun.id != recordingId) {
                        alarmScheduler.cancel(pendingRun.id)
                        recordingRunDao.update(
                            pendingRun.copy(scheduleEnabled = false, updatedAt = now)
                        )
                    }
                }
            }
        }
        Result.success(Unit)
    }

    /**
     * An airing that ended while its schedule was off was not missed: close it without a failure
     * or a notification and let a repeating recording go on with its next future airing.
     */
    private suspend fun closeAiringThatPassedWhileOff(run: RecordingRunEntity) = recordingMutex.withLock {
        val now = System.currentTimeMillis()
        alarmScheduler.cancel(run.id)
        recordingRunDao.update(
            run.copy(
                status = RecordingStatus.CANCELLED,
                failureReason = WINDOW_ALREADY_ENDED_REASON,
                terminalAtMs = now,
                endedAtMs = now,
                updatedAt = now
            )
        )
        spawnNextOccurrenceSafely(run)
    }

    override suspend fun updateStorageConfig(config: RecordingStorageConfig): Result<RecordingStorageState> = withContext(Dispatchers.IO) {
        runSuspendCatching {
            val existing = recordingStorageDao.get()
            val (outputDirectory, availableBytes, isWritable) = if (!config.smbUrl.isNullOrBlank()) {
                Triple(
                    config.smbUrl,
                    null,
                    existing?.takeIf { it.smbUrl == config.smbUrl }?.isWritable == true
                )
            } else {
                resolveStorageDetails(context, config.treeUri, config.localDirectory)
            }
            val entity = config.toEntity(existing, outputDirectory, availableBytes, isWritable)
            recordingStorageDao.upsert(entity)
            reconcileRecordingState()
            entity.toDomain(credentialCrypto)
        }.fold(
            onSuccess = { Result.success(it) },
            onFailure = { error -> userError(error.message, error, R.string.recording_failure_storage) }
        )
    }

    override suspend fun updateSmbStorageConfig(config: RecordingSmbStorageConfig): Result<RecordingStorageState> =
        withContext(Dispatchers.IO) {
            runSuspendCatching {
                val url = SmbRecordingStorage.normalizeDirectoryUrl(config.url)
                val existing = recordingStorageDao.get()
                val previousCredentials = existing
                    ?.takeIf { it.smbUrl == url }
                    ?.let { decodeSmbCredentials(it.smbCredentialsEncrypted, credentialCrypto) }
                val credentials = SmbRecordingCredentials(
                    username = config.username.trim(),
                    password = config.password ?: previousCredentials
                        ?.takeIf { it.username == config.username.trim() }
                        ?.password
                        .orEmpty()
                )
                SmbRecordingStorage.validateWritable(url, credentials)

                val storage = RecordingStorageEntity(
                    id = existing?.id ?: 1L,
                    treeUri = null,
                    smbUrl = url,
                    smbCredentialsEncrypted = credentials.encodeEncrypted(credentialCrypto),
                    displayName = "SMB · ${android.net.Uri.parse(url).host.orEmpty()}",
                    outputDirectory = url,
                    availableBytes = null,
                    isWritable = true,
                    fileNamePattern = existing?.fileNamePattern ?: "ChannelName_yyyy-MM-dd_HH-mm_ProgramTitle.ts",
                    retentionDays = existing?.retentionDays,
                    maxSimultaneousRecordings = existing?.maxSimultaneousRecordings ?: 2,
                    updatedAt = System.currentTimeMillis()
                )
                recordingStorageDao.upsert(storage)
                reconcileRecordingState()
                storage.toDomain(credentialCrypto)
            }.fold(
                onSuccess = { Result.success(it) },
                onFailure = { error -> userError(error.message, error, R.string.recording_error_smb_connect) }
            )
        }

    override suspend fun reconcileRecordingState(): RecordingReconciliationResult =
        withContext(Dispatchers.IO) {
        val rowFailures = mutableListOf<RecordingReconciliationRowFailure>()
        var rowsInspected = 0
        var rowsRepaired = 0
        try {
            ensureStorageState()
            val scheduledRuns = recordingRunDao.getAlarmManagedScheduledRuns()
                .filter { it.scheduleEnabled && it.status == RecordingStatus.SCHEDULED }
                // A run being promoted already had its start alarm fire; re-arming would fire it again.
                .filterNot { it.id in promotingRecordingIds }
            scheduledRuns.forEach { run ->
                rowsInspected++
                try {
                    when {
                        run.scheduledEndMs <= System.currentTimeMillis() -> {
                            quarantineReconciliationRow(
                                run,
                                "Recording window expired before capture started."
                            )
                            rowsRepaired++
                        }
                        else -> when (val result = alarmScheduler.scheduleStart(run.id, run.scheduledStartMs)) {
                            is Result.Success -> {
                                recordingRunDao.setExactAlarmArmed(run.id, true)
                                rowsRepaired++
                            }
                            is Result.Error -> {
                                result.exception
                                    ?.takeIf(::isTransientRecordingReconciliationFailure)
                                    ?.let { throw it }
                                val reason = result.message.ifBlank {
                                    "Recording alarm could not be restored."
                                }
                                quarantineReconciliationRow(run, reason)
                                rowFailures += RecordingReconciliationRowFailure(run.id, reason)
                                rowsRepaired++
                            }
                            Result.Loading -> {
                                val reason = "Recording alarm restore returned a non-terminal result."
                                quarantineReconciliationRow(run, reason)
                                rowFailures += RecordingReconciliationRowFailure(run.id, reason)
                                rowsRepaired++
                            }
                        }
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Throwable) {
                    if (isTransientRecordingReconciliationFailure(error)) throw error
                    val reason = error.message?.takeIf(String::isNotBlank)
                        ?: "Recording row could not be reconciled."
                    quarantineReconciliationRow(run, reason)
                    rowFailures += RecordingReconciliationRowFailure(run.id, reason)
                    rowsRepaired++
                }
            }
            recordingRunDao.getRecordingRuns().filterNot { it.id in promotingRecordingIds }.forEach { run ->
                rowsInspected++
                try {
                    if (run.scheduledEndMs <= System.currentTimeMillis()) {
                        when (val result = stopRecording(run.id)) {
                            is Result.Success -> rowsRepaired++
                            is Result.Error -> {
                                result.exception
                                    ?.takeIf(::isTransientRecordingReconciliationFailure)
                                    ?.let { throw it }
                                val reason = result.message.ifBlank {
                                    "Expired recording could not be stopped."
                                }
                                quarantineReconciliationRow(run, reason)
                                rowFailures += RecordingReconciliationRowFailure(run.id, reason)
                                rowsRepaired++
                            }
                            Result.Loading -> {
                                val reason = "Recording stop returned a non-terminal result."
                                quarantineReconciliationRow(run, reason)
                                rowFailures += RecordingReconciliationRowFailure(run.id, reason)
                                rowsRepaired++
                            }
                        }
                    } else if (!isActiveJob(run.id)) {
                        resumeOrFailInterruptedRun(run)
                        rowsRepaired++
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Throwable) {
                    if (isTransientRecordingReconciliationFailure(error)) throw error
                    val reason = error.message?.takeIf(String::isNotBlank)
                        ?: "Recording row could not be reconciled."
                    quarantineReconciliationRow(run, reason)
                    rowFailures += RecordingReconciliationRowFailure(run.id, reason)
                    rowsRepaired++
                }
            }
            // Last: deleting files on a share that is gone takes long, and the alarms must not wait.
            runSuspendCatching { pruneExpiredRecordings() }
                .onFailure { error ->
                    Log.w(TAG, "Unable to remove expired recordings (${error.javaClass.simpleName})")
                }
            val summary = RecordingReconciliationSummary(
                rowsInspected = rowsInspected,
                rowsRepaired = rowsRepaired,
                rowsQuarantined = rowFailures.size
            )
            if (rowFailures.isEmpty()) {
                RecordingReconciliationResult.Complete(summary)
            } else {
                RecordingReconciliationResult.Partial(summary, rowFailures)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            val message = error.message?.takeIf(String::isNotBlank)
                ?: "Failed to reconcile recording state."
            if (isTransientRecordingReconciliationFailure(error)) {
                RecordingReconciliationResult.TransientFailure(message)
            } else {
                RecordingReconciliationResult.PermanentFailure(message)
            }
        }
    }

    override suspend fun promoteScheduledRecording(recordingId: String): Result<Unit> = withContext(Dispatchers.IO) {
        // Runs from the recording alarm inside the foreground service. Source resolution, storage
        // and SMB/SAF output creation can throw; any escape here would crash the whole process.
        // While a run is being promoted, reconciliation must neither re-arm its start alarm nor
        // treat it as an interrupted recording.
        val markedPromoting = promotingRecordingIds.add(recordingId)
        try {
            promoteScheduledRecordingWithRetries(recordingId)
        } finally {
            if (markedPromoting) promotingRecordingIds.remove(recordingId)
        }
    }

    /**
     * A box that has just woken, a share or a portal that is slow: a start that fails is tried again
     * while the programme runs. The wait happens here, in the already running foreground service,
     * because an inexact alarm may not start that service a second time.
     */
    private suspend fun promoteScheduledRecordingWithRetries(recordingId: String): Result<Unit> {
        var attempt = 0
        while (true) {
            try {
                val paddingWaitMs = makeRoomForProgramme(recordingId)
                if (paddingWaitMs != null) {
                    delay(paddingWaitMs)
                    if (recordingRunDao.getById(recordingId)?.scheduleEnabled == false) {
                        return Result.error("Recording is no longer active.")
                    }
                    continue
                }
                return promoteScheduledRecordingOrThrow(recordingId)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                // Do not log exception messages here: source and storage errors can contain credentials.
                Log.w(TAG, "Scheduled recording promotion failed (${error.javaClass.simpleName})")
                val reason = error.message?.takeIf(String::isNotBlank) ?: "Capture failed to start."
                val retryDelayMs = startRetryDelaysMs.getOrNull(attempt++)
                if (retryDelayMs != null && mayRetryStart(recordingId, error, retryDelayMs)) {
                    delay(retryDelayMs)
                    // Turned off while waiting: leave it as it is.
                    if (recordingRunDao.getById(recordingId)?.scheduleEnabled == false) return Result.error(reason, error)
                    continue
                }
                runSuspendCatching {
                    val category = (error as? RecordingStartBlockedException)?.category ?: inferFailureCategory(error)
                    markRunFailed(recordingId, reason, category)
                }.onFailure { markError ->
                    Log.e(TAG, "Unable to mark recording $recordingId as failed (${markError.javaClass.simpleName})")
                }
                return Result.error(reason, error)
            }
        }
    }

    /** Only a run that has not started, with programme left to record after the wait. */
    private suspend fun mayRetryStart(recordingId: String, error: Throwable, delayMs: Long): Boolean {
        if (error is UnsupportedRecordingException) return false
        val run = runSuspendCatching { recordingRunDao.getById(recordingId) }.getOrNull() ?: return false
        return run.status == RecordingStatus.SCHEDULED && run.scheduleEnabled &&
            System.currentTimeMillis() + delayMs < run.scheduledEndMs
    }

    override val connectionConflicts: SharedFlow<ScheduledRecordingConflict> =
        scheduledConflictEvents.asSharedFlow()

    override fun resolveScheduledConflict(recordingId: String, switchToRecording: Boolean): Boolean =
        pendingScheduledConflicts[recordingId]?.complete(switchToRecording) == true

    /**
     * A scheduled run is due while the player shows another channel of the same provider and that
     * playback is what fills the connection limit. Asks the player (when one is listening) and waits
     * up to [scheduledConflictTimeoutMs] (20 s); no answer means the recording wins. Returns a
     * failure when the user chose to keep watching, null to go ahead. Runs before the recording mutex
     * is taken so a pending prompt never blocks stop/cancel.
     */
    private suspend fun resolveScheduledPlaybackConflict(recordingId: String): Result<Unit>? {
        val run = recordingRunDao.getById(recordingId)?.takeIf { it.status == RecordingStatus.SCHEDULED } ?: return null
        val session = livePlaybackSessionRegistry.current.value ?: return null
        val playing = session.identity
        val provider = providerDao.getById(run.providerId) ?: return null
        val limit = connectionLimitFor(provider.reportsConnectionLimit(), run.providerId) ?: return null
        val check = connectionsInUseAfter(
            change = ConnectionChange.StartRecording(run.providerId, run.channelId),
            activeRecordings = getActiveRecordingConnections(run.providerId),
            currentPlayback = playing,
            providerMaxConnections = limit,
            playbackShareable = session.shareable
        )
        val playingChannelId = check.playingChannelId
        if (check.allowed || check.blockedBy != ConnectionBlocker.PLAYBACK || playingChannelId == null) return null
        if (scheduledConflictEvents.subscriptionCount.value == 0) return null

        val decision = CompletableDeferred<Boolean>()
        pendingScheduledConflicts[recordingId] = decision
        try {
            scheduledConflictEvents.emit(
                ScheduledRecordingConflict(
                    recordingId = recordingId,
                    providerId = run.providerId,
                    recordingChannelId = run.channelId,
                    recordingChannelName = run.channelName,
                    playingChannelId = playingChannelId,
                    limit = limit,
                    timeoutMs = scheduledConflictTimeoutMs
                )
            )
            val switchToRecording = withTimeoutOrNull(scheduledConflictTimeoutMs) { decision.await() } ?: true
            if (switchToRecording) return null
        } finally {
            pendingScheduledConflicts.remove(recordingId)
        }
        markRunFailed(recordingId, SCHEDULED_CONFLICT_SKIPPED_MESSAGE, RecordingFailureCategory.PROVIDER_LIMIT)
        return Result.error(SCHEDULED_CONFLICT_SKIPPED_MESSAGE)
    }

    private suspend fun promoteScheduledRecordingOrThrow(recordingId: String): Result<Unit> {
        resolveScheduledPlaybackConflict(recordingId)?.let { return it }
        var interruptedRun: RecordingRunEntity? = null
        val runToStart = recordingMutex.withLock {
            val run = recordingRunDao.getById(recordingId) ?: return Result.error("Recording not found")
            when (run.status) {
                RecordingStatus.RECORDING -> {
                    if (recordingId !in runsStartedThisProcess && !isActiveJob(recordingId)) {
                        // A stale START for a recording a previous process left behind: never reopen its output.
                        interruptedRun = run
                        null
                    } else {
                        run
                    }
                }
                RecordingStatus.SCHEDULED -> {
                    if (run.scheduledEndMs <= System.currentTimeMillis()) {
                        markRunFailed(run.id, WINDOW_ALREADY_ENDED_REASON, RecordingFailureCategory.UNKNOWN)
                        return Result.error(WINDOW_ALREADY_ENDED_REASON)
                    }
                    val source = resolveRecordableSource(run.providerId, run.channelId, run.streamUrl)
                    val storage = ensureStorageStateSync()
                    if (!storage.isWritable) {
                        // A USB drive may not be mounted yet.
                        throw RecordingStartBlockedException(
                            "Recording storage is not writable.",
                            RecordingFailureCategory.STORAGE
                        )
                    }
                    val availableBytes = storage.availableBytes
                    if (availableBytes != null && availableBytes < MIN_FREE_SPACE_BYTES) {
                        markRunFailed(run.id, "Insufficient disk space (${availableBytes / 1_048_576} MB free, ${MIN_FREE_SPACE_BYTES / 1_048_576} MB required).", RecordingFailureCategory.STORAGE)
                        return Result.error("Not enough disk space to start recording.")
                    }
                    if (preferencesRepository.recordingWifiOnly.first() && !isOnWifi()) {
                        throw RecordingStartBlockedException(
                            WIFI_REQUIRED_REASON,
                            RecordingFailureCategory.NETWORK
                        )
                    }
                    val outputTarget = if (!run.outputUri.isNullOrBlank() || !run.outputDisplayPath.isNullOrBlank()) {
                        existingOutputTarget(run)
                    } else {
                        createOutputTarget(
                            context = context,
                            storage = storage,
                            fileName = sanitizeRecordingFileName(run.channelName, run.programTitle, run.scheduledStartMs, storage.fileNamePattern),
                            credentialCrypto = credentialCrypto
                        )
                    }
                    val (outputUri, outputDisplayPath) = outputTarget.asPersistenceValues()
                    val now = System.currentTimeMillis()
                    val updatedRun = run.copy(
                        status = RecordingStatus.RECORDING,
                        sourceType = source.sourceType,
                        resolvedUrl = source.url,
                        headersJson = headersToJson(source.headers),
                        userAgent = source.userAgent,
                        networkProfileJson = source.networkProfile.toJson(),
                        expirationTime = source.expirationTime,
                        providerLabel = source.providerLabel,
                        outputUri = outputUri ?: run.outputUri,
                        outputDisplayPath = outputDisplayPath ?: run.outputDisplayPath,
                        outputCredentialsEncrypted = outputTarget.encryptedSmbCredentials(credentialCrypto)
                            ?: run.outputCredentialsEncrypted,
                        startedAtMs = now,
                        updatedAt = now,
                        alarmStopAtMs = run.scheduledEndMs
                    )
                    recordingRunDao.update(updatedRun)
                    runsStartedThisProcess.add(updatedRun.id)
                    when (val alarmResult = alarmScheduler.scheduleStop(updatedRun.id, updatedRun.scheduledEndMs)) {
                        is Result.Error -> {
                            markRunFailed(updatedRun.id, alarmResult.message, RecordingFailureCategory.UNKNOWN)
                            // The run was already promoted, so markRunFailed does not spawn; keep the series alive.
                            spawnNextOccurrenceSafely(updatedRun)
                            return Result.error(alarmResult.message, alarmResult.exception)
                        }
                        else -> Unit
                    }
                    // A failure to schedule the next occurrence must not fail this recording.
                    runSuspendCatching { spawnNextRecurringRunIfNeeded(updatedRun) }
                        .onFailure { error ->
                            Log.w(TAG, "Unable to schedule next recurring occurrence (${error.javaClass.simpleName})")
                        }
                    updatedRun
                }
                else -> return Result.error("Recording is no longer active.")
            }
        }
        if (runToStart == null) {
            interruptedRun?.let { resumeOrFailInterruptedRun(it) }
            return Result.success(Unit)
        }
        return startCaptureOrFail(runToStart)
    }

    internal suspend fun onCaptureFinished(recordingId: String) {
        val remaining = observeActiveRecordingCountSync().coerceAtLeast(0)
        if (remaining == 0 && recordingId !in foregroundServiceTimeoutRecordingIds) {
            try {
                recordingServiceLauncher.stopIfIdle(context)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                // startForegroundService can throw from the background; never let it escape the capture job.
                Log.w(TAG, "Unable to signal recording service idle (${error.javaClass.simpleName})")
            }
        }
    }

    private suspend fun startCapture(run: RecordingRunEntity): Result<Unit> {
        if (isActiveJob(run.id)) return Result.success(Unit)
        stopPreviewForRecording(run)
        val target = existingOutputTarget(run)
        val source = ResolvedRecordingSource(
            url = run.resolvedUrl ?: return Result.error("Recording stream URL could not be resolved."),
            sourceType = run.sourceType,
            headers = headersFromJson(run.headersJson),
            userAgent = run.userAgent,
            networkProfile = RecordingNetworkProfile.fromJson(run.networkProfileJson),
            livePlaybackIdentity = if (run.providerId > 0L && run.channelId > 0L) {
                LivePlaybackIdentity(run.providerId, run.channelId)
            } else {
                null
            },
            expirationTime = run.expirationTime,
            providerLabel = run.providerLabel,
            renew = { resolveRecordableSource(run.providerId, run.channelId, run.streamUrl) }
        )
        val engine = when (source.sourceType) {
            RecordingSourceType.HLS -> hlsLiveCaptureEngine
            RecordingSourceType.TS,
            RecordingSourceType.UNKNOWN -> tsPassThroughCaptureEngine
            RecordingSourceType.DASH -> return Result.error("DASH live recording is not supported yet.")
        }
        val qualityLimit = resolveRecordingQualityLimit(run.providerId, run.channelId)
        val progressThrottle = RecordingProgressThrottle()
        val storageMonitor = RecordingStorageMonitor(probe = { availableBytesFor(target) })
        lateinit var activeCapture: ActiveCapture
        val job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                try {
                    engine.capture(
                        source = source,
                        outputTarget = target,
                        contentResolver = context.contentResolver,
                        scheduledEndMs = run.scheduledEndMs,
                        onProgress = { progress ->
                            if (progressThrottle.offer(progress)) updateRunProgress(run.id, progress)
                            // Stop gracefully before the disk fills up; the part written so far is kept.
                            storageMonitor.lowSpaceBytesOrNull()?.let { throw InsufficientRecordingStorageException(it) }
                        },
                        qualityLimit = qualityLimit
                    )
                } finally {
                    // Persist the last throttled progress before any terminal transition reads it.
                    withContext(NonCancellable) { flushPendingProgress(run.id, progressThrottle) }
                }
                completeRun(run.id)
            } catch (cancelled: CancellationException) {
                Log.i("RecordingManager", "Capture cancelled for ${run.id}")
                throw cancelled
            } catch (lowSpace: InsufficientRecordingStorageException) {
                Log.w(TAG, "Recording stopped because storage is almost full")
                markRunFailedGuarded(run.id, lowSpace.message.orEmpty(), RecordingFailureCategory.STORAGE)
            } catch (unsupported: UnsupportedRecordingException) {
                markRunFailedGuarded(run.id, unsupported.message ?: "Recording format is unsupported.", unsupported.category)
            } catch (endedEarly: UnexpectedRecordingStreamEndException) {
                Log.w(TAG, "Live recording stream ended before the scheduled stop time")
                markRunFailedGuarded(run.id, STREAM_ENDED_EARLY_REASON, RecordingFailureCategory.NETWORK)
            } catch (error: Throwable) {
                if (isFileSizeLimitFailure(error) && keepRunAtFileSizeLimit(run.id)) return@launch
                val failureReason = if (error is LivePlaybackCaptureBackpressureException) {
                    Log.w(TAG, "Live recording output could not keep up with playback.", error)
                    RecordingFailureReasonCodes.LIVE_CAPTURE_OUTPUT_TOO_SLOW
                } else {
                    error.message ?: "Recording failed."
                }
                markRunFailedGuarded(run.id, failureReason, inferFailureCategory(error))
            } finally {
                withContext(NonCancellable) {
                    try {
                        removeActiveJob(run.id, activeCapture)
                    } catch (error: Exception) {
                        Log.w(TAG, "Unable to remove finished capture job (${error.javaClass.simpleName})")
                    }
                    onCaptureFinished(run.id)
                }
            }
        }
        activeCapture = ActiveCapture(job)
        // Check and register atomically so two start commands for one run never open two
        // engines on the same output target.
        val registered = activeJobsMutex.withLock {
            if (activeJobs[run.id]?.isActive == true || run.id in releasedRunIds) {
                false
            } else {
                activeJobs[run.id] = activeCapture
                true
            }
        }
        if (!registered) {
            // The lazy job never started, so its body and finally block do not run.
            job.cancel()
            return Result.success(Unit)
        }
        job.start()
        return Result.success(Unit)
    }

    /**
     * Terminal transition from the capture failure path. A secondary failure here (for example a
     * full disk making the Room write throw) is logged so the job's cleanup still runs and the
     * process survives.
     */
    private suspend fun markRunFailedGuarded(
        recordingId: String,
        reason: String,
        category: RecordingFailureCategory,
        notifyFailure: Boolean = true
    ) {
        try {
            markRunFailed(recordingId, reason, category, notifyFailure = notifyFailure)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            Log.e(TAG, "Unable to mark recording $recordingId as failed (${error.javaClass.simpleName})")
        }
    }

    private suspend fun flushPendingProgress(recordingId: String, throttle: RecordingProgressThrottle) {
        val pending = throttle.takePending() ?: return
        try {
            updateRunProgress(recordingId, pending)
        } catch (error: Exception) {
            // Runs under NonCancellable; a failed final progress write must not hide the capture result.
            Log.w(TAG, "Unable to persist final recording progress (${error.javaClass.simpleName})")
        }
    }

    private suspend fun migrateLegacyStateIfNeeded() {
        if (!legacyStateFile.exists()) return
        val hasExistingRuns = runSuspendCatching {
            recordingRunDao.getByStatus(RecordingStatus.SCHEDULED).isNotEmpty() || recordingRunDao.getRecordingRuns().isNotEmpty()
        }.getOrDefault(false)
        if (hasExistingRuns) return
        val listType = object : TypeToken<List<RecordingItem>>() {}.type
        val legacyItems = runCatching {
            FileInputStream(legacyStateFile).bufferedReader().use { reader ->
                gson.fromJson<List<RecordingItem>>(reader, listType).orEmpty()
            }
        }.getOrDefault(emptyList())
        legacyItems.forEach { item ->
            val scheduleId = recordingScheduleDao.insert(
                RecordingScheduleEntity(
                    providerId = item.providerId,
                    channelId = item.channelId,
                    channelName = item.channelName,
                    streamUrl = item.streamUrl,
                    programTitle = item.programTitle,
                    requestedStartMs = item.scheduledStartMs,
                    requestedEndMs = item.scheduledEndMs,
                    recurrence = item.recurrence,
                    recurringRuleId = item.recurringRuleId,
                    enabled = item.scheduleEnabled,
                    isManual = item.recurrence == RecordingRecurrence.NONE && item.status == RecordingStatus.RECORDING,
                    priority = item.priority
                )
            )
            recordingRunDao.insert(
                RecordingRunEntity(
                    id = item.id,
                    scheduleId = scheduleId,
                    providerId = item.providerId,
                    channelId = item.channelId,
                    channelName = item.channelName,
                    streamUrl = item.streamUrl,
                    programTitle = item.programTitle,
                    scheduledStartMs = item.scheduledStartMs,
                    scheduledEndMs = item.scheduledEndMs,
                    recurrence = item.recurrence,
                    recurringRuleId = item.recurringRuleId,
                    status = if (item.status == RecordingStatus.RECORDING) RecordingStatus.FAILED else item.status,
                    sourceType = item.sourceType,
                    outputUri = item.outputUri,
                    outputDisplayPath = item.outputDisplayPath ?: item.outputPath,
                    bytesWritten = item.bytesWritten,
                    averageThroughputBytesPerSecond = item.averageThroughputBytesPerSecond,
                    retryCount = item.retryCount,
                    lastProgressAtMs = item.lastProgressAtMs,
                    failureCategory = if (item.status == RecordingStatus.RECORDING) RecordingFailureCategory.UNKNOWN else item.failureCategory,
                    failureReason = if (item.status == RecordingStatus.RECORDING) "Recording was interrupted during migration." else item.failureReason,
                    terminalAtMs = if (item.status == RecordingStatus.RECORDING) System.currentTimeMillis() else item.terminalAtMs,
                    startedAtMs = item.scheduledStartMs,
                    endedAtMs = if (item.status == RecordingStatus.RECORDING) System.currentTimeMillis() else item.terminalAtMs,
                    scheduleEnabled = item.scheduleEnabled,
                    priority = item.priority
                )
            )
        }
        legacyStateFile.delete()
    }

    private suspend fun ensureStorageState() {
        ensureStorageStateSync()
    }

    private suspend fun ensureStorageStateSync(): RecordingStorageEntity {
        val existing = recordingStorageDao.get()
        if (existing != null) {
            // Preserve an explicitly chosen local path (e.g. a USB folder) across refreshes; without
            // passing it back in, a null treeUri would reset the destination to internal default.
            val (outputDirectory, availableBytes, isWritable) = if (!existing.smbUrl.isNullOrBlank()) {
                Triple(existing.smbUrl, null, existing.isWritable)
            } else {
                val localDirectory = existing.outputDirectory?.takeIf { existing.treeUri.isNullOrBlank() }
                resolveStorageDetails(context, existing.treeUri, localDirectory)
            }
            val refreshed = existing.copy(
                outputDirectory = outputDirectory,
                availableBytes = availableBytes,
                isWritable = isWritable,
                updatedAt = System.currentTimeMillis()
            )
            recordingStorageDao.upsert(refreshed)
            return refreshed
        }
        val (outputDirectory, availableBytes, isWritable) = resolveStorageDetails(context, null)
        return RecordingStorageEntity(
            outputDirectory = outputDirectory,
            availableBytes = availableBytes,
            isWritable = isWritable
        ).also { recordingStorageDao.upsert(it) }
    }

    private suspend fun pruneExpiredRecordings() {
        val storage = recordingStorageDao.get() ?: return
        val retentionDays = storage.retentionDays ?: return
        if (retentionDays <= 0) return
        val thresholdMs = System.currentTimeMillis() - retentionDays.toLong() * 86_400_000L
        // A recording whose file cannot be deleted now is kept and tried again next time.
        val unreachableShares = mutableSetOf<String>()
        val pruned = recordingRunDao.getExpiredRuns(thresholdMs).filter { run ->
            val share = smbShareOf(run.outputUri)
            // Each file of a share that is gone would wait for its own connection timeout.
            share !in unreachableShares && expiredOutputDeleter(run) { error ->
                if (share != null && isShareUnreachable(error)) unreachableShares += share
            }
        }
        pruned.forEach { deleteRun(it.id) }
        if (pruned.isNotEmpty()) {
            Log.i(TAG, "Pruned ${pruned.size} recording(s) older than $retentionDays days")
        }
    }

    private suspend fun resolveRecordableSource(providerId: Long, channelId: Long, streamUrl: String): ResolvedRecordingSource {
        val source = recordingSourceResolver.resolveLiveSource(providerId, channelId, streamUrl)
        return when (source.sourceType) {
            RecordingSourceType.DASH -> throw UnsupportedRecordingException("DASH live recording is not supported yet.", RecordingFailureCategory.FORMAT_UNSUPPORTED)
            else -> source
        }
    }

    private suspend fun updateRunProgress(recordingId: String, progress: CaptureProgress) {
        recordingRunDao.updateProgress(
            id = recordingId,
            bytesWritten = progress.bytesWritten,
            averageThroughputBytesPerSecond = progress.averageThroughputBytesPerSecond,
            retryCount = progress.retryCount,
            lastProgressAtMs = progress.lastProgressAtMs,
            updatedAt = System.currentTimeMillis()
        )
    }

    private suspend fun completeRun(recordingId: String) {
        val run = recordingRunDao.getById(recordingId) ?: return
        if (run.bytesWritten <= 0L) {
            // Nothing was captured (for example the window had already ended); never report an empty file as COMPLETED.
            markRunFailed(recordingId, STREAM_ENDED_EARLY_REASON, RecordingFailureCategory.NETWORK, spawnNextOccurrence = false)
            return
        }
        val now = System.currentTimeMillis()
        recordingRunDao.update(
            run.copy(
                status = RecordingStatus.COMPLETED,
                terminalAtMs = now,
                endedAtMs = now,
                updatedAt = now
            )
        )
        alarmScheduler.cancel(recordingId)
    }

    /**
     * The file reached the drive's size limit. What is in it plays, so the run is kept as completed
     * with a note. False when there is nothing to keep, or the note could not be saved.
     */
    private suspend fun keepRunAtFileSizeLimit(recordingId: String): Boolean = runSuspendCatching {
        val run = recordingRunDao.getById(recordingId)?.takeIf { it.bytesWritten > 0L }
            ?: return@runSuspendCatching false
        val now = System.currentTimeMillis()
        recordingRunDao.update(
            run.copy(
                status = RecordingStatus.COMPLETED,
                failureReason = RecordingFailureReasonCodes.FILE_SIZE_LIMIT,
                terminalAtMs = now,
                endedAtMs = now,
                updatedAt = now
            )
        )
        alarmScheduler.cancel(recordingId)
        postStoppedEarlyNotification(
            run.id,
            run.channelName,
            run.programTitle,
            com.streamvault.data.R.string.recording_file_size_limit_body
        )
        true
    }.getOrDefault(false)

    private suspend fun startCaptureOrFail(run: RecordingRunEntity): Result<Unit> =
        when (val startResult = startCapture(run)) {
            is Result.Success -> Result.success(Unit)
            is Result.Error -> {
                markRunFailed(
                    run.id,
                    startResult.message ?: "Capture failed to start.",
                    inferFailureCategory(startResult.exception)
                )
                Result.error(startResult.message ?: "Capture failed to start.", startResult.exception)
            }
            Result.Loading -> Result.success(Unit)
        }

    /**
     * Marks [recordingId] FAILED. When the run never started (still SCHEDULED), the next occurrence of
     * its recurring series is scheduled so a failed, expired or quarantined airing does not end the series.
     * Runs that reached RECORDING already spawned their successor during promotion.
     */
    private suspend fun markRunFailed(
        recordingId: String,
        reason: String,
        category: RecordingFailureCategory,
        spawnNextOccurrence: Boolean = true,
        notifyFailure: Boolean = true
    ) {
        val run = recordingRunDao.getById(recordingId) ?: return
        if (run.bytesWritten == 0L) {
            deleteOutputTarget(
                context,
                run.outputUri,
                run.outputDisplayPath,
                run.outputCredentialsEncrypted,
                credentialCrypto
            )
        }
        val now = System.currentTimeMillis()
        recordingRunDao.update(
            run.copy(
                status = RecordingStatus.FAILED,
                failureReason = reason,
                failureCategory = category,
                terminalAtMs = now,
                endedAtMs = now,
                updatedAt = now
            )
        )
        alarmScheduler.cancel(recordingId)
        if (notifyFailure) {
            postFailureNotification(run.id, run.channelName, run.programTitle, category, reason)
        }
        if (spawnNextOccurrence && run.status == RecordingStatus.SCHEDULED) {
            spawnNextOccurrenceSafely(run)
        }
    }

    private suspend fun spawnNextOccurrenceSafely(run: RecordingRunEntity) {
        if (!run.scheduleEnabled) return
        runSuspendCatching { spawnNextRecurringRunIfNeeded(run) }
            .onFailure { error ->
                Log.w(TAG, "Unable to schedule next recurring occurrence (${error.javaClass.simpleName})")
            }
    }

    private fun postFailureNotification(
        recordingId: String,
        channelName: String,
        programTitle: String?,
        category: RecordingFailureCategory,
        reason: String
    ) {
        val notificationManager = context.getSystemService(android.app.NotificationManager::class.java) ?: return
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU &&
            context.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) !=
            android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            Log.w(TAG, "Recording failure notification skipped: POST_NOTIFICATIONS not granted")
            return
        }
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
            val channel = android.app.NotificationChannel(
                FAILURE_NOTIFICATION_CHANNEL_ID,
                context.getString(com.streamvault.data.R.string.recording_failure_channel_name),
                android.app.NotificationManager.IMPORTANCE_HIGH
            ).apply { description = context.getString(com.streamvault.data.R.string.recording_failure_channel_description) }
            notificationManager.createNotificationChannel(channel)
        }
        val title = context.getString(
            com.streamvault.data.R.string.recording_failure_title,
            programTitle ?: channelName
        )
        val body = context.getString(recordingFailureNotificationTextRes(category, reason))
        val notification = androidx.core.app.NotificationCompat.Builder(context, FAILURE_NOTIFICATION_CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_notify_error)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(androidx.core.app.NotificationCompat.BigTextStyle().bigText(body))
            .setAutoCancel(true)
            .setPriority(androidx.core.app.NotificationCompat.PRIORITY_HIGH)
            .setGroup(FAILURE_NOTIFICATION_GROUP)
            .build()
        // Several failures at once (for example after a long power-off) collapse under one summary.
        val summary = androidx.core.app.NotificationCompat.Builder(context, FAILURE_NOTIFICATION_CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_notify_error)
            .setContentTitle(context.getString(com.streamvault.data.R.string.recording_failure_channel_name))
            .setAutoCancel(true)
            .setGroup(FAILURE_NOTIFICATION_GROUP)
            .setGroupSummary(true)
            .setOnlyAlertOnce(true)
            .setGroupAlertBehavior(androidx.core.app.NotificationCompat.GROUP_ALERT_CHILDREN)
            .build()
        // Tag by recording id so two failing recordings on one channel do not replace each other.
        runCatching {
            notificationManager.notify(recordingId, FAILURE_NOTIFICATION_ID_BASE, notification)
            notificationManager.notify(FAILURE_NOTIFICATION_SUMMARY_ID, summary)
        }.onFailure { error ->
            Log.w(TAG, "Unable to post recording failure notification (${error.javaClass.simpleName})")
        }
    }

    /** Localized notice that Android's background time limit cut a recording short. */
    private fun postTimeLimitNotification(
        recordingId: String,
        channelName: String,
        programTitle: String?,
        keptPart: Boolean
    ) = postStoppedEarlyNotification(
        recordingId,
        channelName,
        programTitle,
        if (keptPart) {
            com.streamvault.data.R.string.recording_time_limit_body_kept
        } else {
            com.streamvault.data.R.string.recording_time_limit_body_empty
        }
    )

    private fun postStoppedEarlyNotification(
        recordingId: String,
        channelName: String,
        programTitle: String?,
        @androidx.annotation.StringRes bodyRes: Int
    ) {
        val notificationManager = context.getSystemService(android.app.NotificationManager::class.java) ?: return
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU &&
            context.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) !=
            android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            Log.w(TAG, "Recording time-limit notification skipped: POST_NOTIFICATIONS not granted")
            return
        }
        runCatching {
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                val channel = android.app.NotificationChannel(
                    FAILURE_NOTIFICATION_CHANNEL_ID,
                    context.getString(com.streamvault.data.R.string.recording_failure_channel_name),
                    android.app.NotificationManager.IMPORTANCE_HIGH
                ).apply { description = context.getString(com.streamvault.data.R.string.recording_failure_channel_description) }
                notificationManager.createNotificationChannel(channel)
            }
            val title = context.getString(
                com.streamvault.data.R.string.recording_time_limit_title,
                programTitle?.takeIf { it.isNotBlank() } ?: channelName
            )
            val body = context.getString(bodyRes)
            val notification = androidx.core.app.NotificationCompat.Builder(context, FAILURE_NOTIFICATION_CHANNEL_ID)
                .setSmallIcon(android.R.drawable.stat_notify_error)
                .setContentTitle(title)
                .setContentText(body)
                .setStyle(androidx.core.app.NotificationCompat.BigTextStyle().bigText(body))
                .setAutoCancel(true)
                .setPriority(androidx.core.app.NotificationCompat.PRIORITY_HIGH)
                .build()
            notificationManager.notify(recordingId, TIME_LIMIT_NOTIFICATION_ID_BASE, notification)
        }.onFailure { error ->
            Log.w(TAG, "Unable to post recording time-limit notification (${error.javaClass.simpleName})")
        }
    }

    private suspend fun markInterruptedRun(run: RecordingRunEntity) {
        if (run.bytesWritten > 0L) {
            // What was recorded plays, as for an interrupted run whose window has already ended.
            val now = System.currentTimeMillis()
            recordingRunDao.update(
                run.copy(
                    status = RecordingStatus.COMPLETED,
                    failureCategory = RecordingFailureCategory.NONE,
                    failureReason = RecordingFailureReasonCodes.INTERRUPTED,
                    endedAtMs = now,
                    terminalAtMs = now,
                    updatedAt = now
                )
            )
            alarmScheduler.cancel(run.id)
            return
        }
        markRunFailed(
            recordingId = run.id,
            reason = "Recording was interrupted after the app process stopped. Capture was not resumed to avoid overwriting the existing recording.",
            category = RecordingFailureCategory.UNKNOWN
        )
    }

    /**
     * A RECORDING run without an in-process capture was interrupted (reboot, app update, process
     * death). When enough of its window remains, the rest is recorded as a new one-off run with its
     * own output file, so the part already captured is never overwritten. The continuation starts
     * through an immediate start alarm, which may start the foreground service from the background.
     */
    private suspend fun resumeOrFailInterruptedRun(run: RecordingRunEntity) {
        val now = System.currentTimeMillis()
        if (run.scheduledEndMs - now < MIN_RESUME_WINDOW_MS) {
            markInterruptedRun(run)
            return
        }
        // The failure reason of an in-flight run is not persisted, so a storage-related crash
        // (disk full) cannot be recognised afterwards. Do not resume into a disk that is still
        // full: that would refill it and crash again.
        val availableBytes = try {
            ensureStorageStateSync().availableBytes
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: android.database.sqlite.SQLiteFullException) {
            0L
        } catch (error: Exception) {
            null
        }
        if (isStorageTooLowToResume(availableBytes)) {
            // Not resumed, but what was recorded plays.
            if (run.bytesWritten > 0L) {
                markInterruptedRun(run)
                return
            }
            markRunFailed(
                run.id,
                "Insufficient disk space (${(availableBytes ?: 0L) / 1_048_576} MB free, ${MIN_FREE_SPACE_BYTES / 1_048_576} MB required).",
                RecordingFailureCategory.STORAGE
            )
            return
        }
        // Reconciliation can run concurrently (manager init and the restore worker after a boot);
        // re-check under the lock so only one pass creates a continuation.
        recordingMutex.withLock {
            val current = recordingRunDao.getById(run.id)
            if (current?.status != RecordingStatus.RECORDING || isActiveJob(run.id)) return
            resumeInterruptedRunLocked(current, now)
        }
    }

    private suspend fun resumeInterruptedRunLocked(run: RecordingRunEntity, now: Long) {
        // End the interrupted part first: a crash before the insert then loses only the resume,
        // never creates two continuations for one run.
        completeInterruptedPart(run, now)
        val continuation = run.toContinuationRun(now)
        recordingRunDao.insert(continuation)
        when (val alarmResult = alarmScheduler.scheduleStart(continuation.id, continuation.scheduledStartMs)) {
            is Result.Error -> markRunFailed(
                continuation.id,
                alarmResult.message,
                RecordingFailureCategory.UNKNOWN,
                spawnNextOccurrence = false
            )
            else -> Unit
        }
    }

    /**
     * Closes the interrupted part of a recording that continues in a new part. A part with data is a
     * usable (shorter) recording, so it is COMPLETED with the diagnostic note, as for the
     * foreground-service time limit, and no failure notification is posted because recording goes on.
     */
    private suspend fun completeInterruptedPart(run: RecordingRunEntity, now: Long) {
        if (run.bytesWritten <= 0L) {
            markRunFailed(
                recordingId = run.id,
                reason = INTERRUPTED_RESUMED_REASON,
                category = RecordingFailureCategory.UNKNOWN,
                notifyFailure = false
            )
            return
        }
        recordingRunDao.update(
            run.copy(
                status = RecordingStatus.COMPLETED,
                failureCategory = RecordingFailureCategory.NONE,
                failureReason = INTERRUPTED_RESUMED_REASON,
                endedAtMs = now,
                terminalAtMs = now,
                updatedAt = now
            )
        )
        alarmScheduler.cancel(run.id)
    }

    private fun RecordingRunEntity.toContinuationRun(nowMs: Long): RecordingRunEntity = copy(
        id = UUID.randomUUID().toString(),
        status = RecordingStatus.SCHEDULED,
        scheduledStartMs = nowMs,
        // One-off: the interrupted run already scheduled the next occurrence of its series.
        recurrence = RecordingRecurrence.NONE,
        recurringRuleId = null,
        sourceType = RecordingSourceType.UNKNOWN,
        resolvedUrl = null,
        headersJson = "{}",
        userAgent = null,
        networkProfileJson = "{}",
        expirationTime = null,
        providerLabel = null,
        // No output: promotion creates a new, uniquely named file for this part.
        outputUri = null,
        outputDisplayPath = null,
        outputCredentialsEncrypted = null,
        bytesWritten = 0L,
        averageThroughputBytesPerSecond = 0L,
        retryCount = 0,
        lastProgressAtMs = null,
        failureCategory = RecordingFailureCategory.NONE,
        failureReason = null,
        terminalAtMs = null,
        startedAtMs = null,
        endedAtMs = null,
        scheduleEnabled = true,
        alarmStartAtMs = nowMs,
        alarmStopAtMs = null,
        exactAlarmArmed = true,
        createdAt = nowMs,
        updatedAt = nowMs
    )

    private suspend fun quarantineReconciliationRow(run: RecordingRunEntity, reason: String) {
        markRunFailed(
            recordingId = run.id,
            reason = "Recording reconciliation quarantined this row: $reason",
            category = RecordingFailureCategory.UNKNOWN
        )
    }

    private suspend fun persistManualRun(
        request: RecordingRequest,
        source: ResolvedRecordingSource,
        outputTarget: RecordingOutputTarget
    ): RecordingRunEntity = recordingMutex.withLock {
        validateRecordingWindowOrThrow(
            request.scheduledStartMs,
            request.scheduledEndMs,
            request.providerId,
            startsNowChannelId = request.channelId
        )
        transactionRunner.inTransaction {
            val scheduleId = recordingScheduleDao.insert(
                buildScheduleEntity(
                    request = request,
                    recurrence = RecordingRecurrence.NONE,
                    recurringRuleId = null,
                    isManual = true
                )
            )
            val run = createManualRun(scheduleId, request, source, outputTarget)
            recordingRunDao.insert(run)
            run
        }
    }

    /**
     * A pending or running recording that already covers exactly what [request] asks for. Two
     * requests for a programme that is on air both mean "from now", so only their end has to match.
     * For a repeating request this can also be a single recording of the airing, which
     * [repeatPlannedRecording] then turns into the series.
     */
    private suspend fun findSameRecording(request: RecordingRequest): RecordingRunEntity? {
        val nowMs = System.currentTimeMillis()
        val covering = plannedRunsOverlapping(request.scheduledStartMs, request.scheduledEndMs).filter { run ->
            if (run.providerId != request.providerId || run.channelId != request.channelId) return@filter false
            // Another kind of series does not cover this one.
            if (request.recurrence != RecordingRecurrence.NONE &&
                run.recurrence != RecordingRecurrence.NONE &&
                run.recurrence != request.recurrence
            ) {
                return@filter false
            }
            val (startMs, endMs) = programmeWindow(run)
            endMs == request.scheduledEndMs &&
                (startMs == request.scheduledStartMs ||
                    (startMs <= nowMs && request.scheduledStartMs <= nowMs))
        }
        return covering.firstOrNull { it.recurrence == request.recurrence } ?: covering.firstOrNull()
    }

    /**
     * Makes the single recording [run] the first airing of the series [request] asks for, so the
     * airing is not recorded twice. A run that is a part or a retry of that series stays as it is.
     */
    private suspend fun repeatPlannedRecording(
        run: RecordingRunEntity,
        request: RecordingRequest,
        recurringRuleId: String
    ): RecordingRunEntity {
        val schedule = recordingScheduleDao.getById(run.scheduleId)
        if (schedule != null && schedule.enabled && schedule.recurrence == request.recurrence) return run
        val series = buildScheduleEntity(request, request.recurrence, recurringRuleId, isManual = false)
        val started = run.status == RecordingStatus.RECORDING
        val (repeating, firstAiring) = transactionRunner.inTransaction {
            // A schedule that already repeats may still carry other runs, so it is left alone.
            val scheduleId = if (schedule != null && schedule.recurrence == RecordingRecurrence.NONE) {
                recordingScheduleDao.update(series.copy(id = schedule.id, createdAt = schedule.createdAt))
                schedule.id
            } else {
                recordingScheduleDao.insert(series)
            }
            // The padded window of this airing, from which the later ones are counted.
            val planned = createPendingRun(scheduleId, request.copy(recurringRuleId = recurringRuleId))
            val repeating = run.copy(
                scheduleId = scheduleId,
                recurrence = request.recurrence,
                recurringRuleId = recurringRuleId,
                scheduledStartMs = if (started) run.scheduledStartMs else planned.scheduledStartMs,
                scheduledEndMs = if (started) run.scheduledEndMs else planned.scheduledEndMs,
                alarmStartAtMs = if (started) run.alarmStartAtMs else planned.alarmStartAtMs,
                updatedAt = System.currentTimeMillis()
            )
            recordingRunDao.update(repeating)
            repeating to planned.copy(id = run.id)
        }
        if (started) {
            // The next airing is normally scheduled when a run starts, which this one already did.
            spawnNextOccurrenceSafely(firstAiring)
        } else if (repeating.scheduledStartMs != run.scheduledStartMs) {
            scheduleStartAlarmOrFail(repeating.id, repeating.scheduledStartMs)
        }
        return repeating
    }

    /** Returns the run and whether it is new. */
    private suspend fun persistScheduledRun(
        request: RecordingRequest,
        recurringRuleId: String?
    ): Pair<RecordingRunEntity, Boolean> = recordingMutex.withLock {
        findSameRecording(request)?.let { existing ->
            val repeats = request.recurrence != RecordingRecurrence.NONE && existing.recurrence == RecordingRecurrence.NONE
            val run = if (repeats && recurringRuleId != null) {
                repeatPlannedRecording(existing, request, recurringRuleId)
            } else {
                existing
            }
            return@withLock run to false
        }
        validateRecordingWindowOrThrow(request.scheduledStartMs, request.scheduledEndMs, request.providerId)
        insertScheduledRun(request, recurringRuleId) to true
    }

    /** The schedule and its first run are stored together, never one without the other. */
    private suspend fun insertScheduledRun(
        request: RecordingRequest,
        recurringRuleId: String?
    ): RecordingRunEntity = transactionRunner.inTransaction {
        val scheduleId = recordingScheduleDao.insert(
            buildScheduleEntity(
                request = request,
                recurrence = request.recurrence,
                recurringRuleId = recurringRuleId,
                isManual = false
            )
        )
        val run = createPendingRun(
            scheduleId = scheduleId,
            request = request.copy(recurringRuleId = recurringRuleId)
        )
        recordingRunDao.insert(run)
        run
    }

    private fun buildScheduleEntity(
        request: RecordingRequest,
        recurrence: RecordingRecurrence,
        recurringRuleId: String?,
        isManual: Boolean
    ): RecordingScheduleEntity = RecordingScheduleEntity(
        providerId = request.providerId,
        channelId = request.channelId,
        channelName = request.channelName,
        streamUrl = request.streamUrl,
        programTitle = request.programTitle,
        requestedStartMs = request.scheduledStartMs,
        requestedEndMs = request.scheduledEndMs,
        recurrence = recurrence,
        recurringRuleId = recurringRuleId,
        enabled = true,
        isManual = isManual,
        priority = request.priority
    )

    private fun createManualRun(
        scheduleId: Long,
        request: RecordingRequest,
        source: ResolvedRecordingSource,
        outputTarget: RecordingOutputTarget
    ): RecordingRunEntity {
        val (outputUri, outputDisplayPath) = outputTarget.asPersistenceValues()
        val outputCredentialsEncrypted = outputTarget.encryptedSmbCredentials(credentialCrypto)
        val now = System.currentTimeMillis()
        return RecordingRunEntity(
            id = UUID.randomUUID().toString(),
            scheduleId = scheduleId,
            providerId = request.providerId,
            channelId = request.channelId,
            channelName = request.channelName,
            streamUrl = request.streamUrl,
            programTitle = request.programTitle,
            scheduledStartMs = request.scheduledStartMs,
            scheduledEndMs = request.scheduledEndMs,
            recurrence = RecordingRecurrence.NONE,
            status = RecordingStatus.RECORDING,
            sourceType = source.sourceType,
            resolvedUrl = source.url,
            headersJson = headersToJson(source.headers),
            userAgent = source.userAgent,
            networkProfileJson = source.networkProfile.toJson(),
            expirationTime = source.expirationTime,
            providerLabel = source.providerLabel,
            outputUri = outputUri,
            outputDisplayPath = outputDisplayPath,
            outputCredentialsEncrypted = outputCredentialsEncrypted,
            startedAtMs = now,
            scheduleEnabled = true,
            priority = request.priority,
            alarmStopAtMs = request.scheduledEndMs,
            createdAt = now,
            updatedAt = now
        )
    }

    private suspend fun createPendingRun(scheduleId: Long, request: RecordingRequest): RecordingRunEntity {
        val now = System.currentTimeMillis()
        val paddingBeforeMs = if (request.paddingBeforeMs > 0) {
            request.paddingBeforeMs
        } else {
            preferencesRepository.recordingPaddingBeforeMinutes.first().toLong() * 60_000L
        }
        val paddingAfterMs = if (request.paddingAfterMs > 0) {
            request.paddingAfterMs
        } else {
            preferencesRepository.recordingPaddingAfterMinutes.first().toLong() * 60_000L
        }
        val effectiveStart = (request.scheduledStartMs - paddingBeforeMs).coerceAtLeast(0L)
        val effectiveEnd = request.scheduledEndMs + paddingAfterMs
        return RecordingRunEntity(
            id = UUID.randomUUID().toString(),
            scheduleId = scheduleId,
            providerId = request.providerId,
            channelId = request.channelId,
            channelName = request.channelName,
            streamUrl = request.streamUrl,
            programTitle = request.programTitle,
            scheduledStartMs = effectiveStart,
            scheduledEndMs = effectiveEnd,
            recurrence = request.recurrence,
            recurringRuleId = request.recurringRuleId,
            status = RecordingStatus.SCHEDULED,
            scheduleEnabled = true,
            priority = request.priority,
            alarmStartAtMs = effectiveStart,
            createdAt = now,
            updatedAt = now
        )
    }

    private suspend fun spawnNextRecurringRunIfNeeded(run: RecordingRunEntity) {
        if (run.recurrence == RecordingRecurrence.NONE || run.recurringRuleId.isNullOrBlank()) return
        val scheduledRuns = recordingRunDao.getByStatus(RecordingStatus.SCHEDULED)
        val activeRuns = (scheduledRuns + recordingRunDao.getRecordingRuns()).distinctBy { it.id }
            .map { other ->
                val (programmeStartMs, programmeEndMs) = programmeWindow(other)
                other.copy(scheduledStartMs = programmeStartMs, scheduledEndMs = programmeEndMs)
            }
        val (ownStartMs, ownEndMs) = programmeWindow(run)
        val paddingBeforeMs = ownStartMs - run.scheduledStartMs
        val paddingAfterMs = run.scheduledEndMs - ownEndMs
        val lookAheadLimit = when (run.recurrence) {
            RecordingRecurrence.DAILY -> 366
            RecordingRecurrence.WEEKLY -> 104
            RecordingRecurrence.NONE -> 0
        }
        // Same capacity policy as validateRecordingWindow, so an occurrence the device can record
        // alongside other recordings is not skipped as a conflict.
        val maxSimultaneousRecordings = recordingStorageDao.get()?.maxSimultaneousRecordings ?: 2
        val providerMaxConnections = providerDao.getById(run.providerId)?.let { provider ->
            connectionLimitFor(provider.reportsConnectionLimit(), run.providerId)
        }

        val nowMs = System.currentTimeMillis()
        for (occurrenceIndex in 1..lookAheadLimit) {
            val nextWindow = nextRecurringWindow(run, occurrenceIndex) ?: return
            val nextStart = nextWindow.first
            val nextEnd = nextWindow.second
            // An expired or long-missed run must not spawn occurrences that are already over.
            if (nextEnd <= nowMs) continue
            val overlappingPending = scheduledRuns.any {
                it.recurringRuleId == run.recurringRuleId && it.scheduledStartMs == nextStart
            }
            if (overlappingPending) return

            val conflict = activeRuns.findRecordingRunCapacityConflict(
                candidateStartMs = nextStart + paddingBeforeMs,
                candidateEndMs = nextEnd - paddingAfterMs,
                candidateProviderId = run.providerId,
                maxSimultaneousRecordings = maxSimultaneousRecordings,
                providerMaxConnections = providerMaxConnections,
                statuses = setOf(RecordingStatus.SCHEDULED, RecordingStatus.RECORDING),
                ignoredRunId = run.id
            )
            if (conflict != null) {
                val conflictTitle = conflict.programTitle ?: conflict.channelName
                val skippedRun = run.toConflictFailure(
                    conflictStartMs = nextStart,
                    conflictEndMs = nextEnd,
                    reason = "Skipped recurring occurrence because it conflicts with '$conflictTitle'."
                )
                recordingRunDao.insert(skippedRun)
                continue
            }

            val now = System.currentTimeMillis()
            val nextRun = run.copy(
                id = UUID.randomUUID().toString(),
                status = RecordingStatus.SCHEDULED,
                scheduledStartMs = nextStart,
                scheduledEndMs = nextEnd,
                sourceType = RecordingSourceType.UNKNOWN,
                resolvedUrl = null,
                headersJson = "{}",
                userAgent = null,
                networkProfileJson = "{}",
                expirationTime = null,
                providerLabel = null,
                outputUri = null,
                outputDisplayPath = null,
                outputCredentialsEncrypted = null,
                bytesWritten = 0L,
                averageThroughputBytesPerSecond = 0L,
                retryCount = 0,
                lastProgressAtMs = null,
                failureCategory = RecordingFailureCategory.NONE,
                failureReason = null,
                terminalAtMs = null,
                startedAtMs = null,
                endedAtMs = null,
                alarmStartAtMs = nextStart,
                alarmStopAtMs = null,
                createdAt = now,
                updatedAt = now
            )
            recordingRunDao.insert(nextRun)
            when (val alarmResult = alarmScheduler.scheduleStart(nextRun.id, nextRun.scheduledStartMs)) {
                is Result.Error -> markRunFailed(
                    nextRun.id,
                    alarmResult.message,
                    RecordingFailureCategory.UNKNOWN,
                    spawnNextOccurrence = false
                )
                else -> Unit
            }
            return
        }

        Log.w(TAG, "Unable to find a non-conflicting future slot for recurring recording ${run.id}")
    }

    private fun nextRecurringWindow(run: RecordingRunEntity, occurrencesAhead: Int = 1): Pair<Long, Long>? {
        if (run.scheduledEndMs <= run.scheduledStartMs) return null

        val zoneId = ZoneId.systemDefault()
        val startZoned = Instant.ofEpochMilli(run.scheduledStartMs).atZone(zoneId)
        val nextStartZoned = when (run.recurrence) {
            RecordingRecurrence.NONE -> return null
            RecordingRecurrence.DAILY -> startZoned.plusDays(occurrencesAhead.toLong())
            RecordingRecurrence.WEEKLY -> startZoned.plusWeeks(occurrencesAhead.toLong())
        }
        val recordingDuration = Duration.ofMillis(run.scheduledEndMs - run.scheduledStartMs)
        val nextStartMs = nextStartZoned.toInstant().toEpochMilli()
        val nextEndMs = nextStartZoned.plus(recordingDuration).toInstant().toEpochMilli()
        return nextStartMs to nextEndMs
    }

    /**
     * Returns a failure message, or null when the window is fine. For a recording that starts now
     * ([startsNowChannelId] set), current playback of the same provider counts as a connection unless
     * it is the same channel (shared); when that is what overflows the limit this throws
     * [ProviderConnectionInUseException] so the UI can offer "switch and record".
     */
    private suspend fun validateRecordingWindow(
        startMs: Long,
        endMs: Long,
        providerId: Long,
        startsNowChannelId: Long? = null
    ): String? {
        val storage = ensureStorageStateSync()
        // A start that is due now needs its connection now, also from a recording in its padding.
        val overlapping = if (startsNowChannelId == null) {
            runsWithProgrammeOverlapping(startMs, endMs)
        } else {
            plannedRunsOverlapping(startMs, endMs)
        }
        // Padded times for a start that is due now, programme times otherwise, as filtered above.
        val windows = overlapping.associate { run ->
            run.id to if (startsNowChannelId == null) {
                programmeWindow(run)
            } else {
                run.scheduledStartMs to run.scheduledEndMs
            }
        }
        fun mostAtOnce(runs: List<RecordingRunEntity>) =
            busiestMoment(runs, startMs, endMs) { windows.getValue(it.id) }
        val together = mostAtOnce(overlapping)
        if (together.size >= storage.maxSimultaneousRecordings) {
            val title = together.firstOrNull()?.programTitle ?: together.firstOrNull()?.channelName.orEmpty()
            throw RecordingConflictException("Recording conflicts with an existing active recording for $title.")
        }
        val provider = providerDao.getById(providerId)
            ?: return "Recording provider no longer exists."
        // M3U playlists never report a limit (their stored value is just the default of 1), so the
        // per-provider cap applies only to providers that do; maxSimultaneousRecordings bounds the total.
        val providerMaxConnections = connectionLimitFor(provider.reportsConnectionLimit(), providerId)
        if (providerMaxConnections != null &&
            mostAtOnce(overlapping.filter { it.providerId == providerId }).size >= providerMaxConnections
        ) {
            return PROVIDER_CONNECTION_LIMIT_MESSAGE
        }
        if (startsNowChannelId != null) {
            val session = livePlaybackSessionRegistry.current.value
            val playing = session?.identity
            val limit = connectionLimitFor(provider.reportsConnectionLimit(), providerId)
            val check = connectionsInUseAfter(
                change = ConnectionChange.StartRecording(providerId, startsNowChannelId),
                activeRecordings = getActiveRecordingConnections(providerId),
                currentPlayback = playing,
                providerMaxConnections = limit,
                playbackShareable = session?.shareable != false
            )
            if (!check.allowed) {
                val playingChannelId = check.playingChannelId
                if (check.blockedBy == ConnectionBlocker.PLAYBACK && playingChannelId != null && limit != null) {
                    throw ProviderConnectionInUseException(
                        providerId = providerId,
                        playingChannelId = playingChannelId,
                        limit = limit,
                        message = PROVIDER_CONNECTION_LIMIT_MESSAGE
                    )
                }
                return PROVIDER_CONNECTION_LIMIT_MESSAGE
            }
        }
        return null
    }

    /**
     * A recording the user asked for wins over the small live preview: when the account has no
     * connection for both, the preview stops. Every start of a capture comes through here.
     */
    private suspend fun stopPreviewForRecording(run: RecordingRunEntity) {
        if (livePlaybackSessionRegistry.previewConnections(run.providerId) == 0) return
        val limit = getProviderConnectionLimit(run.providerId) ?: return
        val recordings = getActiveRecordingConnections(run.providerId).count { it.recordingId != run.id } + 1
        if (recordings + livePlaybackSessionRegistry.playerConnections(run.providerId) > limit) {
            livePlaybackSessionRegistry.yieldPreviews(run.providerId)
        }
    }

    override suspend fun getActiveRecordingConnections(providerId: Long): List<ActiveRecordingConnection> =
        recordingRunDao.getRecordingRuns()
            .filter { it.providerId == providerId }
            .map { ActiveRecordingConnection(it.id, it.providerId, it.channelId, it.channelName) }

    override suspend fun getProviderConnectionLimit(providerId: Long): Int? {
        val provider = providerDao.getById(providerId) ?: return null
        return connectionLimitFor(provider.reportsConnectionLimit(), providerId)
    }

    /** Providers that never report a limit, and a missing runtime row, mean "unknown" (never full). */
    private suspend fun connectionLimitFor(reportsLimit: Boolean, providerId: Long): Int? {
        if (!reportsLimit) return null
        return providerSnapshotDao?.getRuntime(providerId)?.maxConnections
    }

    private suspend fun validateRecordingWindowOrThrow(
        startMs: Long,
        endMs: Long,
        providerId: Long,
        startsNowChannelId: Long? = null
    ) {
        validateRecordingWindow(startMs, endMs, providerId, startsNowChannelId)?.let { message ->
            // A full provider is a conflict like a full device: the screens can offer to replace.
            if (message == PROVIDER_CONNECTION_LIMIT_MESSAGE) throw RecordingConflictException(message)
            throw IllegalStateException(message)
        }
    }

    private suspend fun scheduleStartAlarmOrFail(recordingId: String, whenMs: Long) {
        when (val result = alarmScheduler.scheduleStart(recordingId, whenMs)) {
            is Result.Success -> Unit
            is Result.Error -> {
                // User-initiated scheduling surfaces this error directly; do not chain further alarms.
                markRunFailed(recordingId, result.message, RecordingFailureCategory.UNKNOWN, spawnNextOccurrence = false)
                throw IllegalStateException(result.message, result.exception)
            }
            Result.Loading -> Unit
        }
    }

    private suspend fun scheduleStopAlarmOrFail(recordingId: String, whenMs: Long) {
        when (val result = alarmScheduler.scheduleStop(recordingId, whenMs)) {
            is Result.Success -> Unit
            is Result.Error -> {
                markRunFailed(recordingId, result.message, RecordingFailureCategory.UNKNOWN)
                throw IllegalStateException(result.message, result.exception)
            }
            Result.Loading -> Unit
        }
    }

    private suspend fun removeActiveJob(id: String, expected: ActiveCapture? = null): ActiveCapture? =
        activeJobsMutex.withLock {
            val current = activeJobs[id] ?: return@withLock null
            if (expected != null && current !== expected) return@withLock null
            activeJobs.remove(id)
        }

    private suspend fun cancelActiveJob(id: String) {
        val capture = activeJobsMutex.withLock { activeJobs[id] }
        capture?.let {
            it.cancelAndJoin()
            removeActiveJob(id, it)
        }
    }

    private suspend fun isActiveJob(id: String): Boolean =
        activeJobsMutex.withLock { activeJobs[id]?.isActive == true }

    private suspend fun observeActiveRecordingCountSync(): Int =
        activeJobsMutex.withLock { activeJobs.values.count { it.isActive } }

    private suspend fun existingOutputTarget(run: RecordingRunEntity): RecordingOutputTarget = when {
        run.outputUri?.startsWith("smb://", ignoreCase = true) == true -> {
            val credentials = decodeSmbCredentials(run.outputCredentialsEncrypted, credentialCrypto)
                ?: recordingStorageDao.get()?.let {
                    decodeSmbCredentials(it.smbCredentialsEncrypted, credentialCrypto)
                }
                ?: throw IllegalStateException("SMB credentials are unavailable. Reconfigure the SMB recording folder.")
            RecordingOutputTarget.SmbTarget(run.outputUri, credentials, run.outputDisplayPath)
        }
        !run.outputUri.isNullOrBlank() -> RecordingOutputTarget.DocumentTarget(
            uri = run.outputUri.toUri(),
            displayPath = run.outputDisplayPath
        )
        !run.outputDisplayPath.isNullOrBlank() -> RecordingOutputTarget.FileTarget(File(run.outputDisplayPath))
        else -> throw IllegalStateException("Recording output target is unavailable.")
    }

    /** A failed call with a message the screens show as it is; [detail] is the English diagnostic. */
    private fun userError(
        detail: String?,
        cause: Throwable? = null,
        @StringRes fallback: Int = R.string.recording_error_setup
    ): Result.Error {
        val text = if (cause is ExactRecordingAlarmAccessException) {
            context.getString(R.string.recording_error_alarm)
        } else {
            recordingMessageText(context, detail) ?: context.getString(fallback)
        }
        return Result.error(text.orEmpty(), cause)
    }

    private fun RecordingItem.withDisplayedFailureReason(): RecordingItem =
        copy(failureReason = displayedRecordingFailureReason(context, failureCategory, failureReason))

    private fun RecordingRunEntity.toStandaloneDomain(): RecordingItem = RecordingItem(
        id = id,
        scheduleId = scheduleId,
        providerId = providerId,
        channelId = channelId,
        channelName = channelName,
        streamUrl = streamUrl,
        scheduledStartMs = scheduledStartMs,
        scheduledEndMs = scheduledEndMs,
        programTitle = programTitle,
        outputPath = outputDisplayPath,
        outputUri = outputUri,
        outputDisplayPath = outputDisplayPath,
        recurrence = recurrence,
        recurringRuleId = recurringRuleId,
        status = status,
        sourceType = sourceType,
        bytesWritten = bytesWritten,
        averageThroughputBytesPerSecond = averageThroughputBytesPerSecond,
        retryCount = retryCount,
        lastProgressAtMs = lastProgressAtMs,
        failureCategory = failureCategory,
        scheduleEnabled = scheduleEnabled,
        priority = priority,
        failureReason = failureReason,
        terminalAtMs = terminalAtMs,
        exactAlarmArmed = exactAlarmArmed
    )

}

/**
 * Whether an interrupted recording must not be resumed because storage is (still) full.
 * `null` means the free space could not be determined, in which case resuming proceeds as before.
 */
internal fun isStorageTooLowToResume(availableBytes: Long?): Boolean =
    availableBytes != null && availableBytes < MIN_FREE_SPACE_BYTES
