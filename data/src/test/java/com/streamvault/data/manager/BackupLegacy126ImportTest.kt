package com.streamvault.data.manager

import android.content.ContentResolver
import android.content.Context
import androidx.room.Room
import com.google.common.truth.Truth.assertThat
import com.google.gson.Gson
import com.streamvault.data.local.DatabaseTransactionRunner
import com.streamvault.data.local.StreamVaultDatabase
import com.streamvault.data.local.entity.ChannelEntity
import com.streamvault.data.local.entity.EpisodeEntity
import com.streamvault.data.local.entity.MovieEntity
import com.streamvault.data.local.entity.ProviderEntity
import com.streamvault.data.local.entity.SeriesEntity
import com.streamvault.data.preferences.ParentalPinBackupData
import com.streamvault.data.preferences.PreferencesRepository
import com.streamvault.data.provider.toProviderSnapshot
import com.streamvault.domain.manager.BackupConflictStrategy
import com.streamvault.domain.manager.BackupImportPlan
import com.streamvault.domain.manager.BackupRestoreOutcome
import com.streamvault.domain.manager.RecordingManager
import com.streamvault.domain.model.LegacyProvider
import com.streamvault.domain.model.ProviderType
import com.streamvault.domain.model.RecordingStorageState
import com.streamvault.domain.model.Result
import com.streamvault.domain.repository.ProviderSnapshotRepository
import java.io.ByteArrayInputStream
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.mock
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * A backup written by release 1.2.6 (backup format v19, DB v93) must import into the current
 * build. The fixture follows the 1.2.6 exporter (git show 2c908bbe6:.../BackupManagerImpl.kt):
 * compact JSON, un-minified field names, a raw-bytes SHA-256 checksum, portable favorites,
 * custom groups and playback history keyed by provider identity, and a preference map.
 */
