package com.streamvault.data.manager

import android.app.NotificationManager
import android.content.ContentResolver
import android.database.sqlite.SQLiteException
import android.content.Context
import com.google.common.truth.Truth.assertThat
import com.google.gson.Gson
import com.streamvault.domain.settings.ScopedPlaybackQualityPreference
import com.streamvault.domain.settings.QualityLimitOverride
import com.streamvault.domain.settings.PlaybackQualityProfile
import com.streamvault.domain.settings.PlaybackQualityPreferences
import com.streamvault.domain.settings.PlaybackQualityPreferenceScope
import com.streamvault.domain.settings.PlaybackQualityLimit
import com.streamvault.data.local.entity.ChannelEntity
import com.streamvault.data.local.dao.ChannelDao
import com.streamvault.data.local.DatabaseTransactionRunner
import com.streamvault.data.local.dao.ProviderDao
import com.streamvault.data.local.dao.ProviderSnapshotDao
import com.streamvault.data.local.entity.ProviderAccountRuntimeEntity
import com.streamvault.data.local.dao.RecordingRunDao
import com.streamvault.data.local.dao.RecordingScheduleDao
import com.streamvault.data.local.dao.RecordingStorageDao
import com.streamvault.data.local.entity.ProviderEntity
import com.streamvault.data.local.entity.RecordingRunEntity
import com.streamvault.data.local.entity.RecordingScheduleEntity
import com.streamvault.data.local.entity.RecordingStorageEntity
import com.streamvault.data.manager.recording.HlsLiveCaptureEngine
import com.streamvault.data.manager.recording.RecordingAlarmScheduler
import com.streamvault.data.manager.recording.RecordingServiceLauncher
import com.streamvault.data.manager.recording.RecordingSourceResolver
import com.streamvault.data.manager.recording.ResolvedRecordingSource
import com.streamvault.data.manager.recording.TsPassThroughCaptureEngine
import com.streamvault.data.preferences.PreferencesRepository
import com.streamvault.domain.model.LivePlaybackIdentity
import com.streamvault.domain.model.ProviderConnectionInUseException
import com.streamvault.domain.model.ProviderType
import com.streamvault.domain.util.LivePlaybackSession
import com.streamvault.domain.util.LivePlaybackSessionRegistry
import com.streamvault.domain.util.LivePlaybackStreamKind
import com.streamvault.domain.model.RecordingFailureCategory
import com.streamvault.domain.model.RecordingFailureReasonCodes
import com.streamvault.domain.model.RecordingRecurrence
import com.streamvault.domain.model.RecordingReconciliationResult
import com.streamvault.domain.model.RecordingRequest
import com.streamvault.domain.model.RecordingSourceType
import com.streamvault.domain.model.RecordingStatus
import com.streamvault.domain.model.Result
import java.io.File
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.argumentCaptor
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.doSuspendableAnswer
import org.mockito.kotlin.atLeastOnce
import org.mockito.kotlin.argThat
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.timeout
import org.mockito.kotlin.times
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever

class RecordingManagerImplTest {

    private val context: Context = mock { on { getString(any<Int>()) } doReturn "recording message" }
    private val providerDao: ProviderDao = mock()
    private val recordingScheduleDao: RecordingScheduleDao = mock()
    private val recordingRunDao: RecordingRunDao = mock()
    private val recordingStorageDao: RecordingStorageDao = mock()
    private val recordingSourceResolver: RecordingSourceResolver = mock()
    private val tsEngine: TsPassThroughCaptureEngine = mock()
    private val hlsEngine: HlsLiveCaptureEngine = mock()
    private val alarmScheduler: RecordingAlarmScheduler = mock()
    private val preferencesRepository: PreferencesRepository = mock()
    private val recordingServiceLauncher: RecordingServiceLauncher = mock()
    private var inTransaction = false
    private val transactionRunner = object : DatabaseTransactionRunner {
        override suspend fun <T> inTransaction(block: suspend () -> T): T {
            inTransaction = true
            return try {
                block()
            } finally {
                inTransaction = false
            }
        }
    }

    private val tempRoot = File("build/tmp/recording-manager-tests/${UUID.randomUUID()}").apply { mkdirs() }

    init {
        whenever(context.filesDir).thenReturn(tempRoot)
        whenever(context.getExternalFilesDir(any())).thenReturn(null)
        whenever(context.contentResolver).thenReturn(mock<ContentResolver>())
        whenever(context.getSystemService(NotificationManager::class.java)).thenReturn(null)
        whenever(preferencesRepository.recordingWifiOnly).thenReturn(flowOf(false))
        whenever(preferencesRepository.recordingPaddingBeforeMinutes).thenReturn(flowOf(0))
        whenever(preferencesRepository.recordingPaddingAfterMinutes).thenReturn(flowOf(0))
        whenever(preferencesRepository.playbackQualityPreferences).thenReturn(flowOf(PlaybackQualityPreferences()))
        whenever(preferencesRepository.getPlaybackQualityPreference(any())).thenReturn(flowOf(null))
        whenever(alarmScheduler.canScheduleExactAlarms()).thenReturn(true)
        whenever(alarmScheduler.scheduleStart(any(), any())).thenReturn(Result.success(Unit))
        whenever(alarmScheduler.scheduleStop(any(), any())).thenReturn(Result.success(Unit))
        runBlocking {
            whenever(recordingStorageDao.get()).thenReturn(defaultStorage())
            whenever(recordingRunDao.getAlarmManagedScheduledRuns()).thenReturn(emptyList())
            whenever(recordingRunDao.getRecordingRuns()).thenReturn(emptyList())
            whenever(recordingRunDao.getOverlapping(any(), any())).thenReturn(emptyList())
            whenever(providerDao.getById(any())).thenReturn(providerEntity())
        }
    }

    @Test
    fun `a removed recording forgets its remembered lock`(): Unit = runBlocking {
        whenever(recordingRunDao.getById("run-1"))
            .thenReturn(scheduledRun(id = "run-1", status = RecordingStatus.COMPLETED))

        createManager().removeRecordingFromList("run-1")

        verify(preferencesRepository).removeProtectedRecordingId("run-1")
    }

    @Test
    fun `releasing a provider removes pending runs and keeps what a running capture recorded`(): Unit = runBlocking {
        val manager = createManager()
        val pending = scheduledRun(id = "pending")
        val running = scheduledRun(id = "running", status = RecordingStatus.RECORDING).copy(bytesWritten = 512L)
        val otherProvider = scheduledRun(id = "other").copy(providerId = 8L)
        whenever(recordingRunDao.getByStatus(RecordingStatus.SCHEDULED)).thenReturn(listOf(pending, otherProvider))
        whenever(recordingRunDao.getRecordingRuns()).thenReturn(listOf(running))
        whenever(recordingRunDao.getById("running")).thenReturn(running)

        manager.releaseProviderRecordings(7L)

        verify(alarmScheduler).cancel("pending")
        verify(recordingRunDao).delete("pending")
        verify(recordingRunDao, never()).delete("other")
        verify(recordingRunDao, never()).delete("running")
        val saved = argumentCaptor<RecordingRunEntity>()
        // The manager's own first pass may write the running row as well.
        verify(recordingRunDao, atLeastOnce()).update(saved.capture())
        assertThat(saved.allValues.any { it.status == RecordingStatus.COMPLETED && it.bytesWritten == 512L }).isTrue()
    }

    @Test
    fun `force scheduling frees one slot and keeps the replaced series going`(): Unit = runBlocking {
        val series = scheduledRun(
            id = "series",
            recurrence = RecordingRecurrence.DAILY,
            recurringRuleId = "rule-force"
        ).copy(createdAt = 2L)
        val running = scheduledRun(id = "running", status = RecordingStatus.RECORDING).copy(createdAt = 1L)
        whenever(recordingRunDao.getOverlapping(any(), any())).thenReturn(listOf(running, series))
        whenever(recordingRunDao.getById("series")).thenReturn(series)
        whenever(recordingRunDao.getByStatus(RecordingStatus.SCHEDULED)).thenReturn(emptyList())
        whenever(recordingScheduleDao.insert(any())).thenReturn(17L)

        val result = createManager().forceScheduleRecording(recordingRequest())

        assertThat(result).isInstanceOf(Result.Success::class.java)
        verify(recordingRunDao).update(argThat { id == "series" && status == RecordingStatus.CANCELLED })
        verify(recordingRunDao, never()).update(argThat { id == "running" })
        verify(alarmScheduler, never()).cancel("running")
        verify(recordingRunDao).insert(
            argThat {
                recurringRuleId == "rule-force" && status == RecordingStatus.SCHEDULED &&
                    scheduledStartMs > series.scheduledStartMs
            }
        )
    }

    @Test
    fun `force scheduling stores the schedule and its run in one transaction`(): Unit = runBlocking {
        val stored = mutableListOf<Pair<String, Boolean>>()
        whenever(recordingScheduleDao.insert(any())).thenAnswer {
            stored += "schedule" to inTransaction
            17L
        }
        whenever(recordingRunDao.insert(any())).thenAnswer {
            stored += "run" to inTransaction
            Unit
        }

        createManager().forceScheduleRecording(recordingRequest())

        assertThat(stored).containsExactly("schedule" to true, "run" to true).inOrder()
    }

    @Test
    fun `force scheduling keeps the progress of the recording it stops`(): Unit = runBlocking {
        val before = scheduledRun(id = "running", status = RecordingStatus.RECORDING)
        whenever(recordingStorageDao.get()).thenReturn(defaultStorage(maxSimultaneousRecordings = 1))
        whenever(recordingRunDao.getOverlapping(any(), any())).thenReturn(listOf(before))
        whenever(recordingRunDao.getById("running")).thenReturn(before.copy(bytesWritten = 4_096L))
        whenever(recordingScheduleDao.insert(any())).thenReturn(17L)

        createManager().forceScheduleRecording(recordingRequest())

        verify(recordingRunDao).update(
            argThat { id == "running" && status == RecordingStatus.CANCELLED && bytesWritten == 4_096L }
        )
    }

    @Test
    fun `replacing for a full provider takes that provider's run, and no more than needed`() {
        val other = scheduledRun(id = "other").copy(providerId = 8L, createdAt = 3L)
        val own = scheduledRun(id = "own").copy(createdAt = 1L)

        assertThat(recordingsToReplace(listOf(other, own), 7L, 3, 1).map { it.id }).containsExactly("own")
        assertThat(recordingsToReplace(listOf(other, own), 7L, 2, 1).map { it.id }).containsExactly("own")
        assertThat(recordingsToReplace(listOf(other, own), 7L, 2, null).map { it.id }).containsExactly("other")
        assertThat(recordingsToReplace(listOf(other, own), 7L, 3, null)).isEmpty()
    }

    @Test
    fun `stopping a scheduled run of a series keeps the series going`(): Unit = runBlocking {
        val series = scheduledRun(
            id = "series-stop",
            recurrence = RecordingRecurrence.DAILY,
            recurringRuleId = "rule-stop"
        )
        whenever(recordingRunDao.getById(series.id)).thenReturn(series)
        whenever(recordingRunDao.getByStatus(RecordingStatus.SCHEDULED)).thenReturn(emptyList())

        createManager().stopRecording(series.id)

        verify(recordingRunDao).update(argThat { id == series.id && status == RecordingStatus.CANCELLED })
        verify(recordingRunDao).insert(
            argThat {
                recurringRuleId == "rule-stop" && status == RecordingStatus.SCHEDULED &&
                    scheduledStartMs > series.scheduledStartMs
            }
        )
    }

