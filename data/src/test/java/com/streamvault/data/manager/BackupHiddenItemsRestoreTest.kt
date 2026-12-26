package com.streamvault.data.manager

import android.content.Context
import androidx.room.Room
import com.google.common.truth.Truth.assertThat
import com.google.gson.Gson
import com.streamvault.data.local.DatabaseTransactionRunner
import com.streamvault.data.local.StreamVaultDatabase
import com.streamvault.data.local.entity.ChannelEntity
import com.streamvault.data.local.entity.ProviderEntity
import com.streamvault.data.preferences.PreferencesRepository
import com.streamvault.data.provider.toProviderSnapshot
import com.streamvault.domain.manager.BackupConflictStrategy
import com.streamvault.domain.manager.BackupImportPlan
import com.streamvault.domain.manager.RecordingManager
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.LegacyProvider
import com.streamvault.domain.model.ProviderType
import com.streamvault.domain.model.RecordingStorageState
import com.streamvault.domain.model.Result
import com.streamvault.domain.repository.CategoryRepository
import com.streamvault.domain.repository.ProviderSnapshotRepository
import java.io.File
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Hidden channels and categories after a real export and import, with the real pending restore. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class BackupHiddenItemsRestoreTest {
    private lateinit var database: StreamVaultDatabase
    private lateinit var preferences: PreferencesRepository
    private lateinit var manager: BackupManagerImpl
    private lateinit var output: File

    @Before
    fun setUp() = runBlocking {
        val context: Context = RuntimeEnvironment.getApplication()
        database = Room.inMemoryDatabaseBuilder(context, StreamVaultDatabase::class.java).allowMainThreadQueries().build()
        preferences = PreferencesRepository(context, database.channelPreferenceDao(), database.playbackQualityPreferenceDao(),
            database.searchHistoryDao(), mock())
        val recordings: RecordingManager = mock()
        whenever(recordings.observeRecordingItems()).thenReturn(flowOf(emptyList()))
        whenever(recordings.observeStorageState()).thenReturn(flowOf(RecordingStorageState()))
        val provider = LegacyProvider(id = 18, name = "Source", type = ProviderType.XTREAM_CODES,
            serverUrl = "https://example.com", username = "user", password = "secret")
        val snapshots: ProviderSnapshotRepository = mock()
        whenever(snapshots.getSnapshot(18)).thenReturn(provider.toProviderSnapshot())
        val categories: CategoryRepository = mock()
        whenever(categories.getCategories(18)).thenReturn(flowOf(emptyList()))
        database.providerDao().insert(ProviderEntity(id = 18, name = provider.name, type = provider.type))
        listOf(900L to 42L, 910L to 43L).forEach { (id, streamId) ->
            database.channelDao().insert(ChannelEntity(id = id, streamId = streamId, providerId = 18,
                name = "Channel $streamId", streamUrl = "https://example.com/$streamId"))
        }
        val transactions = object : DatabaseTransactionRunner {
            override suspend fun <T> inTransaction(block: suspend () -> T): T = block()
        }
        val coordinator = PendingBackupRestoreCoordinator(
            database.backupRestoreLedgerDao(), database.providerDao(), database.favoriteDao(), database.virtualGroupDao(),
            database.playbackHistoryDao(), database.channelDao(), database.movieDao(), database.seriesDao(),
            database.episodeDao(), database.searchHistoryDao(), database.channelPreferenceDao(),
            database.channelEpgMappingDao(), database.epgSourceDao(), preferences, snapshots, recordings, Gson(),
            database.categoryDao(), transactions
        )
        manager = BackupManagerImpl(
            context, preferences, mock(), database.providerDao(), database.favoriteDao(), database.virtualGroupDao(),
            database.playbackHistoryDao(), database.movieDao(), database.episodeDao(), categories,
            database.recordingScheduleDao(), recordings, transactions, Gson(),
            providerSnapshotRepository = snapshots, channelDao = database.channelDao(), seriesDao = database.seriesDao(),
            backupRestoreLedgerDao = database.backupRestoreLedgerDao(), pendingBackupRestoreCoordinator = coordinator
        )
        output = File.createTempFile("hidden-restore-", ".json", context.cacheDir)

        // The backup has channel 900 hidden.
        ContentType.entries.forEach { preferences.setHiddenCategoryIds(18, it, emptySet()) }
        preferences.setHiddenChannelIds(18, setOf(900))
        assertThat(manager.exportConfig(output.toURI().toString())).isInstanceOf(Result.Success::class.java)
        // Afterwards the device hides something else instead.
        preferences.setHiddenChannelIds(18, setOf(910))
        preferences.setHiddenCategoryIds(18, ContentType.LIVE, setOf(77))
    }

    @After
    fun tearDown() { database.close(); output.delete() }

    @Test
    fun `keep existing adds the backup hidden channels to those hidden on this device`() = runBlocking {
        import(savedLibrary = true, BackupConflictStrategy.KEEP_EXISTING)

        assertThat(preferences.getHiddenChannelIds(18).first()).containsExactly(900L, 910L)
        assertThat(preferences.getHiddenCategoryIds(18, ContentType.LIVE).first()).containsExactly(77L)
        Unit
    }

    @Test
    fun `keep existing without the saved library still adds the backup hidden channels`() = runBlocking {
        import(savedLibrary = false, BackupConflictStrategy.KEEP_EXISTING)

        assertThat(preferences.getHiddenChannelIds(18).first()).containsExactly(900L, 910L)
        assertThat(preferences.getHiddenCategoryIds(18, ContentType.LIVE).first()).containsExactly(77L)
        Unit
    }

    @Test
    fun `replace takes the backup hidden lists`() = runBlocking {
        import(savedLibrary = false, BackupConflictStrategy.REPLACE_EXISTING)

        assertThat(preferences.getHiddenChannelIds(18).first()).containsExactly(900L)
        assertThat(preferences.getHiddenCategoryIds(18, ContentType.LIVE).first()).isEmpty()
        Unit
    }

    private suspend fun import(savedLibrary: Boolean, strategy: BackupConflictStrategy) {
        val result = manager.importConfig(
            output.toURI().toString(),
            BackupImportPlan(
                importPreferences = true, importProviders = false, importSavedLibrary = savedLibrary,
                importPlaybackHistory = false, importMultiViewPresets = false, importRecordingSchedules = false,
                importStremioAddons = false, conflictStrategy = strategy
            )
        )
        assertThat(result).isInstanceOf(Result.Success::class.java)
    }
}