@RunWith(RobolectricTestRunner::class)
class BackupLegacy126ImportTest {
    private lateinit var db: StreamVaultDatabase
    private val gson = Gson()
    private val fixture: ByteArray by lazy {
        checkNotNull(javaClass.classLoader?.getResourceAsStream("backup/backup_v1_2_6.json")) {
            "Missing test resource backup/backup_v1_2_6.json"
        }.use { it.readBytes() }
    }
    private val legacyProvider = LegacyProvider(
        id = PROVIDER,
        name = "Family IPTV",
        type = ProviderType.XTREAM_CODES,
        serverUrl = "http://iptv.example.test:8080",
        username = "family"
    )
    private val snapshots = object : ProviderSnapshotRepository {
        override suspend fun getSnapshot(providerId: Long) =
            legacyProvider.takeIf { providerId == PROVIDER }?.toProviderSnapshot()

        override suspend fun compareAndSetStalkerLearning(
            providerId: Long,
            learning: com.streamvault.domain.model.StalkerPortalLearning
        ): Boolean = false

        override suspend fun updateCatalogLayout(
            providerId: Long,
            layout: com.streamvault.domain.model.CatalogLayout,
            detectionVersion: Int
        ) = Unit
    }

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), StreamVaultDatabase::class.java)
            .allowMainThreadQueries()
            .build()
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun `1_2_6 backup restores favorites, custom group and history once the provider syncs`() = runBlocking<Unit> {
        val manager = manager(preferences = stubbedPreferences())

        // Fresh install: no provider yet, so the portable items wait in the restore ledger.
        val result = manager.importConfig(
            "content://backup-1-2-6",
            BackupImportPlan(
                importPreferences = false,
                importProviders = false,
                importSavedLibrary = true,
                importPlaybackHistory = true,
                importMultiViewPresets = false,
                importRecordingSchedules = false,
                conflictStrategy = BackupConflictStrategy.KEEP_EXISTING
            )
        )

        assertThat(result).isInstanceOf(Result.Success::class.java)
        val imported = (result as Result.Success).data
        assertThat(imported.failedSections).isEmpty()
        assertThat(imported.outcome).isEqualTo(BackupRestoreOutcome.WAITING_FOR_SYNC)
        assertThat(sectionCounts()).containsExactly(
            "FAVORITES", 3,
            "CUSTOM_GROUPS", 1,
            "PLAYBACK_HISTORY", 2
        )

        // The user adds the provider again and its catalog syncs with fresh local row ids.
        db.providerDao().insert(ProviderEntity(id = PROVIDER, name = "Family IPTV", type = ProviderType.XTREAM_CODES))
        val news = db.channelDao().insert(ChannelEntity(name = "News HD", streamId = 5001, providerId = PROVIDER))
        val cartoons = db.channelDao().insert(ChannelEntity(name = "Cartoons", streamId = 5002, providerId = PROVIDER))
        val film = db.movieDao().insert(MovieEntity(name = "Feature Film", streamId = 6001, providerId = PROVIDER))
        val drama = db.seriesDao().insert(SeriesEntity(name = "Drama", seriesId = 7001, providerId = PROVIDER))
        val pilot = db.episodeDao().insert(
            EpisodeEntity(
                title = "Pilot",
                episodeId = 9001,
                episodeNumber = 1,
                seasonNumber = 1,
                seriesId = drama,
                providerId = PROVIDER
            )
        )

        val summary = coordinator().applyForProvider(PROVIDER)

        assertThat(summary.failedCount).isEqualTo(0)
        assertThat(summary.unresolvedCount).isEqualTo(0)
        assertThat(summary.appliedCount).isEqualTo(6)
        assertThat(rows(
            "SELECT content_type, content_id, position, added_at, remote_content_id FROM favorites " +
                "WHERE provider_id = $PROVIDER AND group_id IS NULL ORDER BY position"
        )).containsExactly(
            listOf("LIVE", "$news", "0", "1730000000000", "5001"),
            listOf("MOVIE", "$film", "1", "1730000001000", "6001"),
            listOf("SERIES", "$drama", "2", "1730000002000", "7001")
        ).inOrder()
        assertThat(rows(
            "SELECT g.name, g.identity_key, f.content_type, f.content_id FROM virtual_groups g " +
                "JOIN favorites f ON f.group_id = g.id WHERE g.provider_id = $PROVIDER"
        )).containsExactly(
            listOf("Kids", "group-6f1c2a9e0b7d4c3a8e5f1a2b3c4d5e6f", "LIVE", "$cartoons")
        )
        assertThat(rows(
            "SELECT content_type, content_id, resume_position_ms, total_duration_ms, watch_count, " +
                "watched_status, series_id, remote_content_id FROM playback_history " +
                "WHERE provider_id = $PROVIDER ORDER BY last_watched_at"
        )).containsExactly(
            listOf("MOVIE", "$film", "1200000", "5400000", "2", "IN_PROGRESS", null, "6001"),
            listOf("SERIES_EPISODE", "$pilot", "600000", "2700000", "1", "IN_PROGRESS", "$drama", "9001")
        ).inOrder()
    }

    @Test
    fun `1_2_6 backup restores its preferences including the parental PIN`() = runBlocking<Unit> {
        val preferences = stubbedPreferences()

        val result = manager(preferences).importConfig(
            "content://backup-1-2-6-preferences",
            BackupImportPlan(
                importPreferences = true,
                importProviders = false,
                importSavedLibrary = false,
                importPlaybackHistory = false,
                importMultiViewPresets = false,
                importRecordingSchedules = false
            )
        )

        assertThat(result).isInstanceOf(Result.Success::class.java)
        assertThat((result as Result.Success).data.failedSections).isEmpty()
        verify(preferences).setParentalControlLevel(1)
        verify(preferences).restoreParentalPinBackup(
            ParentalPinBackupData(hash = "c2FtcGxlLWhhc2gtZml4dHVyZQ==", saltBase64 = "c2FtcGxlLXNhbHQ=")
        )
        verify(preferences).setAppLanguage("fr")
        verify(preferences).setVodFeaturedMode(series = false, mode = "RANDOM")
        verify(preferences).setVodFeaturedMode(series = true, mode = "UP_NEXT")
        verify(preferences).setPlayerMuted(false)
        verify(preferences).setPreferredAudioLanguage("fr")
        verify(preferences).setAutoPlayNextEpisode(true)
        verify(preferences).setGuideDensity("compact")
        verify(preferences).setGuideFavoritesOnly(true)
    }

    @Test
    fun `queued Stalker favorites apply once the portal with a lettered MAC is added`() = runBlocking<Unit> {
        val mac = "00:1A:79:AB:CD:EF"
        val portal = LegacyProvider(
            id = PROVIDER,
            name = "Portal",
            type = ProviderType.STALKER_PORTAL,
            serverUrl = "http://portal.example.test/stalker_portal/c",
            stalkerMacAddress = mac
        )
        val portalSnapshots = object : ProviderSnapshotRepository {
            override suspend fun getSnapshot(providerId: Long) =
                portal.takeIf { providerId == PROVIDER }?.toProviderSnapshot()

            override suspend fun compareAndSetStalkerLearning(
                providerId: Long,
                learning: com.streamvault.domain.model.StalkerPortalLearning
            ): Boolean = false

            override suspend fun updateCatalogLayout(
                providerId: Long,
                layout: com.streamvault.domain.model.CatalogLayout,
                detectionVersion: Int
            ) = Unit
        }
        // Same wire shape as the 1.2.6 exporter: the reference carries the MAC as stored (uppercase).
        val payload = """
            {"version":19,"portableFavorites":[{"content":{"provider":{"serverUrl":"${portal.serverUrl}",
            "username":"","stalkerMacAddress":"$mac","providerType":"STALKER_PORTAL"},"contentType":"LIVE",
            "remoteContentId":"5001","name":"News HD"},"position":0,"addedAt":1730000000000}]}
        """.trimIndent().replace("\n", "").toByteArray()

        val result = manager(stubbedPreferences(), payload, portalSnapshots).importConfig(
            "content://stalker-1-2-6",
            BackupImportPlan(
                importPreferences = false,
                importProviders = false,
                importSavedLibrary = true,
                importPlaybackHistory = false,
                importMultiViewPresets = false,
                importRecordingSchedules = false
            )
        )
        assertThat(result).isInstanceOf(Result.Success::class.java)

        db.providerDao().insert(ProviderEntity(id = PROVIDER, name = "Portal", type = ProviderType.STALKER_PORTAL))
        val news = db.channelDao().insert(ChannelEntity(name = "News HD", streamId = 5001, providerId = PROVIDER))

        val summary = coordinator(portalSnapshots).applyForProvider(PROVIDER)

        assertThat(summary.appliedCount).isEqualTo(1)
        assertThat(rows("SELECT content_id FROM favorites WHERE provider_id = $PROVIDER"))
            .containsExactly(listOf("$news"))
    }

    private fun stubbedPreferences(): PreferencesRepository = mock<PreferencesRepository>().also { preferences ->
        whenever(preferences.defaultCategoryId).thenReturn(flowOf(null))
        whenever(preferences.hideStremioAddons).thenReturn(flowOf(false))
        whenever(preferences.tvHomeRecommendations).thenReturn(flowOf(false))
    }

    private fun manager(
        preferences: PreferencesRepository,
        payload: ByteArray = fixture,
        snapshotRepository: ProviderSnapshotRepository = snapshots
    ): BackupManagerImpl {
        val context: Context = mock()
        val resolver: ContentResolver = mock()
        whenever(context.contentResolver).thenReturn(resolver)
        whenever(resolver.openInputStream(anyOrNull())).thenAnswer { ByteArrayInputStream(payload) }
        val recordingManager: RecordingManager = mock()
        whenever(recordingManager.observeRecordingItems()).thenReturn(flowOf(emptyList()))
        whenever(recordingManager.observeStorageState()).thenReturn(flowOf(RecordingStorageState()))
        return BackupManagerImpl(
            context = context,
            preferencesRepository = preferences,
            credentialCrypto = mock(),
            providerDao = db.providerDao(),
            favoriteDao = db.favoriteDao(),
            virtualGroupDao = db.virtualGroupDao(),
            playbackHistoryDao = db.playbackHistoryDao(),
            movieDao = db.movieDao(),
            episodeDao = db.episodeDao(),
            categoryRepository = mock(),
            recordingScheduleDao = db.recordingScheduleDao(),
            recordingManager = recordingManager,
            transactionRunner = object : DatabaseTransactionRunner {
                override suspend fun <T> inTransaction(block: suspend () -> T): T = block()
            },
            gson = gson,
            providerSnapshotRepository = snapshotRepository,
            backupRestoreLedgerDao = db.backupRestoreLedgerDao(),
            channelDao = db.channelDao(),
            seriesDao = db.seriesDao()
        )
    }

    private fun coordinator(
        snapshotRepository: ProviderSnapshotRepository = snapshots
    ) = PendingBackupRestoreCoordinator(
        ledgerDao = db.backupRestoreLedgerDao(),
        providerDao = db.providerDao(),
        favoriteDao = db.favoriteDao(),
        virtualGroupDao = db.virtualGroupDao(),
        playbackHistoryDao = db.playbackHistoryDao(),
        channelDao = db.channelDao(),
        movieDao = db.movieDao(),
        seriesDao = db.seriesDao(),
        episodeDao = db.episodeDao(),
        searchHistoryDao = db.searchHistoryDao(),
        channelPreferenceDao = db.channelPreferenceDao(),
        channelEpgMappingDao = db.channelEpgMappingDao(),
        epgSourceDao = db.epgSourceDao(),
        preferencesRepository = mock(),
        providerSnapshotRepository = snapshotRepository,
        recordingManager = mock(),
        gson = gson,
        categoryDao = db.categoryDao()
    )

    private fun sectionCounts(): Map<String, Int> = buildMap {
        db.openHelper.readableDatabase.query(
            "SELECT section, COUNT(*) FROM backup_restore_items GROUP BY section"
        ).use { cursor ->
            while (cursor.moveToNext()) put(cursor.getString(0), cursor.getInt(1))
        }
    }

    private fun rows(sql: String): List<List<String?>> = buildList {
        db.openHelper.readableDatabase.query(sql).use { cursor ->
            while (cursor.moveToNext()) {
                add((0 until cursor.columnCount).map { index -> if (cursor.isNull(index)) null else cursor.getString(index) })
            }
        }
    }

    private companion object {
        const val PROVIDER = 1L
    }
}