    @Test
    fun `removing from the list drops the entry and leaves the file`(): Unit = runBlocking {
        val file = File(tempRoot, "unreachable.ts").apply { writeText("video") }
        val run = scheduledRun(id = "run-1", status = RecordingStatus.COMPLETED)
            .copy(outputDisplayPath = file.absolutePath, bytesWritten = 5L)
        whenever(recordingRunDao.getById("run-1")).thenReturn(run)

        val result = createManager().removeRecordingFromList("run-1")

        assertThat(result).isInstanceOf(Result.Success::class.java)
        verify(recordingRunDao).delete("run-1")
        assertThat(file.exists()).isTrue()
    }

    @Test
    fun `a recording whose file cannot be deleted stays in the list`(): Unit = runBlocking {
        // A folder with something in it: File.delete refuses it.
        val stuck = File(tempRoot, "stuck.ts").apply { File(this, "inside").apply { mkdirs() } }
        val run = scheduledRun(id = "stuck", status = RecordingStatus.COMPLETED)
            .copy(outputDisplayPath = stuck.absolutePath, bytesWritten = 64L)
        whenever(recordingRunDao.getById(run.id)).thenReturn(run)

        val result = createManager().deleteRecording(run.id)

        assertThat((result as Result.Error).exception)
            .isInstanceOf(com.streamvault.domain.model.RecordingFileNotDeletedException::class.java)
        verify(recordingRunDao, never()).delete(run.id)
    }

    @Test
    fun `scheduleRecording validates before inserting schedule`() = runBlocking {
        val existing = scheduledRun(id = "existing").copy(channelId = 200L)
        runBlocking {
            whenever(recordingStorageDao.get()).thenReturn(defaultStorage(maxSimultaneousRecordings = 1))
            whenever(recordingRunDao.getOverlapping(any(), any())).thenReturn(listOf(existing))
        }

        val manager = createManager()
        val result = manager.scheduleRecording(recordingRequest())

        assertThat(result).isInstanceOf(com.streamvault.domain.model.Result.Error::class.java)
        verify(recordingScheduleDao, never()).insert(any())
        verify(recordingRunDao, never()).insert(any())
        assertThat((result as com.streamvault.domain.model.Result.Error).exception)
            .isInstanceOf(com.streamvault.domain.model.RecordingConflictException::class.java)
    }

    @Test
    fun `two programmes that follow each other take only one of two slots`(): Unit = runBlocking {
        val start = System.currentTimeMillis() + 3_600_000L
        val hour = 3_600_000L
        val first = scheduledRun(id = "first", startMs = start, endMs = start + hour)
        val second = scheduledRun(id = "second", startMs = start + hour, endMs = start + 2 * hour)
        whenever(recordingRunDao.getOverlapping(any(), any())).thenReturn(listOf(first, second))
        whenever(recordingScheduleDao.insert(any())).thenReturn(17L)
        val request = recordingRequest().copy(scheduledStartMs = start, scheduledEndMs = start + 2 * hour)

        assertThat(createManager().scheduleRecording(request)).isInstanceOf(Result.Success::class.java)
    }

    @Test
    fun `replacing frees the busiest moment and not every run in the window`() {
        val hour = 3_600_000L
        val long = scheduledRun(id = "long", startMs = 0L, endMs = 2 * hour).copy(priority = 1)
        val early = scheduledRun(id = "early", startMs = 0L, endMs = hour)
        val late = scheduledRun(id = "late", startMs = hour, endMs = 2 * hour)
        val runs = listOf(long, early, late)

        assertThat(recordingsToReplace(runs, 7L, 3, null)).isEmpty()
        // Both busy moments are full, so one run is given up in each.
        assertThat(recordingsToReplace(runs, 7L, 2, null).map { it.id }).containsExactly("early", "late")
        assertThat(recordingsToReplace(listOf(early, late), 7L, 2, null)).isEmpty()
    }

    @Test
    fun `scheduling the same programme twice keeps one recording`(): Unit = runBlocking {
        val start = System.currentTimeMillis() + 3_600_000L
        val existing = scheduledRun(id = "existing", startMs = start, endMs = start + 3_600_000L)
        whenever(recordingStorageDao.get()).thenReturn(defaultStorage(maxSimultaneousRecordings = 1))
        whenever(recordingRunDao.getOverlapping(any(), any())).thenReturn(listOf(existing))
        val request = recordingRequest().copy(scheduledStartMs = start, scheduledEndMs = start + 3_600_000L)

        val result = createManager().scheduleRecording(request)

        assertThat((result as Result.Success).data.id).isEqualTo("existing")
        verify(recordingRunDao, never()).insert(any())
        verify(alarmScheduler, never()).scheduleStart(any(), any())
    }

    @Test
    fun `a series over a planned single recording repeats it instead of adding a second one`(): Unit = runBlocking {
        val start = System.currentTimeMillis() + 3_600_000L
        val existing = scheduledRun(id = "single", startMs = start, endMs = start + 3_600_000L)
        whenever(recordingRunDao.getOverlapping(any(), any())).thenReturn(listOf(existing))
        whenever(recordingScheduleDao.getById(existing.scheduleId)).thenReturn(singleSchedule(existing))
        val request = recordingRequest().copy(
            scheduledStartMs = start,
            scheduledEndMs = start + 3_600_000L,
            recurrence = RecordingRecurrence.DAILY
        )

        val result = createManager().scheduleRecording(request)

        assertThat((result as Result.Success).data.id).isEqualTo("single")
        verify(recordingRunDao, never()).insert(any())
        verify(recordingRunDao).update(
            argThat { id == "single" && recurrence == RecordingRecurrence.DAILY && recurringRuleId != null }
        )
        verify(recordingScheduleDao).update(
            argThat { id == existing.scheduleId && recurrence == RecordingRecurrence.DAILY }
        )
    }

    @Test
    fun `a series over a running single recording schedules the next airing`(): Unit = runBlocking {
        val start = System.currentTimeMillis() - 60_000L
        val existing = scheduledRun(
            id = "on-air",
            status = RecordingStatus.RECORDING,
            startMs = start,
            endMs = start + 3_600_000L
        )
        whenever(recordingRunDao.getOverlapping(any(), any())).thenReturn(listOf(existing))
        whenever(recordingRunDao.getByStatus(RecordingStatus.SCHEDULED)).thenReturn(emptyList())
        whenever(recordingScheduleDao.getById(existing.scheduleId)).thenReturn(singleSchedule(existing))
        val request = recordingRequest().copy(
            scheduledStartMs = start,
            scheduledEndMs = start + 3_600_000L,
            recurrence = RecordingRecurrence.DAILY
        )

        createManager().scheduleRecording(request)

        verify(recordingRunDao).insert(
            argThat {
                status == RecordingStatus.SCHEDULED && recurrence == RecordingRecurrence.DAILY &&
                    scheduledStartMs > existing.scheduledStartMs
            }
        )
    }

    private fun singleSchedule(run: RecordingRunEntity) = RecordingScheduleEntity(
        id = run.scheduleId,
        providerId = run.providerId,
        channelId = run.channelId,
        channelName = run.channelName,
        streamUrl = run.streamUrl,
        programTitle = run.programTitle,
        requestedStartMs = run.scheduledStartMs,
        requestedEndMs = run.scheduledEndMs
    )

    @Test
    fun `scheduling another time window of the same channel adds a recording`(): Unit = runBlocking {
        val start = System.currentTimeMillis() + 3_600_000L
        val existing = scheduledRun(id = "existing", startMs = start, endMs = start + 3_600_000L)
        whenever(recordingRunDao.getOverlapping(any(), any())).thenReturn(listOf(existing))
        whenever(recordingScheduleDao.insert(any())).thenReturn(17L)
        val request = recordingRequest().copy(scheduledStartMs = start, scheduledEndMs = start + 7_200_000L)

        val result = createManager().scheduleRecording(request)

        assertThat((result as Result.Success).data.id).isNotEqualTo("existing")
        verify(recordingRunDao).insert(any())
    }

    @Test
    fun `scheduleRecording arms the run when exact alarms are unavailable`(): Unit = runBlocking {
        whenever(alarmScheduler.canScheduleExactAlarms()).thenReturn(false)
        whenever(recordingScheduleDao.insert(any())).thenReturn(17L)

        val result = createManager().scheduleRecording(recordingRequest())

        assertThat(result).isInstanceOf(Result.Success::class.java)
        verify(recordingRunDao).insert(any())
        verify(alarmScheduler).scheduleStart(any(), any())
    }

    @Test
    fun `manual recording is refused off Wi-Fi when recording is limited to Wi-Fi`(): Unit = runBlocking {
        // The mocked context has no connectivity service, so the device is not on Wi-Fi.
        whenever(preferencesRepository.recordingWifiOnly).thenReturn(flowOf(true))
        whenever(recordingSourceResolver.resolveLiveSource(any(), any(), any())).thenReturn(resolvedSource())

        val result = createManager().startManualRecording(recordingRequest())

        assertThat(result).isInstanceOf(Result.Error::class.java)
        verify(recordingRunDao, never()).insert(any())
        verify(recordingServiceLauncher, never()).startCapture(any(), any())
    }

    @Test
    fun `manual recording starts without exact alarm access`() = runBlocking {
        whenever(alarmScheduler.canScheduleExactAlarms()).thenReturn(false)
        whenever(recordingSourceResolver.resolveLiveSource(any(), any(), any())).thenReturn(resolvedSource())
        whenever(recordingScheduleDao.insert(any())).thenReturn(17L)
        val request = recordingRequest()

        val result = createManager().startManualRecording(request)

        assertThat(result).isInstanceOf(Result.Success::class.java)
        verify(recordingRunDao).insert(argThat { status == RecordingStatus.RECORDING })
        verify(alarmScheduler).scheduleStop(any(), eq(request.scheduledEndMs))
        verify(recordingServiceLauncher).startCapture(eq(context), any())
    }

    @Test
    fun `manual recording is refused when playback of another channel holds the only connection`() = runBlocking {
        whenever(providerDao.getById(any())).thenReturn(providerEntity().copy(type = ProviderType.XTREAM_CODES))
        val registry = playingRegistry(channelId = 55L)
        val manager = createManager(registry, snapshotDaoWithLimit(1))

        val result = manager.startManualRecording(recordingRequest())

        assertThat(result).isInstanceOf(Result.Error::class.java)
        val failure = (result as Result.Error).exception as ProviderConnectionInUseException
        assertThat(failure.playingChannelId).isEqualTo(55L)
        assertThat(failure.limit).isEqualTo(1)
        verify(recordingSourceResolver, never()).resolveLiveSource(any(), any(), any())
        verify(recordingRunDao, never()).insert(any())
    }

    @Test
    fun `manual recording of the channel being played shares the connection`() = runBlocking {
        whenever(providerDao.getById(any())).thenReturn(providerEntity().copy(type = ProviderType.XTREAM_CODES))
        whenever(recordingSourceResolver.resolveLiveSource(any(), any(), any())).thenReturn(resolvedSource())
        whenever(recordingScheduleDao.insert(any())).thenReturn(17L)
        val registry = playingRegistry(channelId = 100L)

        val result = createManager(registry, snapshotDaoWithLimit(1)).startManualRecording(recordingRequest())

        assertThat(result).isInstanceOf(Result.Success::class.java)
    }

    @Test
    fun `playback does not block a recording on a provider that never reported a limit`() = runBlocking {
        // M3U playlists have no connection limit to enforce.
        whenever(recordingSourceResolver.resolveLiveSource(any(), any(), any())).thenReturn(resolvedSource())
        whenever(recordingScheduleDao.insert(any())).thenReturn(17L)
        val registry = playingRegistry(channelId = 55L)

        val result = createManager(registry, snapshotDaoWithLimit(1)).startManualRecording(recordingRequest())

        assertThat(result).isInstanceOf(Result.Success::class.java)
        assertThat(createManager(registry, snapshotDaoWithLimit(1)).getProviderConnectionLimit(7L)).isNull()
    }

