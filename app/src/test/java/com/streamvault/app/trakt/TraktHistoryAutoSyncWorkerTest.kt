package com.streamvault.app.trakt

import android.app.Application
import android.content.Context
import androidx.work.ListenableWorker
import androidx.work.WorkerParameters
import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.trakt.TraktAccount
import com.streamvault.domain.trakt.TraktAccountState
import com.streamvault.domain.trakt.TraktFeaturePreferences
import com.streamvault.domain.trakt.TraktHistorySync
import com.streamvault.domain.trakt.TraktHistorySyncResult
import com.streamvault.domain.trakt.TraktSyncFailure
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.doAnswer
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [33])
class TraktHistoryAutoSyncWorkerTest {
    private lateinit var context: Application
    private val state = MutableStateFlow(TraktAccountState())
    private val account = mock<TraktAccount>()
    private val sync = mock<TraktHistorySync>()
    private val preferences = mock<TraktFeaturePreferences>()

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        context.getSharedPreferences("trakt_history_auto_sync", Context.MODE_PRIVATE).edit().clear().commit()
        whenever(account.state).thenReturn(state)
        whenever(preferences.historySyncEnabled).thenReturn(flowOf(true))
    }

    private fun worker() = TraktHistoryAutoSyncWorker(context, mock<WorkerParameters>(), account, sync, preferences)

    private fun signedIn(username: String? = "viewer") =
        TraktAccountState(configured = true, connected = true, username = username)

    @Test
    fun `default WorkManager factory can instantiate the worker`() {
        val worker = Class.forName(TraktHistoryAutoSyncWorker::class.java.name)
            .asSubclass(ListenableWorker::class.java)
            .getDeclaredConstructor(Context::class.java, WorkerParameters::class.java)
            .newInstance(context, mock<WorkerParameters>())
        assertThat(worker).isInstanceOf(TraktHistoryAutoSyncWorker::class.java)
    }

    @Test
    fun `a backlog larger than one upload is sent in further rounds, but not forever`(): Unit = runBlocking {
        state.value = signedIn()
        val more = TraktHistorySyncResult.Success(0, 0, 0, 0, uploaded = 100, moreUploads = true)
        whenever(sync.sync()).thenReturn(more, more, more.copy(moreUploads = false))
        assertThat(worker().doWork()).isEqualTo(ListenableWorker.Result.success())
        verify(sync, org.mockito.kotlin.times(3)).sync()

        whenever(sync.sync()).thenReturn(more)
        worker().doWork()
        verify(sync, org.mockito.kotlin.times(3 + 5)).sync()
    }

    @Test
    fun `switched off history sync does not read Trakt`(): Unit = runBlocking {
        whenever(preferences.historySyncEnabled).thenReturn(flowOf(false))
        state.value = signedIn()

        assertThat(worker().doWork()).isEqualTo(ListenableWorker.Result.success())
        verify(sync, never()).sync()
        verify(account, never()).load()
    }

    @Test
    fun `fresh process loads the stored session and imports`(): Unit = runBlocking {
        whenever(account.load()).doAnswer { state.value = signedIn(); Unit }
        whenever(sync.sync()).thenReturn(TraktHistorySyncResult.Success(3, 0, 1, 0))

        assertThat(worker().doWork()).isEqualTo(ListenableWorker.Result.success())
        verify(sync).sync()
        assertThat(TraktHistoryAutoSyncWorker.hasImported(context, "Viewer")).isTrue()
        assertThat(TraktHistoryAutoSyncWorker.hasImported(context, "someone-else")).isFalse()
    }

    @Test
    fun `signed out account finishes without syncing`(): Unit = runBlocking {
        whenever(account.load()).doAnswer { state.value = TraktAccountState(configured = true); Unit }

        assertThat(worker().doWork()).isEqualTo(ListenableWorker.Result.success())
        verify(sync, never()).sync()
    }

    @Test
    fun `connected account whose profile could not be read retries`(): Unit = runBlocking {
        whenever(account.load()).doAnswer { state.value = signedIn(username = null); Unit }

        assertThat(worker().doWork()).isEqualTo(ListenableWorker.Result.retry())
        verify(sync, never()).sync()
    }

    @Test
    fun `network failure retries and is not recorded as imported`(): Unit = runBlocking {
        state.value = signedIn()
        whenever(sync.sync()).thenReturn(TraktHistorySyncResult.Failure(TraktSyncFailure.READ_FAILED))

        assertThat(worker().doWork()).isEqualTo(ListenableWorker.Result.retry())
        verify(account, never()).load()
        assertThat(TraktHistoryAutoSyncWorker.hasImported(context, "viewer")).isFalse()
    }

    @Test
    fun `incognito and oversized history are not retried`(): Unit = runBlocking {
        state.value = signedIn()
        whenever(sync.sync()).thenReturn(TraktHistorySyncResult.Failure(TraktSyncFailure.INCOGNITO))
        assertThat(worker().doWork()).isEqualTo(ListenableWorker.Result.success())

        whenever(sync.sync()).thenReturn(TraktHistorySyncResult.Failure(TraktSyncFailure.READ_LIMIT))
        assertThat(worker().doWork()).isEqualTo(ListenableWorker.Result.success())
        assertThat(TraktHistoryAutoSyncWorker.hasImported(context, "viewer")).isFalse()
    }

    @Test
    fun `only network-type failures are retryable`() {
        val retryable = TraktSyncFailure.entries.filter(TraktHistoryAutoSyncWorker::isRetryable)
        assertThat(retryable).containsExactly(
            TraktSyncFailure.READ_FAILED,
            TraktSyncFailure.IMPORT_FAILED,
            TraktSyncFailure.UPLOAD_FAILED
        )
    }
}
