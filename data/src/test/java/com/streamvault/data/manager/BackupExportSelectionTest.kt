package com.streamvault.data.manager

import android.content.Context
import androidx.room.Room
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import com.google.gson.Gson
import com.google.gson.JsonParser
import com.streamvault.data.local.DatabaseTransactionRunner
import com.streamvault.data.local.StreamVaultDatabase
import com.streamvault.data.local.entity.ChannelEntity
import com.streamvault.data.local.entity.ChannelPreferenceEntity
import com.streamvault.data.local.entity.EpisodeEntity
import com.streamvault.data.local.entity.FavoriteEntity
import com.streamvault.data.local.entity.MovieEntity
import com.streamvault.data.local.entity.PlaybackHistoryEntity
import com.streamvault.data.local.entity.ProviderEntity
import com.streamvault.data.local.entity.SeriesEntity
import com.streamvault.data.local.entity.StremioAddonEntity
import com.streamvault.data.local.entity.StremioPlaybackHistoryEntity
import com.streamvault.data.preferences.PreferencesRepository
import com.streamvault.data.provider.toProviderSnapshot
import com.streamvault.domain.manager.BackupExportPlan
import com.streamvault.domain.manager.RecordingManager
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.LegacyProvider
import com.streamvault.domain.model.ProviderContentSection
import com.streamvault.domain.model.ProviderType
import com.streamvault.domain.model.RecordingStorageState
import com.streamvault.domain.model.Result
import com.streamvault.domain.repository.ProviderSnapshotRepository
import com.streamvault.domain.usecase.ImportBackup
import com.streamvault.domain.usecase.InspectBackupCommand
import com.streamvault.domain.usecase.InspectBackupResult
import java.io.File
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

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class BackupExportSelectionTest {
    private lateinit var database: StreamVaultDatabase
    private lateinit var preferences: PreferencesRepository
    private lateinit var manager: BackupManagerImpl
    private lateinit var recordings: RecordingManager
    private lateinit var output: File
    private lateinit var providerSnapshots: ProviderSnapshotRepository

    private fun plan(mask: Int) = BackupExportPlan(mask and 1 != 0, mask and 2 != 0, mask and 4 != 0,
        mask and 8 != 0, mask and 16 != 0, mask and 32 != 0, mask and 64 != 0)

    @Before
    fun setUp() = runBlocking {
        val context: Context = RuntimeEnvironment.getApplication()
        database = Room.inMemoryDatabaseBuilder(context, StreamVaultDatabase::class.java).allowMainThreadQueries().build()
        preferences = PreferencesRepository(context, database.channelPreferenceDao(), database.playbackQualityPreferenceDao(),
            database.searchHistoryDao(), mock())
        recordings = mock()
        whenever(recordings.observeRecordingItems()).thenReturn(flowOf(emptyList()))
        whenever(recordings.observeStorageState()).thenReturn(flowOf(RecordingStorageState()))
        val provider = LegacyProvider(id = 18, name = "Source", type = ProviderType.XTREAM_CODES,
            serverUrl = "https://example.com", username = "user", password = "provider-secret")
        val snapshots: ProviderSnapshotRepository = mock()
        providerSnapshots = snapshots
        whenever(snapshots.getSnapshot(18)).thenReturn(provider.toProviderSnapshot())
        database.providerDao().insert(ProviderEntity(id = 18, name = provider.name, type = provider.type))
        database.channelDao().insert(ChannelEntity(id = 900, streamId = 42, providerId = 18, name = "News",
            streamUrl = "https://example.com/news"))
        database.favoriteDao().insert(FavoriteEntity(providerId = 18, contentId = 900, contentType = ContentType.LIVE))
        database.playbackHistoryDao().insertOrUpdate(PlaybackHistoryEntity(providerId = 18, contentId = 900,
            contentType = ContentType.LIVE, title = "News", streamUrl = "https://example.com/news", resumePositionMs = 1234))
        database.stremioAddonDao().insert(StremioAddonEntity(installUrl = "https://addon.example/addon-secret/manifest.json",
            manifestId = "test", name = "Add-on", version = "1.0.0", manifestJson = "{}", enabled = true,
            sortOrder = 0, catalogSettingsJson = "{}", createdAt = 1, updatedAt = 1))
        database.stremioPlaybackHistoryDao().upsert(StremioPlaybackHistoryEntity(
            contentKey = "movie:tt123", mediaType = "movie", exactVideoId = "tt123", parentSeriesId = null,
            title = "Movie", posterUrl = null, resumePositionMs = 2000, totalDurationMs = 9000, isWatched = false,
            lastWatchedAt = 1, catalogOriginKey = "test", streamOriginKeyHint = null
        ))
        preferences.setLastActiveProviderId(18)
        preferences.setChannelHidden(18, 900, true)
        preferences.setMultiViewPreset(0, listOf(900))
        manager = BackupManagerImpl(
            context, preferences, mock(), database.providerDao(), database.favoriteDao(), database.virtualGroupDao(),
            database.playbackHistoryDao(), database.movieDao(), database.episodeDao(),
            mock<com.streamvault.domain.repository.CategoryRepository>().also {
                whenever(it.getCategories(18)).thenReturn(flowOf(emptyList()))
            }, database.recordingScheduleDao(), recordings,
            object : DatabaseTransactionRunner {
                override suspend fun <T> inTransaction(block: suspend () -> T): T = block()
            }, Gson(), providerSnapshotRepository = snapshots, channelDao = database.channelDao(), seriesDao = database.seriesDao(),
            channelPreferenceDao = database.channelPreferenceDao(), stremioAddonDao = database.stremioAddonDao(),
            stremioPlaybackHistoryDao = database.stremioPlaybackHistoryDao()
        )
        output = File.createTempFile("selective-export-", ".json", context.cacheDir)
        Unit
    }

    @After
    fun tearDown() { database.close(); output.delete() }

    @Test
    fun `protected content export holds exactly the protected rows and their parent series identity`() = runBlocking {
        database.channelDao().insert(ChannelEntity(id = 901, streamId = 43, providerId = 18, name = "Locked channel",
            streamUrl = "https://example.com/locked", isUserProtected = true))
        database.movieDao().insert(MovieEntity(id = 1, streamId = 51, providerId = 18, name = "Locked movie",
            isUserProtected = true))
        database.movieDao().insert(MovieEntity(id = 2, streamId = 52, providerId = 18, name = "Open movie"))
        database.seriesDao().insert(SeriesEntity(id = 1, seriesId = 61, providerId = 18, name = "Open series"))
        database.seriesDao().insert(SeriesEntity(id = 2, seriesId = 62, providerId = 18, name = "Locked series",
            isUserProtected = true))
        database.episodeDao().insert(EpisodeEntity(id = 1, episodeId = 71, providerId = 18, seriesId = 1,
            title = "Locked episode", episodeNumber = 1, seasonNumber = 1, isUserProtected = true))
        database.episodeDao().insert(EpisodeEntity(id = 2, episodeId = 72, providerId = 18, seriesId = 1,
            title = "Open episode", episodeNumber = 2, seasonNumber = 1))

        val result = manager.exportConfig(output.toURI().toString(), plan(127))

        assertThat(result).isInstanceOf(Result.Success::class.java)
        val exported = JsonParser.parseString(output.readText()).asJsonObject["portableProtectedContent"].asJsonArray
        assertThat(exported.map { it.asJsonObject["content"].asJsonObject["name"].asString })
            .containsExactly("Locked channel", "Locked movie", "Locked series", "Locked episode").inOrder()
    }

    @Test
    fun `a protected episode without its series is skipped instead of failing the export`() = runBlocking {
        database.openHelper.writableDatabase.execSQL("PRAGMA foreign_keys = OFF")
        database.episodeDao().insert(EpisodeEntity(id = 1, episodeId = 71, providerId = 18, seriesId = 999,
            title = "Lone episode", episodeNumber = 1, seasonNumber = 1, isUserProtected = true))

        val result = manager.exportConfig(output.toURI().toString(), plan(127))

        assertThat(result).isInstanceOf(Result.Success::class.java)
        assertThat(output.readText()).doesNotContain("Lone episode")
    }

    @Test
    fun `all 127 nonempty selections omit unselected fields and inspect with matching import choices`() = runBlocking {
        for (mask in 1..127) {
            val selection = plan(mask)
            val result = manager.exportConfig(output.toURI().toString(), selection)
            assertWithMessage("selection mask=%s", mask).that(result).isInstanceOf(Result.Success::class.java)
            val json = JsonParser.parseString(output.readText()).asJsonObject
            val fields = mapOf(
                "preferences" to selection.exportPreferences,
                "portableProviderPreferences" to selection.exportPreferences,
                "providerSnapshots" to selection.exportProviders,
                "providerCredentials" to selection.exportProviders,
                "portableFavorites" to selection.exportSavedLibrary,
                "portableCustomGroups" to selection.exportSavedLibrary,
                "portableProtectedContent" to selection.exportSavedLibrary,
                "portableHiddenContent" to selection.exportSavedLibrary,
                "portableManualEpgMappings" to selection.exportSavedLibrary,
                "portablePlaybackHistory" to selection.exportPlaybackHistory,
                "stremioPlaybackHistory" to selection.exportPlaybackHistory,
                "portableMultiViewPresetsV14" to selection.exportMultiViewPresets,
                "scheduledRecordings" to selection.exportRecordingSchedules,
                "recordingStorage" to selection.exportRecordingSchedules,
                "stremioAddons" to selection.exportStremioAddons
            )
            fields.forEach { (field, selected) ->
                assertWithMessage("selection mask=%s field=%s", mask, field).that(json.has(field) && !json[field].isJsonNull).isEqualTo(selected)
            }
            assertThat(output.readText().contains("provider-secret")).isEqualTo(selection.exportProviders)
            assertThat(output.readText().contains("addon-secret")).isEqualTo(selection.exportStremioAddons)
            if (selection.exportPreferences) {
                assertThat(json["preferences"].asJsonObject.has("hiddenChannels_18")).isFalse()
                assertThat(json["portableProviderPreferences"].asJsonObject["hiddenChannels"].asJsonArray.size())
                    .isEqualTo(if (selection.exportSavedLibrary) 1 else 0)
            }
            val inspected = ImportBackup(manager).inspect(InspectBackupCommand(output.toURI().toString()))
            assertWithMessage("inspect mask=%s", mask).that(inspected).isInstanceOf(InspectBackupResult.Success::class.java)
            val success = inspected as InspectBackupResult.Success
            assertWithMessage("availability mask=%s", mask).that(success.preview.availableSections).isEqualTo(selection)
            assertThat(success.defaultPlan.importProviders).isEqualTo(selection.exportProviders)
            assertThat(success.defaultPlan.importSavedLibrary).isEqualTo(selection.exportSavedLibrary)
            assertThat(success.defaultPlan.importStremioAddons).isEqualTo(selection.exportStremioAddons)
        }
    }

    @Test
    fun `provider export carries disabled content sections and omits them when everything is on`() = runBlocking {
        val provider = LegacyProvider(id = 18, name = "Source", type = ProviderType.XTREAM_CODES,
            serverUrl = "https://example.com", username = "user", password = "provider-secret",
            disabledContentSections = setOf(ProviderContentSection.LIVE, ProviderContentSection.SERIES))
        whenever(providerSnapshots.getSnapshot(18)).thenReturn(provider.toProviderSnapshot())

        assertThat(manager.exportConfig(output.toURI().toString(), plan(2))).isInstanceOf(Result.Success::class.java)
        val exported = JsonParser.parseString(output.readText()).asJsonObject["providerSnapshots"].asJsonArray
            .single().asJsonObject["xtreamConfig"].asJsonObject["disabledContentSections"].asJsonArray
            .map { it.asString }
        assertThat(exported).containsExactly("LIVE", "SERIES")

        whenever(providerSnapshots.getSnapshot(18))
            .thenReturn(provider.copy(disabledContentSections = emptySet()).toProviderSnapshot())
        assertThat(manager.exportConfig(output.toURI().toString(), plan(2))).isInstanceOf(Result.Success::class.java)
        val everythingOn = JsonParser.parseString(output.readText()).asJsonObject["providerSnapshots"].asJsonArray
            .single().asJsonObject["xtreamConfig"].asJsonObject
        assertThat(everythingOn.has("disabledContentSections")).isFalse()
    }

    @Test
    fun `unselected corrupt preferences and split screen do not prevent providers only export`() = runBlocking {
        preferences.setGuideDefaultCategoryId(9999)
        preferences.setMultiViewPreset(0, listOf(9999))
        val selection = plan(2)
        assertThat(manager.exportConfig(output.toURI().toString(), selection)).isInstanceOf(Result.Success::class.java)
        // The provider's categories are not loaded here, so the Guide default may still be valid: keep its id.
        assertThat(manager.exportConfig(output.toURI().toString(), plan(1))).isInstanceOf(Result.Success::class.java)
        val guideDefault = JsonParser.parseString(output.readText()).asJsonObject["portableProviderPreferences"]
            .asJsonObject["guideDefaultCategory"].asJsonObject
        assertThat(guideDefault["remoteCategoryId"].asLong).isEqualTo(9999)
        // A split-screen preset slot whose channel left the catalog is skipped, not fatal.
        assertThat(manager.exportConfig(output.toURI().toString(), plan(16))).isInstanceOf(Result.Success::class.java)
        val presets = JsonParser.parseString(output.readText()).asJsonObject["portableMultiViewPresetsV14"].toString()
        assertThat(presets).doesNotContain("9999")
    }

    @Test
    fun `orphaned favorites and history are skipped instead of failing the export`() = runBlocking {
        // Catalog rows 901, 902 and 903 do not exist: the provider dropped these items.
        database.favoriteDao().insert(FavoriteEntity(providerId = 18, contentId = 901, contentType = ContentType.LIVE))
        database.favoriteDao().insert(FavoriteEntity(providerId = 18, contentId = 902, contentType = ContentType.MOVIE))
        database.playbackHistoryDao().insertOrUpdate(PlaybackHistoryEntity(providerId = 18, contentId = 901,
            contentType = ContentType.LIVE, title = "Gone", streamUrl = "https://example.com/gone"))
        database.playbackHistoryDao().insertOrUpdate(PlaybackHistoryEntity(providerId = 18, contentId = 903,
            contentType = ContentType.MOVIE, title = "Gone movie", streamUrl = "https://example.com/gone-movie"))
        preferences.setMultiViewPreset(1, listOf(900, 901))

        val result = manager.exportConfig(output.toURI().toString(), BackupExportPlan())

        assertThat(result).isInstanceOf(Result.Success::class.java)
        val json = JsonParser.parseString(output.readText()).asJsonObject
        assertThat(json["portableFavorites"].asJsonArray.size()).isEqualTo(1)
        assertThat(json["portablePlaybackHistory"].asJsonArray.size()).isEqualTo(1)
        assertThat(json["portableFavorites"].toString()).contains("\"42\"")
        assertThat(json["portablePlaybackHistory"].toString()).contains("\"42\"")
    }

    @Test
    fun `leftover settings of a deleted provider group and channel do not block export`() = runBlocking {
        database.providerDao().insert(ProviderEntity(id = 19, name = "Deleted", type = ProviderType.XTREAM_CODES))
        preferences.setLastActiveProviderId(19)
        preferences.setPromotedLiveGroupIds(setOf(24))
        preferences.setEpgTimeShiftMinutes(19, 60)
        preferences.setEpgTimeShiftMinutes(18, 30)
        preferences.setPreferredLiveVariant(19, "news", 900)
        preferences.setPreferredVodVariant(18, "movie", 901)
        // Channel 900 still exists and is hidden in setUp; 902 left the catalog.
        preferences.setChannelHidden(18, 902, true)
        database.providerDao().delete(19)

        val result = manager.exportConfig(output.toURI().toString(), BackupExportPlan())

        assertThat(result).isInstanceOf(Result.Success::class.java)
        val portable = requireNotNull(
            Gson().fromJson(output.readText(), com.streamvault.domain.manager.BackupData::class.java)
                .portableProviderPreferences
        )
        // Listed leftovers would make a later restore report itself as partial.
        assertThat(portable.unresolvedReferences).isEmpty()
        assertThat(portable.activeProvider).isNull()
        assertThat(portable.promotedLiveGroups).isEmpty()
        assertThat(portable.liveVariantSelections).isEmpty()
        assertThat(portable.vodVariantSelections).isEmpty()
        // Valid settings of the remaining provider are still exported.
        assertThat(portable.hiddenChannels.map { it.streamId }).containsExactly(42L)
        assertThat(portable.epgTimeShifts.map { it.minutes }).containsExactly(30)
        Unit
    }

    @Test
    fun `favorites and history whose item left the catalog export from their stored key`() = runBlocking {
        database.channelDao().insert(ChannelEntity(id = 905, streamId = 77, providerId = 18, name = "Sports",
            streamUrl = "https://example.com/sports"))
        database.favoriteDao().insert(FavoriteEntity(providerId = 18, contentId = 905, contentType = ContentType.LIVE,
            position = 1))
        database.playbackHistoryDao().insertOrUpdate(PlaybackHistoryEntity(providerId = 18, contentId = 905,
            contentType = ContentType.LIVE, title = "Sports", streamUrl = "https://example.com/sports", lastWatchedAt = 5))
        // The provider drops the item; the user rows keep the key captured on insert.
        database.channelDao().deleteById(905)

        val result = manager.exportConfig(output.toURI().toString(), BackupExportPlan())

        assertThat(result).isInstanceOf(Result.Success::class.java)
        val json = JsonParser.parseString(output.readText()).asJsonObject
        val favorites = json["portableFavorites"].asJsonArray.map { it.asJsonObject["content"].asJsonObject }
        assertThat(favorites.map { it["remoteContentId"].asString }).containsExactly("42", "77")
        val orphanFavorite = favorites.single { it["remoteContentId"].asString == "77" }
        assertThat(orphanFavorite["name"].asString).isEqualTo("Sports")
        assertThat(orphanFavorite["urlFallback"].asString).isEqualTo("https://example.com/sports")
        val history = json["portablePlaybackHistory"].asJsonArray.map { it.asJsonObject["content"].asJsonObject }
        assertThat(history.map { it["remoteContentId"].asString }).containsExactly("42", "77")
        Unit
    }

    @Test
    fun `channel preferences whose channel left the catalog export from their stored key`() = runBlocking {
        val prefs = database.channelPreferenceDao()
        prefs.upsert(ChannelPreferenceEntity(providerId = 18, channelId = 900, audioVideoOffsetMs = 120))
        database.channelDao().insert(ChannelEntity(id = 906, streamId = 88, providerId = 18, name = "Movies HD",
            streamUrl = "https://example.com/movies"))
        prefs.upsert(ChannelPreferenceEntity(providerId = 18, channelId = 906, aspectRatio = "16:9"))
        // The provider drops the channel; since v95 the preference survives with its stored key.
        database.channelDao().deleteById(906)
        // An orphan that never had a key (pre-v95 leftover) is skipped, not fatal.
        prefs.upsert(ChannelPreferenceEntity(providerId = 18, channelId = 907, aspectRatio = "4:3"))
        assertThat(prefs.getAllSync().single { it.channelId == 906L }.remoteContentId).isEqualTo("88")

        val result = manager.exportConfig(output.toURI().toString(), BackupExportPlan())

        assertThat(result).isInstanceOf(Result.Success::class.java)
        val json = JsonParser.parseString(output.readText()).asJsonObject
        val contentPreferences = json["portableContentPreferences"].asJsonArray.map { it.asJsonObject }
        assertThat(contentPreferences.map { it["content"].asJsonObject["remoteContentId"].asString })
            .containsExactly("42", "88")
        val orphan = contentPreferences.single { it["content"].asJsonObject["remoteContentId"].asString == "88" }
        assertThat(orphan["content"].asJsonObject["name"].asString).isEqualTo("Movies HD")
        assertThat(orphan["aspectRatio"].asString).isEqualTo("16:9")
        // The all-or-nothing provider-preference list only carries channels that still exist.
        assertThat(json["portableProviderPreferences"].toString()).doesNotContain("Movies HD")
        Unit
    }

    @Test
    fun `stremio only export does not require a valid provider snapshot`() = runBlocking {
        database.providerDao().insert(ProviderEntity(id = 99, name = "Incomplete", type = ProviderType.XTREAM_CODES))
        assertThat(manager.exportConfig(output.toURI().toString(), plan(64))).isInstanceOf(Result.Success::class.java)
        assertThat(manager.exportConfig(output.toURI().toString(), plan(2))).isInstanceOf(Result.Error::class.java)
    }

    @Test
    fun `long hidden lists and a large add-on manifest export a backup that can be read back`() = runBlocking {
        val hiddenIds = (10_001L..12_000L).toSet()
        preferences.setHiddenChannelIds(18, hiddenIds)
        preferences.setHiddenCategoryIds(18, ContentType.LIVE, hiddenIds)
        val manifest = "{\"description\":\"" + "a".repeat(20_000) + "\"}"
        database.stremioAddonDao().insert(StremioAddonEntity(installUrl = "https://addon.example/big/manifest.json",
            manifestId = "big", name = "Big", version = "1.0.0", manifestJson = manifest, enabled = true,
            sortOrder = 1, catalogSettingsJson = "{}", createdAt = 1, updatedAt = 1))

        val result = manager.exportConfig(output.toURI().toString(), BackupExportPlan())

        assertThat(result).isInstanceOf(Result.Success::class.java)
        assertThat(manager.inspectBackup(output.toURI().toString())).isInstanceOf(Result.Success::class.java)
        val keys = JsonParser.parseString(output.readText()).asJsonObject["preferences"].asJsonObject.keySet()
        assertThat(keys.filter { it.startsWith("hidden") }).isEmpty()
    }

    @Test
    fun `a backup the importer would reject is reported as failed and not kept`() = runBlocking {
        // JSON writes this character as six, so it fits a database row but not the importer's limit.
        database.stremioAddonDao().insert(StremioAddonEntity(installUrl = "https://addon.example/huge/manifest.json",
            manifestId = "huge", name = "Huge", version = "1.0.0", manifestJson = "\u0001".repeat(900_000),
            enabled = true, sortOrder = 1, catalogSettingsJson = "{}", createdAt = 1, updatedAt = 1))

        val result = manager.exportConfig(output.toURI().toString(), plan(64))

        assertThat((result as Result.Error).message).contains("string longer than")
        assertThat(output.exists()).isFalse()
    }

    @Test
    fun `an older backup with strings over 8192 characters can be inspected`() = runBlocking {
        val hidden = (1..3_000).joinToString(",")
        output.writeText("""{"version":9,"preferences":{"hiddenChannels_18":"$hidden"}}""")

        assertThat(manager.inspectBackup(output.toURI().toString())).isInstanceOf(Result.Success::class.java)
        Unit
    }

    @Test
    fun `empty export selection is rejected before creating a backup`() = runBlocking {
        output.delete()
        var rejected = false
        try { manager.exportConfig(output.toURI().toString(), plan(0)) } catch (_: IllegalArgumentException) { rejected = true }
        assertThat(rejected).isTrue()
        assertThat(output.exists()).isFalse()
    }

    @Test
    fun `unchecked recording schedules also leave recording storage settings unchanged on import`() = runBlocking {
        output.writeText(Gson().toJson(com.streamvault.domain.manager.BackupData(
            recordingStorage = com.streamvault.domain.manager.RecordingStorageBackup("{title}", retentionDays = 30)
        )))
        val result = manager.importConfig(output.toURI().toString(), com.streamvault.domain.manager.BackupImportPlan(
            importPreferences = false, importProviders = false, importSavedLibrary = false, importPlaybackHistory = false,
            importMultiViewPresets = false, importRecordingSchedules = false, importStremioAddons = false
        ))
        assertThat(result).isInstanceOf(Result.Success::class.java)
        org.mockito.kotlin.verify(recordings, org.mockito.kotlin.never()).updateStorageConfig(org.mockito.kotlin.any())
        Unit
    }
}