    @Test
    fun `scheduled start waits for the player and records after the user switches`(): Unit = runBlocking {
        val run = scheduledRun(id = "sched-switch")
        scheduledConflictSetup(run)
        val manager = createManager(playingRegistry(channelId = 55L), snapshotDaoWithLimit(1))
        val events = collectConflicts(manager)

        val result = async(Dispatchers.IO) { manager.promoteScheduledRecording(run.id) }
        val conflict = withTimeout(2_000L) { events.await() }
        assertThat(conflict.recordingChannelId).isEqualTo(100L)
        assertThat(conflict.playingChannelId).isEqualTo(55L)
        assertThat(conflict.limit).isEqualTo(1)
        assertThat(manager.resolveScheduledConflict(run.id, switchToRecording = true)).isTrue()

        assertThat(withTimeout(2_000L) { result.await() }).isInstanceOf(Result.Success::class.java)
        verify(recordingRunDao).update(argThat { id == run.id && status == RecordingStatus.RECORDING })
    }

    @Test
    fun `scheduled start is skipped as a provider limit failure when the user keeps watching`(): Unit = runBlocking {
        val run = scheduledRun(id = "sched-keep")
        scheduledConflictSetup(run)
        val manager = createManager(playingRegistry(channelId = 55L), snapshotDaoWithLimit(1))
        val events = collectConflicts(manager)

        val result = async(Dispatchers.IO) { manager.promoteScheduledRecording(run.id) }
        withTimeout(2_000L) { events.await() }
        manager.resolveScheduledConflict(run.id, switchToRecording = false)

        assertThat(withTimeout(2_000L) { result.await() }).isInstanceOf(Result.Error::class.java)
        verify(recordingRunDao).update(
            argThat {
                id == run.id &&
                    status == RecordingStatus.FAILED &&
                    failureCategory == RecordingFailureCategory.PROVIDER_LIMIT &&
                    !failureReason.isNullOrBlank()
            }
        )
        verify(alarmScheduler, never()).scheduleStop(any(), any())
    }

    @Test
    fun `scheduled start with no answer lets the recording win`(): Unit = runBlocking {
        val run = scheduledRun(id = "sched-timeout")
        scheduledConflictSetup(run)
        val manager = createManager(playingRegistry(channelId = 55L), snapshotDaoWithLimit(1))
        manager.scheduledConflictTimeoutMs = 150L
        val events = collectConflicts(manager)

        val result = async(Dispatchers.IO) { manager.promoteScheduledRecording(run.id) }
        assertThat(withTimeout(2_000L) { events.await() }.timeoutMs).isEqualTo(150L)

        assertThat(withTimeout(3_000L) { result.await() }).isInstanceOf(Result.Success::class.java)
        verify(recordingRunDao).update(argThat { id == run.id && status == RecordingStatus.RECORDING })
    }

    @Test
    fun `scheduled start does not prompt without a listening player`(): Unit = runBlocking {
        val run = scheduledRun(id = "sched-no-player")
        scheduledConflictSetup(run)
        val manager = createManager(playingRegistry(channelId = 55L), snapshotDaoWithLimit(1))

        val result = withTimeout(2_000L) { manager.promoteScheduledRecording(run.id) }

        assertThat(result).isInstanceOf(Result.Success::class.java)
    }

    @Test
    fun `scheduled start of the channel being played shares the connection without a prompt`(): Unit = runBlocking {
        val run = scheduledRun(id = "sched-same")
        scheduledConflictSetup(run)
        val manager = createManager(playingRegistry(channelId = 100L), snapshotDaoWithLimit(1))
        val events = collectConflicts(manager)

        val result = withTimeout(2_000L) { manager.promoteScheduledRecording(run.id) }

        assertThat(result).isInstanceOf(Result.Success::class.java)
        assertThat(events.isCompleted).isFalse()
        events.cancel()
    }

    private suspend fun scheduledConflictSetup(run: RecordingRunEntity) {
        whenever(providerDao.getById(any())).thenReturn(providerEntity().copy(type = ProviderType.XTREAM_CODES))
        whenever(recordingRunDao.getById(run.id)).thenReturn(run)
        whenever(recordingSourceResolver.resolveLiveSource(any(), any(), any())).thenReturn(resolvedSource())
    }

    private fun kotlinx.coroutines.CoroutineScope.collectConflicts(
        manager: RecordingManagerImpl
    ): kotlinx.coroutines.Deferred<com.streamvault.domain.manager.ScheduledRecordingConflict> {
        return async(Dispatchers.IO, start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
            manager.connectionConflicts.first()
        }
    }

    @Test
    fun `a recording stops the preview that holds the only connection`(): Unit = runBlocking {
        val run = scheduledRun(id = "sched-preview")
        scheduledConflictSetup(run)
        val registry = LivePlaybackSessionRegistry()
        var stopped = 0
        registry.holdSide("preview", LivePlaybackIdentity(7L, 55L), onYield = { { stopped++ } })

        val result = withTimeout(2_000L) {
            createManager(registry, snapshotDaoWithLimit(1)).promoteScheduledRecording(run.id)
        }

        assertThat(result).isInstanceOf(Result.Success::class.java)
        assertThat(stopped).isEqualTo(1)
        assertThat(registry.playerConnections(7L)).isEqualTo(0)
    }

    @Test
    fun `a recording leaves the preview alone when the account has room for both`(): Unit = runBlocking {
        val run = scheduledRun(id = "sched-room")
        scheduledConflictSetup(run)
        val registry = LivePlaybackSessionRegistry()
        var stopped = 0
        registry.holdSide("preview", LivePlaybackIdentity(7L, 55L), onYield = { { stopped++ } })

        withTimeout(2_000L) {
            createManager(registry, snapshotDaoWithLimit(2)).promoteScheduledRecording(run.id)
        }

        assertThat(stopped).isEqualTo(0)
        assertThat(registry.playerConnections(7L)).isEqualTo(1)
    }

    @Test
    fun `active recording connections and limit are exposed for the UI`() = runBlocking {
        whenever(providerDao.getById(any())).thenReturn(providerEntity().copy(type = ProviderType.XTREAM_CODES))
        whenever(recordingRunDao.getRecordingRuns()).thenReturn(
            listOf(scheduledRun(id = "r1", status = RecordingStatus.RECORDING))
        )
        val manager = createManager(LivePlaybackSessionRegistry(), snapshotDaoWithLimit(2))

        assertThat(manager.getProviderConnectionLimit(7L)).isEqualTo(2)
        val connections = manager.getActiveRecordingConnections(7L)
        assertThat(connections.map { it.recordingId to it.channelId }).containsExactly("r1" to 100L)
        assertThat(manager.getActiveRecordingConnections(8L)).isEmpty()
    }

    @Test
    fun `two local recordings with the same rendered name get separate files`() = runBlocking {
        whenever(recordingSourceResolver.resolveLiveSource(any(), any(), any())).thenReturn(resolvedSource())
        whenever(recordingScheduleDao.insert(any())).thenReturn(17L)
        val request = recordingRequest()
        val manager = createManager()

        assertThat(manager.startManualRecording(request)).isInstanceOf(Result.Success::class.java)
        assertThat(manager.startManualRecording(request)).isInstanceOf(Result.Success::class.java)

        val runs = argumentCaptor<RecordingRunEntity>()
        verify(recordingRunDao, times(2)).insert(runs.capture())
        val paths = runs.allValues.map { it.outputDisplayPath }
        assertThat(paths.distinct()).hasSize(2)
        paths.forEach { assertThat(File(it!!).exists()).isTrue() }
    }

    @Test
    fun `retry of a recurring occurrence uses the run window and does not continue the series`() = runBlocking {
        val now = System.currentTimeMillis()
        val failed = scheduledRun(
            id = "failed-occurrence",
            status = RecordingStatus.FAILED,
            recurrence = RecordingRecurrence.WEEKLY,
            recurringRuleId = "rule-retry",
            startMs = now - 20L * 60_000L,
            endMs = now + 40L * 60_000L
        )
        val firstOccurrenceStart = now - 14L * 24 * 60 * 60_000L
        whenever(recordingRunDao.getById(failed.id)).thenReturn(failed)
        whenever(recordingScheduleDao.getById(failed.scheduleId)).thenReturn(
            RecordingScheduleEntity(
                id = failed.scheduleId,
                providerId = failed.providerId,
                channelId = failed.channelId,
                channelName = failed.channelName,
                streamUrl = failed.streamUrl,
                programTitle = failed.programTitle,
                requestedStartMs = firstOccurrenceStart,
                requestedEndMs = firstOccurrenceStart + 60L * 60_000L,
                recurrence = RecordingRecurrence.WEEKLY,
                recurringRuleId = "rule-retry",
                enabled = true
            )
        )

        val result = createManager().retryRecording(failed.id)

        assertThat(result).isInstanceOf(Result.Success::class.java)
        verify(recordingRunDao).insert(
            argThat {
                status == RecordingStatus.SCHEDULED &&
                    recurrence == RecordingRecurrence.NONE &&
                    recurringRuleId == null &&
                    scheduledStartMs >= now &&
                    scheduledEndMs == failed.scheduledEndMs
            }
        )
    }

    @Test
    fun `retry is refused while the provider connection is taken`(): Unit = runBlocking {
        whenever(providerDao.getById(any())).thenReturn(providerEntity().copy(type = ProviderType.XTREAM_CODES))
        val failed = scheduledRun(id = "failed", status = RecordingStatus.FAILED)
        val other = scheduledRun(id = "other").copy(channelId = 200L)
        whenever(recordingRunDao.getById(failed.id)).thenReturn(failed)
        whenever(recordingScheduleDao.getById(failed.scheduleId)).thenReturn(singleSchedule(failed))
        whenever(recordingRunDao.getOverlapping(any(), any())).thenReturn(listOf(other))

        val result = createManager(snapshotDao = snapshotDaoWithLimit(1)).retryRecording(failed.id)

        assertThat((result as Result.Error).exception)
            .isInstanceOf(com.streamvault.domain.model.RecordingConflictException::class.java)
        verify(recordingRunDao, never()).insert(any())
    }

    @Test
    fun `startManualRecording routes capture through foreground service`() = runBlocking {
        val request = recordingRequest()
        whenever(recordingSourceResolver.resolveLiveSource(any(), any(), any())).thenReturn(resolvedSource())
        runBlocking {
            whenever(recordingScheduleDao.insert(any())).thenReturn(17L)
        }

        val manager = createManager()
        val result = manager.startManualRecording(request)

        assertThat(result).isInstanceOf(com.streamvault.domain.model.Result.Success::class.java)
        verify(recordingRunDao).insert(argThat { status == RecordingStatus.RECORDING })
        verify(alarmScheduler).scheduleStop(any(), eq(request.scheduledEndMs))
        verify(recordingServiceLauncher).startCapture(eq(context), any())
    }

    @Test
    fun `promoteScheduledRecording completes for one-shot schedule without deadlock`() {
        runBlocking {
            val run = scheduledRun(id = "scheduled-one-shot")
            whenever(recordingRunDao.getById(run.id)).thenReturn(run)
            whenever(recordingSourceResolver.resolveLiveSource(any(), any(), any())).thenReturn(resolvedSource())

            val manager = createManager()

            val result = withTimeout(1_000L) {
                manager.promoteScheduledRecording(run.id)
            }

            assertThat(result).isInstanceOf(com.streamvault.domain.model.Result.Success::class.java)
            verify(recordingRunDao).update(argThat { id == run.id && status == RecordingStatus.RECORDING })
            verify(alarmScheduler).scheduleStop(run.id, run.scheduledEndMs)
        }
    }

