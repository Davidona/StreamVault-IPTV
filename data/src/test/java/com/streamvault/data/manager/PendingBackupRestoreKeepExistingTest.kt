package com.streamvault.data.manager

import android.content.Context
import androidx.room.Room
import com.google.common.truth.Truth.assertThat
import com.google.gson.Gson
import com.streamvault.data.local.StreamVaultDatabase
import com.streamvault.data.local.entity.BackupRestoreItemEntity
import com.streamvault.data.local.entity.BackupRestoreJobEntity
import com.streamvault.data.local.entity.ChannelEntity
import com.streamvault.data.local.entity.ChannelEpgMappingEntity
import com.streamvault.data.local.entity.ChannelPreferenceEntity
import com.streamvault.data.local.entity.MovieEntity
import com.streamvault.data.local.entity.PlaybackHistoryEntity
import com.streamvault.data.local.entity.PlaybackHistoryRemovalEntity
import com.streamvault.data.local.entity.ProviderEntity
import com.streamvault.data.preferences.PreferencesRepository
import com.streamvault.data.provider.toProviderSnapshot
import com.streamvault.domain.manager.BackupConflictStrategy
import com.streamvault.domain.manager.BackupProviderReference
import com.streamvault.domain.manager.PortableContentPreferenceBackup
import com.streamvault.domain.manager.PortableContentReference
import com.streamvault.domain.manager.PortableManualEpgMappingV14Backup
import com.streamvault.domain.manager.PortableMultiViewPresetV14Backup
import com.streamvault.domain.manager.PortablePlaybackHistoryBackup
import com.streamvault.domain.manager.PortableVariantChoiceBackup
import com.streamvault.domain.manager.PortableVodTrackPreferenceBackup
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.LegacyProvider
import com.streamvault.domain.model.ProviderType
import com.streamvault.domain.repository.ProviderSnapshotRepository
import com.streamvault.domain.settings.VodTrackPreference
import com.streamvault.domain.settings.VodTrackPreferenceScope
import com.streamvault.domain.settings.VodTrackPreferences
import kotlinx.coroutines.flow.first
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

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PendingBackupRestoreKeepExistingTest {
    private lateinit var database: StreamVaultDatabase
    private lateinit var preferences: PreferencesRepository
    private lateinit var coordinator: PendingBackupRestoreCoordinator

    private val gson = Gson()
    private val providerReference =
        BackupProviderReference("https://example.com", "user", providerType = ProviderType.XTREAM_CODES)
    private val live = PortableContentReference(providerReference, ContentType.LIVE, "42", name = "News")
    private val movie = PortableContentReference(providerReference, ContentType.MOVIE, "43", name = "Film")
    private val trackScope = VodTrackPreferenceScope.Movie(18, 901)
    private val deviceTracks = VodTrackPreferences(audio = VodTrackPreference(language = "en"))
    private val backupTracks = VodTrackPreferences(audio = VodTrackPreference(language = "fr"))

    @Before
    fun setUp() = runBlocking {
        val context: Context = RuntimeEnvironment.getApplication()
        database = Room.inMemoryDatabaseBuilder(context, StreamVaultDatabase::class.java).allowMainThreadQueries().build()
        preferences = PreferencesRepository(context, database.channelPreferenceDao(), database.playbackQualityPreferenceDao(),
            database.searchHistoryDao(), mock())
        val provider = LegacyProvider(id = 18, name = "Source", type = ProviderType.XTREAM_CODES,
            serverUrl = "https://example.com", username = "user", password = "secret")
        val snapshots: ProviderSnapshotRepository = mock()
        whenever(snapshots.getSnapshot(18)).thenReturn(provider.toProviderSnapshot())
        database.providerDao().insert(ProviderEntity(id = 18, name = provider.name, type = provider.type))
        database.channelDao().insert(ChannelEntity(id = 900, streamId = 42, providerId = 18, name = "News"))
        database.channelDao().insert(ChannelEntity(id = 910, streamId = 44, providerId = 18, name = "Other"))
        database.movieDao().insert(MovieEntity(id = 901, streamId = 43, providerId = 18, name = "Film"))
        coordinator = PendingBackupRestoreCoordinator(
            database.backupRestoreLedgerDao(), database.providerDao(), database.favoriteDao(), database.virtualGroupDao(),
            database.playbackHistoryDao(), database.channelDao(), database.movieDao(), database.seriesDao(),
            database.episodeDao(), database.searchHistoryDao(), database.channelPreferenceDao(),
            database.channelEpgMappingDao(), database.epgSourceDao(), preferences, snapshots, mock(), gson,
            database.categoryDao(), removalDao = database.playbackHistoryRemovalDao()
        )

        // What this device already has.
        database.playbackHistoryDao().insertOrUpdate(PlaybackHistoryEntity(contentId = 901, contentType = ContentType.MOVIE,
            providerId = 18, title = "Film", resumePositionMs = 5_000, lastWatchedAt = 2_000))
        database.channelPreferenceDao().upsert(ChannelPreferenceEntity(providerId = 18, channelId = 900, aspectRatio = "4:3"))
        database.channelEpgMappingDao().upsert(ChannelEpgMappingEntity(providerId = 18, providerChannelId = 900,
            sourceType = "XMLTV", xmltvChannelId = "device", isManualOverride = true))
        preferences.setPreferredLiveVariant(18, "news", 910)
        preferences.setVodTrackPreferences(trackScope, deviceTracks)
        preferences.setMultiViewPreset(0, listOf(910))
    }

    @After
    fun tearDown() = database.close()

    @Test
    fun `keep existing leaves newer progress and existing choices alone`() = runBlocking {
        restore(BackupConflictStrategy.KEEP_EXISTING, historyWatchedAt = 1_000)

        assertThat(history().resumePositionMs).isEqualTo(5_000)
        assertThat(database.channelPreferenceDao().getByChannelId(900)?.aspectRatio).isEqualTo("4:3")
        assertThat(database.channelEpgMappingDao().getForChannel(18, 900)?.xmltvChannelId).isEqualTo("device")
        assertThat(preferences.liveVariantSelections.first()["18|news"]).isEqualTo(910)
        assertThat(preferences.getVodTrackPreferences(trackScope).first()).isEqualTo(deviceTracks)
        assertThat(preferences.getMultiViewPreset(0).first()).containsExactly(910L)
        // Skipped items are finished, not retried.
        assertThat(database.backupRestoreLedgerDao().getJob("job")?.status).isEqualTo("COMPLETE")
        Unit
    }

    @Test
    fun `keep existing takes progress that is newer than the device row`() = runBlocking {
        restore(BackupConflictStrategy.KEEP_EXISTING, historyWatchedAt = 3_000)

        assertThat(history().resumePositionMs).isEqualTo(1_000)
        Unit
    }

    @Test
    fun `replace overwrites existing values even with older progress`() = runBlocking {
        restore(BackupConflictStrategy.REPLACE_EXISTING, historyWatchedAt = 1_000)

        assertThat(history().resumePositionMs).isEqualTo(1_000)
        assertThat(database.channelPreferenceDao().getByChannelId(900)?.aspectRatio).isEqualTo("16:9")
        assertThat(database.channelEpgMappingDao().getForChannel(18, 900)?.xmltvChannelId).isEqualTo("backup")
        assertThat(preferences.liveVariantSelections.first()["18|news"]).isEqualTo(900)
        assertThat(preferences.getVodTrackPreferences(trackScope).first()).isEqualTo(backupTracks)
        assertThat(preferences.getMultiViewPreset(0).first()).containsExactly(900L)
        Unit
    }

    @Test
    fun `restored progress is copied onto the movie row`() = runBlocking {
        restore(BackupConflictStrategy.REPLACE_EXISTING, historyWatchedAt = 3_000)

        assertThat(database.movieDao().getById(901)?.watchProgress).isEqualTo(1_000)
        assertThat(database.movieDao().getById(901)?.lastWatchedAt).isEqualTo(3_000)
        Unit
    }

    @Test
    fun `restored progress counts as newer than the removal that cleared it`() = runBlocking {
        database.playbackHistoryRemovalDao().upsert(
            PlaybackHistoryRemovalEntity(providerId = 18, contentType = ContentType.MOVIE,
                remoteContentId = requireNotNull(history().remoteContentId), removedAt = 5_000)
        )

        restore(BackupConflictStrategy.REPLACE_EXISTING, historyWatchedAt = 3_000)

        assertThat(history().lastWatchedAt).isGreaterThan(5_000L)
        assertThat(database.movieDao().getById(901)?.lastWatchedAt).isEqualTo(history().lastWatchedAt)
        Unit
    }

    private suspend fun history() = requireNotNull(database.playbackHistoryDao().get(901, ContentType.MOVIE.name, 18))

    private suspend fun restore(strategy: BackupConflictStrategy, historyWatchedAt: Long) {
        val now = System.currentTimeMillis()
        val payloads = listOf<Pair<String, Any>>(
            "PLAYBACK_HISTORY" to PortablePlaybackHistoryBackup(movie, resumePositionMs = 1_000, lastWatchedAt = historyWatchedAt),
            "CONTENT_PREFERENCES" to PortableContentPreferenceBackup(live, aspectRatio = "16:9"),
            "MANUAL_EPG" to PortableManualEpgMappingV14Backup(live, xmltvChannelId = "backup", sourceType = "XMLTV"),
            "VARIANT_CHOICES" to PortableVariantChoiceBackup("news", live),
            "VOD_TRACK_PREFERENCES" to PortableVodTrackPreferenceBackup(movie, backupTracks),
            "MULTIVIEW" to PortableMultiViewPresetV14Backup("preset_1", listOf(live))
        )
        database.backupRestoreLedgerDao().insertLedger(
            BackupRestoreJobEntity(id = "job", restoreKey = "job", backupVersion = 19, conflictStrategy = strategy.name,
                status = "WAITING_FOR_SYNC", createdAt = now, updatedAt = now),
            payloads.map { (section, payload) ->
                val global = section == "MULTIVIEW"
                BackupRestoreItemEntity(jobId = "job", providerIdentityKey = if (global) "__GLOBAL__" else "provider",
                    localProviderId = 18L.takeUnless { global }, section = section, stableReferenceKey = section,
                    referenceJson = "{}", payloadJson = gson.toJson(payload), createdAt = now, updatedAt = now)
            }
        )
        coordinator.applyForProvider(18)
    }
}
