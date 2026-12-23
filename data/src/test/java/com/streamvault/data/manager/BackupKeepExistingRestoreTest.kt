package com.streamvault.data.manager

import android.content.Context
import androidx.room.Room
import com.google.common.truth.Truth.assertThat
import com.google.gson.Gson
import com.streamvault.data.local.DatabaseTransactionRunner
import com.streamvault.data.local.StreamVaultDatabase
import com.streamvault.data.local.entity.ChannelEntity
import com.streamvault.data.local.entity.ChannelPreferenceEntity
import com.streamvault.data.local.entity.ProviderEntity
import com.streamvault.data.preferences.PreferencesRepository
import com.streamvault.data.provider.toProviderSnapshot
import com.streamvault.domain.manager.BackupConflictStrategy
import com.streamvault.domain.manager.BackupData
import com.streamvault.domain.manager.BackupImportPlan
import com.streamvault.domain.manager.BackupProviderReference
import com.streamvault.domain.manager.PortableChannelPreferenceReference
import com.streamvault.domain.manager.PortableChannelReference
import com.streamvault.domain.manager.PortablePlaybackQualityPreferenceBackup
import com.streamvault.domain.manager.PortableProviderPreferencesBackup
import com.streamvault.domain.manager.RecordingManager
import com.streamvault.domain.model.LegacyProvider
import com.streamvault.domain.model.ProviderType
import com.streamvault.domain.model.RecordingStorageState
import com.streamvault.domain.model.Result
import com.streamvault.domain.repository.CategoryRepository
import com.streamvault.domain.repository.ProviderSnapshotRepository
import com.streamvault.domain.settings.PlaybackQualityPreferenceScope
import com.streamvault.domain.settings.PlaybackQualityPreferenceScopeType
import com.streamvault.domain.settings.QualityLimitOverride
import com.streamvault.domain.settings.ScopedPlaybackQualityPreference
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