    @Test
    fun `promoteScheduledRecording marks run failed instead of throwing when source resolution fails`() {
        runBlocking {
            val run = scheduledRun(id = "scheduled-unresolvable")
            whenever(recordingRunDao.getById(run.id)).thenReturn(run)
            whenever(recordingSourceResolver.resolveLiveSource(any(), any(), any())).thenAnswer {
                throw java.net.UnknownHostException("provider.example")
            }

            val result = withTimeout(1_000L) {
                createManager(startRetryDelaysMs = emptyList()).promoteScheduledRecording(run.id)
            }

            assertThat(result).isInstanceOf(Result.Error::class.java)
            verify(recordingRunDao).update(
                argThat {
                    id == run.id &&
                        status == RecordingStatus.FAILED &&
                        failureCategory == RecordingFailureCategory.NETWORK &&
                        !failureReason.isNullOrBlank()
                }
            )
            verify(alarmScheduler).cancel(run.id)
            verify(alarmScheduler, never()).scheduleStop(any(), any())
        }
    }

    @Test
    fun `promoteScheduledRecording marks DASH source as unsupported instead of throwing`() {
        runBlocking {
            val run = scheduledRun(id = "scheduled-dash")
            whenever(recordingRunDao.getById(run.id)).thenReturn(run)
            whenever(recordingSourceResolver.resolveLiveSource(any(), any(), any()))
                .thenReturn(resolvedSource().copy(sourceType = RecordingSourceType.DASH))

            val result = createManager().promoteScheduledRecording(run.id)

            assertThat(result).isInstanceOf(Result.Error::class.java)
            verify(recordingRunDao).update(
                argThat {
                    id == run.id &&
                        status == RecordingStatus.FAILED &&
                        failureCategory == RecordingFailureCategory.FORMAT_UNSUPPORTED
                }
            )
        }
    }

    @Test
    fun `a recording that reaches the drive's file size limit is kept as completed`(): Unit = runBlocking {
        val run = scheduledRun(id = "fat32").copy(bytesWritten = 4_096L)
        whenever(recordingRunDao.getById(run.id)).thenReturn(run)
        whenever(recordingSourceResolver.resolveLiveSource(any(), any(), any())).thenReturn(resolvedSource())
        whenever(tsEngine.capture(any(), any(), any(), any(), any(), anyOrNull())).doSuspendableAnswer {
            throw IOException("write failed: EFBIG (File too large)")
        }

        createManager().promoteScheduledRecording(run.id)

        verify(recordingRunDao, timeout(2_000L)).update(
            argThat {
                id == run.id && status == RecordingStatus.COMPLETED &&
                    failureReason == RecordingFailureReasonCodes.FILE_SIZE_LIMIT
            }
        )
        verify(recordingRunDao, never()).update(argThat { status == RecordingStatus.FAILED })
    }

    @Test
    fun `promoteScheduledRecording spawns next recurring run without deadlock`() {
        runBlocking {
            val run = scheduledRun(
                id = "scheduled-recurring",
                recurrence = RecordingRecurrence.DAILY,
                recurringRuleId = "rule-1"
            )
            whenever(recordingRunDao.getById(run.id)).thenReturn(run)
            whenever(recordingRunDao.getByStatus(RecordingStatus.SCHEDULED)).thenReturn(emptyList())
            whenever(recordingRunDao.getRecordingRuns()).thenReturn(emptyList())
            whenever(recordingSourceResolver.resolveLiveSource(any(), any(), any())).thenReturn(resolvedSource())

            val manager = createManager()

            val result = withTimeout(1_000L) {
                manager.promoteScheduledRecording(run.id)
            }

            assertThat(result).isInstanceOf(com.streamvault.domain.model.Result.Success::class.java)
            verify(recordingRunDao).insert(any())
            verify(alarmScheduler, times(1)).scheduleStart(any(), any())
        }
    }

    @Test
    fun `daily recording of a programme on air repeats at the programme time with padding once`(): Unit = runBlocking {
        val minute = 60_000L
        val programStart = System.currentTimeMillis() - 40 * minute
        val programEnd = programStart + 60 * minute
        whenever(preferencesRepository.recordingPaddingBeforeMinutes).thenReturn(flowOf(2))
        whenever(preferencesRepository.recordingPaddingAfterMinutes).thenReturn(flowOf(5))
        whenever(recordingScheduleDao.insert(any())).thenReturn(17L)
        // Every answer is set before the manager exists: it starts background work that calls these mocks, and an
        // answer that is being set at that moment can get lost.
        val inserted = java.util.concurrent.ConcurrentHashMap<String, RecordingRunEntity>()
        whenever(recordingRunDao.insert(any())).doSuspendableAnswer {
            val run = it.getArgument<RecordingRunEntity>(0)
            inserted[run.id] = run
        }
        whenever(recordingRunDao.getById(any())).doSuspendableAnswer { inserted[it.getArgument<String>(0)] }
        whenever(recordingRunDao.getByStatus(RecordingStatus.SCHEDULED)).thenReturn(emptyList())
        val manager = createManager()

        manager.scheduleRecording(
            recordingRequest().copy(
                scheduledStartMs = programStart,
                scheduledEndMs = programEnd,
                recurrence = RecordingRecurrence.DAILY
            )
        )
        val first = argumentCaptor<RecordingRunEntity>()
        verify(recordingRunDao).insert(first.capture())
        manager.skipOccurrence(first.firstValue.id)

        val runs = argumentCaptor<RecordingRunEntity>()
        verify(recordingRunDao, times(2)).insert(runs.capture())
        val next = runs.lastValue
        assertThat(first.firstValue.scheduledStartMs).isEqualTo(programStart - 2 * minute)
        val zone = java.time.ZoneId.systemDefault()
        val expectedStart = java.time.Instant.ofEpochMilli(programStart - 2 * minute)
            .atZone(zone).plusDays(1).toInstant().toEpochMilli()
        assertThat(next.scheduledStartMs).isEqualTo(expectedStart)
        assertThat(next.scheduledEndMs - next.scheduledStartMs).isEqualTo(67 * minute)
    }

    @Test
    fun `turning a series back on moves it to its next airing without a failure`(): Unit = runBlocking {
        val dayMs = 24L * 60L * 60_000L
        val now = System.currentTimeMillis()
        val old = scheduledRun(
            id = "old",
            recurrence = RecordingRecurrence.DAILY,
            recurringRuleId = "rule-off",
            startMs = now - 7 * dayMs,
            endMs = now - 7 * dayMs + 3_600_000L
        ).copy(scheduleEnabled = false)
        whenever(recordingRunDao.getById("old")).thenReturn(old)
        whenever(recordingRunDao.getByStatus(RecordingStatus.SCHEDULED)).thenReturn(emptyList())
        whenever(recordingScheduleDao.getById(old.scheduleId)).thenReturn(
            programmeSchedule(old.scheduleId, old.scheduledStartMs, old.scheduledEndMs)
                .copy(recurrence = RecordingRecurrence.DAILY, enabled = false)
        )

        assertThat(createManager().setScheduleEnabled("old", true)).isInstanceOf(Result.Success::class.java)

        verify(recordingRunDao).update(argThat { id == "old" && status == RecordingStatus.CANCELLED })
        verify(recordingRunDao).insert(
            argThat { status == RecordingStatus.SCHEDULED && scheduleEnabled && scheduledEndMs > now }
        )
        verify(recordingRunDao, never()).update(argThat { status == RecordingStatus.FAILED })
    }

    @Test
    fun `skipOccurrence schedules the next occurrence of a recurring series`() {
        runBlocking {
            val run = scheduledRun(
                id = "skip-recurring",
                recurrence = RecordingRecurrence.DAILY,
                recurringRuleId = "rule-skip"
            )
            whenever(recordingRunDao.getById(run.id)).thenReturn(run)
            whenever(recordingRunDao.getByStatus(RecordingStatus.SCHEDULED)).thenReturn(emptyList())

            val result = createManager().skipOccurrence(run.id)

            assertThat(result).isInstanceOf(Result.Success::class.java)
            verify(recordingRunDao).update(argThat { id == run.id && status == RecordingStatus.CANCELLED })
            verify(recordingRunDao).insert(
                argThat {
                    id != run.id &&
                        status == RecordingStatus.SCHEDULED &&
                        recurringRuleId == "rule-skip" &&
                        scheduledStartMs > run.scheduledStartMs
                }
            )
            verify(alarmScheduler, times(1)).scheduleStart(any(), any())
        }
    }

    @Test
    fun `failed promotion of a recurring run schedules the next occurrence`() {
        runBlocking {
            val run = scheduledRun(
                id = "failed-recurring",
                recurrence = RecordingRecurrence.WEEKLY,
                recurringRuleId = "rule-fail"
            )
            whenever(recordingRunDao.getById(run.id)).thenReturn(run)
            whenever(recordingRunDao.getByStatus(RecordingStatus.SCHEDULED)).thenReturn(emptyList())
            whenever(recordingSourceResolver.resolveLiveSource(any(), any(), any())).thenAnswer {
                throw java.net.UnknownHostException("provider.example")
            }

            val result = createManager(startRetryDelaysMs = emptyList()).promoteScheduledRecording(run.id)

            assertThat(result).isInstanceOf(Result.Error::class.java)
            verify(recordingRunDao).update(argThat { id == run.id && status == RecordingStatus.FAILED })
            verify(recordingRunDao).insert(
                argThat {
                    status == RecordingStatus.SCHEDULED &&
                        recurringRuleId == "rule-fail" &&
                        scheduledStartMs > run.scheduledStartMs
                }
            )
        }
    }

    @Test
    fun `reconcile of an expired recurring run schedules the next future occurrence`(): Unit = runBlocking {
        val now = System.currentTimeMillis()
        val expired = scheduledRun(
            id = "expired-recurring",
            recurrence = RecordingRecurrence.DAILY,
            recurringRuleId = "rule-expired",
            startMs = now - 3L * 24 * 60 * 60 * 1000,
            endMs = now - 3L * 24 * 60 * 60 * 1000 + 60 * 60 * 1000
        )
        // The manager's init also reconciles; in production the second pass sees the row as FAILED.
        whenever(recordingRunDao.getAlarmManagedScheduledRuns()).thenReturn(listOf(expired), emptyList())
        whenever(recordingRunDao.getById(expired.id)).thenReturn(expired)
        whenever(recordingRunDao.getByStatus(RecordingStatus.SCHEDULED)).thenReturn(emptyList())

        createManager().reconcileRecordingState()

        verify(recordingRunDao).update(argThat { id == expired.id && status == RecordingStatus.FAILED })
        verify(recordingRunDao, times(1)).insert(
            argThat {
                status == RecordingStatus.SCHEDULED &&
                    recurringRuleId == "rule-expired" &&
                    scheduledEndMs > now
            }
        )
    }

    @Test
    fun `reconcileRecordingState marks stale recording failed instead of restarting capture`() = runBlocking {
        val staleRun = scheduledRun(id = "stale-recording", status = RecordingStatus.RECORDING)
        runBlocking {
            whenever(recordingRunDao.getRecordingRuns()).thenReturn(listOf(staleRun))
            whenever(recordingRunDao.getById(staleRun.id)).thenReturn(staleRun)
        }

        val manager = createManager()
        val result = manager.reconcileRecordingState()

        assertThat(result).isInstanceOf(RecordingReconciliationResult.Complete::class.java)
        verify(recordingRunDao, atLeastOnce()).update(
            argThat {
                id == staleRun.id &&
                    status == RecordingStatus.FAILED &&
                    failureCategory == RecordingFailureCategory.UNKNOWN
            }
        )
        verify(recordingServiceLauncher, never()).startCapture(any(), any())
    }

