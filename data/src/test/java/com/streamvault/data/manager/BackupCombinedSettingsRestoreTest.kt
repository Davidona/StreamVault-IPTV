package com.streamvault.data.manager

import android.content.Context
import androidx.room.Room
import androidx.work.Configuration
import androidx.work.WorkManager
import com.google.common.truth.Truth.assertThat
import com.google.gson.Gson
import com.streamvault.data.local.DatabaseTransactionRunner
import com.streamvault.data.local.StreamVaultDatabase
import com.streamvault.data.local.entity.CombinedM3uProfileEntity
import com.streamvault.data.local.entity.CombinedM3uProfileMemberEntity
import com.streamvault.data.local.entity.ProviderEntity
import com.streamvault.data.preferences.PreferencesRepository
import com.streamvault.data.provider.toProviderSnapshot
import com.streamvault.domain.manager.BackupConflictStrategy
import com.streamvault.domain.manager.BackupImportPlan
import com.streamvault.domain.manager.RecordingManager
import com.streamvault.domain.model.Category
import com.streamvault.domain.model.CombinedCategoryIdentity
import com.streamvault.domain.model.CombinedVodScope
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

/** Settings that belong to a combined source, after a real export and import. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class BackupCombinedSettingsRestoreTest {
    private lateinit var database: StreamVaultDatabase
    private lateinit var preferences: PreferencesRepository
    private lateinit var manager: BackupManagerImpl
    private lateinit var output: File
    private var profileId = 0L
    private var scopeId = 0L

    private val action = CombinedVodScope.categoryId(18, 5)
    private val drama = CombinedVodScope.categoryId(18, 6)

    @Before
    fun setUp() = runBlocking {
        val context: Context = RuntimeEnvironment.getApplication()
        // Restored sync settings are handed to it.
        if (!WorkManager.isInitialized()) WorkManager.initialize(context, Configuration.Builder().build())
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
        whenever(categories.getCategories(18)).thenReturn(flowOf(listOf(
            Category(id = 5, name = "Action", type = ContentType.MOVIE),
            Category(id = 6, name = "Drama", type = ContentType.MOVIE),
            Category(id = 8, name = "News", type = ContentType.LIVE)
        )))
        database.providerDao().insert(ProviderEntity(id = 18, name = provider.name, type = provider.type))
        profileId = database.combinedM3uProfileDao().insert(
            CombinedM3uProfileEntity(identityKey = "family", name = "Family", includeMovies = true))
        database.combinedM3uProfileMemberDao().insert(
            CombinedM3uProfileMemberEntity(profileId = profileId, providerId = 18, priority = 0))
        scopeId = CombinedVodScope.scopeId(profileId)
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
            combinedM3uProfileDao = database.combinedM3uProfileDao(),
            combinedM3uProfileMemberDao = database.combinedM3uProfileMemberDao(),
            backupRestoreLedgerDao = database.backupRestoreLedgerDao(), pendingBackupRestoreCoordinator = coordinator
        )
        output = File.createTempFile("combined-restore-", ".json", context.cacheDir)
    }

    @After
    fun tearDown() { database.close(); output.delete() }

    @Test
    fun `categories hidden in a combined source come back`() = runBlocking {
        preferences.setHiddenCategoryIds(scopeId, ContentType.MOVIE, setOf(action))
        export()
        preferences.setHiddenCategoryIds(scopeId, ContentType.MOVIE, setOf(drama))

        import(BackupConflictStrategy.KEEP_EXISTING)
        assertThat(preferences.getHiddenCategoryIds(scopeId, ContentType.MOVIE).first()).containsExactly(action, drama)

        import(BackupConflictStrategy.REPLACE_EXISTING)
        assertThat(preferences.getHiddenCategoryIds(scopeId, ContentType.MOVIE).first()).containsExactly(action)
        Unit
    }

    @Test
    fun `the default category of a combined source comes back`() = runBlocking {
        val news = CombinedCategoryIdentity.idForName("News")
        preferences.setDefaultCategory(news)
        export()
        preferences.setDefaultCategory(7)

        import(BackupConflictStrategy.KEEP_EXISTING)

        assertThat(preferences.defaultCategoryId.first()).isEqualTo(news)
        Unit
    }

    @Test
    fun `force stereo comes back`() = runBlocking {
        preferences.setPlayerForceStereoAudio(true)
        export()
        preferences.setPlayerForceStereoAudio(false)

        import(BackupConflictStrategy.REPLACE_EXISTING)

        assertThat(preferences.playerForceStereoAudio.first()).isTrue()
        Unit
    }

    private suspend fun export() {
        assertThat(manager.exportConfig(output.toURI().toString())).isInstanceOf(Result.Success::class.java)
    }

    private suspend fun import(strategy: BackupConflictStrategy) {
        val result = manager.importConfig(
            output.toURI().toString(),
            BackupImportPlan(
                importPreferences = true, importProviders = false, importSavedLibrary = false,
                importPlaybackHistory = false, importMultiViewPresets = false, importRecordingSchedules = false,
                importStremioAddons = false, conflictStrategy = strategy
            )
        )
        assertThat(result).isInstanceOf(Result.Success::class.java)
        assertThat((result as Result.Success).data.failedSections).isEmpty()
    }
}