/** What a "Keep existing" or "Replace" import does to settings this device already has. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class BackupKeepExistingRestoreTest {
    private lateinit var database: StreamVaultDatabase
    private lateinit var preferences: PreferencesRepository
    private lateinit var manager: BackupManagerImpl
    private lateinit var input: File

    private val reference = BackupProviderReference("https://example.com", "user")

    @Before
    fun setUp() = runBlocking {
        val context: Context = RuntimeEnvironment.getApplication()
        database = Room.inMemoryDatabaseBuilder(context, StreamVaultDatabase::class.java).allowMainThreadQueries().build()
        preferences = PreferencesRepository(context, database.channelPreferenceDao(), database.playbackQualityPreferenceDao(),
            database.searchHistoryDao(), mock())
        val recordings: RecordingManager = mock()
        whenever(recordings.observeRecordingItems()).thenReturn(flowOf(emptyList()))
        whenever(recordings.observeStorageState()).thenReturn(flowOf(RecordingStorageState()))
        val provider = LegacyProvider(id = 18, name = "Source", type = ProviderType.XTREAM_CODES))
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
            channelPreferenceDao = database.channelPreferenceDao(),
            playbackQualityPreferenceDao = database.playbackQualityPreferenceDao(),
            backupRestoreLedgerDao = database.backupRestoreLedgerDao(), pendingBackupRestoreCoordinator = coordinator
        )
        input = File.createTempFile("keep-existing-", ".json", context.cacheDir)
        // DataStore outlives a test, so start from a known state.
        preferences.setHiddenChannelIds(18, setOf(910))
        repeat(3) { preferences.setMultiViewPreset(it, emptyList()) }
        preferences.setMultiViewPreset(0, listOf(910))
    }

    @After
    fun tearDown() { database.close(); input.delete() }

    @Test
    fun `keep existing adds the hidden channels of an older file and keeps a preset of this device`() = runBlocking {
        import(olderFile(), BackupConflictStrategy.KEEP_EXISTING)

        assertThat(preferences.getHiddenChannelIds(18).first()).containsExactly(900L, 910L)
        assertThat(preferences.getMultiViewPreset(0).first()).containsExactly(910L)
        // A preset the device had not set up is filled from the file.
        assertThat(preferences.getMultiViewPreset(1).first()).containsExactly(900L)
        Unit
    }

    @Test
    fun `replace takes the hidden channels and presets of an older file`() = runBlocking {
        import(olderFile(), BackupConflictStrategy.REPLACE_EXISTING)

        assertThat(preferences.getHiddenChannelIds(18).first()).containsExactly(900L)
        assertThat(preferences.getMultiViewPreset(0).first()).containsExactly(900L)
        Unit
    }

    @Test
    fun `keep existing adds channel choices and leaves those of this device`() = runBlocking {
        seedChannelChoices()

        import(channelChoiceFile(), BackupConflictStrategy.KEEP_EXISTING)

        assertThat(channelChoices()).containsExactly(900L to "4:3", 910L to "16:9", 920L to "16:9")
        Unit
    }

    @Test
    fun `replace swaps the channel choices of the providers in the file only`() = runBlocking {
        seedChannelChoices()

        import(channelChoiceFile(), BackupConflictStrategy.REPLACE_EXISTING)

        assertThat(channelChoices()).containsExactly(900L to "zoom", 920L to "16:9")
        Unit
    }

    /** Channels 900 and 910 belong to the file's provider, 920 to another one. */
    private suspend fun seedChannelChoices() {
        database.providerDao().insert(ProviderEntity(id = 19, name = "Other", type = ProviderType.XTREAM_CODES))
        database.channelDao().insert(ChannelEntity(id = 920, streamId = 44, providerId = 19, name = "Channel 44"))
        listOf(Triple(18L, 910L, "16:9"), Triple(19L, 920L, "16:9"), Triple(18L, 900L, "4:3")).forEach { (provider, channel, ratio) ->
            database.channelPreferenceDao().upsert(
                ChannelPreferenceEntity(providerId = provider, channelId = channel, aspectRatio = ratio))
        }
    }

    private suspend fun channelChoices() =
        database.channelPreferenceDao().getAllSync().map { it.channelId to it.aspectRatio }

    private fun channelChoiceFile() = BackupData(
        version = 13,
        portableProviderPreferences = PortableProviderPreferencesBackup(
            providers = listOf(reference),
            channelPreferences = listOf(
                PortableChannelPreferenceReference(
                    PortableChannelReference(reference, 42, "Channel 42", "https://example.com/42"), aspectRatio = "zoom")
            ),
            channelPreferencesSpecified = true
        )
    )

    @Test
    fun `keep existing leaves the playback quality chosen on this device`() = runBlocking {
        preferences.setPlaybackQualityPreference(movieScope("1"), quality(720))

        import(qualityFile(), BackupConflictStrategy.KEEP_EXISTING)

        assertThat(preferences.getPlaybackQualityPreference(movieScope("1")).first()).isEqualTo(quality(720))
        assertThat(preferences.getPlaybackQualityPreference(movieScope("2")).first()).isEqualTo(quality(1080))
        Unit
    }

    @Test
    fun `replace takes the playback quality choices of the file`() = runBlocking {
        preferences.setPlaybackQualityPreference(movieScope("1"), quality(720))
        preferences.setPlaybackQualityPreference(movieScope("3"), quality(720))

        import(qualityFile(), BackupConflictStrategy.REPLACE_EXISTING)

        assertThat(preferences.getPlaybackQualityPreference(movieScope("1")).first()).isEqualTo(quality(1080))
        assertThat(preferences.getPlaybackQualityPreference(movieScope("3")).first()).isNull()
        Unit
    }

    private fun movieScope(key: String) =
        PlaybackQualityPreferenceScope(18, PlaybackQualityPreferenceScopeType.MOVIE, key)

    private fun quality(height: Int) =
        ScopedPlaybackQualityPreference(maxVideoHeight = QualityLimitOverride.Maximum(height))

    private fun qualityFile() = BackupData(
        version = 16,
        portableProviderPreferences = PortableProviderPreferencesBackup(
            providers = listOf(reference),
            playbackQualityPreferences = listOf("1", "2").map { key ->
                PortablePlaybackQualityPreferenceBackup(
                    provider = reference, scopeType = PlaybackQualityPreferenceScopeType.MOVIE.storageValue,
                    scopeKey = key, heightOverride = "MAXIMUM", maxVideoHeight = 1080, bitrateOverride = "INHERIT"
                )
            }
        )
    )

    private fun olderFile(): BackupData {
        val channel = PortableChannelReference(reference, 42, "Channel 42", "https://example.com/42")
        return BackupData(
            version = 13,
            portableProviderPreferences = PortableProviderPreferencesBackup(
                providers = listOf(reference), hiddenChannels = listOf(channel)
            ),
            portableMultiViewPresets = mapOf("preset_1" to listOf(channel), "preset_2" to listOf(channel))
        )
    }

    private suspend fun import(data: BackupData, strategy: BackupConflictStrategy) {
        input.writeText(Gson().toJson(data))
        val result = manager.importConfig(
            input.toURI().toString(),
            BackupImportPlan(
                importPreferences = true, importProviders = false, importSavedLibrary = false,
                importPlaybackHistory = false, importMultiViewPresets = true, importRecordingSchedules = false,
                importStremioAddons = false, conflictStrategy = strategy
            )
        )
        assertThat(result).isInstanceOf(Result.Success::class.java)
    }
}