    @Test
    fun `reconcileRecordingState re-arms schedules with the fallback alarm when exact alarms are unavailable`(): Unit = runBlocking {
        val scheduled = scheduledRun(id = "unarmed")
        whenever(alarmScheduler.canScheduleExactAlarms()).thenReturn(false)
        whenever(recordingRunDao.getAlarmManagedScheduledRuns()).thenReturn(listOf(scheduled))

        val result = createManager().reconcileRecordingState()

        assertThat(result).isInstanceOf(RecordingReconciliationResult.Complete::class.java)
        // The manager also reconciles once from init on its own scope, so a second call is allowed.
        verify(alarmScheduler, atLeastOnce()).scheduleStart(eq(scheduled.id), eq(scheduled.scheduledStartMs))
        verify(recordingRunDao, atLeastOnce()).setExactAlarmArmed(eq(scheduled.id), eq(true), any())
    }

    @Test
    fun `failScheduledRecordingForegroundUnavailable fails a scheduled run and spawns the next occurrence`(): Unit = runBlocking {
        val run = scheduledRun(id = "fgs-denied", recurrence = RecordingRecurrence.DAILY, recurringRuleId = "rule-fgs")
        whenever(recordingRunDao.getById(run.id)).thenReturn(run)
        whenever(recordingRunDao.getByStatus(RecordingStatus.SCHEDULED)).thenReturn(emptyList())

        val result = createManager().failScheduledRecordingForegroundUnavailable(run.id)

        assertThat(result).isInstanceOf(Result.Success::class.java)
        verify(recordingRunDao).update(
            argThat {
                id == run.id &&
                    status == RecordingStatus.FAILED &&
                    failureReason == RecordingFailureReasonCodes.FOREGROUND_SERVICE_TIME_LIMIT
            }
        )
        verify(alarmScheduler).cancel(run.id)
        // The next daily occurrence is inserted as a new scheduled run and armed.
        verify(recordingRunDao).insert(argThat { status == RecordingStatus.SCHEDULED && id != run.id })
        verify(alarmScheduler).scheduleStart(any(), any())
    }

    @Test
    fun `the time limit fails a start that is waiting and keeps the series going`(): Unit = runBlocking {
        val run = scheduledRun(id = "waiting", recurrence = RecordingRecurrence.DAILY, recurringRuleId = "rule")
        var current = run
        whenever(recordingRunDao.getById(run.id)).thenAnswer { current }
        whenever(recordingRunDao.update(any())).thenAnswer { current = it.getArgument(0); Unit }
        whenever(recordingRunDao.getByStatus(RecordingStatus.SCHEDULED)).thenReturn(emptyList())
        // A share that does not answer: the start is tried again later.
        whenever(recordingStorageDao.get()).thenReturn(
            defaultStorage().copy(smbUrl = "smb://nas/recordings", isWritable = false)
        )
        whenever(recordingSourceResolver.resolveLiveSource(any(), any(), any())).thenReturn(resolvedSource())
        // Long enough that the start is still waiting when the limit hits.
        val manager = createManager(startRetryDelaysMs = listOf(30_000L))
        val promotion = launch(Dispatchers.IO) { manager.promoteScheduledRecording(run.id) }
        verify(recordingSourceResolver, timeout(5_000)).resolveLiveSource(any(), any(), any())

        manager.failPendingStartsForForegroundServiceTimeout()

        assertThat(current.status).isEqualTo(RecordingStatus.FAILED)
        assertThat(current.failureReason).isEqualTo(RecordingFailureReasonCodes.FOREGROUND_SERVICE_TIME_LIMIT)
        verify(recordingRunDao).insert(argThat { status == RecordingStatus.SCHEDULED && recurringRuleId == "rule" })
        promotion.cancelAndJoin()
    }

    @Test
    fun `failScheduledRecordingBackgroundStartRefused fails a scheduled run once and does not re-arm it`(): Unit = runBlocking {
        val run = scheduledRun(id = "bg-refused")
        whenever(recordingRunDao.getById(run.id)).thenReturn(run)

        val result = createManager().failScheduledRecordingBackgroundStartRefused(run.id)

        assertThat(result).isInstanceOf(Result.Success::class.java)
        verify(recordingRunDao).update(
            argThat {
                id == run.id &&
                    status == RecordingStatus.FAILED &&
                    failureReason == com.streamvault.data.manager.recording.BACKGROUND_START_REFUSED_REASON
            }
        )
        verify(alarmScheduler).cancel(run.id)
        verify(alarmScheduler, never()).scheduleStart(eq(run.id), any())
    }

    @Test
    fun `failScheduledRecordingBackgroundStartRefused leaves a recording run untouched`(): Unit = runBlocking {
        val run = scheduledRun(id = "bg-already-recording", status = RecordingStatus.RECORDING)
        whenever(recordingRunDao.getById(run.id)).thenReturn(run)

        val result = createManager().failScheduledRecordingBackgroundStartRefused(run.id)

        assertThat(result).isInstanceOf(Result.Success::class.java)
        verify(recordingRunDao, never()).update(any())
    }

    @Test
    fun `failScheduledRecordingForegroundUnavailable leaves a recording run untouched`(): Unit = runBlocking {
        val run = scheduledRun(id = "already-recording", status = RecordingStatus.RECORDING)
        whenever(recordingRunDao.getById(run.id)).thenReturn(run)

        val result = createManager().failScheduledRecordingForegroundUnavailable(run.id)

        assertThat(result).isInstanceOf(Result.Success::class.java)
        verify(recordingRunDao, never()).update(any())
    }

    @Test
    fun `expired recordings are removed after the alarms, and a share that is gone is tried once`(): Unit = runBlocking {
        val now = System.currentTimeMillis()
        fun expired(id: String, uri: String?) = scheduledRun(id = id, status = RecordingStatus.COMPLETED)
            .copy(outputUri = uri, bytesWritten = 10L)
        val first = expired("first", "smb://nas/tv/a.ts")
        val second = expired("second", "smb://NAS/tv/b.ts")
        val local = expired("local", null)
        val pending = scheduledRun(id = "pending")
        whenever(recordingStorageDao.get()).thenReturn(defaultStorage().copy(retentionDays = 1))
        whenever(recordingRunDao.getExpiredRuns(any())).thenReturn(listOf(first, second, local))
        whenever(recordingRunDao.getAlarmManagedScheduledRuns()).thenReturn(listOf(pending))
        val manager = createManager()
        val tried = java.util.Collections.synchronizedList(mutableListOf<String>())
        var armedBeforeDeleting = false
        manager.expiredOutputDeleter = { run, onSmbFailure ->
            tried += run.id
            armedBeforeDeleting = org.mockito.Mockito.mockingDetails(alarmScheduler).invocations
                .any { it.method.name.startsWith("scheduleStart") }
            if (run.id == "local") true else false.also { onSmbFailure(java.net.UnknownHostException("nas")) }
        }

        manager.reconcileRecordingState()

        assertThat(tried).contains("local")
        assertThat(tried).doesNotContain("second")
        assertThat(armedBeforeDeleting).isTrue()
        verify(recordingRunDao, atLeastOnce()).delete("local")
        verify(recordingRunDao, never()).delete("first")
        assertThat(now).isGreaterThan(0L)
    }

    @Test
    fun `a failing clean-up of expired recordings does not fail the reconcile`(): Unit = runBlocking {
        whenever(recordingStorageDao.get()).thenReturn(defaultStorage().copy(retentionDays = 1))
        whenever(recordingRunDao.getExpiredRuns(any())).thenThrow(IllegalStateException("broken"))

        val result = createManager().reconcileRecordingState()

        assertThat(result).isInstanceOf(RecordingReconciliationResult.Complete::class.java)
    }

    @Test
    fun `reconcileRecordingState quarantines malformed row and reports partial outcome`(): Unit = runBlocking {
        val malformed = scheduledRun(id = "malformed-row")
        whenever(recordingRunDao.getAlarmManagedScheduledRuns()).thenReturn(listOf(malformed))
        whenever(recordingRunDao.getById(malformed.id)).thenReturn(malformed)
        whenever(alarmScheduler.scheduleStart(malformed.id, malformed.scheduledStartMs)).thenReturn(
            Result.error("Malformed legacy schedule", IllegalArgumentException("bad timestamp"))
        )

        val result = createManager().reconcileRecordingState()

        assertThat(result).isInstanceOf(RecordingReconciliationResult.Partial::class.java)
        val partial = result as RecordingReconciliationResult.Partial
        assertThat(partial.summary.rowsInspected).isEqualTo(1)
        assertThat(partial.summary.rowsQuarantined).isEqualTo(1)
        assertThat(partial.rowFailures.single().recordingId).isEqualTo(malformed.id)
        verify(recordingRunDao, atLeastOnce()).update(
            argThat {
                id == malformed.id &&
                    status == RecordingStatus.FAILED &&
                    failureReason?.contains("Malformed legacy schedule") == true
            }
        )
    }

    @Test
    fun `stop at the end of a window that captured nothing fails the run`(): Unit = runBlocking {
        val now = System.currentTimeMillis()
        val run = scheduledRun(
            id = "outage-to-the-end",
            status = RecordingStatus.RECORDING,
            startMs = now - 3_600_000L,
            endMs = now - 1L
        )
        whenever(recordingRunDao.getById(run.id)).thenReturn(run)

        createManager().stopRecording(run.id)

        verify(recordingRunDao).update(
            argThat { id == run.id && status == RecordingStatus.FAILED && failureCategory == RecordingFailureCategory.NETWORK }
        )
        verify(recordingRunDao, never()).update(argThat { status == RecordingStatus.COMPLETED })
    }

    @Test
    fun `stop at the end of a window keeps a captured part as completed`(): Unit = runBlocking {
        val now = System.currentTimeMillis()
        val run = scheduledRun(
            id = "outage-after-data",
            status = RecordingStatus.RECORDING,
            startMs = now - 3_600_000L,
            endMs = now - 1L
        ).copy(bytesWritten = 32L)
        whenever(recordingRunDao.getById(run.id)).thenReturn(run)

        createManager().stopRecording(run.id)

        verify(recordingRunDao).update(argThat { id == run.id && status == RecordingStatus.COMPLETED })
    }

    @Test
    fun `stopping before any data arrived does not leave a completed recording`(): Unit = runBlocking {
        val output = File(tempRoot, "empty-stop.ts").apply { createNewFile() }
        val run = scheduledRun(id = "stopped-early", status = RecordingStatus.RECORDING)
            .copy(outputDisplayPath = output.absolutePath)
        whenever(recordingRunDao.getById(run.id)).thenReturn(run)

        createManager().stopRecording(run.id)

        verify(recordingRunDao).update(argThat { id == run.id && status == RecordingStatus.FAILED })
        verify(recordingRunDao, never()).update(argThat { status == RecordingStatus.COMPLETED })
        assertThat(output.exists()).isFalse()
    }

    @Test
    fun `an expired recording of a previous process is completed with the interrupted note`(): Unit = runBlocking {
        val now = System.currentTimeMillis()
        val run = scheduledRun(
            id = "power-cut",
            status = RecordingStatus.RECORDING,
            startMs = now - 3_600_000L,
            endMs = now - 1L
        ).copy(bytesWritten = 32L)
        whenever(recordingRunDao.getById(run.id)).thenReturn(run)
        whenever(recordingRunDao.getRecordingRuns()).thenReturn(listOf(run))

        createManager().reconcileRecordingState()

        verify(recordingRunDao, atLeastOnce()).update(
            argThat {
                id == run.id && status == RecordingStatus.COMPLETED &&
                    failureReason == RecordingFailureReasonCodes.INTERRUPTED
            }
        )
    }

    @Test
    fun `reconciliation failure classification separates transient infrastructure from permanent data`() {
        val lockedDatabase: SQLiteException = mock()
        val constraintFailure: SQLiteException = mock()
        whenever(lockedDatabase.message).thenReturn("database is locked")
        whenever(constraintFailure.message).thenReturn("constraint failed")

        assertThat(isTransientRecordingReconciliationFailure(IOException("offline"))).isTrue()
        assertThat(isTransientRecordingReconciliationFailure(lockedDatabase)).isTrue()
        assertThat(isTransientRecordingReconciliationFailure(constraintFailure)).isFalse()
        assertThat(isTransientRecordingReconciliationFailure(IllegalArgumentException("bad row"))).isFalse()
    }

    @Test
    fun `reconcileRecordingState propagates cancellation without terminal classification`() = runBlocking {
        val manager = createManager()
        whenever(recordingRunDao.getAlarmManagedScheduledRuns())
            .thenThrow(CancellationException("test cancellation"))

        var cancellation: CancellationException? = null
        try {
            manager.reconcileRecordingState()
        } catch (caught: CancellationException) {
            cancellation = caught
        }

        assertThat(cancellation).isNotNull()
        assertThat(cancellation?.message).isEqualTo("test cancellation")
    }

    @Test
    fun `foreground service timeout keeps the recorded part as a completed run with the system note`() = runBlocking {
        val output = File(tempRoot, "quota-timeout.ts").apply { writeBytes(ByteArray(32)) }
        val activeRun = scheduledRun(id = "quota-timeout", status = RecordingStatus.RECORDING)
            .copy(outputDisplayPath = output.absolutePath, bytesWritten = 32L)
        whenever(recordingRunDao.getById(activeRun.id)).thenReturn(activeRun)

        val manager = createManager()
        val result = manager.stopRecordingForForegroundServiceTimeout(activeRun.id)

        assertThat(result).isInstanceOf(Result.Success::class.java)
        verify(alarmScheduler).cancel(activeRun.id)
        verify(recordingRunDao).update(
            argThat {
                id == activeRun.id &&
                    status == RecordingStatus.COMPLETED &&
                    failureCategory == RecordingFailureCategory.NONE &&
                    failureReason == RecordingFailureReasonCodes.FOREGROUND_SERVICE_TIME_LIMIT &&
                    outputDisplayPath == output.absolutePath &&
                    bytesWritten == 32L &&
                    terminalAtMs != null
            }
        )
        assertThat(output.exists()).isTrue()
    }

    @Test
    fun `foreground service timeout before any bytes fails the run and removes the empty file`() = runBlocking {
        val output = File(tempRoot, "quota-timeout-empty.ts").apply { createNewFile() }
        val activeRun = scheduledRun(id = "quota-timeout-empty", status = RecordingStatus.RECORDING)
            .copy(outputDisplayPath = output.absolutePath, bytesWritten = 0L)
        whenever(recordingRunDao.getById(activeRun.id)).thenReturn(activeRun)

        createManager().stopRecordingForForegroundServiceTimeout(activeRun.id)

        verify(recordingRunDao).update(
            argThat {
                id == activeRun.id &&
                    status == RecordingStatus.FAILED &&
                    failureReason == RecordingFailureReasonCodes.FOREGROUND_SERVICE_TIME_LIMIT
            }
        )
        assertThat(output.exists()).isFalse()
    }

    @Test
    fun `allowance warning fires on Android 15 when planned recordings exceed six hours`() = runBlocking {
        val now = System.currentTimeMillis()
        val hourMs = 60L * 60_000L
        val first = scheduledRun(id = "match-1", startMs = now + hourMs, endMs = now + 4 * hourMs)
        val second = scheduledRun(id = "match-2", startMs = now + 5 * hourMs, endMs = now + 8 * hourMs + 30L * 60_000L)
        whenever(recordingRunDao.getById(second.id)).thenReturn(second)
        whenever(recordingRunDao.getByStatus(RecordingStatus.SCHEDULED)).thenReturn(listOf(first, second))

        val manager = createManager()

        assertThat(manager.mayExceedBackgroundTimeAllowance(second.id, sdkInt = 35, nowMs = now)).isTrue()
        assertThat(manager.mayExceedBackgroundTimeAllowance(second.id, sdkInt = 34, nowMs = now)).isFalse()
    }

    @Test
    fun `allowance warning stays quiet when planned recordings fit in six hours`() = runBlocking {
        val now = System.currentTimeMillis()
        val hourMs = 60L * 60_000L
        val first = scheduledRun(id = "film-1", startMs = now + hourMs, endMs = now + 3 * hourMs)
        val second = scheduledRun(id = "film-2", startMs = now + 4 * hourMs, endMs = now + 6 * hourMs)
        whenever(recordingRunDao.getById(second.id)).thenReturn(second)
        whenever(recordingRunDao.getByStatus(RecordingStatus.SCHEDULED)).thenReturn(listOf(first, second))

        assertThat(createManager().mayExceedBackgroundTimeAllowance(second.id, sdkInt = 35, nowMs = now)).isFalse()
    }

    @Test
    fun `next recurring occurrence is scheduled when capacity remains beside an overlapping recording`() {
        runBlocking {
            val (run, overlapping) = recurringRunWithOverlappingFilm("rule-capacity")
            whenever(recordingRunDao.getById(run.id)).thenReturn(run)
            whenever(recordingRunDao.getByStatus(RecordingStatus.SCHEDULED)).thenReturn(listOf(overlapping))
            whenever(recordingSourceResolver.resolveLiveSource(any(), any(), any())).thenReturn(resolvedSource())

            val result = createManager().promoteScheduledRecording(run.id)

            assertThat(result).isInstanceOf(Result.Success::class.java)
            verify(recordingRunDao).insert(
                argThat { status == RecordingStatus.SCHEDULED && recurringRuleId == "rule-capacity" }
            )
            verify(recordingRunDao, never()).insert(
                argThat { failureCategory == RecordingFailureCategory.SCHEDULE_CONFLICT }
            )
        }
    }

    @Test
    fun `next recurring occurrence is skipped when every recording slot is taken`() {
        runBlocking {
            whenever(recordingStorageDao.get()).thenReturn(defaultStorage(maxSimultaneousRecordings = 1))
            val (run, overlapping) = recurringRunWithOverlappingFilm("rule-full")
            whenever(recordingRunDao.getById(run.id)).thenReturn(run)
            whenever(recordingRunDao.getByStatus(RecordingStatus.SCHEDULED)).thenReturn(listOf(overlapping))
            whenever(recordingSourceResolver.resolveLiveSource(any(), any(), any())).thenReturn(resolvedSource())

            createManager().promoteScheduledRecording(run.id)

            verify(recordingRunDao, atLeastOnce()).insert(
                argThat { failureCategory == RecordingFailureCategory.SCHEDULE_CONFLICT }
            )
        }
    }

    @Test
    fun `reconcile resumes an interrupted recording into a new part while its window is open`(): Unit = runBlocking {
        val now = System.currentTimeMillis()
        val partOne = File(tempRoot, "part-one.ts").apply { writeBytes(ByteArray(16)) }
        val interrupted = scheduledRun(
            id = "interrupted",
            status = RecordingStatus.RECORDING,
            startMs = now - 10L * 60_000L,
            endMs = now + 60L * 60_000L
        ).copy(outputDisplayPath = partOne.absolutePath, bytesWritten = 16L)
        whenever(recordingRunDao.getRecordingRuns()).thenReturn(listOf(interrupted))
        whenever(recordingRunDao.getById(interrupted.id)).thenReturn(interrupted)

        createManager().reconcileRecordingState()

        // Part one holds data and recording continues, so it is a completed partial, not a failure.
        verify(recordingRunDao, atLeastOnce()).update(
            argThat {
                id == interrupted.id &&
                    status == RecordingStatus.COMPLETED &&
                    failureCategory == RecordingFailureCategory.NONE &&
                    !failureReason.isNullOrBlank()
            }
        )
        verify(recordingRunDao, never()).update(
            argThat { id == interrupted.id && status == RecordingStatus.FAILED }
        )
        verify(recordingRunDao, atLeastOnce()).insert(
            argThat {
                id != interrupted.id &&
                    status == RecordingStatus.SCHEDULED &&
                    scheduledEndMs == interrupted.scheduledEndMs &&
                    scheduledStartMs >= now &&
                    outputUri == null &&
                    outputDisplayPath == null &&
                    recurrence == RecordingRecurrence.NONE &&
                    recurringRuleId == null
            }
        )
        verify(alarmScheduler, atLeastOnce()).scheduleStart(argThat { this != interrupted.id }, any())
        assertThat(partOne.exists()).isTrue()
    }

    @Test
    fun `interrupted recording is not resumed while storage is below the start threshold`() {
        val mb = 1024L * 1024L
        assertThat(isStorageTooLowToResume(0L)).isTrue()
        assertThat(isStorageTooLowToResume(511L * mb)).isTrue()
        assertThat(isStorageTooLowToResume(512L * mb)).isFalse()
        assertThat(isStorageTooLowToResume(10_000L * mb)).isFalse()
        // Unknown free space (for example an SMB destination) keeps the previous resume behaviour.
        assertThat(isStorageTooLowToResume(null)).isFalse()
    }

    @Test
    fun `reconcile does not resume an interrupted recording that is about to end`(): Unit = runBlocking {
        val now = System.currentTimeMillis()
        val interrupted = scheduledRun(
            id = "interrupted-near-end",
            status = RecordingStatus.RECORDING,
            startMs = now - 60L * 60_000L,
            endMs = now + 20_000L
        )
        whenever(recordingRunDao.getRecordingRuns()).thenReturn(listOf(interrupted))
        whenever(recordingRunDao.getById(interrupted.id)).thenReturn(interrupted)

        createManager().reconcileRecordingState()

        verify(recordingRunDao, atLeastOnce()).update(
            argThat { id == interrupted.id && status == RecordingStatus.FAILED }
        )
        verify(recordingRunDao, never()).insert(any())
    }

    @Test
    fun `an interrupted recording that is about to end keeps the video it has`(): Unit = runBlocking {
        val now = System.currentTimeMillis()
        val interrupted = scheduledRun(
            id = "interrupted-with-video",
            status = RecordingStatus.RECORDING,
            startMs = now - 60L * 60_000L,
            endMs = now + 20_000L
        ).copy(bytesWritten = 4_096L)
        whenever(recordingRunDao.getRecordingRuns()).thenReturn(listOf(interrupted))
        whenever(recordingRunDao.getById(interrupted.id)).thenReturn(interrupted)

        createManager().reconcileRecordingState()

        // The manager's own first pass may get there as well; the mock keeps handing out the old row.
        verify(recordingRunDao, atLeastOnce()).update(
            argThat {
                id == interrupted.id && status == RecordingStatus.COMPLETED &&
                    failureReason == RecordingFailureReasonCodes.INTERRUPTED
            }
        )
        verify(recordingRunDao, never()).insert(any())
    }

    @Test
    fun `an interrupted recording that has video is kept when storage is full`(): Unit = runBlocking {
        val now = System.currentTimeMillis()
        val interrupted = scheduledRun(
            id = "interrupted-disk-full",
            status = RecordingStatus.RECORDING,
            startMs = now - 60L * 60_000L,
            endMs = now + 60L * 60_000L
        ).copy(bytesWritten = 4_096L)
        // The disk fills up once the rows are being looked at; the app then counts no free space.
        var full = false
        whenever(recordingStorageDao.upsert(any())).thenAnswer {
            if (full) throw mock<android.database.sqlite.SQLiteFullException>()
            Unit
        }
        whenever(recordingRunDao.getRecordingRuns()).thenAnswer {
            full = true
            listOf(interrupted)
        }
        whenever(recordingRunDao.getById(interrupted.id)).thenReturn(interrupted)

        createManager().reconcileRecordingState()

        // With a timeout: the manager's own first pass may be the one that gets there.
        verify(recordingRunDao, timeout(5_000).atLeastOnce()).update(
            argThat {
                id == interrupted.id && status == RecordingStatus.COMPLETED &&
                    failureReason == RecordingFailureReasonCodes.INTERRUPTED
            }
        )
        verify(recordingRunDao, never()).insert(any())
    }

    @Test
    fun `a recording gets the limit saved for its channel over the provider and general ones`(): Unit = runBlocking {
        val output = File(tempRoot, "limited.ts").apply { createNewFile() }
        val run = scheduledRun(id = "limited").copy(
            resolvedUrl = "https://example.com/live.ts",
            sourceType = RecordingSourceType.TS,
            outputDisplayPath = output.absolutePath
        )
        whenever(recordingRunDao.getById(run.id)).thenReturn(run)
        whenever(recordingSourceResolver.resolveLiveSource(any(), any(), any())).thenReturn(resolvedSource())
        whenever(preferencesRepository.playbackQualityPreferences).thenReturn(
            flowOf(PlaybackQualityPreferences(PlaybackQualityProfile.DATA_SAVER))
        )
        fun height(value: Int) = ScopedPlaybackQualityPreference(maxVideoHeight = QualityLimitOverride.Maximum(value))
        whenever(
            preferencesRepository.getPlaybackQualityPreference(
                PlaybackQualityPreferenceScope.providerDefault(run.providerId)
            )
        ).thenReturn(flowOf(height(720)))
        whenever(
            preferencesRepository.getPlaybackQualityPreference(
                PlaybackQualityPreferenceScope.liveChannel(run.providerId, 42L)!!
            )
        ).thenReturn(flowOf(height(1080)))
        val channelDao: ChannelDao = mock()
        whenever(channelDao.getById(run.channelId)).thenReturn(
            ChannelEntity(id = run.channelId, streamId = 42L, name = "One", providerId = run.providerId)
        )
        val usedLimit = CompletableDeferred<PlaybackQualityLimit>()
        whenever(tsEngine.capture(any(), any(), any(), any(), any(), any())).doSuspendableAnswer {
            usedLimit.complete(it.getArgument(5))
            awaitCancellation()
        }
        val manager = createManager(channelDao = channelDao)

        manager.promoteScheduledRecording(run.id)

        assertThat(withTimeout(2_000L) { usedLimit.await() }).isEqualTo(PlaybackQualityLimit(1080, 2_000_000L))
        manager.stopRecording(run.id)
    }

    @Test
    fun `concurrent start commands for one run start a single capture`(): Unit = runBlocking {
        val output = File(tempRoot, "concurrent.ts").apply { createNewFile() }
        val run = scheduledRun(id = "concurrent-start").copy(
            resolvedUrl = "https://example.com/live.ts",
            sourceType = RecordingSourceType.TS,
            outputDisplayPath = output.absolutePath
        )
        whenever(recordingRunDao.getById(run.id)).thenReturn(run)
        whenever(recordingSourceResolver.resolveLiveSource(any(), any(), any())).thenReturn(resolvedSource())
        val captureStarted = CompletableDeferred<Unit>()
        whenever(tsEngine.capture(any(), any(), any(), any(), any(), anyOrNull())).doSuspendableAnswer {
            captureStarted.complete(Unit)
            awaitCancellation()
        }
        val manager = createManager()

        listOf(
            async(Dispatchers.IO) { manager.promoteScheduledRecording(run.id) },
            async(Dispatchers.IO) { manager.promoteScheduledRecording(run.id) }
        ).awaitAll()
        withTimeout(2_000L) { captureStarted.await() }
        delay(200L)

        verify(tsEngine, times(1)).capture(any(), any(), any(), any(), any(), anyOrNull())
        manager.stopRecording(run.id)
    }

    @Test
    fun `promoteScheduledRecording fails a run whose window has already ended`() = runBlocking {
        val run = scheduledRun(
            id = "expired-window",
            startMs = System.currentTimeMillis() - 120_000L,
            endMs = System.currentTimeMillis() - 60_000L
        )
        whenever(recordingRunDao.getById(run.id)).thenReturn(run)

        val result = createManager().promoteScheduledRecording(run.id)

        assertThat(result).isInstanceOf(Result.Error::class.java)
        verify(recordingRunDao).update(
            argThat {
                id == run.id &&
                    status == RecordingStatus.FAILED &&
                    failureCategory == RecordingFailureCategory.UNKNOWN
            }
        )
        verify(recordingRunDao, never()).update(argThat { status == RecordingStatus.RECORDING })
        verify(alarmScheduler, never()).scheduleStop(any(), any())
        verify(recordingServiceLauncher, never()).startCapture(any(), any())
    }

    @Test
    fun `capture that wrote no bytes is failed and its empty file removed instead of completed`() = runBlocking {
        val output = File(tempRoot, "zero-byte.ts").apply { createNewFile() }
        val run = scheduledRun(id = "zero-byte").copy(
            resolvedUrl = "https://example.com/live.ts",
            sourceType = RecordingSourceType.TS,
            outputDisplayPath = output.absolutePath,
            bytesWritten = 0L
        )
        whenever(recordingRunDao.getById(run.id)).thenReturn(run)
        whenever(recordingSourceResolver.resolveLiveSource(any(), any(), any())).thenReturn(resolvedSource())

        createManager().promoteScheduledRecording(run.id)

        verify(recordingRunDao, org.mockito.kotlin.timeout(2_000L)).update(
            argThat {
                id == run.id &&
                    status == RecordingStatus.FAILED &&
                    failureCategory == RecordingFailureCategory.NETWORK
            }
        )
        verify(recordingRunDao, never()).update(argThat { status == RecordingStatus.COMPLETED })
        assertThat(output.exists()).isFalse()
    }

    @Test
    fun `two overlapping recordings on an M3U provider are allowed`(): Unit = runBlocking {
        // M3U stores maxConnections = 1 only as a default; it must not cap recordings.
        whenever(recordingSourceResolver.resolveLiveSource(any(), any(), any())).thenReturn(resolvedSource())
        whenever(recordingScheduleDao.insert(any())).thenReturn(17L)
        val other = scheduledRun(id = "other-m3u").copy(channelId = 200L, status = RecordingStatus.RECORDING)
        whenever(recordingRunDao.getOverlapping(any(), any())).thenReturn(listOf(other))

        val result = createManager(snapshotDao = snapshotDaoWithLimit(1)).startManualRecording(recordingRequest())

        assertThat(result).isInstanceOf(Result.Success::class.java)
    }

    @Test
    fun `two overlapping recordings on an Xtream account with one connection are refused`(): Unit = runBlocking {
        whenever(providerDao.getById(any())).thenReturn(providerEntity().copy(type = ProviderType.XTREAM_CODES))
        whenever(recordingSourceResolver.resolveLiveSource(any(), any(), any())).thenReturn(resolvedSource())
        val other = scheduledRun(id = "other-xtream").copy(channelId = 200L, status = RecordingStatus.RECORDING)
        whenever(recordingRunDao.getOverlapping(any(), any())).thenReturn(listOf(other))

        val result = createManager(snapshotDao = snapshotDaoWithLimit(1)).startManualRecording(recordingRequest())

        assertThat(result).isInstanceOf(Result.Error::class.java)
    }

    @Test
    fun `a full provider connection limit is reported as a conflict`(): Unit = runBlocking {
        whenever(providerDao.getById(any())).thenReturn(providerEntity().copy(type = ProviderType.XTREAM_CODES))
        val other = scheduledRun(id = "other-xtream").copy(channelId = 200L)
        whenever(recordingRunDao.getOverlapping(any(), any())).thenReturn(listOf(other))

        val result = createManager(snapshotDao = snapshotDaoWithLimit(1)).scheduleRecording(recordingRequest())

        assertThat((result as Result.Error).exception)
            .isInstanceOf(com.streamvault.domain.model.RecordingConflictException::class.java)
    }

    @Test
    fun `next recurring occurrence on an M3U provider is not skipped beside another recording`() {
        runBlocking {
            val (run, overlapping) = recurringRunWithOverlappingFilm("rule-m3u")
            val sameProviderFilm = overlapping.copy(providerId = run.providerId)
            whenever(recordingRunDao.getById(run.id)).thenReturn(run)
            whenever(recordingRunDao.getByStatus(RecordingStatus.SCHEDULED)).thenReturn(listOf(sameProviderFilm))
            whenever(recordingSourceResolver.resolveLiveSource(any(), any(), any())).thenReturn(resolvedSource())

            createManager(snapshotDao = snapshotDaoWithLimit(1)).promoteScheduledRecording(run.id)

            verify(recordingRunDao).insert(argThat { status == RecordingStatus.SCHEDULED && recurringRuleId == "rule-m3u" })
            verify(recordingRunDao, never()).insert(argThat { status == RecordingStatus.FAILED })
        }
    }

    @Test
    fun `promoteScheduledRecording fails the run when storage is not writable`(): Unit = runBlocking {
        val run = scheduledRun(id = "unwritable")
        whenever(recordingRunDao.getById(run.id)).thenReturn(run)
        whenever(recordingSourceResolver.resolveLiveSource(any(), any(), any())).thenReturn(resolvedSource())
        whenever(recordingStorageDao.get()).thenReturn(
            defaultStorage().copy(smbUrl = "smb://nas/recordings", isWritable = false)
        )

        val result = createManager(startRetryDelaysMs = emptyList()).promoteScheduledRecording(run.id)

        assertThat(result).isInstanceOf(Result.Error::class.java)
        verify(recordingRunDao).update(
            argThat {
                id == run.id &&
                    status == RecordingStatus.FAILED &&
                    failureCategory == RecordingFailureCategory.STORAGE
            }
        )
        verify(alarmScheduler).cancel(run.id)
        verify(alarmScheduler, never()).scheduleStop(any(), any())
    }

    @Test
    fun `START for a RECORDING run left by a previous process does not reopen its output`(): Unit = runBlocking {
        val output = File(tempRoot, "partial.ts").apply { writeBytes(ByteArray(64)) }
        val now = System.currentTimeMillis()
        val run = scheduledRun(
            id = "stale-start",
            status = RecordingStatus.RECORDING,
            startMs = now - 10L * 60_000L,
            endMs = now + 60L * 60_000L
        ).copy(
            resolvedUrl = "https://example.com/live.ts",
            sourceType = RecordingSourceType.TS,
            outputDisplayPath = output.absolutePath,
            bytesWritten = 64L
        )
        whenever(recordingRunDao.getById(run.id)).thenReturn(run)

        val result = createManager().promoteScheduledRecording(run.id)

        assertThat(result).isInstanceOf(Result.Success::class.java)
        verify(tsEngine, never()).capture(any(), any(), any(), any(), any(), anyOrNull())
        // Handled as an interrupted run: the part is kept and the rest continues in a new part.
        verify(recordingRunDao, atLeastOnce()).update(
            argThat { id == run.id && status == RecordingStatus.COMPLETED }
        )
        verify(recordingRunDao, atLeastOnce()).insert(argThat { id != run.id && outputDisplayPath == null })
        assertThat(output.length()).isEqualTo(64L)
    }

    @Test
    fun `a scheduled start that fails for the moment is tried again`(): Unit = runBlocking {
        val run = scheduledRun(id = "slow-network")
        whenever(recordingRunDao.getById(run.id)).thenReturn(run)
        var attempts = 0
        whenever(recordingSourceResolver.resolveLiveSource(any(), any(), any())).thenAnswer {
            if (++attempts < 3) throw java.net.UnknownHostException("provider.example")
            resolvedSource()
        }

        val result = createManager(startRetryDelaysMs = listOf(1L, 1L, 1L)).promoteScheduledRecording(run.id)

        assertThat(result).isInstanceOf(Result.Success::class.java)
        assertThat(attempts).isEqualTo(3)
        verify(recordingRunDao).update(argThat { id == run.id && status == RecordingStatus.RECORDING })
    }

    @Test
    fun `start retries are limited and then fail the run once`(): Unit = runBlocking {
        val run = scheduledRun(id = "never-reachable")
        whenever(recordingRunDao.getById(run.id)).thenReturn(run)
        var attempts = 0
        whenever(recordingSourceResolver.resolveLiveSource(any(), any(), any())).thenAnswer {
            attempts++
            throw java.net.UnknownHostException("provider.example")
        }

        val result = createManager(startRetryDelaysMs = listOf(1L, 1L)).promoteScheduledRecording(run.id)

        assertThat(result).isInstanceOf(Result.Error::class.java)
        assertThat(attempts).isEqualTo(3)
        verify(recordingRunDao, times(1)).update(argThat { id == run.id && status == RecordingStatus.FAILED })
    }

    @Test
    fun `a start is not retried once the programme would be over`(): Unit = runBlocking {
        val run = scheduledRun(id = "nearly-over", endMs = System.currentTimeMillis() + 5_000L)
        whenever(recordingRunDao.getById(run.id)).thenReturn(run)
        var attempts = 0
        whenever(recordingSourceResolver.resolveLiveSource(any(), any(), any())).thenAnswer {
            attempts++
            throw java.net.UnknownHostException("provider.example")
        }

        createManager(startRetryDelaysMs = listOf(10_000L)).promoteScheduledRecording(run.id)

        assertThat(attempts).isEqualTo(1)
    }

    @Test
    fun `back to back programmes with padding are both accepted on one connection`(): Unit = runBlocking {
        val start = System.currentTimeMillis() + 3_600_000L
        val first = scheduledRun(id = "first", startMs = start - 120_000L, endMs = start + 3_900_000L)
        oneConnectionWithProgramme(first, start, start + 3_600_000L)
        whenever(recordingRunDao.getOverlapping(any(), any())).thenReturn(listOf(first))
        whenever(recordingScheduleDao.insert(any())).thenReturn(17L)
        val manager = createManager(snapshotDao = snapshotDaoWithLimit(1))
        val next = recordingRequest().copy(
            scheduledStartMs = start + 3_600_000L,
            scheduledEndMs = start + 7_200_000L
        )

        assertThat(manager.scheduleRecording(next)).isInstanceOf(Result.Success::class.java)
        // Programmes that really overlap are still refused.
        assertThat(manager.scheduleRecording(next.copy(scheduledStartMs = start + 3_000_000L)))
            .isInstanceOf(Result.Error::class.java)
    }

    @Test
    fun `a due recording ends the padding of the programme before it`(): Unit = runBlocking {
        val now = System.currentTimeMillis()
        val first = scheduledRun(
            id = "first",
            status = RecordingStatus.RECORDING,
            startMs = now - 3_600_000L,
            endMs = now + 300_000L
        ).copy(bytesWritten = 64L)
        val next = scheduledRun(id = "next", startMs = now - 60_000L, endMs = now + 3_600_000L)
            .copy(scheduleId = 12L, channelId = 200L)
        oneConnectionWithProgramme(first, now - 3_600_000L, now - 1_000L)
        whenever(recordingScheduleDao.getById(12L))
            .thenReturn(programmeSchedule(12L, now - 1_000L, now + 3_600_000L))
        whenever(recordingRunDao.getById("first")).thenReturn(first)
        whenever(recordingRunDao.getById("next")).thenReturn(next)
        whenever(recordingRunDao.getRecordingRuns()).thenReturn(listOf(first))
        whenever(recordingSourceResolver.resolveLiveSource(any(), any(), any())).thenReturn(resolvedSource())

        createManager(snapshotDao = snapshotDaoWithLimit(1)).promoteScheduledRecording("next")

        // The note of a stop, which tells it apart from the start-up repair of an unowned row.
        verify(recordingRunDao, atLeastOnce()).update(
            argThat { id == "first" && failureReason == RecordingFailureReasonCodes.INTERRUPTED }
        )
        verify(recordingRunDao).update(argThat { id == "next" && status == RecordingStatus.RECORDING })
    }

    @Test
    fun `early padding waits until the running programme is over`(): Unit = runBlocking {
        val now = System.currentTimeMillis()
        val programmeEnd = now + 700L
        val first = scheduledRun(
            id = "first",
            status = RecordingStatus.RECORDING,
            startMs = now - 3_600_000L,
            endMs = programmeEnd
        ).copy(bytesWritten = 64L)
        val next = scheduledRun(id = "next", startMs = now - 60_000L, endMs = now + 3_600_000L)
            .copy(scheduleId = 12L, channelId = 200L)
        oneConnectionWithProgramme(first, now - 3_600_000L, programmeEnd)
        whenever(recordingScheduleDao.getById(12L))
            .thenReturn(programmeSchedule(12L, programmeEnd, now + 3_600_000L))
        whenever(recordingRunDao.getById("first")).thenReturn(first)
        whenever(recordingRunDao.getById("next")).thenReturn(next)
        whenever(recordingRunDao.getRecordingRuns()).thenReturn(listOf(first))
        whenever(recordingSourceResolver.resolveLiveSource(any(), any(), any())).thenReturn(resolvedSource())

        createManager(snapshotDao = snapshotDaoWithLimit(1)).promoteScheduledRecording("next")

        assertThat(System.currentTimeMillis()).isAtLeast(programmeEnd)
        verify(recordingRunDao, atLeastOnce()).update(
            argThat { id == "first" && failureReason == RecordingFailureReasonCodes.INTERRUPTED }
        )
        verify(recordingRunDao).update(argThat { id == "next" && status == RecordingStatus.RECORDING })
    }

    private suspend fun oneConnectionWithProgramme(run: RecordingRunEntity, startMs: Long, endMs: Long) {
        whenever(providerDao.getById(any())).thenReturn(providerEntity().copy(type = ProviderType.XTREAM_CODES))
        whenever(recordingScheduleDao.getById(run.scheduleId))
            .thenReturn(programmeSchedule(run.scheduleId, startMs, endMs))
    }

    private fun programmeSchedule(id: Long, startMs: Long, endMs: Long) = RecordingScheduleEntity(
        id = id,
        providerId = 7L,
        channelId = 100L,
        channelName = "BBC One",
        streamUrl = "https://example.com/live.ts",
        programTitle = "World News",
        requestedStartMs = startMs,
        requestedEndMs = endMs,
        recurrence = RecordingRecurrence.NONE,
        enabled = true
    )

    private fun recurringRunWithOverlappingFilm(ruleId: String): Pair<RecordingRunEntity, RecordingRunEntity> {
        val dayMs = 24L * 60 * 60_000L
        val run = scheduledRun(
            id = "recurring-$ruleId",
            recurrence = RecordingRecurrence.DAILY,
            recurringRuleId = ruleId
        )
        // A film on another provider that overlaps tomorrow's occurrence (with margin for DST).
        val overlapping = scheduledRun(
            id = "film-$ruleId",
            startMs = run.scheduledStartMs + dayMs - 2L * 60 * 60_000L,
            endMs = run.scheduledStartMs + dayMs + 3L * 60 * 60_000L
        ).copy(providerId = 8L, channelId = 200L, programTitle = "Film")
        return run to overlapping
    }

    private fun playingRegistry(channelId: Long) = LivePlaybackSessionRegistry().also {
        it.register(
            Any(),
            LivePlaybackSession(
                identity = LivePlaybackIdentity(7L, channelId),
                url = "https://example.com/live/$channelId.ts",
                streamKind = LivePlaybackStreamKind.MPEG_TS
            )
        )
    }

    private suspend fun snapshotDaoWithLimit(limit: Int): ProviderSnapshotDao {
        val dao: ProviderSnapshotDao = mock()
        whenever(dao.getRuntime(any())).thenReturn(
            ProviderAccountRuntimeEntity(providerId = 7L, maxConnections = limit)
        )
        return dao
    }

    private fun createManager(
        registry: LivePlaybackSessionRegistry = LivePlaybackSessionRegistry(),
        snapshotDao: ProviderSnapshotDao? = null,
        channelDao: ChannelDao? = null,
        startRetryDelaysMs: List<Long>? = null
    ) = RecordingManagerImpl(
        context = context,
        gson = Gson(),
        transactionRunner = transactionRunner,
        providerDao = providerDao,
        recordingScheduleDao = recordingScheduleDao,
        recordingRunDao = recordingRunDao,
        recordingStorageDao = recordingStorageDao,
        recordingSourceResolver = recordingSourceResolver,
        tsPassThroughCaptureEngine = tsEngine,
        hlsLiveCaptureEngine = hlsEngine,
        alarmScheduler = alarmScheduler,
        preferencesRepository = preferencesRepository,
        recordingServiceLauncher = recordingServiceLauncher,
        providerSnapshotDao = snapshotDao,
        livePlaybackSessionRegistry = registry,
        channelDao = channelDao
    ).also { manager -> startRetryDelaysMs?.let { manager.startRetryDelaysMs = it } }

    private fun defaultStorage(maxSimultaneousRecordings: Int = 2) = RecordingStorageEntity(
        outputDirectory = tempRoot.absolutePath,
        availableBytes = 2_000_000_000L,
        isWritable = true,
        maxSimultaneousRecordings = maxSimultaneousRecordings
    )

    private fun recordingRequest() = RecordingRequest(
        providerId = 7L,
        channelId = 100L,
        channelName = "BBC One",
        streamUrl = "https://example.com/live.ts",
        scheduledStartMs = System.currentTimeMillis() + 60_000L,
        scheduledEndMs = System.currentTimeMillis() + 120_000L,
        programTitle = "World News"
    )

    private fun scheduledRun(
        id: String,
        status: RecordingStatus = RecordingStatus.SCHEDULED,
        recurrence: RecordingRecurrence = RecordingRecurrence.NONE,
        recurringRuleId: String? = null,
        startMs: Long = System.currentTimeMillis() + 60_000L,
        endMs: Long = System.currentTimeMillis() + 120_000L
    ) = RecordingRunEntity(
        id = id,
        scheduleId = 11L,
        providerId = 7L,
        channelId = 100L,
        channelName = "BBC One",
        streamUrl = "https://example.com/live.ts",
        programTitle = "World News",
        scheduledStartMs = startMs,
        scheduledEndMs = endMs,
        recurrence = recurrence,
        recurringRuleId = recurringRuleId,
        status = status,
        sourceType = RecordingSourceType.UNKNOWN,
        headersJson = "{}",
        failureCategory = RecordingFailureCategory.NONE,
        scheduleEnabled = true,
        alarmStartAtMs = startMs
    )

    private fun resolvedSource() = ResolvedRecordingSource(
        url = "https://example.com/live.ts",
        sourceType = RecordingSourceType.TS,
        headers = emptyMap(),
        userAgent = null,
        expirationTime = null,
        providerLabel = "Provider"
    )

    private fun providerEntity() = ProviderEntity(
        id = 7L,
        name = "Provider",
        type = ProviderType.M3U,
        serverUrl = "https://example.com",
        username = "user",
        password = "pass",
        maxConnections = 3
    )
}
