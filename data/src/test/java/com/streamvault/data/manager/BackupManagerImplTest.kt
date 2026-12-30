package com.streamvault.data.manager

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import com.google.gson.Gson
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import com.streamvault.data.local.DatabaseTransactionRunner
import com.streamvault.data.local.dao.EpisodeDao
import com.streamvault.data.local.dao.EpgSourceDao
import com.streamvault.data.local.dao.FavoriteDao
import com.streamvault.data.local.dao.MovieDao
import com.streamvault.data.local.dao.PlaybackHistoryDao
import com.streamvault.data.local.dao.ProviderDao
import com.streamvault.data.local.dao.ProviderSnapshotDao
import com.streamvault.data.local.dao.BackupRestoreCheckpointDao
import com.streamvault.data.local.dao.BackupRestoreLedgerDao
import com.streamvault.data.local.dao.ChannelDao
import com.streamvault.data.local.dao.CategoryDao
import com.streamvault.data.local.dao.RecordingScheduleDao
import com.streamvault.data.local.dao.SeriesDao
import com.streamvault.data.local.dao.VirtualGroupDao
import com.streamvault.data.local.entity.ProviderEntity
import com.streamvault.data.local.entity.ProviderConfigEntity
import com.streamvault.data.provider.ProviderConfigurationCodec
import com.streamvault.data.local.entity.EpgSourceEntity
import com.streamvault.data.local.entity.BackupRestoreCheckpointEntity
import com.streamvault.data.local.entity.ChannelEntity
import com.streamvault.data.local.entity.CategoryEntity
import com.streamvault.data.local.entity.EpisodeEntity
import com.streamvault.data.local.entity.MovieEntity
import com.streamvault.data.local.entity.RecordingScheduleEntity
import com.streamvault.data.local.entity.SeriesEntity
import com.streamvault.data.local.entity.VirtualGroupEntity
import com.streamvault.data.mapper.toEntity
import com.streamvault.data.mapper.toDomain
import com.streamvault.data.provider.toProviderSnapshot
import com.streamvault.data.preferences.PreferencesRepository
import com.streamvault.data.security.CredentialCrypto
import com.streamvault.domain.manager.BackupImportIssue
import com.streamvault.domain.manager.findBackupImportIssue
import com.streamvault.domain.manager.BackupData
import com.streamvault.domain.manager.ActiveLiveSourceBackup
import com.streamvault.domain.manager.BackupConflictStrategy
import com.streamvault.domain.manager.BackupImportPlan
import com.streamvault.domain.manager.BackupRestoreOutcome
import com.streamvault.domain.manager.BackupProviderReference
import com.streamvault.domain.manager.PortableCategoryReference
import com.streamvault.domain.manager.PortableCategorySortReference
import com.streamvault.domain.manager.PortableLiveChannelOrderBackup
import com.streamvault.domain.manager.PortableLiveChannelIdentity
import com.streamvault.domain.manager.PortableCombinedLiveChannelOrderBackup
import com.streamvault.domain.manager.PortableCombinedCategoryOrderBackup
import com.streamvault.domain.manager.PortableChannelReference
import com.streamvault.domain.manager.PortableContentReference
import com.streamvault.domain.manager.PortableFavoriteBackup
import com.streamvault.domain.manager.PortableCustomGroupBackup
import com.streamvault.domain.manager.PortablePlaybackHistoryBackup
import com.streamvault.domain.manager.PortableProtectedContentBackup
import com.streamvault.domain.manager.PortableSearchHistoryBackup
import com.streamvault.domain.manager.PortableEpgTimeShiftReference
import com.streamvault.domain.manager.PortableProviderPreferencesBackup
import com.streamvault.domain.manager.PortableVariantSelectionReference
import com.streamvault.domain.manager.PortableVirtualGroupReference
import com.streamvault.domain.manager.ProtectedCategoryBackup
import com.streamvault.domain.manager.CombinedM3uProfileBackup
import com.streamvault.domain.manager.CombinedM3uProfileMemberBackup
import com.streamvault.domain.manager.ProviderCredentials
import com.streamvault.domain.manager.ProviderEpgAssignmentBackup
import com.streamvault.domain.manager.ManualEpgMappingBackup
import com.streamvault.domain.manager.M3uClassificationOverrideBackup
import com.streamvault.domain.manager.M3uClassificationRuleBackup
import com.streamvault.domain.manager.ProgramReminderBackup
import com.streamvault.domain.manager.RecordingStorageBackup
import com.streamvault.domain.manager.RecordingManager
import com.streamvault.domain.manager.RecordingScheduleImportDisposition
import com.streamvault.domain.manager.ScheduledRecordingBackup
import com.streamvault.domain.model.AppHomeDashboardShelf
import com.streamvault.domain.model.AppTopLevelDestination
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.Category
import com.streamvault.domain.model.LiveChannelOrder
import com.streamvault.domain.model.LiveChannelOrderMode
import com.streamvault.domain.model.LiveCategoryOrder
import com.streamvault.domain.model.DecoderMode
import com.streamvault.domain.model.Favorite
import com.streamvault.domain.model.EpgSource
import com.streamvault.domain.model.PlaybackHistory
import com.streamvault.domain.model.LegacyProvider as Provider
import com.streamvault.domain.model.ProviderStatus
import com.streamvault.domain.model.ProviderType
import com.streamvault.domain.model.RecordingItem
import com.streamvault.domain.model.RecordingRecurrence
import com.streamvault.domain.model.RecordingStatus
import com.streamvault.domain.model.RecordingStorageState
import com.streamvault.domain.model.Result
import com.streamvault.domain.model.StalkerTransportMode
import com.streamvault.domain.model.StalkerConfig
import com.streamvault.domain.model.XtreamConfig
import com.streamvault.domain.model.ProviderContentPolicy
import com.streamvault.domain.model.ProviderContentSection
import com.streamvault.domain.repository.ProviderSnapshotRepository
import com.streamvault.domain.model.XmltvTimezonePolicy
import com.streamvault.domain.repository.CategoryRepository
import com.streamvault.domain.repository.LiveChannelOrderRepository
import com.streamvault.domain.repository.LiveChannelOrderSaveResult
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.security.MessageDigest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlin.system.measureTimeMillis
import org.junit.Assert.assertThrows
import org.junit.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.argumentCaptor
import org.mockito.kotlin.argThat
import org.mockito.kotlin.doAnswer
import org.mockito.kotlin.doThrow
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.times
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever

class BackupManagerImplTest {

    @Test
    fun `importConfig restores movie and series featured modes independently`() = runBlocking {
        val context: Context = mock()
        val resolver: ContentResolver = mock()
        val preferences: PreferencesRepository = mock()
        val providerDao: ProviderDao = mock()
        whenever(context.contentResolver).thenReturn(resolver)
        whenever(providerDao.getAllSync()).thenReturn(emptyList())
        val backup = BackupData(preferences = mapOf(
            "movieFeaturedMode" to "RANDOM",
            "seriesFeaturedMode" to "UP_NEXT"
        ))
        whenever(resolver.openInputStream(Uri.parse("content://featured-modes"))).thenReturn(
            ByteArrayInputStream(Gson().toJson(backup).toByteArray())
        )

        val result = backupManagerForValidation(
            context = context,
            preferencesRepository = preferences,
            providerDao = providerDao
        ).importConfig("content://featured-modes", preferencesOnlyPlan())

        assertThat(result).isInstanceOf(Result.Success::class.java)
        verify(preferences).setVodFeaturedMode(series = false, mode = "RANDOM")
        verify(preferences).setVodFeaturedMode(series = true, mode = "UP_NEXT")
    }

    @Test
    fun `importConfig restores text size and sports exclusions`() = runBlocking {
        val context: Context = mock()
        val resolver: ContentResolver = mock()
        val preferences: PreferencesRepository = mock()
        val providerDao: ProviderDao = mock()
        whenever(context.contentResolver).thenReturn(resolver)
        whenever(providerDao.getAllSync()).thenReturn(emptyList())
        val backup = BackupData(preferences = mapOf(
            "appTextSize" to "CUSTOM:1.25",
            "sportsExcludedSports" to """["Cricket","Golf"]""",
            "sportsExcludedLeagues" to """["Premier League"]"""
        ))
        whenever(resolver.openInputStream(Uri.parse("content://text-size-sports"))).thenReturn(
            ByteArrayInputStream(Gson().toJson(backup).toByteArray())
        )

        val result = backupManagerForValidation(
            context = context,
            preferencesRepository = preferences,
            providerDao = providerDao
        ).importConfig("content://text-size-sports", preferencesOnlyPlan())

        assertThat(result).isInstanceOf(Result.Success::class.java)
        verify(preferences).setAppTextSize(
            com.streamvault.domain.model.AppTextSize(
                com.streamvault.domain.model.AppTextSizeMode.CUSTOM,
                1.25f
            )
        )
        verify(preferences).replaceSportsExclusions(setOf("Cricket", "Golf"), setOf("Premier League"))
    }

    @Test
    fun `importConfig keeps sports exclusions when the backup value is malformed`() = runBlocking {
        val context: Context = mock()
        val resolver: ContentResolver = mock()
        val preferences: PreferencesRepository = mock()
        val providerDao: ProviderDao = mock()
        whenever(context.contentResolver).thenReturn(resolver)
        whenever(providerDao.getAllSync()).thenReturn(emptyList())
        whenever(preferences.getExcludedSports()).thenReturn(flowOf(setOf("Rugby")))
        whenever(preferences.getExcludedSportsLeagues()).thenReturn(flowOf(setOf("NBA")))
        val backup = BackupData(preferences = mapOf(
            "sportsExcludedSports" to "not json",
            "sportsExcludedLeagues" to """["NHL"]"""
        ))
        whenever(resolver.openInputStream(Uri.parse("content://sports-malformed"))).thenReturn(
            ByteArrayInputStream(Gson().toJson(backup).toByteArray())
        )

        val result = backupManagerForValidation(
            context = context,
            preferencesRepository = preferences,
            providerDao = providerDao
        ).importConfig("content://sports-malformed", preferencesOnlyPlan())

        assertThat(result).isInstanceOf(Result.Success::class.java)
        verify(preferences).replaceSportsExclusions(setOf("Rugby"), setOf("NHL"))
    }

    @Test
    fun `failed preference import rollback returns unset preferences to unset and restores set ones`() = runBlocking {
        val context: Context = mock()
        val resolver: ContentResolver = mock()
        val preferences: PreferencesRepository = mock()
        val providerDao: ProviderDao = mock()
        val checkpointDao: BackupRestoreCheckpointDao = mock()
        whenever(context.contentResolver).thenReturn(resolver)
        whenever(providerDao.getAllSync()).thenReturn(emptyList())
        // Pre-import snapshot: movie featured mode and guide density were unset, series was set.
        val snapshot = mapOf(
            "movieFeaturedMode" to "",
            "guideDensity" to "",
            "seriesFeaturedMode" to "UP_NEXT"
        )
        whenever(checkpointDao.get(any())).thenReturn(
            BackupRestoreCheckpointEntity(
                restoreKey = "rollback",
                state = "RUNNING",
                preferenceSnapshotJson = Gson().toJson(snapshot),
                createdAt = 1L,
                updatedAt = 1L
            )
        )
        val backup = BackupData(preferences = mapOf(
            "movieFeaturedMode" to "RANDOM",
            "seriesFeaturedMode" to "POPULAR",
            "guideDensity" to "compact",
            "guideFavoritesOnly" to "true"
        ))
        whenever(resolver.openInputStream(Uri.parse("content://featured-rollback"))).thenReturn(
            ByteArrayInputStream(Gson().toJson(backup).toByteArray())
        )
        // Fails after the featured modes and guide density were already written.
        doThrow(IllegalStateException("DataStore unavailable"))
            .whenever(preferences).setGuideFavoritesOnly(true)

        val result = backupManagerForValidation(
            context = context,
            preferencesRepository = preferences,
            providerDao = providerDao,
            checkpointDao = checkpointDao
        ).importConfig("content://featured-rollback", preferencesOnlyPlan())

        assertThat(result).isInstanceOf(Result.Success::class.java)
        val import = (result as Result.Success).data
        assertThat(import.outcome).isEqualTo(BackupRestoreOutcome.PARTIAL)
        assertThat(com.streamvault.domain.manager.BackupSections.english(import.failedSections.single())).contains("previous settings restored")
        val order = org.mockito.kotlin.inOrder(preferences)
        order.verify(preferences).setVodFeaturedMode(series = false, mode = "RANDOM")
        order.verify(preferences).clearVodFeaturedMode(series = false)
        val densityOrder = org.mockito.kotlin.inOrder(preferences)
        densityOrder.verify(preferences).setGuideDensity("compact")
        densityOrder.verify(preferences).clearGuideDensity()
        val seriesOrder = org.mockito.kotlin.inOrder(preferences)
        seriesOrder.verify(preferences).setVodFeaturedMode(series = true, mode = "POPULAR")
        seriesOrder.verify(preferences).setVodFeaturedMode(series = true, mode = "UP_NEXT")
        verify(preferences, never()).clearVodFeaturedMode(series = true)
    }

    @Test
    fun `importConfig keeps parental PIN and audio language when an older backup lacks those keys`() = runBlocking {
        val context: Context = mock()
        val resolver: ContentResolver = mock()
        val preferences: PreferencesRepository = mock()
        val providerDao: ProviderDao = mock()
        whenever(context.contentResolver).thenReturn(resolver)
        whenever(providerDao.getAllSync()).thenReturn(emptyList())
        val backup = BackupData(preferences = mapOf("parentalControlLevel" to "2"))
        whenever(resolver.openInputStream(Uri.parse("content://older-prefs"))).thenReturn(
            ByteArrayInputStream(Gson().toJson(backup).toByteArray())
        )

        val result = backupManagerForValidation(
            context = context,
            preferencesRepository = preferences,
            providerDao = providerDao
        ).importConfig("content://older-prefs", preferencesOnlyPlan())

        assertThat(result).isInstanceOf(Result.Success::class.java)
        verify(preferences).setParentalControlLevel(2)
        verify(preferences, never()).restoreParentalPinBackup(anyOrNull())
        verify(preferences, never()).setPreferredAudioLanguage(anyOrNull())
    }

    @Test
    fun `importConfig clears the parental PIN when the backup records that none was set`() = runBlocking {
        val context: Context = mock()
        val resolver: ContentResolver = mock()
        val preferences: PreferencesRepository = mock()
        val providerDao: ProviderDao = mock()
        whenever(context.contentResolver).thenReturn(resolver)
        whenever(providerDao.getAllSync()).thenReturn(emptyList())
        val backup = BackupData(preferences = mapOf(
            "parentalPinHash" to "",
            "parentalPinSalt" to "",
            "preferredAudioLanguage" to "de"
        ))
        whenever(resolver.openInputStream(Uri.parse("content://current-prefs"))).thenReturn(
            ByteArrayInputStream(Gson().toJson(backup).toByteArray())
        )

        val result = backupManagerForValidation(
            context = context,
            preferencesRepository = preferences,
            providerDao = providerDao
        ).importConfig("content://current-prefs", preferencesOnlyPlan())

        assertThat(result).isInstanceOf(Result.Success::class.java)
        verify(preferences).restoreParentalPinBackup(null)
        verify(preferences).setPreferredAudioLanguage("de")
    }

    @Test
    fun `v14 import durably queues catalog state that is unavailable before sync`() = runBlocking {
        val context: Context = mock()
        val resolver: ContentResolver = mock()
        val ledgerDao: BackupRestoreLedgerDao = mock()
        val providerDao: ProviderDao = mock()
        val provider = BackupProviderReference(
            serverUrl = "https://example.com/",
            username = "user",
            providerType = ProviderType.XTREAM_CODES
        )
        val content = PortableContentReference(
            provider = provider,
            contentType = ContentType.LIVE,
            remoteContentId = "42",
            name = "News"
        )
        val backup = BackupData(
            version = 14,
            portableFavorites = listOf(PortableFavoriteBackup(content, position = 3))
        )
        whenever(context.contentResolver).thenReturn(resolver)
        whenever(resolver.openInputStream(anyOrNull())).thenReturn(
            ByteArrayInputStream(Gson().toJson(backup).toByteArray())
        )
        whenever(providerDao.getAllSync()).thenReturn(emptyList())

        val result = backupManagerForValidation(
            context = context,
            providerDao = providerDao,
            restoreLedgerDao = ledgerDao
        ).importConfig(
            "content://v14-pending",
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
        assertThat(result).isInstanceOf(Result.Success::class.java)
        val imported = (result as Result.Success).data
        assertThat(imported.outcome).isEqualTo(BackupRestoreOutcome.WAITING_FOR_SYNC)
        assertThat(imported.restoreJobId).isNotEmpty()
        assertThat(imported.pendingCount).isEqualTo(1)
        assertThat(imported.affectedProviders).containsExactly(provider)
        verify(ledgerDao).insertLedger(
            argThat { backupVersion == 14 && id == imported.restoreJobId },
            argThat { items ->
                items.single().section == "FAVORITES" &&
                    items.single().stableReferenceKey.contains("LIVE:42") &&
                    items.single().payloadJson.contains("\"position\":3")
            }
        )
    }

    @Test
    fun `replace restore of a version 13 file only queues scopes the file lists`() = runBlocking {
        val context: Context = mock()
        val resolver: ContentResolver = mock()
        val ledgerDao: BackupRestoreLedgerDao = mock()
        val providerDao: ProviderDao = mock()
        val provider = BackupProviderReference(
            serverUrl = "https://example.com/",
            username = "user",
            providerType = ProviderType.XTREAM_CODES
        )
        val otherProvider = provider.copy(username = "other")
        val backup = BackupData(
            version = 13,
            portableProviderPreferences = com.streamvault.domain.manager.PortableProviderPreferencesBackup(
                providers = listOf(provider, otherProvider)
            ),
            portableFavorites = listOf(
                PortableFavoriteBackup(
                    PortableContentReference(provider, ContentType.LIVE, remoteContentId = "42", name = "News")
                )
            )
        )
        whenever(context.contentResolver).thenReturn(resolver)
        whenever(resolver.openInputStream(anyOrNull())).thenAnswer {
            ByteArrayInputStream(Gson().toJson(backup).toByteArray())
        }
        whenever(providerDao.getAllSync()).thenReturn(emptyList())

        val result = backupManagerForValidation(
            context = context,
            providerDao = providerDao,
            restoreLedgerDao = ledgerDao
        ).importConfig(
            "content://v13-replace",
            BackupImportPlan(
                importPreferences = false,
                importProviders = false,
                importSavedLibrary = true,
                importPlaybackHistory = true,
                importMultiViewPresets = true,
                importRecordingSchedules = false,
                conflictStrategy = BackupConflictStrategy.REPLACE_EXISTING
            )
        )

        assertThat(result).isInstanceOf(Result.Success::class.java)
        verify(ledgerDao).insertLedger(
            any(),
            argThat { items ->
                val markers = items.filter { it.section == "REPLACE_SCOPE" }
                markers.size == 1 && markers.single().stableReferenceKey.endsWith("|scope:FAVORITES:LIVE")
            }
        )
    }

    @Test
    fun `replace restore of a version 13 file keeps its empty groups in a queued scope`() = runBlocking {
        val context: Context = mock()
        val resolver: ContentResolver = mock()
        val ledgerDao: BackupRestoreLedgerDao = mock()
        val providerDao: ProviderDao = mock()
        val backup = BackupData(
            version = 13,
            providers = listOf(
                Provider(id = 5L, name = "Old", type = ProviderType.XTREAM_CODES,
                    serverUrl = "https://example.com", username = "user")
            ),
            virtualGroups = listOf(
                com.streamvault.domain.model.VirtualGroup(
                    id = 1L, providerId = 5L, name = "Empty", contentType = ContentType.LIVE)
            ),
            favorites = listOf(
                Favorite(providerId = 5L, contentId = 9L, contentType = ContentType.LIVE, remoteContentId = "42")
            )
        )
        whenever(context.contentResolver).thenReturn(resolver)
        whenever(resolver.openInputStream(anyOrNull())).thenAnswer {
            ByteArrayInputStream(Gson().toJson(backup).toByteArray())
        }
        whenever(providerDao.getAllSync()).thenReturn(emptyList())

        val result = backupManagerForValidation(
            context = context,
            providerDao = providerDao,
            restoreLedgerDao = ledgerDao
        ).importConfig(
            "content://v13-empty-group",
            BackupImportPlan(
                importPreferences = false,
                importProviders = false,
                importSavedLibrary = true,
                importPlaybackHistory = false,
                importMultiViewPresets = false,
                importRecordingSchedules = false,
                conflictStrategy = BackupConflictStrategy.REPLACE_EXISTING
            )
        )

        assertThat(result).isInstanceOf(Result.Success::class.java)
        verify(ledgerDao).insertLedger(
            any(),
            argThat { items -> items.any { it.section == "CUSTOM_GROUPS" && it.payloadJson.contains("Empty") } }
        )
    }

    @Test
    fun `v14 import with Providers unticked never writes provider rows`() = runBlocking {
        val context: Context = mock()
        val resolver: ContentResolver = mock()
        val providerDao: ProviderDao = mock()
        val payload = """
            {
              "version":18,
              "providerSnapshots":[
                {
                  "provider":{"id":1,"name":"News IPTV","type":"XTREAM_CODES","isActive":true,"status":"UNKNOWN","lastSyncedAt":0,"createdAt":1700000000000},
                  "xtreamConfig":{"serverUrl":"https://example.com","username":"user","password":"pass","httpUserAgent":"","httpHeaders":"","epgSyncMode":"BACKGROUND","guideSourcePolicy":"AUTO","channelLogoSourcePolicy":"SUPPLIER_PREFERRED","fastSyncEnabled":true,"liveSyncMode":"AUTO","schemaVersion":1,"preferredLiveStreamFormat":null}
                }
              ],
              "providerCredentials":[
                {"a":"https://example.com","b":"user","c":"pass","d":"XTREAM_CODES"}
              ],
              "portableFavorites":[
                {"a":{"a":{"a":"https://example.com","b":"user","c":null,"d":"XTREAM_CODES"},"b":"LIVE","c":"42","f":"News"},"b":3,"c":1700000000000}
              ]
            }
        """.trimIndent()
        whenever(context.contentResolver).thenReturn(resolver)
        whenever(resolver.openInputStream(anyOrNull())).thenAnswer { ByteArrayInputStream(payload.toByteArray()) }
        whenever(providerDao.getAllSync()).thenReturn(emptyList())

        val result = backupManagerForValidation(
            context = context,
            providerDao = providerDao,
            restoreLedgerDao = mock()
        ).importConfig(
            "content://v14-no-providers",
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
        val imported = (result as Result.Success).data
        assertThat(imported.importedSections).doesNotContain("Providers")
        assertThat(imported.skippedSections).contains("Providers")
        verify(providerDao, never()).insert(any())
        verify(providerDao, never()).update(any())
        verify(providerDao, never()).setActive(any())
    }

    @Test
    fun `v14 ledger keys keep colliding episode ids and same-named groups apart`() = runBlocking {
        val context: Context = mock()
        val resolver: ContentResolver = mock()
        val ledgerDao: BackupRestoreLedgerDao = mock()
        val providerDao: ProviderDao = mock()
        val provider = BackupProviderReference(
            serverUrl = "https://example.com/",
            username = "user",
            providerType = ProviderType.XTREAM_CODES
        )
        fun episode(parent: String) = PortableContentReference(
            provider = provider,
            contentType = ContentType.SERIES_EPISODE,
            remoteContentId = "1",
            parentRemoteContentId = parent,
            name = "S01E01"
        )
        val backup = BackupData(
            version = 14,
            portableFavorites = listOf(
                PortableFavoriteBackup(episode("100")),
                PortableFavoriteBackup(episode("200"))
            ),
            portableCustomGroups = listOf(
                PortableCustomGroupBackup(provider, ContentType.LIVE, "Kids", identityKey = "group-a"),
                PortableCustomGroupBackup(provider, ContentType.LIVE, "kids", identityKey = "group-b")
            )
        )
        whenever(context.contentResolver).thenReturn(resolver)
        whenever(resolver.openInputStream(anyOrNull())).thenReturn(
            ByteArrayInputStream(Gson().toJson(backup).toByteArray())
        )
        whenever(providerDao.getAllSync()).thenReturn(emptyList())

        val result = backupManagerForValidation(
            context = context,
            providerDao = providerDao,
            restoreLedgerDao = ledgerDao
        ).importConfig(
            "content://v14-collisions",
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
        verify(ledgerDao).insertLedger(
            any(),
            argThat { items ->
                val favoriteKeys = items.filter { it.section == "FAVORITES" }.map { it.stableReferenceKey }
                val groupKeys = items.filter { it.section == "CUSTOM_GROUPS" }.map { it.stableReferenceKey }
                favoriteKeys.size == 2 && favoriteKeys.toSet().size == 2 &&
                    groupKeys.size == 2 && groupKeys.toSet().size == 2
            }
        )
    }

    private suspend fun importV14FavoriteWithPriorAttempt(
        checkpointState: String,
        ledgerJobStatus: String?
    ): Pair<BackupRestoreLedgerDao, Result<com.streamvault.domain.manager.BackupImportResult>> {
        val context: Context = mock()
        val resolver: ContentResolver = mock()
        val ledgerDao: BackupRestoreLedgerDao = mock()
        val checkpointDao: BackupRestoreCheckpointDao = mock()
        val providerDao: ProviderDao = mock()
        val provider = BackupProviderReference(
            serverUrl = "https://example.com/",
            username = "user",
            providerType = ProviderType.XTREAM_CODES
        )
        val backup = BackupData(
            version = 14,
            portableFavorites = listOf(
                PortableFavoriteBackup(PortableContentReference(provider, ContentType.LIVE, "42", name = "News"))
            )
        )
        whenever(context.contentResolver).thenReturn(resolver)
        whenever(resolver.openInputStream(anyOrNull())).thenReturn(
            ByteArrayInputStream(Gson().toJson(backup).toByteArray())
        )
        whenever(providerDao.getAllSync()).thenReturn(emptyList())
        whenever(checkpointDao.get(any())).thenReturn(
            BackupRestoreCheckpointEntity(
                restoreKey = "previous",
                roomComplete = true,
                preferencesComplete = true,
                presetsComplete = true,
                schedulesComplete = true,
                state = checkpointState,
                createdAt = 1L,
                updatedAt = 1L
            )
        )
        ledgerJobStatus?.let { status ->
            whenever(ledgerDao.getJob(any())).thenReturn(
                com.streamvault.data.local.entity.BackupRestoreJobEntity(
                    id = "previous", restoreKey = "previous", backupVersion = 14,
                    conflictStrategy = "KEEP_EXISTING", status = status, createdAt = 1L, updatedAt = 1L
                )
            )
        }
        val result = backupManagerForValidation(
            context = context,
            providerDao = providerDao,
            checkpointDao = checkpointDao,
            restoreLedgerDao = ledgerDao
        ).importConfig(
            "content://v14-replay",
            BackupImportPlan(
                importPreferences = false,
                importProviders = false,
                importSavedLibrary = true,
                importPlaybackHistory = false,
                importMultiViewPresets = false,
                importRecordingSchedules = false
            )
        )
        return ledgerDao to result
    }

    @Test
    fun `re-importing a completed v14 restore starts a new ledger attempt so items are applied again`() = runBlocking {
        val (ledgerDao, result) = importV14FavoriteWithPriorAttempt(checkpointState = "COMPLETE", ledgerJobStatus = null)

        assertThat(result).isInstanceOf(Result.Success::class.java)
        val jobId = requireNotNull((result as Result.Success).data.restoreJobId)
        val order = org.mockito.kotlin.inOrder(ledgerDao)
        order.verify(ledgerDao).resetJobForNewAttempt(eq(jobId), any())
        order.verify(ledgerDao).insertLedger(
            argThat { id == jobId },
            argThat { items -> items.single().section == "FAVORITES" && items.single().status == "PENDING" }
        )
        Unit
    }

    @Test
    fun `re-importing a restore whose deferred items all finished starts a new ledger attempt`() = runBlocking {
        val (ledgerDao, result) = importV14FavoriteWithPriorAttempt(
            checkpointState = "WAITING_FOR_SYNC",
            ledgerJobStatus = "COMPLETE"
        )

        assertThat(result).isInstanceOf(Result.Success::class.java)
        verify(ledgerDao).resetJobForNewAttempt(any(), any())
        Unit
    }

    @Test
    fun `re-importing a restore that is still waiting for sync starts a new ledger attempt`() = runBlocking {
        val (ledgerDao, result) = importV14FavoriteWithPriorAttempt(
            checkpointState = "WAITING_FOR_SYNC",
            ledgerJobStatus = "WAITING_FOR_SYNC"
        )

        assertThat(result).isInstanceOf(Result.Success::class.java)
        verify(ledgerDao).resetJobForNewAttempt(any(), any())
        Unit
    }

    @Test
    fun `v14 parser preserves portable content state without local database ids`() = runBlocking {
        val context: Context = mock()
        val contentResolver: ContentResolver = mock()
        val provider = BackupProviderReference(
            serverUrl = "https://example.com/",
            username = "user",
            providerType = ProviderType.XTREAM_CODES
        )
        val channel = PortableContentReference(
            provider = provider,
            contentType = ContentType.LIVE,
            remoteContentId = "42",
            remoteCategoryId = "7",
            name = "News",
            urlFallback = "https://example.com/live/user/pass/42.ts"
        )
        val episode = PortableContentReference(
            provider = provider,
            contentType = ContentType.SERIES_EPISODE,
            remoteContentId = "episode-9",
            parentRemoteContentId = "series-3",
            name = "Pilot"
        )
        val backup = BackupData(
            version = 14,
            portableFavorites = listOf(PortableFavoriteBackup(channel, position = 2)),
            portableCustomGroups = listOf(
                PortableCustomGroupBackup(
                    provider = provider,
                    contentType = ContentType.LIVE,
                    name = "Family",
                    icon = "★",
                    position = 1,
                    members = listOf(PortableFavoriteBackup(channel, position = 0))
                )
            ),
            portablePlaybackHistory = listOf(
                PortablePlaybackHistoryBackup(
                    content = episode,
                    resumePositionMs = 12_000,
                    totalDurationMs = 60_000,
                    lastWatchedAt = 1234,
                    watchCount = 2,
                    watchedStatus = "IN_PROGRESS"
                )
            ),
            portableProtectedContent = listOf(PortableProtectedContentBackup(channel)),
            portableSearchHistory = listOf(
                PortableSearchHistoryBackup(
                    query = "news",
                    contentScope = "LIVE",
                    provider = provider,
                    usedAt = 5678,
                    useCount = 3
                )
            )
        )
        whenever(context.contentResolver).thenReturn(contentResolver)
        whenever(contentResolver.openInputStream(anyOrNull())).thenReturn(
            ByteArrayInputStream(Gson().toJson(backup).toByteArray())
        )

        val manager = backupManagerForValidation(context)
        val readMethod = BackupManagerImpl::class.java
            .getDeclaredMethod("readBackupData", String::class.java)
            .apply { isAccessible = true }
        val parsed = readMethod.invoke(manager, "content://v14-portable-state")
        val dataField = parsed!!::class.java.getDeclaredField("data").apply { isAccessible = true }
        val parsedData = dataField.get(parsed) as BackupData

        assertThat(parsedData.version).isEqualTo(14)
        assertThat(parsedData.portableFavorites?.single()?.content).isEqualTo(channel)
        assertThat(parsedData.portableCustomGroups?.single()?.members?.single()?.position).isEqualTo(0)
        assertThat(parsedData.portablePlaybackHistory?.single()?.content?.parentRemoteContentId)
            .isEqualTo("series-3")
        assertThat(parsedData.portableProtectedContent?.single()?.content?.remoteContentId).isEqualTo("42")
        assertThat(parsedData.portableSearchHistory?.single()?.useCount).isEqualTo(3)
    }

    @Test
    fun `protected category saved under a legacy multi-group M3U title locks the primary group`() = runBlocking {
        val context: Context = mock()
        val contentResolver: ContentResolver = mock()
        val providerDao: ProviderDao = mock()
        val categoryRepository: CategoryRepository = mock()
        val categoryDao: CategoryDao = mock()
        val gson = Gson()
        val targetProvider = Provider(
            id = 7L,
            name = "Playlist",
            type = ProviderType.M3U,
            serverUrl = "https://example.com",
            username = ""
        )
        val backup = BackupData(
            protectedCategories = listOf(
                ProtectedCategoryBackup(
                    providerServerUrl = targetProvider.serverUrl,
                    providerUsername = "",
                    categoryId = 99L,
                    categoryName = "Adult;HD",
                    type = ContentType.LIVE,
                    providerType = ProviderType.M3U
                )
            )
        )
        whenever(context.contentResolver).thenReturn(contentResolver)
        whenever(contentResolver.openInputStream(Uri.parse("content://protected-legacy-group"))).thenReturn(
            ByteArrayInputStream(gson.toJson(backup).toByteArray())
        )
        whenever(providerDao.getAllSync()).thenReturn(listOf(targetProvider.toEntity()))
        whenever(categoryRepository.getCategories(targetProvider.id)).thenReturn(
            flowOf(listOf(Category(id = 60L, name = "Adult", type = ContentType.LIVE)))
        )

        val result = backupManagerForValidation(
            context = context,
            providerDao = providerDao,
            categoryRepository = categoryRepository,
            categoryDao = categoryDao,
            storedProviders = listOf(targetProvider)
        ).importConfig(
            uriString = "content://protected-legacy-group",
            plan = BackupImportPlan(
                importPreferences = false,
                importProviders = false,
                importSavedLibrary = true,
                importPlaybackHistory = false,
                importMultiViewPresets = false,
                importRecordingSchedules = false
            )
        )

        assertThat(result).isInstanceOf(Result.Success::class.java)
        assertThat((result as Result.Success).data.unresolvedReferences).isEmpty()
        verify(categoryDao, never()).insertAll(any())
        verify(categoryRepository).setCategoryProtection(
            providerId = targetProvider.id,
            categoryId = 60L,
            type = ContentType.LIVE,
            isProtected = true
        )
        Unit
    }

    @Test
    fun `replace restore keeps locks while the parental pin is unverified`() = runBlocking {
        replaceProtectedCategories(parentalVerified = false) { repository ->
            verify(repository, never()).setCategoryProtection(7L, 61L, ContentType.LIVE, false)
        }
    }

    @Test
    fun `replace restore removes locks once the parental pin is verified`() = runBlocking {
        replaceProtectedCategories(parentalVerified = true) { repository ->
            verify(repository).setCategoryProtection(7L, 61L, ContentType.LIVE, false)
        }
    }

    private suspend fun replaceProtectedCategories(
        parentalVerified: Boolean,
        check: suspend (CategoryRepository) -> Unit
    ) {
        val context: Context = mock()
        val contentResolver: ContentResolver = mock()
        val providerDao: ProviderDao = mock()
        val categoryRepository: CategoryRepository = mock()
        val preferences: PreferencesRepository = mock()
        val provider = Provider(id = 7L, name = "Playlist", type = ProviderType.M3U, serverUrl = "https://example.com", username = "")
        val backup = BackupData(
            protectedCategories = listOf(
                ProtectedCategoryBackup(
                    providerServerUrl = provider.serverUrl,
                    providerUsername = "",
                    categoryId = 60L,
                    categoryName = "Adult",
                    type = ContentType.LIVE,
                    providerType = ProviderType.M3U
                )
            )
        )
        whenever(context.contentResolver).thenReturn(contentResolver)
        whenever(contentResolver.openInputStream(Uri.parse("content://replace-locks"))).thenReturn(
            ByteArrayInputStream(Gson().toJson(backup).toByteArray())
        )
        whenever(providerDao.getAllSync()).thenReturn(listOf(provider.toEntity()))
        whenever(preferences.hasParentalPinNow()).thenReturn(true)
        whenever(categoryRepository.getCategories(provider.id)).thenReturn(
            flowOf(
                listOf(
                    Category(id = 60L, name = "Adult", type = ContentType.LIVE),
                    Category(id = 61L, name = "Locked here", type = ContentType.LIVE, isUserProtected = true)
                )
            )
        )

        val result = backupManagerForValidation(
            context = context,
            preferencesRepository = preferences,
            providerDao = providerDao,
            categoryRepository = categoryRepository,
            storedProviders = listOf(provider)
        ).importConfig(
            uriString = "content://replace-locks",
            plan = BackupImportPlan(
                importPreferences = false,
                importProviders = false,
                importSavedLibrary = true,
                importPlaybackHistory = false,
                importMultiViewPresets = false,
                importRecordingSchedules = false,
                conflictStrategy = BackupConflictStrategy.REPLACE_EXISTING,
                parentalVerified = parentalVerified
            )
        )

        assertThat(result).isInstanceOf(Result.Success::class.java)
        check(categoryRepository)
    }

    @Test
    fun `import creates protected category placeholder when provider catalog was deleted`() = runBlocking {
        val context: Context = mock()
        val contentResolver: ContentResolver = mock()
        val providerDao: ProviderDao = mock()
        val categoryRepository: CategoryRepository = mock()
        val categoryDao: CategoryDao = mock()
        val gson = Gson()
        val backupProvider = Provider(
            id = 100L,
            name = "Provider",
            type = ProviderType.XTREAM_CODES,
            serverUrl = "https://example.com",
            username = "user",
            password = "pass"
        )
        val targetProvider = backupProvider.copy(id = 7L)
        val backup = BackupData(
            protectedCategories = listOf(
                ProtectedCategoryBackup(
                    providerServerUrl = backupProvider.serverUrl,
                    providerUsername = backupProvider.username,
                    categoryId = 42L,
                    categoryName = "Locked Sports",
                    type = ContentType.LIVE,
                    providerType = ProviderType.XTREAM_CODES
                )
            )
        )
        whenever(context.contentResolver).thenReturn(contentResolver)
        whenever(contentResolver.openInputStream(Uri.parse("content://protected-placeholder"))).thenReturn(
            ByteArrayInputStream(gson.toJson(backup).toByteArray())
        )
        whenever(providerDao.getAllSync()).thenReturn(
            listOf(
                ProviderEntity(
                    id = targetProvider.id,
                    name = targetProvider.name,
                    type = targetProvider.type,
                    serverUrl = targetProvider.serverUrl,
                    username = targetProvider.username,
                    password = targetProvider.password
                )
            )
        )
        whenever(categoryRepository.getCategories(targetProvider.id)).thenReturn(flowOf(emptyList()))

        val manager = BackupManagerImpl(
            context = context,
            preferencesRepository = mock(),
            credentialCrypto = mock(),
            providerDao = providerDao,
            favoriteDao = mock(),
            virtualGroupDao = mock(),
            playbackHistoryDao = mock(),
            movieDao = mock(),
            episodeDao = mock(),
            categoryRepository = categoryRepository,
            recordingScheduleDao = mock(),
            recordingManager = mock(),
            transactionRunner = object : DatabaseTransactionRunner {
                override suspend fun <T> inTransaction(block: suspend () -> T): T = block()
            },
            gson = gson,
            channelDao = mock(),
            seriesDao = mock(),
            categoryDao = categoryDao,
            providerSnapshotRepository = snapshotRepositoryFor(targetProvider)
        )

        val result = manager.importConfig(
            uriString = "content://protected-placeholder",
            plan = BackupImportPlan(
                importPreferences = false,
                importProviders = false,
                importSavedLibrary = true,
                importPlaybackHistory = false,
                importMultiViewPresets = false,
                importRecordingSchedules = false
            )
        )

        assertThat(result).isInstanceOf(Result.Success::class.java)
        assertThat((result as Result.Success).data.unresolvedReferences).isEmpty()
        verify(categoryDao).insertAll(argThat { rows ->
            rows.single() == CategoryEntity(
                categoryId = 42L,
                name = "Locked Sports",
                type = ContentType.LIVE,
                providerId = targetProvider.id,
                isUserProtected = true
            )
        })
        verify(categoryRepository).setCategoryProtection(
            providerId = targetProvider.id,
            categoryId = 42L,
            type = ContentType.LIVE,
            isProtected = true
        )
        Unit
    }

    @Test
    fun `custom backup parser preserves newly portable user state sections`() = runBlocking {
        val context: Context = mock()
        val contentResolver: ContentResolver = mock()
        val provider = BackupProviderReference(
            serverUrl = "https://example.com",
            username = "user",
            providerType = ProviderType.M3U
        )
        val backup = BackupData(
            version = 13,
            recordingStorage = RecordingStorageBackup("{title}", retentionDays = 14, maxSimultaneousRecordings = 3),
            providerEpgAssignments = listOf(ProviderEpgAssignmentBackup(provider, "https://example.com/guide.xml")),
            manualEpgMappings = listOf(
                ManualEpgMappingBackup(
                    channel = PortableChannelReference(provider, 42L, "News", "https://example.com/news"),
                    sourceUrl = "https://example.com/guide.xml",
                    xmltvChannelId = "news.example"
                )
            ),
            m3uClassificationOverrides = listOf(
                M3uClassificationOverrideBackup(provider, "news-key", 42L, "LIVE")
            ),
            m3uClassificationRules = listOf(M3uClassificationRuleBackup(provider, "News", "LIVE")),
            programReminders = listOf(
                ProgramReminderBackup(provider, "42", "News", "Headlines", 4_102_444_800_000L)
            )
        )
        whenever(context.contentResolver).thenReturn(contentResolver)
        whenever(contentResolver.openInputStream(anyOrNull())).thenReturn(
            ByteArrayInputStream(Gson().toJson(backup).toByteArray())
        )

        val manager = backupManagerForValidation(context)
        val readMethod = BackupManagerImpl::class.java
            .getDeclaredMethod("readBackupData", String::class.java)
            .apply { isAccessible = true }
        val parsed = readMethod.invoke(manager, "content://portable-state")
        val dataField = parsed!!::class.java.getDeclaredField("data").apply { isAccessible = true }
        val parsedData = dataField.get(parsed) as BackupData

        assertThat(parsedData.recordingStorage?.retentionDays).isEqualTo(14)
        assertThat(parsedData.providerEpgAssignments?.single()?.sourceUrl)
            .isEqualTo("https://example.com/guide.xml")
        assertThat(parsedData.manualEpgMappings?.single()?.xmltvChannelId).isEqualTo("news.example")
        assertThat(parsedData.m3uClassificationOverrides?.single()?.sourceKey).isEqualTo("news-key")
        assertThat(parsedData.m3uClassificationRules?.single()?.groupKey).isEqualTo("News")
        assertThat(parsedData.programReminders?.single()?.programTitle).isEqualTo("Headlines")
    }

    @Test
    fun `inspectBackup accepts release-obfuscated portable favorites with EPG and hidden state`() = runBlocking {
        val context: Context = mock()
        val contentResolver: ContentResolver = mock()
        val providerDao: ProviderDao = mock()
        val playbackHistoryDao: PlaybackHistoryDao = mock()
        val recordingManager: RecordingManager = mock()
        val payload = """
            {
              "version":18,
              "providerSnapshots":[
                {
                  "provider":{"id":1,"name":"News IPTV","type":"XTREAM_CODES","isActive":true,"status":"UNKNOWN","lastSyncedAt":0,"createdAt":1700000000000},
                  "xtreamConfig":{"serverUrl":"https://example.com","username":"user","password":"pass","httpUserAgent":"","httpHeaders":"","epgSyncMode":"BACKGROUND","guideSourcePolicy":"AUTO","channelLogoSourcePolicy":"SUPPLIER_PREFERRED","fastSyncEnabled":true,"liveSyncMode":"AUTO","schemaVersion":1,"preferredLiveStreamFormat":null}
                }
              ],
              "providerCredentials":[
                {"a":"https://example.com","b":"user","c":"pass","d":"XTREAM_CODES"}
              ],
              "portableFavorites":[
                {"a":{"a":{"a":"https://example.com","b":"user","c":null,"d":"XTREAM_CODES"},"b":"LIVE","c":"42","f":"News"},"b":3,"c":1700000000000}
              ],
              "portableManualEpgMappings":[
                {"a":{"a":{"a":"https://example.com","b":"user","c":null,"d":"XTREAM_CODES"},"b":"LIVE","c":"42","f":"News"},"b":"https://example.com/guide-1.xml","c":"news.example","d":"EXTERNAL","e":"MANUAL","f":1.0}
              ],
              "portableHiddenContent":[
                {"a":{"a":{"a":"https://example.com","b":"user","c":null,"d":"XTREAM_CODES"},"b":"LIVE","c":"42","f":"News"}}
              ],
              "portableProviderPreferences":{
                "a":[{"a":"https://example.com","b":"user","c":null,"d":"XTREAM_CODES"}],
                "g":[{"a":{"a":"https://example.com","b":"user","c":null,"d":"XTREAM_CODES"},"b":42,"c":"News","d":"https://example.com/live/42","e":7}],
                "vodTrackPreferences":[{"a":{"a":{"a":"https://example.com","b":"user","c":null,"d":"XTREAM_CODES"},"b":"LIVE","c":"42","f":"News"},"b":{"a":{"a":"audio-track","b":"en","c":"English","d":false},"b":null}}]
              },
              "epgSources":[
                {"id":1,"name":"Guide 1","url":"https://example.com/guide-1.xml"},
                {"id":2,"name":"Guide 2","url":"https://example.com/guide-2.xml"},
                {"id":3,"name":"Guide 3","url":"https://example.com/guide-3.xml"}
              ],
              "providerEpgAssignments":[
                {"a":{"a":"https://example.com","b":"user","c":null,"d":"XTREAM_CODES"},"b":"https://example.com/guide-1.xml","c":0,"d":true}
              ],
              "scheduledRecordings":[
                {"a":"https://example.com","b":"user","c":null,"d":42,"e":"News","f":"https://example.com/live/42","g":1700000000000,"h":1700003600000,"i":null,"j":null,"k":0,"l":0,"m":null,"n":"NONE","o":null,"p":"XTREAM_CODES","q":{"a":{"a":"https://example.com","b":"user","c":null,"d":"XTREAM_CODES"},"b":"LIVE","c":"42","f":"News"}}
              ]
            }
        """.trimIndent()
        whenever(context.contentResolver).thenReturn(contentResolver)
        whenever(contentResolver.openInputStream(anyOrNull())).thenAnswer {
            ByteArrayInputStream(payload.toByteArray())
        }
        whenever(providerDao.getAllSync()).thenReturn(emptyList())
        whenever(playbackHistoryDao.getAllSync()).thenReturn(emptyList())
        whenever(recordingManager.observeRecordingItems()).thenReturn(flowOf(emptyList()))

        val manager = BackupManagerImpl(
            context = context,
            preferencesRepository = mock(),
            credentialCrypto = mock(),
            providerDao = providerDao,
            favoriteDao = mock(),
            virtualGroupDao = mock(),
            playbackHistoryDao = playbackHistoryDao,
            movieDao = mock(),
            episodeDao = mock(),
            categoryRepository = mock(),
            recordingScheduleDao = mock(),
            recordingManager = recordingManager,
            transactionRunner = object : DatabaseTransactionRunner {
                override suspend fun <T> inTransaction(block: suspend () -> T): T = block()
            },
            gson = Gson(),
            channelDao = mock(),
            seriesDao = mock()
        )

        val readMethod = BackupManagerImpl::class.java
            .getDeclaredMethod("readBackupData", String::class.java)
            .apply { isAccessible = true }
        val parsed = readMethod.invoke(manager, "content://release-obfuscated-portable-favorite")
        val dataField = parsed!!::class.java.getDeclaredField("data").apply { isAccessible = true }
        val parsedData = dataField.get(parsed) as BackupData
        assertThat(parsedData.portableManualEpgMappings?.single()?.content?.remoteContentId).isEqualTo("42")
        assertThat(parsedData.portableManualEpgMappings?.single()?.sourceUrl)
            .isEqualTo("https://example.com/guide-1.xml")
        assertThat(parsedData.portableHiddenContent?.single()?.content?.name).isEqualTo("News")
        assertThat(parsedData.portableProviderPreferences?.hiddenChannels?.single()?.remoteCategoryId).isEqualTo(7L)
        assertThat(parsedData.portableProviderPreferences?.vodTrackPreferences?.single()?.preferences?.audio?.trackId)
            .isEqualTo("audio-track")
        assertThat(parsedData.providerEpgAssignments?.single()?.sourceUrl)
            .isEqualTo("https://example.com/guide-1.xml")
        assertThat(parsedData.providerCredentials?.single()?.password).isEqualTo("pass")
        assertThat(parsedData.scheduledRecordings?.single()?.channel?.remoteContentId).isEqualTo("42")

        val result = manager.inspectBackup("content://release-obfuscated-portable-favorite")

        assertThat(result).isInstanceOf(Result.Success::class.java)
        val preview = (result as Result.Success).data
        assertThat(preview.favoriteCount).isEqualTo(1)
        assertThat(preview.providerCount).isEqualTo(1)
    }

    @Test
    fun `release obfuscated backup fields remain importable`() = runBlocking {
        val payload = """{"version":12,"portableProviderPreferences":{"a":[{"a":"https://example.com","b":"user"}],"e":false,"f":[],"g":[],"h":[],"i":[{"a":{"a":"https://example.com","b":"user"},"b":"News","c":"LIVE","d":50}],"j":true,"k":[{"a":{"a":"https://example.com","b":"user"},"b":"LIVE","c":"TITLE_ASC"}],"l":true,"m":[{"a":{"a":"https://example.com","b":"user"},"b":30}],"n":true,"o":[{"a":{"a":"https://example.com","b":"user"},"b":"news","c":400}],"p":true,"q":[{"a":{"a":"https://example.com","b":"user"},"b":"movie","c":401}],"r":true,"s":[],"t":[{"a":{"a":{"a":"https://example.com","b":"user"},"b":400,"c":"News","d":"https://example.com/news"},"b":"FIT","c":125}],"u":true}}"""
        val checksum = "sha256:" + MessageDigest.getInstance("SHA-256")
            .digest(payload.toByteArray())
            .joinToString(separator = "") { "%02x".format(it) }
        val json = """{"version":12,"checksum":"$checksum","portableProviderPreferences":{"a":[{"a":"https://example.com","b":"user"}],"e":false,"f":[],"g":[],"h":[],"i":[{"a":{"a":"https://example.com","b":"user"},"b":"News","c":"LIVE","d":50}],"j":true,"k":[{"a":{"a":"https://example.com","b":"user"},"b":"LIVE","c":"TITLE_ASC"}],"l":true,"m":[{"a":{"a":"https://example.com","b":"user"},"b":30}],"n":true,"o":[{"a":{"a":"https://example.com","b":"user"},"b":"news","c":400}],"p":true,"q":[{"a":{"a":"https://example.com","b":"user"},"b":"movie","c":401}],"r":true,"s":[],"t":[{"a":{"a":{"a":"https://example.com","b":"user"},"b":400,"c":"News","d":"https://example.com/news"},"b":"FIT","c":125}],"u":true}}"""
        val context: Context = mock()
        val contentResolver: ContentResolver = mock()
        val uriString = "content://obfuscated-backup"
        whenever(context.contentResolver).thenReturn(contentResolver)
        whenever(contentResolver.openInputStream(anyOrNull())).thenReturn(ByteArrayInputStream(json.toByteArray()))

        val manager = backupManagerForValidation(context)
        val readMethod = BackupManagerImpl::class.java
            .getDeclaredMethod("readBackupData", String::class.java)
            .apply { isAccessible = true }
        val parsed = readMethod.invoke(manager, uriString)
        val dataField = parsed!!::class.java.getDeclaredField("data").apply { isAccessible = true }
        val data = dataField.get(parsed) as BackupData

        assertThat(data.portableProviderPreferences?.providers?.single()?.serverUrl)
            .isEqualTo("https://example.com")
        assertThat(data.portableProviderPreferences?.providers?.single()?.username)
            .isEqualTo("user")
        assertThat(data.portableProviderPreferences?.pinnedCategories?.single()?.name)
            .isEqualTo("News")
        assertThat(data.portableProviderPreferences?.categorySortModes?.single()?.mode)
            .isEqualTo("TITLE_ASC")
        assertThat(data.portableProviderPreferences?.epgTimeShifts?.single()?.minutes)
            .isEqualTo(30)
        assertThat(data.portableProviderPreferences?.liveVariantSelections?.single()?.rawItemId)
            .isEqualTo(400L)
        assertThat(data.portableProviderPreferences?.vodVariantSelections?.single()?.rawItemId)
            .isEqualTo(401L)
        assertThat(data.portableProviderPreferences?.channelPreferences?.single()?.aspectRatio)
            .isEqualTo("FIT")
        assertThat(data.portableProviderPreferences?.channelPreferences?.single()?.audioVideoOffsetMs)
            .isEqualTo(125)

        val verifyMethod = BackupManagerImpl::class.java
            .getDeclaredMethod("verifyChecksum", parsed::class.java)
            .apply { isAccessible = true }
        assertThat(verifyMethod.invoke(manager, parsed) as Boolean).isTrue()
    }

    @Test
    fun `importConfig preserves explicit EPG source timezone interpretation`() = runBlocking {
        val context: Context = mock()
        val providerDao: ProviderDao = mock()
        val epgSourceDao: EpgSourceDao = mock()
        val file = File.createTempFile("streamvault-epg-timezone", ".json")
        val backupData = BackupData(
            version = 10,
            epgSources = listOf(
                EpgSource(
                    id = 91L,
                    name = "Local-time guide",
                    url = "https://example.com/guide.xml",
                    timezonePolicy = XmltvTimezonePolicy.EXPLICIT_ZONE,
                    timezoneId = "Europe/Amsterdam"
                )
            )
        )
        FileOutputStream(file).use { it.write(Gson().toJson(backupData).toByteArray()) }
        whenever(providerDao.getAllSync()).thenReturn(emptyList())
        whenever(epgSourceDao.getByUrl("https://example.com/guide.xml")).thenReturn(
            EpgSourceEntity(
                id = 7L,
                name = "Existing",
                url = "https://example.com/guide.xml"
            )
        )

        try {
            val result = backupManagerForValidation(
                context = context,
                providerDao = providerDao,
                epgSourceDao = epgSourceDao
            ).importConfig(
                uriString = file.toURI().toString(),
                plan = BackupImportPlan(
                    importPreferences = false,
                    importProviders = true,
                    importSavedLibrary = false,
                    importPlaybackHistory = false,
                    importMultiViewPresets = false,
                    importRecordingSchedules = false,
                    conflictStrategy = BackupConflictStrategy.REPLACE_EXISTING
                )
            )

            assertThat(result).isInstanceOf(Result.Success::class.java)
            verify(epgSourceDao).update(argThat<EpgSourceEntity> {
                id == 7L &&
                    timezonePolicy == XmltvTimezonePolicy.EXPLICIT_ZONE &&
                    timezoneId == "Europe/Amsterdam"
            })
        } finally {
            file.delete()
        }
        Unit
    }

    @Test
    fun `inspectBackup rejects oversized non seekable input with typed byte limit`() = runBlocking {
        val context: Context = mock()
        val contentResolver: ContentResolver = mock()
        val uri = Uri.parse("content://oversized-stream")
        whenever(context.contentResolver).thenReturn(contentResolver)
        whenever(contentResolver.openInputStream(uri)).thenReturn(
            PrefixThenPaddingInputStream(
                prefix = """{"version":9,"preferences":{"key":"value"}}""".toByteArray(),
                totalBytes = 16 * 1024 * 1024 + 1
            )
        )

        val result = backupManagerForValidation(context).inspectBackup("content://oversized-stream")

        val error = result as Result.Error
        assertThat(error.exception).isInstanceOf(BackupAdmissionException::class.java)
        assertThat((error.exception as BackupAdmissionException).reason)
            .isEqualTo(BackupAdmissionReason.BYTE_LIMIT)
    }

    @Test
    fun `importConfig rejects oversized seekable file before mutation`() = runBlocking {
        val file = File.createTempFile("streamvault-oversized-backup", ".json")
        try {
            FileOutputStream(file).buffered().use { output ->
                output.write("""{"version":9,"preferences":{"key":"value"}}""".toByteArray())
                val padding = ByteArray(64 * 1024) { ' '.code.toByte() }
                repeat(257) { output.write(padding) }
            }
            val preferencesRepository: PreferencesRepository = mock()

            val result = backupManagerForValidation(
                context = mock(),
                preferencesRepository = preferencesRepository
            ).importConfig(file.toURI().toString(), preferencesOnlyPlan())

            val error = result as Result.Error
            assertThat((error.exception as BackupAdmissionException).reason)
                .isEqualTo(BackupAdmissionReason.BYTE_LIMIT)
            verify(preferencesRepository, never()).setParentalControlLevel(any())
        } finally {
            file.delete()
        }
    }

    @Test
    fun `inspectBackup rejects deeply nested json while streaming`() = runBlocking {
        val nested = buildString {
            append("""{"version":9,"unknown":""")
            repeat(65) { append('[') }
            append('0')
            repeat(65) { append(']') }
            append('}')
        }

        val error = inspectAdmissionFailure("deep-json", nested)

        assertThat(error.reason).isEqualTo(BackupAdmissionReason.DEPTH_LIMIT)
    }

    @Test
    fun `inspectBackup rejects million entry section before materializing it`() = runBlocking {
        val json = buildString(2_100_000) {
            append("""{"version":9,"multiViewPresets":{"preset_1":[""")
            repeat(1_000_000) { index ->
                if (index > 0) append(',')
                append('0')
            }
            append("]}}")
        }

        val error = inspectAdmissionFailure("million-entry", json)

        assertThat(error.reason).isEqualTo(BackupAdmissionReason.SECTION_LIMIT)
        assertThat(error.message).contains("preset entries")
    }

    @Test
    fun `inspectBackup rejects overlong strings before object allocation`() = runBlocking {
        val json = """{"version":9,"preferences":{"key":"${"x".repeat(4 * 1024 * 1024 + 1)}"}}"""

        val error = inspectAdmissionFailure("long-string", json)

        assertThat(error.reason).isEqualTo(BackupAdmissionReason.FIELD_LIMIT)
    }

    @Test
    fun `inspectBackup reports malformed and truncated json as typed admission failures`() = runBlocking {
        listOf(
            """{"version":9,"preferences":""",
            """{"version":9,"preferences":{"key":]}"""
        ).forEachIndexed { index, json ->
            val error = inspectAdmissionFailure("malformed-$index", json)
            assertThat(error.reason).isEqualTo(BackupAdmissionReason.MALFORMED)
        }
    }

    @Test
    fun `inspectBackup rejects unsupported version before reading sections`() = runBlocking {
        val context: Context = mock()
        val contentResolver: ContentResolver = mock()
        whenever(context.contentResolver).thenReturn(contentResolver)
        whenever(contentResolver.openInputStream(Uri.parse("content://unsupported-version"))).thenReturn(
            ByteArrayInputStream("""{"version":999,"preferences":{"value":"${"x".repeat(8_193)}"}}""".toByteArray())
        )

        val result = backupManagerForValidation(context).inspectBackup("content://unsupported-version")

        val exception = (result as Result.Error).exception
        assertThat(exception.findBackupImportIssue()).isEqualTo(BackupImportIssue.UNSUPPORTED_VERSION)
        assertThat((exception?.cause as BackupAdmissionException).reason)
            .isEqualTo(BackupAdmissionReason.UNSUPPORTED_VERSION)
    }

    @Test
    fun `inspectBackup rejects a missing or displaced version header`() = runBlocking {
        listOf(
            "{}",
            """{"preferences":{},"version":9}"""
        ).forEachIndexed { index, json ->
            val error = inspectAdmissionFailure("missing-header-$index", json)
            assertThat(error.reason).isEqualTo(BackupAdmissionReason.MALFORMED)
        }
    }

    @Test
    fun `inspectBackup rejects duplicate top level fields`() = runBlocking {
        val error = inspectAdmissionFailure(
            "duplicate-field",
            """{"version":9,"preferences":{},"preferences":{}}"""
        )

        assertThat(error.reason).isEqualTo(BackupAdmissionReason.DUPLICATE_FIELD)
    }

    @Test
    fun `inspectBackup propagates cancellation during streaming read`() {
        val context: Context = mock()
        val contentResolver: ContentResolver = mock()
        whenever(context.contentResolver).thenReturn(contentResolver)
        whenever(contentResolver.openInputStream(Uri.parse("content://cancel-mid-read"))).thenReturn(
            CancellingInputStream("""{"version":9,"preferences":{""".toByteArray())
        )

        assertThrows(CancellationException::class.java) {
            runBlocking {
                backupManagerForValidation(context).inspectBackup("content://cancel-mid-read")
            }
        }
    }

    @Test
    fun `recording conflict benchmark remains linear for duplicate heavy sections`() {
        val provider = Provider(
            id = 7L,
            name = "Provider",
            type = ProviderType.M3U,
            serverUrl = "https://example.com",
            username = "user"
        )
        val incomingItem = ScheduledRecordingBackup(
            providerServerUrl = provider.serverUrl,
            providerUsername = provider.username,
            channelId = 100L,
            channelName = "News",
            streamUrl = "https://example.com/live",
            scheduledStartMs = 1_700_000_000_000L,
            scheduledEndMs = 1_700_000_060_000L
        )
        val existingItem = RecordingItem(
            id = "existing",
            providerId = provider.id,
            channelId = incomingItem.channelId,
            channelName = incomingItem.channelName,
            streamUrl = incomingItem.streamUrl,
            scheduledStartMs = incomingItem.scheduledStartMs,
            scheduledEndMs = incomingItem.scheduledEndMs,
            status = RecordingStatus.SCHEDULED
        )
        val incoming = List(20_000) { incomingItem }
        val existing = List(20_000) { existingItem }
        var conflicts = 0

        val elapsedMs = measureTimeMillis {
            conflicts = backupManagerForValidation(mock()).countScheduledRecordingConflicts(
                incoming = incoming,
                providersByIdentity = mapOf(provider.backupIdentityForTest() to provider),
                existing = existing
            )
        }

        assertThat(conflicts).isEqualTo(incoming.size)
        assertThat(elapsedMs).isLessThan(5_000L)
    }

    @Test
    fun `inspectBackup rejects structurally empty json instead of previewing version zero`() = runBlocking {
        val context: Context = mock()
        val contentResolver: ContentResolver = mock()
        whenever(context.contentResolver).thenReturn(contentResolver)
        whenever(contentResolver.openInputStream(Uri.parse("content://empty-backup"))).thenReturn(
            ByteArrayInputStream("{}".toByteArray())
        )

        val manager = backupManagerForValidation(context = context)

        val result = manager.inspectBackup("content://empty-backup")

        assertThat(result).isInstanceOf(Result.Error::class.java)
        assertThat((result as Result.Error).exception).isInstanceOf(BackupAdmissionException::class.java)
        assertThat((result.exception as BackupAdmissionException).reason)
            .isEqualTo(BackupAdmissionReason.MALFORMED)
    }

    @Test
    fun `importConfig rejects structurally empty json before mutating data`() = runBlocking {
        val context: Context = mock()
        val contentResolver: ContentResolver = mock()
        val preferencesRepository: PreferencesRepository = mock()
        whenever(context.contentResolver).thenReturn(contentResolver)
        whenever(contentResolver.openInputStream(Uri.parse("content://empty-backup-import"))).thenReturn(
            ByteArrayInputStream("{}".toByteArray())
        )

        val manager = backupManagerForValidation(
            context = context,
            preferencesRepository = preferencesRepository
        )

        val result = manager.importConfig("content://empty-backup-import")

        assertThat(result).isInstanceOf(Result.Error::class.java)
        assertThat((result as Result.Error).exception).isInstanceOf(BackupAdmissionException::class.java)
        assertThat((result.exception as BackupAdmissionException).reason)
            .isEqualTo(BackupAdmissionReason.MALFORMED)
        verify(preferencesRepository, never()).setParentalControlLevel(any())
    }

    @Test
    fun `import strips Stalker transport consent and requires attention for HTTP`() = runBlocking {
        val context: Context = mock()
        val contentResolver: ContentResolver = mock()
        val providerDao: ProviderDao = mock()
        val credentialCrypto: CredentialCrypto = mock()
        val gson = Gson()
        val backup = BackupData(
            providers = listOf(
                Provider(
                    id = 9L,
                    name = "MAG",
                    type = ProviderType.STALKER_PORTAL,
                    serverUrl = "http://portal.example.com/c/",
                    stalkerMacAddress = "00:1A:79:12:34:56",
                    stalkerTransportMode = StalkerTransportMode.USER_ACCEPTED_HTTP,
                    stalkerTransportOrigin = "http://portal.example.com",
                    stalkerTlsSpkiSha256 = "sha256/must-not-survive",
                    stalkerTransportConsentAt = 1234L,
                    isActive = true,
                    status = ProviderStatus.ACTIVE
                )
            )
        )
        whenever(context.contentResolver).thenReturn(contentResolver)
        whenever(contentResolver.openInputStream(Uri.parse("content://stalker-backup"))).thenReturn(
            ByteArrayInputStream(gson.toJson(backup).toByteArray())
        )
        whenever(providerDao.getAllSync()).thenReturn(emptyList())
        whenever(providerDao.insert(any())).thenReturn(9L)
        whenever(credentialCrypto.encryptIfNeeded(any())).thenAnswer { invocation ->
            invocation.arguments.first() as String
        }
        whenever(credentialCrypto.decryptIfNeeded(any())).thenAnswer { invocation ->
            invocation.arguments.first() as String
        }
        val providerSnapshotDao: ProviderSnapshotDao = mock()
        val configurationCodec = ProviderConfigurationCodec(gson, credentialCrypto)
        whenever(providerSnapshotDao.getConfig(any())).thenReturn(null)
        whenever(providerSnapshotDao.commitConfiguration(any())).thenReturn(true)
        val manager = BackupManagerImpl(
            context = context,
            preferencesRepository = mock(),
            credentialCrypto = credentialCrypto,
            providerDao = providerDao,
            favoriteDao = mock(),
            virtualGroupDao = mock(),
            playbackHistoryDao = mock(),
            movieDao = mock(),
            episodeDao = mock(),
            channelDao = mock(),
            seriesDao = mock(),
            categoryRepository = mock(),
            recordingScheduleDao = mock(),
            recordingManager = mock(),
            transactionRunner = object : DatabaseTransactionRunner {
                override suspend fun <T> inTransaction(block: suspend () -> T): T = block()
            },
            gson = gson,
            providerSnapshotRepository = mock<ProviderSnapshotRepository>(),
            providerSnapshotDao = providerSnapshotDao,
            providerConfigurationCodec = configurationCodec
        )

        val result = manager.importConfig(
            uriString = "content://stalker-backup",
            plan = BackupImportPlan(
                importPreferences = false,
                importProviders = true,
                importSavedLibrary = false,
                importPlaybackHistory = false,
                importMultiViewPresets = false,
                importRecordingSchedules = false
            )
        )

        assertThat(result).isInstanceOf(Result.Success::class.java)
        assertThat((result as Result.Success).data.failedSections).isEmpty()
        assertThat((result as Result.Success).data.outcome).isEqualTo(BackupRestoreOutcome.COMPLETE)
        val inserted = org.mockito.kotlin.argumentCaptor<ProviderEntity>()
        verify(providerDao).insert(inserted.capture())
        assertThat(inserted.firstValue.isActive).isFalse()
        assertThat(inserted.firstValue.status).isEqualTo(ProviderStatus.PARTIAL)
        val storedConfig = org.mockito.kotlin.argumentCaptor<ProviderConfigEntity>()
        verify(providerSnapshotDao).commitConfiguration(storedConfig.capture())
        val restoredConfig = configurationCodec.decode(
            storedConfig.firstValue.type,
            storedConfig.firstValue.encryptedConfigJson
        ) as StalkerConfig
        assertThat(restoredConfig.transportGrant).isNull()
    }

    @Test
    fun `import restores disabled content sections from a legacy provider list`() = runBlocking {
        val gson = Gson()
        val backup = BackupData(
            providers = listOf(
                Provider(
                    id = 9L,
                    name = "Xtream",
                    type = ProviderType.XTREAM_CODES,
                    serverUrl = "https://example.com",
                    username = "user",
                    password = "pass",
                    disabledContentSections = setOf(ProviderContentSection.LIVE, ProviderContentSection.SERIES),
                    isActive = true,
                    status = ProviderStatus.ACTIVE
                )
            )
        )

        val restored = importProviderBackupAndReadConfig(gson.toJson(backup)) as XtreamConfig

        assertThat(restored.disabledContentSections)
            .containsExactly(ProviderContentSection.LIVE, ProviderContentSection.SERIES)
        Unit
    }

    @Test
    fun `import restores disabled content sections from typed provider snapshots and drops unknown names`() = runBlocking {
        val payload = """
            {
              "version":18,
              "providerSnapshots":[
                {
                  "provider":{"id":1,"name":"News IPTV","type":"XTREAM_CODES","isActive":true,"status":"UNKNOWN","lastSyncedAt":0,"createdAt":1700000000000},
                  "xtreamConfig":{"serverUrl":"https://example.com","username":"user","password":"pass","httpUserAgent":"","httpHeaders":"","epgSyncMode":"BACKGROUND","guideSourcePolicy":"AUTO","channelLogoSourcePolicy":"SUPPLIER_PREFERRED","liveSyncMode":"AUTO","schemaVersion":1,"preferredLiveStreamFormat":null,"disabledContentSections":["MOVIES","PODCASTS"]}
                }
              ],
              "providerCredentials":[
                {"a":"https://example.com","b":"user","c":"pass","d":"XTREAM_CODES"}
              ]
            }
        """.trimIndent()

        val restored = Gson().fromJson(payload, BackupData::class.java).providerSnapshots!!.single().configuration()

        assertThat(ProviderContentPolicy.normalize(restored.disabledContentSections))
            .containsExactly(ProviderContentSection.MOVIES)
        Unit
    }

    @Test
    fun `import of a backup without disabled content sections leaves everything on`() = runBlocking {
        val backup = BackupData(
            providers = listOf(
                Provider(
                    id = 9L,
                    name = "Xtream",
                    type = ProviderType.XTREAM_CODES,
                    serverUrl = "https://example.com",
                    username = "user",
                    password = "pass",
                    isActive = true,
                    status = ProviderStatus.ACTIVE
                )
            )
        )

        val restored = importProviderBackupAndReadConfig(Gson().toJson(backup)) as XtreamConfig

        assertThat(restored.disabledContentSections).isNull()
    }

    private suspend fun importProviderBackupAndReadConfig(payload: String): com.streamvault.domain.model.ProviderConfiguration {
        val context: Context = mock()
        val contentResolver: ContentResolver = mock()
        val providerDao: ProviderDao = mock()
        val credentialCrypto: CredentialCrypto = mock()
        val gson = Gson()
        whenever(context.contentResolver).thenReturn(contentResolver)
        whenever(contentResolver.openInputStream(Uri.parse("content://sections-backup"))).thenReturn(
            ByteArrayInputStream(payload.toByteArray())
        )
        whenever(providerDao.getAllSync()).thenReturn(emptyList())
        whenever(providerDao.insert(any())).thenReturn(9L)
        whenever(credentialCrypto.encryptIfNeeded(any())).thenAnswer { invocation ->
            invocation.arguments.first() as String
        }
        whenever(credentialCrypto.decryptIfNeeded(any())).thenAnswer { invocation ->
            invocation.arguments.first() as String
        }
        val providerSnapshotDao: ProviderSnapshotDao = mock()
        val configurationCodec = ProviderConfigurationCodec(gson, credentialCrypto)
        whenever(providerSnapshotDao.getConfig(any())).thenReturn(null)
        whenever(providerSnapshotDao.commitConfiguration(any())).thenReturn(true)
        val manager = BackupManagerImpl(
            context = context,
            preferencesRepository = mock(),
            credentialCrypto = credentialCrypto,
            providerDao = providerDao,
            favoriteDao = mock(),
            virtualGroupDao = mock(),
            playbackHistoryDao = mock(),
            movieDao = mock(),
            episodeDao = mock(),
            channelDao = mock(),
            seriesDao = mock(),
            categoryRepository = mock(),
            recordingScheduleDao = mock(),
            recordingManager = mock(),
            transactionRunner = object : DatabaseTransactionRunner {
                override suspend fun <T> inTransaction(block: suspend () -> T): T = block()
            },
            gson = gson,
            providerSnapshotRepository = mock<ProviderSnapshotRepository>(),
            providerSnapshotDao = providerSnapshotDao,
            providerConfigurationCodec = configurationCodec
        )

        val result = manager.importConfig(
            uriString = "content://sections-backup",
            plan = BackupImportPlan(
                importPreferences = false,
                importProviders = true,
                importSavedLibrary = false,
                importPlaybackHistory = false,
                importMultiViewPresets = false,
                importRecordingSchedules = false
            )
        )

        assertThat(result).isInstanceOf(Result.Success::class.java)
        assertThat((result as Result.Success).data.failedSections).isEmpty()
        val storedConfig = org.mockito.kotlin.argumentCaptor<ProviderConfigEntity>()
        verify(providerSnapshotDao).commitConfiguration(storedConfig.capture())
        return configurationCodec.decode(
            storedConfig.firstValue.type,
            storedConfig.firstValue.encryptedConfigJson
        )
    }

    @Test
    fun `importConfig replace history only deletes imported providers and resyncs them in transaction`() = runBlocking {
        val context: Context = mock()
        val contentResolver: ContentResolver = mock()
        whenever(context.contentResolver).thenReturn(contentResolver)

        val providerDao: ProviderDao = mock()
        val playbackHistoryDao: PlaybackHistoryDao = mock()
        val movieDao: MovieDao = mock()
        val episodeDao: EpisodeDao = mock()
        val transactionRunner = RecordingTransactionRunner()
        val gson = Gson()

        val backupProvider = Provider(
            id = 100L,
            name = "Provider",
            type = ProviderType.M3U,
            serverUrl = "https://example.com",
            username = "user",
            password = "",
            stalkerMacAddress = ""
        )
        val backupData = BackupData(
            providers = listOf(backupProvider),
            playbackHistory = listOf(
                PlaybackHistory(
                    contentId = 55L,
                    contentType = ContentType.MOVIE,
                    providerId = 100L,
                    title = "Movie",
                    streamUrl = "https://stream.example.test/movie.mp4",
                    resumePositionMs = 12_000L,
                    totalDurationMs = 5_400_000L
                )
            )
        )
        whenever(contentResolver.openInputStream(Uri.parse("content://backup"))).thenReturn(
            ByteArrayInputStream(gson.toJson(backupData).toByteArray())
        )
        whenever(providerDao.getAllSync()).thenReturn(
            listOf(
                ProviderEntity(
                    id = 7L,
                    name = "Stored Provider",
                    type = ProviderType.M3U,
                    serverUrl = "https://example.com",
                    username = "user"
                )
            )
        )
        whenever(movieDao.getById(55L)).thenReturn(
            MovieEntity(id = 55L, streamId = 5500L, name = "Movie", providerId = 7L)
        )

        val manager = BackupManagerImpl(
            context = context,
            preferencesRepository = mock<PreferencesRepository>(),
            credentialCrypto = mock<CredentialCrypto>(),
            providerDao = providerDao,
            favoriteDao = mock<FavoriteDao>(),
            virtualGroupDao = mock<VirtualGroupDao>(),
            playbackHistoryDao = playbackHistoryDao,
            movieDao = movieDao,
            episodeDao = episodeDao,
            categoryRepository = mock<CategoryRepository>(),
            recordingScheduleDao = mock<RecordingScheduleDao>(),
            recordingManager = mock<RecordingManager>(),
            transactionRunner = transactionRunner,
            gson = gson,
            channelDao = mock(),
            seriesDao = mock(),
            providerSnapshotRepository = snapshotRepositoryFor(backupProvider.copy(id = 7L))
        )

        val result = manager.importConfig(
            uriString = "content://backup",
            plan = BackupImportPlan(
                importPreferences = false,
                importProviders = false,
                importSavedLibrary = false,
                importPlaybackHistory = true,
                importMultiViewPresets = false,
                importRecordingSchedules = false,
                conflictStrategy = BackupConflictStrategy.REPLACE_EXISTING
            )
        )

        assertThat(result).isInstanceOf(Result.Success::class.java)
        assertThat(transactionRunner.calls).isEqualTo(1)
        verify(playbackHistoryDao).deleteByProvider(7L)
        verify(playbackHistoryDao, never()).deleteAll()
        verify(playbackHistoryDao).insertOrUpdate(argThat {
            providerId == 7L &&
                contentId == 55L &&
                contentType == ContentType.MOVIE
        })
        verify(movieDao).syncWatchProgressFromHistoryByProvider(7L)
        verify(episodeDao).syncWatchProgressFromHistoryByProvider(7L)
        verify(movieDao, never()).syncAllWatchProgressFromHistory()
        verify(episodeDao, never()).syncAllWatchProgressFromHistory()
    }

    @Test
    fun `importConfig keeps saved library and history writes inside one room transaction`() = runBlocking {
        val context: Context = mock()
        val contentResolver: ContentResolver = mock()
        whenever(context.contentResolver).thenReturn(contentResolver)

        val providerDao: ProviderDao = mock()
        val favoriteDao: FavoriteDao = mock()
        val playbackHistoryDao: PlaybackHistoryDao = mock()
        val movieDao: MovieDao = mock()
        val episodeDao: EpisodeDao = mock()
        val transactionRunner = RecordingTransactionRunner()
        val gson = Gson()
        val backupProvider = Provider(
            id = 100L,
            name = "Provider",
            type = ProviderType.M3U,
            serverUrl = "https://example.com",
            username = "user",
            password = "",
            stalkerMacAddress = ""
        )
        val backupData = BackupData(
            providers = listOf(backupProvider),
            favorites = listOf(
                Favorite(
                    providerId = 100L,
                    contentId = 88L,
                    contentType = ContentType.MOVIE,
                    remoteContentId = "8800",
                    position = 0
                )
            ),
            playbackHistory = listOf(
                PlaybackHistory(
                    contentId = 55L,
                    contentType = ContentType.MOVIE,
                    providerId = 100L,
                    title = "Movie",
                    streamUrl = "https://stream.example.test/movie.mp4",
                    watchCount = 1
                )
            )
        )
        whenever(contentResolver.openInputStream(Uri.parse("content://backup-transaction"))).thenReturn(
            ByteArrayInputStream(gson.toJson(backupData).toByteArray())
        )
        whenever(providerDao.getAllSync()).thenReturn(
            listOf(
                ProviderEntity(
                    id = 7L,
                    name = "Stored Provider",
                    type = ProviderType.M3U,
                    serverUrl = "https://example.com",
                    username = "user"
                )
            )
        )
        whenever(movieDao.getById(88L)).thenReturn(
            MovieEntity(id = 88L, streamId = 8800L, name = "Favorite", providerId = 7L)
        )
        whenever(movieDao.getByStreamId(7L, 8800L)).thenReturn(
            MovieEntity(id = 88L, streamId = 8800L, name = "Favorite", providerId = 7L)
        )
        whenever(movieDao.getById(55L)).thenReturn(
            MovieEntity(id = 55L, streamId = 5500L, name = "Movie", providerId = 7L)
        )
        whenever(favoriteDao.get(any(), any(), any(), any())).thenReturn(null)
        doAnswer {
            assertThat(transactionRunner.isInTransaction).isTrue()
            1L
        }.whenever(favoriteDao).insert(any())
        doAnswer {
            assertThat(transactionRunner.isInTransaction).isTrue()
            Unit
        }.whenever(playbackHistoryDao).deleteByProvider(any())
        doAnswer {
            assertThat(transactionRunner.isInTransaction).isTrue()
            Unit
        }.whenever(playbackHistoryDao).insertOrUpdate(any())
        doAnswer {
            assertThat(transactionRunner.isInTransaction).isTrue()
            Unit
        }.whenever(movieDao).syncWatchProgressFromHistoryByProvider(any())
        doAnswer {
            assertThat(transactionRunner.isInTransaction).isTrue()
            Unit
        }.whenever(episodeDao).syncWatchProgressFromHistoryByProvider(any())

        val manager = BackupManagerImpl(
            context = context,
            preferencesRepository = mock<PreferencesRepository>(),
            credentialCrypto = mock<CredentialCrypto>(),
            providerDao = providerDao,
            favoriteDao = favoriteDao,
            virtualGroupDao = mock<VirtualGroupDao>(),
            playbackHistoryDao = playbackHistoryDao,
            movieDao = movieDao,
            episodeDao = episodeDao,
            categoryRepository = mock<CategoryRepository>(),
            recordingScheduleDao = mock<RecordingScheduleDao>(),
            recordingManager = mock<RecordingManager>(),
            transactionRunner = transactionRunner,
            gson = gson,
            channelDao = mock(),
            seriesDao = mock(),
            providerSnapshotRepository = snapshotRepositoryFor(backupProvider.copy(id = 7L))
        )

        val result = manager.importConfig(
            uriString = "content://backup-transaction",
            plan = BackupImportPlan(
                importPreferences = false,
                importProviders = false,
                importSavedLibrary = true,
                importPlaybackHistory = true,
                importMultiViewPresets = false,
                importRecordingSchedules = false,
                conflictStrategy = BackupConflictStrategy.REPLACE_EXISTING
            )
        )

        assertThat(result).isInstanceOf(Result.Success::class.java)
        assertThat(transactionRunner.calls).isEqualTo(1)
        verify(favoriteDao).insert(any())
        verify(playbackHistoryDao).insertOrUpdate(any())
    }

    @Test
    fun `importConfig resolves saved library and episode history through remote catalog ids`() = runBlocking {
        val context: Context = mock()
        val contentResolver: ContentResolver = mock()
        val providerDao: ProviderDao = mock()
        val favoriteDao: FavoriteDao = mock()
        val playbackHistoryDao: PlaybackHistoryDao = mock()
        val movieDao: MovieDao = mock()
        val episodeDao: EpisodeDao = mock()
        val seriesDao: SeriesDao = mock()
        val gson = Gson()
        val backupProvider = Provider(
            id = 100L,
            name = "Provider",
            type = ProviderType.XTREAM_CODES,
            serverUrl = "https://example.com",
            username = "user"
        )
        val targetMovie = MovieEntity(
            id = 188L,
            streamId = 9001L,
            name = "Movie",
            providerId = 7L
        )
        val targetSeries = SeriesEntity(
            id = 200L,
            seriesId = 3001L,
            providerSeriesId = "series-remote",
            name = "Series",
            providerId = 7L
        )
        val targetEpisode = EpisodeEntity(
            id = 300L,
            episodeId = 7001L,
            title = "Episode",
            episodeNumber = 1,
            seasonNumber = 1,
            seriesId = targetSeries.id,
            providerId = 7L
        )
        val backupData = BackupData(
            providers = listOf(backupProvider),
            favorites = listOf(
                Favorite(
                    providerId = backupProvider.id,
                    contentId = 88L,
                    contentType = ContentType.MOVIE,
                    remoteContentId = "9001"
                )
            ),
            playbackHistory = listOf(
                PlaybackHistory(
                    contentId = 55L,
                    contentType = ContentType.SERIES_EPISODE,
                    providerId = backupProvider.id,
                    remoteContentId = "7001",
                    remoteSeriesId = "series-remote",
                    title = "Episode",
                    streamUrl = "https://stream.example.test/episode.mp4"
                )
            )
        )
        whenever(context.contentResolver).thenReturn(contentResolver)
        whenever(contentResolver.openInputStream(Uri.parse("content://remote-id-restore"))).thenReturn(
            ByteArrayInputStream(gson.toJson(backupData).toByteArray())
        )
        whenever(providerDao.getAllSync()).thenReturn(
            listOf(
                ProviderEntity(
                    id = 7L,
                    name = "Target Provider",
                    type = ProviderType.XTREAM_CODES,
                    serverUrl = backupProvider.serverUrl,
                    username = backupProvider.username
                )
            )
        )
        whenever(movieDao.getByStreamId(7L, 9001L)).thenReturn(targetMovie)
        whenever(seriesDao.getByProviderSeriesId(7L, "series-remote")).thenReturn(targetSeries)
        whenever(episodeDao.getByProviderSeriesAndEpisodeId(7L, targetSeries.id, 7001L))
            .thenReturn(targetEpisode)
        whenever(favoriteDao.get(any(), any(), any(), any())).thenReturn(null)
        whenever(playbackHistoryDao.get(any(), any(), any())).thenReturn(null)

        val manager = BackupManagerImpl(
            context = context,
            preferencesRepository = mock(),
            credentialCrypto = mock(),
            providerDao = providerDao,
            favoriteDao = favoriteDao,
            virtualGroupDao = mock(),
            playbackHistoryDao = playbackHistoryDao,
            movieDao = movieDao,
            episodeDao = episodeDao,
            categoryRepository = mock(),
            recordingScheduleDao = mock(),
            recordingManager = mock(),
            transactionRunner = object : DatabaseTransactionRunner {
                override suspend fun <T> inTransaction(block: suspend () -> T): T = block()
            },
            gson = gson,
            channelDao = mock(),
            seriesDao = seriesDao,
            providerSnapshotRepository = snapshotRepositoryFor(backupProvider.copy(id = 7L))
        )

        val result = manager.importConfig(
            uriString = "content://remote-id-restore",
            plan = BackupImportPlan(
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
        assertThat(imported.outcome).isEqualTo(BackupRestoreOutcome.COMPLETE)
        assertThat(imported.unresolvedReferences).isEmpty()
        verify(favoriteDao).insert(argThat {
            providerId == 7L && contentId == targetMovie.id && contentType.name == ContentType.MOVIE.name
        })
        verify(playbackHistoryDao).insertOrUpdate(argThat {
            providerId == 7L &&
                contentId == targetEpisode.id &&
                seriesId == targetSeries.id &&
                contentType == ContentType.SERIES_EPISODE
        })
    }

    @Test
    fun `replace saved library removes old groups and restores memberships into new groups`() = runBlocking {
        val context: Context = mock()
        val contentResolver: ContentResolver = mock()
        val providerDao: ProviderDao = mock()
        val favoriteDao: FavoriteDao = mock()
        val virtualGroupDao: VirtualGroupDao = mock()
        val movieDao: MovieDao = mock()
        val gson = Gson()
        val backupProvider = Provider(
            id = 100L,
            name = "Provider",
            type = ProviderType.XTREAM_CODES,
            serverUrl = "https://example.com",
            username = "user"
        )
        val targetMovie = MovieEntity(
            id = 188L,
            streamId = 9001L,
            name = "Movie",
            providerId = 7L
        )
        val backupData = BackupData(
            providers = listOf(backupProvider),
            virtualGroups = listOf(
                com.streamvault.domain.model.VirtualGroup(
                    id = 10L,
                    providerId = backupProvider.id,
                    name = "Pinned",
                    contentType = ContentType.MOVIE
                )
            ),
            favorites = listOf(
                Favorite(
                    providerId = backupProvider.id,
                    contentId = 88L,
                    contentType = ContentType.MOVIE,
                    remoteContentId = "9001",
                    groupId = 10L
                )
            )
        )
        whenever(context.contentResolver).thenReturn(contentResolver)
        whenever(contentResolver.openInputStream(Uri.parse("content://replace-library"))).thenReturn(
            ByteArrayInputStream(gson.toJson(backupData).toByteArray())
        )
        whenever(providerDao.getAllSync()).thenReturn(
            listOf(
                ProviderEntity(
                    id = 7L,
                    name = "Target Provider",
                    type = ProviderType.XTREAM_CODES,
                    serverUrl = backupProvider.serverUrl,
                    username = backupProvider.username
                )
            )
        )
        whenever(movieDao.getByStreamId(7L, 9001L)).thenReturn(targetMovie)
        whenever(virtualGroupDao.insert(any())).thenReturn(88L)
        whenever(favoriteDao.get(any(), any(), any(), any())).thenReturn(null)

        val manager = BackupManagerImpl(
            context = context,
            preferencesRepository = mock(),
            credentialCrypto = mock(),
            providerDao = providerDao,
            favoriteDao = favoriteDao,
            virtualGroupDao = virtualGroupDao,
            playbackHistoryDao = mock(),
            movieDao = movieDao,
            episodeDao = mock(),
            categoryRepository = mock(),
            recordingScheduleDao = mock(),
            recordingManager = mock(),
            transactionRunner = object : DatabaseTransactionRunner {
                override suspend fun <T> inTransaction(block: suspend () -> T): T = block()
            },
            gson = gson,
            channelDao = mock(),
            seriesDao = mock(),
            providerSnapshotRepository = snapshotRepositoryFor(backupProvider.copy(id = 7L))
        )

        val result = manager.importConfig(
            uriString = "content://replace-library",
            plan = BackupImportPlan(
                importPreferences = false,
                importProviders = false,
                importSavedLibrary = true,
                importPlaybackHistory = false,
                importMultiViewPresets = false,
                importRecordingSchedules = false,
                conflictStrategy = BackupConflictStrategy.REPLACE_EXISTING
            )
        )

        assertThat(result).isInstanceOf(Result.Success::class.java)
        assertThat((result as Result.Success).data.outcome).isEqualTo(BackupRestoreOutcome.COMPLETE)
        verify(favoriteDao).deleteByProviderAndType(7L, ContentType.MOVIE.name)
        verify(virtualGroupDao).deleteByProviderAndType(7L, ContentType.MOVIE.name)
        verify(virtualGroupDao).insert(argThat {
            id == 0L && providerId == 7L && name == "Pinned" && contentType == ContentType.MOVIE
        })
        verify(favoriteDao).insert(argThat {
            providerId == 7L && contentId == targetMovie.id && groupId == 88L
        })
    }

    @Test
    fun `replace history does not delete a provider when any portable item is unresolved`() = runBlocking {
        val context: Context = mock()
        val contentResolver: ContentResolver = mock()
        val providerDao: ProviderDao = mock()
        val playbackHistoryDao: PlaybackHistoryDao = mock()
        val movieDao: MovieDao = mock()
        val gson = Gson()
        val backupProvider = Provider(
            id = 100L,
            name = "Provider",
            type = ProviderType.XTREAM_CODES,
            serverUrl = "https://example.com",
            username = "user"
        )
        val targetMovie = MovieEntity(
            id = 188L,
            streamId = 9001L,
            name = "Movie",
            providerId = 7L
        )
        val backupData = BackupData(
            providers = listOf(backupProvider),
            playbackHistory = listOf(
                PlaybackHistory(
                    contentId = 1L,
                    contentType = ContentType.MOVIE,
                    providerId = backupProvider.id,
                    remoteContentId = "9001",
                    title = "Known",
                    streamUrl = "https://stream.example.test/known.mp4"
                ),
                PlaybackHistory(
                    contentId = 2L,
                    contentType = ContentType.MOVIE,
                    providerId = backupProvider.id,
                    remoteContentId = "9999",
                    title = "Missing",
                    streamUrl = "https://stream.example.test/missing.mp4"
                )
            )
        )
        whenever(context.contentResolver).thenReturn(contentResolver)
        whenever(contentResolver.openInputStream(Uri.parse("content://replace-history-safe"))).thenReturn(
            ByteArrayInputStream(gson.toJson(backupData).toByteArray())
        )
        whenever(providerDao.getAllSync()).thenReturn(
            listOf(
                ProviderEntity(
                    id = 7L,
                    name = "Target Provider",
                    type = ProviderType.XTREAM_CODES,
                    serverUrl = backupProvider.serverUrl,
                    username = backupProvider.username
                )
            )
        )
        whenever(movieDao.getByStreamId(7L, 9001L)).thenReturn(targetMovie)
        whenever(movieDao.getByStreamId(7L, 9999L)).thenReturn(null)

        val manager = BackupManagerImpl(
            context = context,
            preferencesRepository = mock(),
            credentialCrypto = mock(),
            providerDao = providerDao,
            favoriteDao = mock(),
            virtualGroupDao = mock(),
            playbackHistoryDao = playbackHistoryDao,
            movieDao = movieDao,
            episodeDao = mock(),
            categoryRepository = mock(),
            recordingScheduleDao = mock(),
            recordingManager = mock(),
            transactionRunner = object : DatabaseTransactionRunner {
                override suspend fun <T> inTransaction(block: suspend () -> T): T = block()
            },
            gson = gson,
            channelDao = mock(),
            seriesDao = mock(),
            providerSnapshotRepository = snapshotRepositoryFor(backupProvider.copy(id = 7L))
        )

        val result = manager.importConfig(
            uriString = "content://replace-history-safe",
            plan = BackupImportPlan(
                importPreferences = false,
                importProviders = false,
                importSavedLibrary = false,
                importPlaybackHistory = true,
                importMultiViewPresets = false,
                importRecordingSchedules = false,
                conflictStrategy = BackupConflictStrategy.REPLACE_EXISTING
            )
        )

        assertThat(result).isInstanceOf(Result.Success::class.java)
        val imported = (result as Result.Success).data
        assertThat(imported.outcome).isEqualTo(BackupRestoreOutcome.PARTIAL)
        assertThat(imported.unresolvedReferences).isNotEmpty()
        verify(playbackHistoryDao, never()).deleteByProvider(7L)
        verify(playbackHistoryDao, never()).insertOrUpdate(any())
    }

    @Test
    fun `inspectBackup uses provider and stable content identities for saved conflicts`() = runBlocking {
        val context: Context = mock()
        val contentResolver: ContentResolver = mock()
        val providerDao: ProviderDao = mock()
        val favoriteDao: FavoriteDao = mock()
        val playbackHistoryDao: PlaybackHistoryDao = mock()
        val virtualGroupDao: VirtualGroupDao = mock()
        val categoryRepository: CategoryRepository = mock()
        val recordingManager: RecordingManager = mock()
        val movieDao: MovieDao = mock()
        val sourceProvider = Provider(
            id = 100L,
            name = "Source",
            type = ProviderType.XTREAM_CODES,
            serverUrl = "https://example.com",
            username = "user"
        )
        val targetProvider = sourceProvider.copy(id = 7L, name = "Target")
        val existingGroup = VirtualGroupEntity(
            id = 77L,
            providerId = targetProvider.id,
            name = "Pinned",
            contentType = ContentType.MOVIE
        )
        val existingFavorite = com.streamvault.data.local.entity.FavoriteEntity(
            id = 55L,
            providerId = targetProvider.id,
            contentId = 188L,
            contentType = ContentType.MOVIE,
            groupId = existingGroup.id
        )
        val gson = Gson()
        val backupData = BackupData(
            providers = listOf(sourceProvider),
            virtualGroups = listOf(
                com.streamvault.domain.model.VirtualGroup(
                    id = 10L,
                    providerId = sourceProvider.id,
                    name = "Pinned",
                    contentType = ContentType.MOVIE
                )
            ),
            favorites = listOf(
                Favorite(
                    providerId = sourceProvider.id,
                    contentId = 88L,
                    contentType = ContentType.MOVIE,
                    remoteContentId = "9001",
                    groupId = 10L
                )
            )
        )
        whenever(context.contentResolver).thenReturn(contentResolver)
        whenever(contentResolver.openInputStream(Uri.parse("content://preview-identities"))).thenReturn(
            ByteArrayInputStream(gson.toJson(backupData).toByteArray())
        )
        whenever(providerDao.getAllSync()).thenReturn(listOf(targetProvider.toEntity()))
        whenever(virtualGroupDao.getByType(targetProvider.id, ContentType.LIVE.name))
            .thenReturn(flowOf(emptyList()))
        whenever(virtualGroupDao.getByType(targetProvider.id, ContentType.MOVIE.name))
            .thenReturn(flowOf(listOf(existingGroup)))
        whenever(virtualGroupDao.getByType(targetProvider.id, ContentType.SERIES.name))
            .thenReturn(flowOf(emptyList()))
        whenever(favoriteDao.getAllByType(any(), any())).thenReturn(flowOf(listOf(existingFavorite)))
        whenever(playbackHistoryDao.getAllSync()).thenReturn(emptyList())
        whenever(categoryRepository.getCategories(targetProvider.id)).thenReturn(flowOf(emptyList()))
        whenever(recordingManager.observeRecordingItems()).thenReturn(flowOf(emptyList()))
        whenever(movieDao.getById(existingFavorite.contentId)).thenReturn(
            MovieEntity(
                id = existingFavorite.contentId,
                streamId = 9001L,
                name = "Movie",
                providerId = targetProvider.id
            )
        )

        val manager = BackupManagerImpl(
            context = context,
            preferencesRepository = mock(),
            credentialCrypto = mock(),
            providerDao = providerDao,
            favoriteDao = favoriteDao,
            virtualGroupDao = virtualGroupDao,
            playbackHistoryDao = playbackHistoryDao,
            movieDao = movieDao,
            episodeDao = mock(),
            categoryRepository = categoryRepository,
            recordingScheduleDao = mock(),
            recordingManager = recordingManager,
            transactionRunner = object : DatabaseTransactionRunner {
                override suspend fun <T> inTransaction(block: suspend () -> T): T = block()
            },
            gson = gson,
            channelDao = mock(),
            seriesDao = mock(),
            providerSnapshotRepository = snapshotRepositoryFor(targetProvider)
        )

        val result = manager.inspectBackup("content://preview-identities")

        assertThat(result).isInstanceOf(Result.Success::class.java)
        val preview = (result as Result.Success).data
        assertThat(preview.groupConflicts).isEqualTo(1)
        assertThat(preview.favoriteConflicts).isEqualTo(1)
    }

    @Test
    fun `importConfig does not restore preferences before room-backed import succeeds`() = runBlocking {
        val context: Context = mock()
        val contentResolver: ContentResolver = mock()
        whenever(context.contentResolver).thenReturn(contentResolver)

        val providerDao: ProviderDao = mock()
        val favoriteDao: FavoriteDao = mock()
        val movieDao: MovieDao = mock()
        val preferencesRepository: PreferencesRepository = mock()
        val gson = Gson()
        val backupProvider = Provider(
            id = 100L,
            name = "Provider",
            type = ProviderType.M3U,
            serverUrl = "https://example.com",
            username = "user",
            password = "",
            stalkerMacAddress = ""
        )
        val backupData = BackupData(
            preferences = mapOf("parentalControlLevel" to "4"),
            providers = listOf(backupProvider),
            favorites = listOf(
                Favorite(
                    providerId = 100L,
                    contentId = 88L,
                    contentType = ContentType.MOVIE,
                    remoteContentId = "8800",
                    position = 0
                )
            )
        )
        whenever(contentResolver.openInputStream(Uri.parse("content://backup-preferences-order"))).thenReturn(
            ByteArrayInputStream(gson.toJson(backupData).toByteArray())
        )
        whenever(providerDao.getAllSync()).thenReturn(
            listOf(
                ProviderEntity(
                    id = 7L,
                    name = "Stored Provider",
                    type = ProviderType.M3U,
                    serverUrl = "https://example.com",
                    username = "user"
                )
            )
        )
        whenever(movieDao.getById(88L)).thenReturn(
            MovieEntity(id = 88L, streamId = 8800L, name = "Favorite", providerId = 7L)
        )
        whenever(movieDao.getByStreamId(7L, 8800L)).thenReturn(
            MovieEntity(id = 88L, streamId = 8800L, name = "Favorite", providerId = 7L)
        )
        whenever(favoriteDao.get(any(), any(), any(), any())).thenReturn(null)
        whenever(favoriteDao.insert(any())).thenThrow(IllegalStateException("favorite insert failed"))

        val manager = BackupManagerImpl(
            context = context,
            preferencesRepository = preferencesRepository,
            credentialCrypto = mock<CredentialCrypto>(),
            providerDao = providerDao,
            favoriteDao = favoriteDao,
            virtualGroupDao = mock<VirtualGroupDao>(),
            playbackHistoryDao = mock<PlaybackHistoryDao>(),
            movieDao = movieDao,
            episodeDao = mock<EpisodeDao>(),
            categoryRepository = mock<CategoryRepository>(),
            recordingScheduleDao = mock<RecordingScheduleDao>(),
            recordingManager = mock<RecordingManager>(),
            transactionRunner = object : DatabaseTransactionRunner {
                override suspend fun <T> inTransaction(block: suspend () -> T): T = block()
            },
            gson = gson,
            channelDao = mock(),
            seriesDao = mock(),
            providerSnapshotRepository = snapshotRepositoryFor(backupProvider.copy(id = 7L))
        )

        val result = manager.importConfig(
            uriString = "content://backup-preferences-order",
            plan = BackupImportPlan(
                importPreferences = true,
                importProviders = false,
                importSavedLibrary = true,
                importPlaybackHistory = false,
                importMultiViewPresets = false,
                importRecordingSchedules = false,
                conflictStrategy = BackupConflictStrategy.REPLACE_EXISTING
            )
        )

        assertThat(result).isInstanceOf(Result.Success::class.java)
        assertThat((result as Result.Success).data.outcome)
            .isEqualTo(BackupRestoreOutcome.FAILED_BEFORE_COMMIT)
        verify(preferencesRepository, never()).setParentalControlLevel(any())
    }

    @Test
    fun `importConfig reports a preference write failure as partial after room commit`() = runBlocking {
        val context: Context = mock()
        val contentResolver: ContentResolver = mock()
        val preferencesRepository: PreferencesRepository = mock()
        val providerDao: ProviderDao = mock()
        whenever(context.contentResolver).thenReturn(contentResolver)
        whenever(providerDao.getAllSync()).thenReturn(emptyList())
        whenever(contentResolver.openInputStream(Uri.parse("content://backup-preference-partial"))).thenReturn(
            ByteArrayInputStream(Gson().toJson(BackupData(preferences = mapOf("parentalControlLevel" to "4"))).toByteArray())
        )
        doThrow(IllegalStateException("DataStore unavailable"))
            .whenever(preferencesRepository).setParentalControlLevel(4)

        val result = backupManagerForValidation(
            context = context,
            preferencesRepository = preferencesRepository,
            providerDao = providerDao
        ).importConfig(
            uriString = "content://backup-preference-partial",
            plan = BackupImportPlan(
                importPreferences = true,
                importProviders = false,
                importSavedLibrary = false,
                importPlaybackHistory = false,
                importMultiViewPresets = false,
                importRecordingSchedules = false
            )
        )

        assertThat(result).isInstanceOf(Result.Success::class.java)
        val import = (result as Result.Success).data
        assertThat(import.outcome).isEqualTo(BackupRestoreOutcome.PARTIAL)
        assertThat(com.streamvault.domain.manager.BackupSections.english(import.failedSections.single())).contains("Preferences: DataStore unavailable")
    }

    @Test
    fun `importConfig restores Stremio add-on visibility preference`() = runBlocking {
        val context: Context = mock()
        val contentResolver: ContentResolver = mock()
        val preferencesRepository: PreferencesRepository = mock()
        val providerDao: ProviderDao = mock()
        whenever(context.contentResolver).thenReturn(contentResolver)
        whenever(providerDao.getAllSync()).thenReturn(emptyList())
        whenever(contentResolver.openInputStream(Uri.parse("content://backup-stremio-visibility"))).thenReturn(
            ByteArrayInputStream(
                Gson().toJson(BackupData(preferences = mapOf("hideStremioAddons" to "true"))).toByteArray()
            )
        )

        val result = backupManagerForValidation(
            context = context,
            preferencesRepository = preferencesRepository,
            providerDao = providerDao
        ).importConfig(
            uriString = "content://backup-stremio-visibility",
            plan = preferencesOnlyPlan()
        )

        assertThat(result).isInstanceOf(Result.Success::class.java)
        verify(preferencesRepository).setHideStremioAddons(true)
    }

    @Test
    fun `importConfig restores where a title opened during a cast goes`() = runBlocking {
        val context: Context = mock()
        val contentResolver: ContentResolver = mock()
        val preferencesRepository: PreferencesRepository = mock()
        val providerDao: ProviderDao = mock()
        whenever(context.contentResolver).thenReturn(contentResolver)
        whenever(providerDao.getAllSync()).thenReturn(emptyList())
        whenever(contentResolver.openInputStream(Uri.parse("content://backup-cast-open"))).thenReturn(
            ByteArrayInputStream(
                Gson().toJson(BackupData(preferences = mapOf("castOpenBehavior" to "ON_TV"))).toByteArray()
            )
        )

        val result = backupManagerForValidation(
            context = context,
            preferencesRepository = preferencesRepository,
            providerDao = providerDao
        ).importConfig(uriString = "content://backup-cast-open", plan = preferencesOnlyPlan())

        assertThat(result).isInstanceOf(Result.Success::class.java)
        verify(preferencesRepository).setCastOpenBehavior(com.streamvault.domain.model.CastOpenBehavior.ON_TV)
    }

    @Test
    fun `importConfig restores the channel check colors choice`() = runBlocking {
        val context: Context = mock()
        val contentResolver: ContentResolver = mock()
        val preferencesRepository: PreferencesRepository = mock()
        val providerDao: ProviderDao = mock()
        whenever(context.contentResolver).thenReturn(contentResolver)
        whenever(providerDao.getAllSync()).thenReturn(emptyList())
        whenever(contentResolver.openInputStream(Uri.parse("content://backup-check-colors"))).thenReturn(
            ByteArrayInputStream(
                Gson().toJson(BackupData(preferences = mapOf("streamCheckColors" to "false"))).toByteArray()
            )
        )

        val result = backupManagerForValidation(
            context = context,
            preferencesRepository = preferencesRepository,
            providerDao = providerDao
        ).importConfig(uriString = "content://backup-check-colors", plan = preferencesOnlyPlan())

        assertThat(result).isInstanceOf(Result.Success::class.java)
        verify(preferencesRepository).setStreamCheckColors(false)
    }

    @Test
    fun `importConfig clears optional guide preferences when backup has no selected value`() = runBlocking {
        val context: Context = mock()
        val contentResolver: ContentResolver = mock()
        val preferencesRepository: PreferencesRepository = mock()
        val providerDao: ProviderDao = mock()
        whenever(context.contentResolver).thenReturn(contentResolver)
        whenever(providerDao.getAllSync()).thenReturn(emptyList())
        whenever(contentResolver.openInputStream(Uri.parse("content://backup-guide-defaults"))).thenReturn(
            ByteArrayInputStream(
                Gson().toJson(
                    BackupData(
                        preferences = mapOf(
                            "guideDefaultCategoryId" to "0",
                            "guideAnchorTime" to "0"
                        )
                    )
                ).toByteArray()
            )
        )

        val result = backupManagerForValidation(
            context = context,
            preferencesRepository = preferencesRepository,
            providerDao = providerDao
        ).importConfig(
            uriString = "content://backup-guide-defaults",
            plan = BackupImportPlan(
                importPreferences = true,
                importProviders = false,
                importSavedLibrary = false,
                importPlaybackHistory = false,
                importMultiViewPresets = false,
                importRecordingSchedules = false
            )
        )

        assertThat(result).isInstanceOf(Result.Success::class.java)
        verify(preferencesRepository).clearGuideDefaultCategoryId()
        verify(preferencesRepository).clearGuideAnchorTime()
        Unit
    }

    @Test
    fun `importConfig restores pinned subtitle languages in order`() = runBlocking {
        val context: Context = mock()
        val contentResolver: ContentResolver = mock()
        val preferencesRepository: PreferencesRepository = mock()
        val providerDao: ProviderDao = mock()
        whenever(context.contentResolver).thenReturn(contentResolver)
        whenever(providerDao.getAllSync()).thenReturn(emptyList())
        whenever(contentResolver.openInputStream(Uri.parse("content://backup-pinned-subtitles"))).thenReturn(
            ByteArrayInputStream(
                Gson().toJson(
                    BackupData(
                        preferences = mapOf(
                            "pinnedSubtitleLanguages" to "ru\nen\npt-br"
                        )
                    )
                ).toByteArray()
            )
        )

        val result = backupManagerForValidation(
            context = context,
            preferencesRepository = preferencesRepository,
            providerDao = providerDao
        ).importConfig(
            uriString = "content://backup-pinned-subtitles",
            plan = BackupImportPlan(
                importPreferences = true,
                importProviders = false,
                importSavedLibrary = false,
                importPlaybackHistory = false,
                importMultiViewPresets = false,
                importRecordingSchedules = false
            )
        )

        assertThat(result).isInstanceOf(Result.Success::class.java)
        verify(preferencesRepository).setPinnedSubtitleLanguages(listOf("ru", "en", "pt-br"))
        Unit
    }

    @Test
    fun `importConfig propagates cancellation without reporting a false outcome`() = runBlocking {
        val context: Context = mock()
        val contentResolver: ContentResolver = mock()
        whenever(context.contentResolver).thenReturn(contentResolver)
        doThrow(CancellationException("cancelled"))
            .whenever(contentResolver).openInputStream(Uri.parse("content://backup-cancelled"))
        val manager = backupManagerForValidation(context = context)

        assertThrows(CancellationException::class.java) {
            runBlocking { manager.importConfig("content://backup-cancelled") }
        }
        Unit
    }

    @Test
    fun `importConfig reports unresolved portable provider preferences without applying raw ids`() = runBlocking {
        val context: Context = mock()
        val contentResolver: ContentResolver = mock()
        val providerDao: ProviderDao = mock()
        val preferencesRepository: PreferencesRepository = mock()
        whenever(context.contentResolver).thenReturn(contentResolver)
        whenever(providerDao.getAllSync()).thenReturn(emptyList())
        whenever(contentResolver.openInputStream(Uri.parse("content://portable-unresolved"))).thenReturn(
            ByteArrayInputStream(
                Gson().toJson(
                    BackupData(
                        preferences = mapOf("hiddenChannels_2" to "99"),
                        portableProviderPreferences = PortableProviderPreferencesBackup(
                            providers = listOf(BackupProviderReference("https://missing", "user"))
                        )
                    )
                ).toByteArray()
            )
        )

        val result = backupManagerForValidation(
            context = context,
            preferencesRepository = preferencesRepository,
            providerDao = providerDao,
            channelDao = mock()
        ).importConfig(
            "content://portable-unresolved",
            BackupImportPlan(
                importPreferences = true,
                importProviders = false,
                importSavedLibrary = false,
                importPlaybackHistory = false,
                importMultiViewPresets = false,
                importRecordingSchedules = false
            )
        )

        val imported = (result as Result.Success).data
        assertThat(imported.outcome).isEqualTo(BackupRestoreOutcome.PARTIAL)
        assertThat(imported.unresolvedReferences).contains("Provider https://missing (user)")
        verify(preferencesRepository, never()).addHiddenChannelIds(2L, setOf(99L))
        Unit
    }

    @Test
    fun `portable import does not replace hidden channels with a partial resolved subset`() = runBlocking {
        val context: Context = mock()
        val contentResolver: ContentResolver = mock()
        val preferencesRepository: PreferencesRepository = mock()
        val providerDao: ProviderDao = mock()
        val categoryRepository: CategoryRepository = mock()
        val channelDao: ChannelDao = mock()
        val reference = BackupProviderReference("https://example.com", "user")
        val targetProvider = Provider(
            id = 7L,
            name = "Target",
            type = ProviderType.XTREAM_CODES,
            serverUrl = reference.serverUrl,
            username = reference.username
        )
        val available = PortableChannelReference(
            provider = reference,
            streamId = 400L,
            name = "World News",
            streamUrl = "https://example.com/live/400"
        )
        val missing = available.copy(streamId = 401L, name = "Missing")
        whenever(context.contentResolver).thenReturn(contentResolver)
        whenever(providerDao.getAllSync()).thenReturn(listOf(targetProvider.toEntity()))
        whenever(categoryRepository.getCategories(targetProvider.id)).thenReturn(flowOf(emptyList()))
        whenever(channelDao.getSecondaryMembershipsSync(targetProvider.id)).thenReturn(emptyList())
        whenever(channelDao.getByProviderSync(targetProvider.id)).thenReturn(
            listOf(
                ChannelEntity(
                    id = 140L,
                    streamId = available.streamId,
                    name = available.name,
                    streamUrl = available.streamUrl,
                    providerId = targetProvider.id
                )
            )
        )
        whenever(contentResolver.openInputStream(Uri.parse("content://portable-hidden-partial"))).thenReturn(
            ByteArrayInputStream(
                Gson().toJson(
                    BackupData(
                        portableProviderPreferences = PortableProviderPreferencesBackup(
                            providers = listOf(reference),
                            hiddenChannels = listOf(available, missing)
                        )
                    )
                ).toByteArray()
            )
        )

        val result = backupManagerForValidation(
            context = context,
            preferencesRepository = preferencesRepository,
            providerDao = providerDao,
            categoryRepository = categoryRepository,
            channelDao = channelDao,
            storedProviders = listOf(targetProvider)
        ).importConfig("content://portable-hidden-partial", preferencesOnlyPlan())

        val imported = (result as Result.Success).data
        assertThat(imported.outcome).isEqualTo(BackupRestoreOutcome.PARTIAL)
        assertThat(imported.unresolvedReferences).contains("Hidden channel Missing (stream 401) at https://example.com")
        verify(preferencesRepository, never()).addHiddenChannelIds(targetProvider.id, setOf(140L))
        Unit
    }

    @Test
    fun `portable category identity prefers a matching remote id when the name changed`() = runBlocking {
        val context: Context = mock()
        val contentResolver: ContentResolver = mock()
        val preferencesRepository: PreferencesRepository = mock()
        val providerDao: ProviderDao = mock()
        val categoryRepository: CategoryRepository = mock()
        val reference = BackupProviderReference("https://example.com", "user")
        val targetProvider = Provider(
            id = 7L,
            name = "Target",
            type = ProviderType.XTREAM_CODES,
            serverUrl = reference.serverUrl,
            username = reference.username
        )
        whenever(context.contentResolver).thenReturn(contentResolver)
        whenever(providerDao.getAllSync()).thenReturn(listOf(targetProvider.toEntity()))
        whenever(categoryRepository.getCategories(targetProvider.id)).thenReturn(
            flowOf(listOf(Category(id = 50L, name = "Renamed News", type = ContentType.LIVE)))
        )
        whenever(contentResolver.openInputStream(Uri.parse("content://portable-category-renamed"))).thenReturn(
            ByteArrayInputStream(
                Gson().toJson(
                    BackupData(
                        portableProviderPreferences = PortableProviderPreferencesBackup(
                            providers = listOf(reference),
                            hiddenCategories = listOf(
                                PortableCategoryReference(reference, "News", ContentType.LIVE, 50L)
                            )
                        )
                    )
                ).toByteArray()
            )
        )

        val result = backupManagerForValidation(
            context = context,
            preferencesRepository = preferencesRepository,
            providerDao = providerDao,
            categoryRepository = categoryRepository,
            storedProviders = listOf(targetProvider)
        ).importConfig("content://portable-category-renamed", preferencesOnlyPlan())

        val imported = (result as Result.Success).data
        assertThat(imported.outcome).isEqualTo(BackupRestoreOutcome.COMPLETE)
        verify(preferencesRepository).addHiddenCategoryIds(targetProvider.id, ContentType.LIVE, setOf(50L))
        Unit
    }

    @Test
    fun `hidden category saved under a legacy multi-group M3U title follows the primary group`() = runBlocking {
        val context: Context = mock()
        val contentResolver: ContentResolver = mock()
        val preferencesRepository: PreferencesRepository = mock()
        val providerDao: ProviderDao = mock()
        val categoryRepository: CategoryRepository = mock()
        val reference = BackupProviderReference("https://example.com", "", providerType = ProviderType.M3U)
        val targetProvider = Provider(
            id = 7L,
            name = "Target",
            type = ProviderType.M3U,
            serverUrl = reference.serverUrl,
            username = reference.username
        )
        whenever(context.contentResolver).thenReturn(contentResolver)
        whenever(providerDao.getAllSync()).thenReturn(listOf(targetProvider.toEntity()))
        whenever(categoryRepository.getCategories(targetProvider.id)).thenReturn(
            flowOf(listOf(Category(id = 60L, name = "Sports", type = ContentType.LIVE)))
        )
        whenever(contentResolver.openInputStream(Uri.parse("content://legacy-group-M3U"))).thenReturn(
            ByteArrayInputStream(
                Gson().toJson(
                    BackupData(
                        portableProviderPreferences = PortableProviderPreferencesBackup(
                            providers = listOf(reference),
                            hiddenCategories = listOf(
                                PortableCategoryReference(reference, "Sports;HD", ContentType.LIVE, 99L)
                            )
                        )
                    )
                ).toByteArray()
            )
        )

        val result = backupManagerForValidation(
            context = context,
            preferencesRepository = preferencesRepository,
            providerDao = providerDao,
            categoryRepository = categoryRepository,
            storedProviders = listOf(targetProvider)
        ).importConfig("content://legacy-group-M3U", preferencesOnlyPlan())

        val imported = (result as Result.Success).data
        assertThat(imported.unresolvedReferences).isEmpty()
        assertThat(imported.outcome).isEqualTo(BackupRestoreOutcome.COMPLETE)
        verify(preferencesRepository).addHiddenCategoryIds(targetProvider.id, ContentType.LIVE, setOf(60L))
        Unit
    }

    @Test
    fun `multi-group title fallback does not apply to non-M3U providers`() = runBlocking {
        val context: Context = mock()
        val contentResolver: ContentResolver = mock()
        val preferencesRepository: PreferencesRepository = mock()
        val providerDao: ProviderDao = mock()
        val categoryRepository: CategoryRepository = mock()
        val reference = BackupProviderReference("https://example.com", "user", providerType = ProviderType.XTREAM_CODES)
        val targetProvider = Provider(
            id = 7L,
            name = "Target",
            type = ProviderType.XTREAM_CODES,
            serverUrl = reference.serverUrl,
            username = reference.username
        )
        whenever(context.contentResolver).thenReturn(contentResolver)
        whenever(providerDao.getAllSync()).thenReturn(listOf(targetProvider.toEntity()))
        whenever(categoryRepository.getCategories(targetProvider.id)).thenReturn(
            flowOf(listOf(Category(id = 60L, name = "Sports", type = ContentType.LIVE)))
        )
        whenever(contentResolver.openInputStream(Uri.parse("content://legacy-group-XTREAM_CODES"))).thenReturn(
            ByteArrayInputStream(
                Gson().toJson(
                    BackupData(
                        portableProviderPreferences = PortableProviderPreferencesBackup(
                            providers = listOf(reference),
                            hiddenCategories = listOf(
                                PortableCategoryReference(reference, "Sports;HD", ContentType.LIVE, 99L)
                            )
                        )
                    )
                ).toByteArray()
            )
        )

        val result = backupManagerForValidation(
            context = context,
            preferencesRepository = preferencesRepository,
            providerDao = providerDao,
            categoryRepository = categoryRepository,
            storedProviders = listOf(targetProvider)
        ).importConfig("content://legacy-group-XTREAM_CODES", preferencesOnlyPlan())

        val imported = (result as Result.Success).data
        assertThat(imported.outcome).isEqualTo(BackupRestoreOutcome.PARTIAL)
        verify(preferencesRepository, never()).addHiddenCategoryIds(targetProvider.id, ContentType.LIVE, setOf(60L))
        Unit
    }

    @Test
    fun `legacy multi-group names resolve to the primary group only`() {
        assertThat(legacyM3uPrimaryGroupName("Sports;HD")).isEqualTo("Sports")
        assertThat(legacyM3uPrimaryGroupName(" sports ; HD ; Kids")).isEqualTo("sports")
        assertThat(legacyM3uPrimaryGroupName("provider \u203A sports;hd")).isEqualTo("provider \u203A sports")
        assertThat(legacyM3uPrimaryGroupName("Sports")).isNull()
        assertThat(legacyM3uPrimaryGroupName("Sports;")).isEqualTo("Sports")
    }

    @Test
    fun `portable split-screen import does not replace a preset with a partial resolved subset`() = runBlocking {
        val context: Context = mock()
        val contentResolver: ContentResolver = mock()
        val preferencesRepository: PreferencesRepository = mock()
        val providerDao: ProviderDao = mock()
        val categoryRepository: CategoryRepository = mock()
        val channelDao: ChannelDao = mock()
        val reference = BackupProviderReference("https://example.com", "user")
        val targetProvider = Provider(
            id = 7L,
            name = "Target",
            type = ProviderType.XTREAM_CODES,
            serverUrl = reference.serverUrl,
            username = reference.username
        )
        val available = PortableChannelReference(
            provider = reference,
            streamId = 400L,
            name = "World News",
            streamUrl = "https://example.com/live/400"
        )
        val missing = available.copy(streamId = 401L, name = "Missing")
        whenever(context.contentResolver).thenReturn(contentResolver)
        whenever(providerDao.getAllSync()).thenReturn(listOf(targetProvider.toEntity()))
        whenever(categoryRepository.getCategories(targetProvider.id)).thenReturn(flowOf(emptyList()))
        whenever(channelDao.getSecondaryMembershipsSync(targetProvider.id)).thenReturn(emptyList())
        whenever(channelDao.getByProviderSync(targetProvider.id)).thenReturn(
            listOf(
                ChannelEntity(
                    id = 140L,
                    streamId = available.streamId,
                    name = available.name,
                    streamUrl = available.streamUrl,
                    providerId = targetProvider.id
                )
            )
        )
        whenever(contentResolver.openInputStream(Uri.parse("content://portable-preset-partial"))).thenReturn(
            ByteArrayInputStream(
                Gson().toJson(
                    BackupData(
                        portableMultiViewPresets = mapOf("preset_1" to listOf(available, missing))
                    )
                ).toByteArray()
            )
        )

        val result = backupManagerForValidation(
            context = context,
            preferencesRepository = preferencesRepository,
            providerDao = providerDao,
            categoryRepository = categoryRepository,
            channelDao = channelDao,
            storedProviders = listOf(targetProvider)
        ).importConfig(
            "content://portable-preset-partial",
            BackupImportPlan(
                importPreferences = false,
                importProviders = false,
                importSavedLibrary = false,
                importPlaybackHistory = false,
                importMultiViewPresets = true,
                importRecordingSchedules = false
            )
        )

        val imported = (result as Result.Success).data
        assertThat(imported.outcome).isEqualTo(BackupRestoreOutcome.PARTIAL)
        verify(preferencesRepository, never()).setMultiViewPreset(0, listOf(140L))
        Unit
    }

    @Test
    fun `portable variant selection resolves remote item ids instead of restoring local ids`() = runBlocking {
        val context: Context = mock()
        val contentResolver: ContentResolver = mock()
        val preferencesRepository: PreferencesRepository = mock()
        val providerDao: ProviderDao = mock()
        val categoryRepository: CategoryRepository = mock()
        val channelDao: ChannelDao = mock()
        val reference = BackupProviderReference("https://example.com", "user")
        val targetProvider = Provider(
            id = 7L,
            name = "Target",
            type = ProviderType.XTREAM_CODES,
            serverUrl = reference.serverUrl,
            username = reference.username
        )
        whenever(context.contentResolver).thenReturn(contentResolver)
        whenever(providerDao.getAllSync()).thenReturn(listOf(targetProvider.toEntity()))
        whenever(categoryRepository.getCategories(targetProvider.id)).thenReturn(flowOf(emptyList()))
        whenever(channelDao.getByStreamId(targetProvider.id, 900L)).thenReturn(
            ChannelEntity(
                id = 140L,
                streamId = 900L,
                name = "Preferred News",
                streamUrl = "https://example.com/live/900",
                providerId = targetProvider.id
            )
        )
        whenever(contentResolver.openInputStream(Uri.parse("content://portable-variant-identity"))).thenReturn(
            ByteArrayInputStream(
                Gson().toJson(
                    BackupData(
                        portableProviderPreferences = PortableProviderPreferencesBackup(
                            providers = listOf(reference),
                            liveVariantSelections = listOf(
                                PortableVariantSelectionReference(
                                    provider = reference,
                                    logicalGroupId = "news",
                                    rawItemId = 400L,
                                    remoteItemId = "900",
                                    contentType = ContentType.LIVE
                                )
                            ),
                            liveVariantSelectionsSpecified = true
                        )
                    )
                ).toByteArray()
            )
        )

        val result = backupManagerForValidation(
            context = context,
            preferencesRepository = preferencesRepository,
            providerDao = providerDao,
            categoryRepository = categoryRepository,
            channelDao = channelDao,
            storedProviders = listOf(targetProvider)
        ).importConfig("content://portable-variant-identity", preferencesOnlyPlan())

        val imported = (result as Result.Success).data
        assertThat(imported.outcome).isEqualTo(BackupRestoreOutcome.COMPLETE)
        verify(preferencesRepository).replacePreferredLiveVariants(targetProvider.id, mapOf("news" to 140L))
        Unit
    }

    @Test
    fun `replace saved library preserves a scope when one favorite cannot be resolved`() = runBlocking {
        val context: Context = mock()
        val contentResolver: ContentResolver = mock()
        val providerDao: ProviderDao = mock()
        val favoriteDao: FavoriteDao = mock()
        val channelDao: ChannelDao = mock()
        val categoryRepository: CategoryRepository = mock()
        val provider = Provider(
            id = 7L,
            name = "Target",
            type = ProviderType.XTREAM_CODES,
            serverUrl = "https://example.com",
            username = "user"
        )
        whenever(context.contentResolver).thenReturn(contentResolver)
        whenever(providerDao.getAllSync()).thenReturn(listOf(provider.toEntity()))
        whenever(categoryRepository.getCategories(provider.id)).thenReturn(flowOf(emptyList()))
        whenever(channelDao.getByStreamId(provider.id, 400L)).thenReturn(
            ChannelEntity(
                id = 140L,
                streamId = 400L,
                name = "World News",
                streamUrl = "https://example.com/live/400",
                providerId = provider.id
            )
        )
        whenever(contentResolver.openInputStream(Uri.parse("content://saved-library-partial"))).thenReturn(
            ByteArrayInputStream(
                Gson().toJson(
                    BackupData(
                        providers = listOf(provider),
                        favorites = listOf(
                            Favorite(providerId = provider.id, contentId = 1L, contentType = ContentType.LIVE, remoteContentId = "400"),
                            Favorite(providerId = provider.id, contentId = 2L, contentType = ContentType.LIVE, remoteContentId = "401")
                        )
                    )
                ).toByteArray()
            )
        )

        val result = backupManagerForValidation(
            context = context,
            providerDao = providerDao,
            favoriteDao = favoriteDao,
            channelDao = channelDao,
            categoryRepository = categoryRepository,
            storedProviders = listOf(provider)
        ).importConfig(
            "content://saved-library-partial",
            BackupImportPlan(
                importPreferences = false,
                importProviders = false,
                importSavedLibrary = true,
                importPlaybackHistory = false,
                importMultiViewPresets = false,
                importRecordingSchedules = false,
                conflictStrategy = BackupConflictStrategy.REPLACE_EXISTING
            )
        )

        val imported = (result as Result.Success).data
        assertThat(imported.outcome).isEqualTo(BackupRestoreOutcome.PARTIAL)
        verify(favoriteDao, never()).deleteByProviderAndType(provider.id, ContentType.LIVE.name)
        Unit
    }

    @Test
    fun `portable export uses semantic identities instead of local provider category group and channel ids`() = runBlocking {
        val context: Context = mock()
        val preferencesRepository: PreferencesRepository = mock()
        val categoryRepository: CategoryRepository = mock()
        val virtualGroupDao: VirtualGroupDao = mock()
        val channelDao: ChannelDao = mock()
        val orderRepository: LiveChannelOrderRepository = mock()
        val provider = Provider(
            id = 2L,
            name = "Source",
            type = ProviderType.XTREAM_CODES,
            serverUrl = "https://example.com",
            username = "user"
        )
        val category = Category(
            id = 50L,
            roomId = 500L,
            name = "News",
            type = ContentType.LIVE
        )
        whenever(preferencesRepository.lastActiveProviderId).thenReturn(flowOf(provider.id))
        whenever(preferencesRepository.guideDefaultCategoryId).thenReturn(flowOf(category.id))
        whenever(preferencesRepository.promotedLiveGroupIds).thenReturn(flowOf(setOf(60L)))
        whenever(preferencesRepository.getHiddenChannelIds(provider.id)).thenReturn(flowOf(setOf(40L)))
        whenever(preferencesRepository.getHiddenCategoryIds(eq(provider.id), any())).thenReturn(flowOf(emptySet()))
        whenever(preferencesRepository.getHiddenCategoryIds(provider.id, ContentType.LIVE))
            .thenReturn(flowOf(setOf(category.id)))
        whenever(preferencesRepository.getPinnedCategoryIds(eq(provider.id), any()))
            .thenReturn(flowOf(emptySet()))
        whenever(preferencesRepository.getPinnedCategoryIds(provider.id, ContentType.LIVE))
            .thenReturn(flowOf(setOf(category.id)))
        whenever(preferencesRepository.getCategorySortMode(eq(provider.id), any()))
            .thenReturn(flowOf(com.streamvault.domain.model.CategorySortMode.DEFAULT))
        whenever(preferencesRepository.epgTimeShiftsByProvider)
            .thenReturn(flowOf(mapOf(provider.id to 30)))
        whenever(preferencesRepository.liveVariantSelections)
            .thenReturn(flowOf(mapOf("${provider.id}|news" to 400L)))
        whenever(preferencesRepository.vodVariantSelections)
            .thenReturn(flowOf(mapOf("${provider.id}|movie" to 401L)))
        whenever(categoryRepository.getCategories(provider.id)).thenReturn(flowOf(listOf(category)))
        val portableGroup = VirtualGroupEntity(
            id = 60L,
            providerId = provider.id,
            name = "My News",
            contentType = ContentType.LIVE,
            identityKey = "portable-group-key"
        )
        whenever(virtualGroupDao.getById(60L)).thenReturn(portableGroup)
        whenever(virtualGroupDao.getByType(provider.id, ContentType.LIVE.name)).thenReturn(flowOf(listOf(portableGroup)))
        whenever(channelDao.getById(40L)).thenReturn(
            ChannelEntity(
                id = 40L,
                streamId = 400L,
                name = "World News",
                streamUrl = "https://example.com/live/400",
                providerId = provider.id
            )
        )
        whenever(channelDao.getById(400L)).thenReturn(
            ChannelEntity(
                id = 400L,
                streamId = 900L,
                name = "Preferred News",
                streamUrl = "https://example.com/live/900",
                providerId = provider.id
            )
        )
        whenever(channelDao.getSecondaryMembershipsSync(provider.id)).thenReturn(emptyList())
        whenever(channelDao.getByProviderSync(provider.id)).thenReturn(listOf(
            ChannelEntity(id = 40L, streamId = 900L, name = "Preferred News", streamUrl = "https://example.com/live/900", providerId = provider.id),
            ChannelEntity(id = 41L, streamId = 801L, name = "Other News", streamUrl = "https://example.com/live/801", providerId = provider.id)
        ))
        whenever(orderRepository.observe(any())).thenAnswer { invocation ->
            val scope = invocation.getArgument<com.streamvault.domain.model.LiveChannelOrderScope>(0)
            flowOf(when (scope.categoryKey) {
                "live:favorites" -> LiveChannelOrder(LiveChannelOrderMode.MANUAL, listOf("stream:900"))
                "live:group:portable-group-key" -> LiveChannelOrder(LiveChannelOrderMode.MANUAL, listOf("stream:801"))
                else -> LiveChannelOrder()
            })
        }
        val movieDao: MovieDao = mock()
        whenever(movieDao.getById(401L)).thenReturn(
            MovieEntity(
                id = 401L,
                streamId = 801L,
                name = "Movie",
                providerId = provider.id
            )
        )

        val portable = backupManagerForValidation(
            context = context,
            preferencesRepository = preferencesRepository,
            categoryRepository = categoryRepository,
            virtualGroupDao = virtualGroupDao,
            channelDao = channelDao,
            movieDao = movieDao,
            liveChannelOrderRepository = orderRepository
        ).buildPortableProviderPreferences(listOf(provider))

        val providerReference = BackupProviderReference(
            provider.serverUrl,
            provider.username,
            providerType = provider.type
        )
        assertThat(portable.providers).containsExactly(providerReference)
        assertThat(portable.activeProvider).isEqualTo(providerReference)
        assertThat(portable.guideDefaultCategory?.remoteCategoryId).isEqualTo(50L)
        assertThat(portable.guideDefaultCategory?.name).isEqualTo("News")
        assertThat(portable.promotedLiveGroups.single().name).isEqualTo("My News")
        assertThat(portable.hiddenChannels.single().streamId).isEqualTo(400L)
        assertThat(portable.hiddenChannels.single().name).isEqualTo("World News")
        assertThat(portable.hiddenCategories.single().remoteCategoryId).isEqualTo(50L)
        assertThat(portable.pinnedCategories.single().remoteCategoryId).isEqualTo(50L)
        assertThat(portable.pinnedCategoriesSpecified).isTrue()
        assertThat(portable.epgTimeShifts.single().minutes).isEqualTo(30)
        assertThat(portable.epgTimeShiftsSpecified).isTrue()
        assertThat(portable.liveVariantSelections.single().logicalGroupId).isEqualTo("news")
        assertThat(portable.vodVariantSelections.single().rawItemId).isEqualTo(401L)
        assertThat(portable.liveChannelOrders.filter { it.isFavorites }.single().manualChannels)
            .containsExactly(PortableLiveChannelIdentity(BackupProviderReference(
                provider.serverUrl, provider.username, providerType = provider.type
            ), 900L))
        assertThat(portable.liveChannelOrders.single { it.group != null }.group?.identityKey).isEqualTo("portable-group-key")
        assertThat(portable.liveChannelOrders.single { it.group != null }.manualChannels.single().streamId).isEqualTo(801L)
        assertThat(portable.unresolvedReferences).isEmpty()
    }

    @Test
    fun `portable guide default category preserves all channels selection`() = runBlocking {
        val context: Context = mock()
        val contentResolver: ContentResolver = mock()
        val providerDao: ProviderDao = mock()
        val preferencesRepository: PreferencesRepository = mock()
        whenever(preferencesRepository.lastActiveProviderId).thenReturn(flowOf(null))
        whenever(preferencesRepository.guideDefaultCategoryId)
            .thenReturn(flowOf(com.streamvault.domain.repository.ChannelRepository.ALL_CHANNELS_ID))
        whenever(preferencesRepository.promotedLiveGroupIds).thenReturn(flowOf(emptySet()))
        whenever(preferencesRepository.epgTimeShiftsByProvider).thenReturn(flowOf(emptyMap()))
        whenever(preferencesRepository.liveVariantSelections).thenReturn(flowOf(emptyMap()))
        whenever(preferencesRepository.vodVariantSelections).thenReturn(flowOf(emptyMap()))
        whenever(preferencesRepository.vodTrackPreferencesByScope).thenReturn(flowOf(emptyMap()))

        val portable = backupManagerForValidation(
            context = context,
            preferencesRepository = preferencesRepository
        ).buildPortableProviderPreferences(emptyList())

        assertThat(portable.guideDefaultVirtualCategoryId)
            .isEqualTo(com.streamvault.domain.repository.ChannelRepository.ALL_CHANNELS_ID)
        assertThat(portable.guideDefaultCategory).isNull()
        assertThat(portable.unresolvedReferences).isEmpty()

        whenever(context.contentResolver).thenReturn(contentResolver)
        whenever(providerDao.getAllSync()).thenReturn(emptyList())
        whenever(contentResolver.openInputStream(anyOrNull())).thenReturn(
            ByteArrayInputStream(
                Gson().toJson(BackupData(portableProviderPreferences = portable)).toByteArray()
            )
        )
        val result = backupManagerForValidation(
            context = context,
            preferencesRepository = preferencesRepository,
            providerDao = providerDao
        ).importConfig("content://guide-default-all-channels", preferencesOnlyPlan())

        assertThat(result).isInstanceOf(Result.Success::class.java)
        assertThat((result as Result.Success).data.outcome).isEqualTo(BackupRestoreOutcome.COMPLETE)
        verify(preferencesRepository).setGuideDefaultCategoryId(
            com.streamvault.domain.repository.ChannelRepository.ALL_CHANNELS_ID
        )
    }

    @Test
    fun `portable live channel order remaps remote identities onto target local rows`(): Unit = runBlocking {
        val context: Context = mock()
        val contentResolver: ContentResolver = mock()
        val providerDao: ProviderDao = mock()
        val preferencesRepository: PreferencesRepository = mock()
        val categoryRepository: CategoryRepository = mock()
        val categoryDao: CategoryDao = mock()
        val channelDao: ChannelDao = mock()
        val orders: LiveChannelOrderRepository = mock()
        val sourceProvider = Provider(
            id = 2L,
            name = "Source",
            type = ProviderType.XTREAM_CODES,
            serverUrl = "https://example.com",
            username = "viewer"
        )
        val targetProvider = sourceProvider.copy(id = 9L, name = "Target")
        val providerReference = BackupProviderReference(
            sourceProvider.serverUrl,
            sourceProvider.username,
            providerType = sourceProvider.type
        )
        val category = CategoryEntity(
            id = 500L,
            categoryId = 51L,
            name = "News",
            type = ContentType.LIVE,
            providerId = targetProvider.id
        )
        val targetChannels = listOf(
            ChannelEntity(id = 801L, streamId = 800L, name = "Eight Hundred", categoryId = 51L, providerId = targetProvider.id),
            ChannelEntity(id = 902L, streamId = 900L, name = "Nine Hundred", categoryId = 51L, providerId = targetProvider.id),
            ChannelEntity(id = 1003L, streamId = 1000L, name = "New Channel", categoryId = 51L, providerId = targetProvider.id)
        )
        val backup = BackupData(
            portableProviderPreferences = PortableProviderPreferencesBackup(
                providers = listOf(providerReference),
                liveChannelOrdersSpecified = true,
                liveChannelOrders = listOf(
                    PortableLiveChannelOrderBackup(
                        provider = providerReference,
                        category = PortableCategoryReference(providerReference, "News", ContentType.LIVE, 51L),
                        mode = LiveChannelOrderMode.MANUAL.name,
                        manualChannels = listOf(
                            PortableLiveChannelIdentity(providerReference, 900L),
                            PortableLiveChannelIdentity(providerReference, 800L)
                        )
                    )
                )
            )
        )

        whenever(context.contentResolver).thenReturn(contentResolver)
        whenever(providerDao.getAllSync()).thenReturn(listOf(targetProvider.toEntity()))
        whenever(categoryRepository.getCategories(targetProvider.id)).thenReturn(
            flowOf(listOf(Category(id = 51L, name = "News", type = ContentType.LIVE)))
        )
        whenever(categoryDao.getByProviderAndTypeSync(targetProvider.id, ContentType.LIVE.name)).thenReturn(listOf(category))
        whenever(channelDao.getSecondaryMembershipsSync(targetProvider.id)).thenReturn(emptyList())
        whenever(channelDao.getByProviderSync(targetProvider.id)).thenReturn(targetChannels)
        whenever(orders.observe(any())).thenReturn(flowOf(LiveChannelOrder(catalogRevision = "catalog-token")))
        whenever(orders.save(any(), any(), any())).thenAnswer { invocation ->
            LiveChannelOrderSaveResult.Saved(invocation.getArgument<LiveChannelOrder>(2))
        }
        whenever(contentResolver.openInputStream(Uri.parse("content://portable-live-order"))).thenReturn(
            ByteArrayInputStream(Gson().toJson(backup).toByteArray())
        )

        val result = backupManagerForValidation(
            context = context,
            preferencesRepository = preferencesRepository,
            providerDao = providerDao,
            channelDao = channelDao,
            categoryRepository = categoryRepository,
            storedProviders = listOf(targetProvider),
            categoryDao = categoryDao,
            liveChannelOrderRepository = orders
        ).importConfig("content://portable-live-order", preferencesOnlyPlan())

        assertThat(result).isInstanceOf(Result.Success::class.java)
        val categoryScope = com.streamvault.domain.policy.liveChannelOrderScope(
            targetProvider,
            Category(id = 51L, name = "News", type = ContentType.LIVE)
        )
        verify(orders).save(
            eq(categoryScope),
            eq(0L),
            argThat { mode == LiveChannelOrderMode.MANUAL &&
                manualKeys == listOf("stream:900", "stream:800", "stream:1000") &&
                catalogRevision == "catalog-token" }
        )
    }

    @Test
    fun `portable favorites and custom group orders restore by stable provider and group identity`(): Unit = runBlocking {
        val context: Context = mock()
        val contentResolver: ContentResolver = mock()
        val providerDao: ProviderDao = mock()
        val preferencesRepository: PreferencesRepository = mock()
        val categoryRepository: CategoryRepository = mock()
        val channelDao: ChannelDao = mock()
        val favoriteDao: FavoriteDao = mock()
        val virtualGroupDao: VirtualGroupDao = mock()
        val orders: LiveChannelOrderRepository = mock()
        val sourceProvider = Provider(
            id = 2L, name = "Source", type = ProviderType.XTREAM_CODES,
            serverUrl = "https://example.com", username = "viewer"
        )
        val targetProvider = sourceProvider.copy(id = 9L, name = "Target")
        val providerReference = BackupProviderReference(
            sourceProvider.serverUrl, sourceProvider.username, providerType = sourceProvider.type
        )
        val targetRows = listOf(
            ChannelEntity(id = 801L, streamId = 800L, name = "Family", providerId = targetProvider.id),
            ChannelEntity(id = 902L, streamId = 900L, name = "Favorite", providerId = targetProvider.id)
        )
        val targetGroup = VirtualGroupEntity(
            id = 404L, providerId = targetProvider.id, name = "Renamed Family",
            contentType = ContentType.LIVE, identityKey = "opaque-family-key"
        )
        val portable = BackupData(
            portableProviderPreferences = PortableProviderPreferencesBackup(
                providers = listOf(providerReference),
                liveChannelOrdersSpecified = true,
                liveChannelOrders = listOf(
                    PortableLiveChannelOrderBackup(
                        provider = providerReference,
                        mode = LiveChannelOrderMode.MANUAL.name,
                        isFavorites = true,
                        manualChannels = listOf(PortableLiveChannelIdentity(providerReference, 900L))
                    ),
                    PortableLiveChannelOrderBackup(
                        provider = providerReference,
                        mode = LiveChannelOrderMode.MANUAL.name,
                        group = PortableVirtualGroupReference(
                            providerReference, "Original Family", ContentType.LIVE, "opaque-family-key"
                        ),
                        manualChannels = listOf(PortableLiveChannelIdentity(providerReference, 800L))
                    )
                )
            )
        )
        whenever(context.contentResolver).thenReturn(contentResolver)
        whenever(providerDao.getAllSync()).thenReturn(listOf(targetProvider.toEntity()))
        whenever(categoryRepository.getCategories(targetProvider.id)).thenReturn(flowOf(emptyList()))
        whenever(channelDao.getSecondaryMembershipsSync(targetProvider.id)).thenReturn(emptyList())
        whenever(channelDao.getByProviderSync(targetProvider.id)).thenReturn(targetRows)
        whenever(favoriteDao.getAllByType(targetProvider.id, ContentType.LIVE.name)).thenReturn(flowOf(listOf(
            com.streamvault.data.local.entity.FavoriteEntity(
                id = 11L, providerId = targetProvider.id, contentId = 902L,
                contentType = ContentType.LIVE, position = 0
            ),
            com.streamvault.data.local.entity.FavoriteEntity(
                id = 12L, providerId = targetProvider.id, contentId = 801L,
                contentType = ContentType.LIVE, position = 0, groupId = targetGroup.id
            )
        )))
        whenever(virtualGroupDao.getByType(targetProvider.id, ContentType.LIVE.name)).thenReturn(flowOf(listOf(targetGroup)))
        whenever(orders.observe(any())).thenReturn(flowOf(LiveChannelOrder(revision = 2L, catalogRevision = "catalog-token")))
        whenever(orders.save(any(), any(), any())).thenAnswer { invocation ->
            LiveChannelOrderSaveResult.Saved(invocation.getArgument<LiveChannelOrder>(2))
        }
        whenever(contentResolver.openInputStream(Uri.parse("content://portable-virtual-orders"))).thenReturn(
            ByteArrayInputStream(Gson().toJson(portable).toByteArray())
        )

        val result = backupManagerForValidation(
            context = context,
            preferencesRepository = preferencesRepository,
            providerDao = providerDao,
            channelDao = channelDao,
            favoriteDao = favoriteDao,
            virtualGroupDao = virtualGroupDao,
            categoryRepository = categoryRepository,
            storedProviders = listOf(targetProvider),
            liveChannelOrderRepository = orders
        ).importConfig("content://portable-virtual-orders", preferencesOnlyPlan())

        assertThat(result).isInstanceOf(Result.Success::class.java)
        assertThat((result as Result.Success).data.unresolvedReferences).isEmpty()
        val providerIdentity = com.streamvault.domain.policy.liveProviderOrderIdentity(targetProvider)
        verify(orders).save(
            eq(com.streamvault.domain.policy.liveFavoritesOrderScope(providerIdentity)),
            eq(2L),
            argThat { mode == LiveChannelOrderMode.MANUAL && manualKeys == listOf("stream:900") }
        )
        verify(orders).save(
            eq(com.streamvault.domain.policy.liveCustomGroupOrderScope(targetProvider, targetGroup.toDomain())),
            eq(2L),
            argThat { mode == LiveChannelOrderMode.MANUAL && manualKeys == listOf("stream:800") }
        )
    }

    @Test
    fun `portable combined order remaps profile and stream identities without room ids`(): Unit = runBlocking {
        val context: Context = mock()
        val contentResolver: ContentResolver = mock()
        val providerDao: ProviderDao = mock()
        val preferencesRepository: PreferencesRepository = mock()
        val categoryRepository: CategoryRepository = mock()
        val profileDao: com.streamvault.data.local.dao.CombinedM3uProfileDao = mock()
        val memberDao: com.streamvault.data.local.dao.CombinedM3uProfileMemberDao = mock()
        val channelDao: ChannelDao = mock()
        val orders: LiveChannelOrderRepository = mock()
        val sourceProvider = Provider(
            id = 2L,
            name = "Source playlist",
            type = ProviderType.M3U,
            serverUrl = "https://playlist.example.test/list.m3u"
        )
        val targetProvider = sourceProvider.copy(id = 91L, name = "Restored playlist")
        val providerReference = BackupProviderReference(
            sourceProvider.serverUrl,
            sourceProvider.username,
            providerType = sourceProvider.type
        )
        val profileIdentity = "combined-profile-portable-key"
        val portable = PortableProviderPreferencesBackup(
            providers = listOf(providerReference),
            combinedLiveChannelOrdersSpecified = true,
            combinedLiveChannelOrders = listOf(
                PortableCombinedLiveChannelOrderBackup(
                    profileIdentityKey = profileIdentity,
                    categoryKey = "live:all",
                    mode = LiveChannelOrderMode.MANUAL.name,
                    manualChannels = listOf(PortableLiveChannelIdentity(providerReference, 7401L))
                )
            )
        )
        val profile = com.streamvault.data.local.entity.CombinedM3uProfileEntity(
            id = 44L,
            identityKey = profileIdentity,
            name = "Family",
            createdAt = 1L,
            updatedAt = 2L
        )
        whenever(memberDao.getForProfileSync(profile.id)).thenReturn(listOf(
            com.streamvault.data.local.entity.CombinedM3uProfileMemberWithProvider(
                id = 1L,
                profileId = profile.id,
                providerId = targetProvider.id,
                priority = 0,
                enabled = true,
                providerName = targetProvider.name
            )
        ))
        whenever(channelDao.getSecondaryMembershipsSync(targetProvider.id)).thenReturn(emptyList())
        whenever(channelDao.getByProviderSync(targetProvider.id)).thenReturn(listOf(
            ChannelEntity(id = 405L, streamId = 7401L, name = "One", providerId = targetProvider.id)
        ))
        whenever(context.contentResolver).thenReturn(contentResolver)
        whenever(providerDao.getAllSync()).thenReturn(listOf(targetProvider.toEntity()))
        whenever(profileDao.getAll()).thenReturn(flowOf(listOf(profile)))
        whenever(categoryRepository.getCategories(targetProvider.id)).thenReturn(flowOf(emptyList()))
        whenever(orders.observe(any())).thenReturn(flowOf(LiveChannelOrder(revision = 3L)))
        whenever(orders.save(any(), any(), any())).thenAnswer { invocation ->
            LiveChannelOrderSaveResult.Saved(invocation.getArgument<LiveChannelOrder>(2))
        }
        whenever(contentResolver.openInputStream(Uri.parse("content://portable-combined-order"))).thenReturn(
            ByteArrayInputStream(Gson().toJson(BackupData(portableProviderPreferences = portable)).toByteArray())
        )

        val result = backupManagerForValidation(
            context = context,
            preferencesRepository = preferencesRepository,
            providerDao = providerDao,
            channelDao = channelDao,
            categoryRepository = categoryRepository,
            storedProviders = listOf(targetProvider),
            combinedM3uProfileDao = profileDao,
            combinedM3uProfileMemberDao = memberDao,
            liveChannelOrderRepository = orders
        ).importConfig("content://portable-combined-order", preferencesOnlyPlan())

        assertThat(result).isInstanceOf(Result.Success::class.java)
        val restored = (result as Result.Success).data
        assertThat(restored.unresolvedReferences).isEmpty()
        assertThat(restored.importedSections).contains("Preferences")
        verify(profileDao).getAll()
        val expectedScope = com.streamvault.domain.model.LiveChannelOrderScope(
            "combined:$profileIdentity",
            "live:all"
        )
        verify(orders).save(
            eq(expectedScope),
            eq(3L),
            argThat {
                mode == LiveChannelOrderMode.MANUAL &&
                    manualKeys.singleOrNull()?.matches(Regex("provider:[0-9a-f]{64}\\|stream:7401")) == true
            }
        )
    }

    @Test
    fun `legacy combined backup maps orders only to matching provider membership`() = runBlocking {
        val profiles: com.streamvault.data.local.dao.CombinedM3uProfileDao = mock()
        val members: com.streamvault.data.local.dao.CombinedM3uProfileMemberDao = mock()
        val provider = Provider(id = 7, name = "Provider", type = ProviderType.M3U, serverUrl = "https://example.test/list")
        val other = provider.copy(id = 8, serverUrl = "https://other.test/list")
        val reference = BackupProviderReference(provider.serverUrl, provider.username, providerType = provider.type)
        val source = com.streamvault.domain.manager.CombinedM3uProfileBackup(name = "Family", identityKey = "legacy-combined-1",
            members = listOf(com.streamvault.domain.manager.CombinedM3uProfileMemberBackup(reference, priority = 0)))
        val portable = PortableProviderPreferencesBackup(combinedLiveChannelOrders = listOf(
            com.streamvault.domain.manager.PortableCombinedLiveChannelOrderBackup("legacy-combined-1", "live:all", mode = "MANUAL")))
        whenever(profiles.getAll()).thenReturn(flowOf(listOf(
            com.streamvault.data.local.entity.CombinedM3uProfileEntity(id = 10, identityKey = "wrong", name = "Family"),
            com.streamvault.data.local.entity.CombinedM3uProfileEntity(id = 11, identityKey = "correct", name = "Family"))))
        whenever(members.getForProfileSync(10)).thenReturn(listOf(
            com.streamvault.data.local.entity.CombinedM3uProfileMemberWithProvider(1, 10, 8, 0, true, "Other")))
        whenever(members.getForProfileSync(11)).thenReturn(listOf(
            com.streamvault.data.local.entity.CombinedM3uProfileMemberWithProvider(2, 11, 7, 0, true, "Provider")))
        val manager = backupManagerForValidation(context = mock(), combinedM3uProfileDao = profiles,
            combinedM3uProfileMemberDao = members)
        val remapped = manager.remapLegacyCombinedOrderReferences(BackupData(combinedM3uProfiles = listOf(source)), portable, listOf(provider, other))
        assertThat(remapped.combinedLiveChannelOrders.single().profileIdentityKey).isEqualTo("correct")
        val unresolved = manager.remapLegacyCombinedOrderReferences(BackupData(), portable, listOf(provider, other))
        assertThat(unresolved.combinedLiveChannelOrders.single().profileIdentityKey).startsWith("unresolved-legacy:")
    }

    @Test
    fun `portable provider category order preserves group identity and section positions`() = runBlocking {
        val preferences: PreferencesRepository = mock()
        val categoryRepository: CategoryRepository = mock()
        val groups: VirtualGroupDao = mock()
        val provider = Provider(id = 29L, name = "Playlist", type = ProviderType.M3U, serverUrl = "https://playlist.example.test/list.m3u")
        val group = com.streamvault.data.local.entity.VirtualGroupEntity(id = 42, providerId = provider.id,
            name = "Family", identityKey = "stable-family")
        stubGuidePreferenceExport(preferences, 0L)
        whenever(categoryRepository.getCategories(provider.id)).thenReturn(flowOf(listOf(
            Category(id = 81, name = "News", type = ContentType.LIVE),
            Category(id = 82, name = "Sports", type = ContentType.LIVE)
        )))
        whenever(groups.getByType(provider.id, ContentType.LIVE.name)).thenReturn(flowOf(listOf(group)))
        whenever(preferences.getLiveCategoryOrder(provider.id)).thenReturn(flowOf(LiveCategoryOrder(
            normalIds = listOf(82, 81), pinnedIds = listOf(81),
            personalIds = listOf(-42, com.streamvault.domain.model.VirtualCategoryIds.FAVORITES)
        )))
        val portable = backupManagerForValidation(context = mock(), preferencesRepository = preferences,
            categoryRepository = categoryRepository, virtualGroupDao = groups).buildPortableProviderPreferences(listOf(provider))
        val order = portable.providerLiveCategoryOrders!!.single()
        assertThat(order.normalCategoryIds).containsExactly(82L, 81L).inOrder()
        assertThat(order.pinnedOrderCategoryIds).containsExactly(81L).inOrder()
        assertThat(order.personalKeys).containsExactly("group:stable-family", "favorites").inOrder()
    }

    @Test
    fun `portable provider category order restores group after local id remapping`() = runBlocking {
        val context: Context = mock()
        val resolver: ContentResolver = mock()
        val providerDao: ProviderDao = mock()
        val preferences: PreferencesRepository = mock()
        val categoryRepository: CategoryRepository = mock()
        val groups: VirtualGroupDao = mock()
        val provider = Provider(id = 91L, name = "Restored", type = ProviderType.M3U, serverUrl = "https://playlist.example.test/list.m3u")
        val reference = BackupProviderReference(provider.serverUrl, provider.username, providerType = provider.type)
        val portable = PortableProviderPreferencesBackup(providers = listOf(reference), providerLiveCategoryOrders = listOf(
            com.streamvault.domain.manager.PortableProviderLiveCategoryOrderBackup(reference,
                normalCategoryIds = listOf(82, 81), pinnedOrderCategoryIds = listOf(81),
                personalKeys = listOf("group:stable-family", "favorites"))
        ))
        whenever(context.contentResolver).thenReturn(resolver)
        whenever(providerDao.getAllSync()).thenReturn(listOf(provider.toEntity()))
        whenever(categoryRepository.getCategories(provider.id)).thenReturn(flowOf(listOf(
            Category(id = 81, name = "News", type = ContentType.LIVE), Category(id = 82, name = "Sports", type = ContentType.LIVE))))
        whenever(groups.getByType(provider.id, ContentType.LIVE.name)).thenReturn(flowOf(listOf(
            com.streamvault.data.local.entity.VirtualGroupEntity(id = 909, providerId = provider.id, name = "Renamed", identityKey = "stable-family"))))
        whenever(preferences.getLiveCategoryOrder(provider.id)).thenReturn(flowOf(LiveCategoryOrder(revision = 6)))
        whenever(preferences.saveLiveCategoryOrder(any(), any(), any())).thenAnswer {
            com.streamvault.domain.model.SaveLiveCategoryOrderResult.Saved(it.getArgument(2))
        }
        whenever(resolver.openInputStream(Uri.parse("content://provider-category-order"))).thenReturn(
            ByteArrayInputStream(Gson().toJson(BackupData(portableProviderPreferences = portable)).toByteArray()))
        val result = backupManagerForValidation(context = context, preferencesRepository = preferences,
            providerDao = providerDao, categoryRepository = categoryRepository, virtualGroupDao = groups,
            storedProviders = listOf(provider)).importConfig("content://provider-category-order", preferencesOnlyPlan())
        assertThat(result).isInstanceOf(Result.Success::class.java)
        val saved = argumentCaptor<LiveCategoryOrder>()
        verify(preferences).saveLiveCategoryOrder(eq(provider.id), eq(6L), saved.capture())
        assertThat(saved.firstValue.normalIds).containsExactly(82L, 81L).inOrder()
        assertThat(saved.firstValue.pinnedIds).containsExactly(81L)
        assertThat(saved.firstValue.personalIds).containsExactly(-909L, com.streamvault.domain.model.VirtualCategoryIds.FAVORITES).inOrder()
    }

    @Test
    fun `portable combined category order exports stable profile and normalized category keys`() = runBlocking {
        val preferencesRepository: PreferencesRepository = mock()
        val categoryRepository: CategoryRepository = mock()
        val profileDao: com.streamvault.data.local.dao.CombinedM3uProfileDao = mock()
        val memberDao: com.streamvault.data.local.dao.CombinedM3uProfileMemberDao = mock()
        val provider = Provider(
            id = 29L,
            name = "Playlist",
            type = ProviderType.M3U,
            serverUrl = "https://playlist.example.test/list.m3u"
        )
        val profile = com.streamvault.data.local.entity.CombinedM3uProfileEntity(
            id = 70L, identityKey = "portable-category-profile", name = "Family", createdAt = 1L, updatedAt = 2L
        )
        val news = Category(id = 81L, name = " News ", type = ContentType.LIVE)
        val sports = Category(id = 82L, name = "Sports", type = ContentType.LIVE)
        val newsId = com.streamvault.domain.model.CombinedCategoryIdentity.idForName(news.name)
        val sportsId = com.streamvault.domain.model.CombinedCategoryIdentity.idForName(sports.name)
        stubGuidePreferenceExport(preferencesRepository, 0L)
        whenever(categoryRepository.getCategories(provider.id)).thenReturn(flowOf(listOf(news, sports)))
        whenever(profileDao.getAll()).thenReturn(flowOf(listOf(profile)))
        whenever(memberDao.getForProfileSync(profile.id)).thenReturn(listOf(
            com.streamvault.data.local.entity.CombinedM3uProfileMemberWithProvider(
                id = 1L, profileId = profile.id, providerId = provider.id, priority = 0,
                enabled = true, providerName = provider.name
            )
        ))
        whenever(preferencesRepository.getCombinedLiveCategoryOrder(profile.identityKey)).thenReturn(flowOf(
            LiveCategoryOrder(
                sortMode = com.streamvault.domain.model.CategorySortMode.MANUAL,
                normalIds = listOf(newsId, sportsId),
                pinnedIds = listOf(sportsId),
                pinnedCategoryIds = setOf(sportsId)
            )
        ))

        val portable = backupManagerForValidation(
            context = mock(),
            preferencesRepository = preferencesRepository,
            categoryRepository = categoryRepository,
            combinedM3uProfileDao = profileDao,
            combinedM3uProfileMemberDao = memberDao
        ).buildPortableProviderPreferences(listOf(provider))

        val order = portable.combinedLiveCategoryOrders.single()
        assertThat(portable.combinedLiveCategoryOrdersSpecified).isTrue()
        assertThat(order.profileIdentityKey).isEqualTo(profile.identityKey)
        assertThat(order.sortMode).isEqualTo("MANUAL")
        assertThat(order.normalCategoryKeys).containsExactly("news", "sports").inOrder()
        assertThat(order.pinnedOrderCategoryKeys).containsExactly("sports")
        assertThat(order.pinnedCategoryKeys).containsExactly("sports")
        assertThat(portable.unresolvedReferences).isEmpty()
    }

    @Test
    fun `portable combined category order resolves normalized keys after local id remapping`() = runBlocking {
        val context: Context = mock()
        val contentResolver: ContentResolver = mock()
        val providerDao: ProviderDao = mock()
        val preferencesRepository: PreferencesRepository = mock()
        val categoryRepository: CategoryRepository = mock()
        val profileDao: com.streamvault.data.local.dao.CombinedM3uProfileDao = mock()
        val memberDao: com.streamvault.data.local.dao.CombinedM3uProfileMemberDao = mock()
        val sourceProvider = Provider(
            id = 2L,
            name = "Source playlist",
            type = ProviderType.M3U,
            serverUrl = "https://playlist.example.test/list.m3u"
        )
        val targetProvider = sourceProvider.copy(id = 91L, name = "Restored playlist")
        val providerReference = BackupProviderReference(
            sourceProvider.serverUrl,
            sourceProvider.username,
            providerType = sourceProvider.type
        )
        val profileIdentity = "combined-category-portable-key"
        val profile = com.streamvault.data.local.entity.CombinedM3uProfileEntity(
            id = 47L, identityKey = profileIdentity, name = "Family", createdAt = 1L, updatedAt = 2L
        )
        val news = Category(id = 901L, name = "News", type = ContentType.LIVE)
        val sports = Category(id = 902L, name = "Sports", type = ContentType.LIVE)
        val portable = PortableProviderPreferencesBackup(
            providers = listOf(providerReference),
            combinedLiveCategoryOrdersSpecified = true,
            combinedLiveCategoryOrders = listOf(
                PortableCombinedCategoryOrderBackup(
                    profileIdentityKey = profileIdentity,
                    sortMode = "MANUAL",
                    normalCategoryKeys = listOf("sports", "news"),
                    pinnedOrderCategoryKeys = listOf("news"),
                    pinnedCategoryKeys = listOf("news")
                )
            )
        )
        whenever(context.contentResolver).thenReturn(contentResolver)
        whenever(providerDao.getAllSync()).thenReturn(listOf(targetProvider.toEntity()))
        whenever(profileDao.getAll()).thenReturn(flowOf(listOf(profile)))
        whenever(memberDao.getForProfileSync(profile.id)).thenReturn(listOf(
            com.streamvault.data.local.entity.CombinedM3uProfileMemberWithProvider(
                id = 1L, profileId = profile.id, providerId = targetProvider.id, priority = 0,
                enabled = true, providerName = targetProvider.name
            )
        ))
        whenever(categoryRepository.getCategories(targetProvider.id)).thenReturn(flowOf(listOf(news, sports)))
        whenever(preferencesRepository.getCombinedLiveCategoryOrder(profileIdentity)).thenReturn(
            flowOf(LiveCategoryOrder(revision = 6L))
        )
        whenever(preferencesRepository.saveCombinedLiveCategoryOrder(any(), any(), any())).thenReturn(
            com.streamvault.domain.model.SaveLiveCategoryOrderResult.Saved(LiveCategoryOrder(revision = 7L))
        )
        whenever(contentResolver.openInputStream(Uri.parse("content://portable-combined-category-order"))).thenReturn(
            ByteArrayInputStream(Gson().toJson(BackupData(portableProviderPreferences = portable)).toByteArray())
        )

        val result = backupManagerForValidation(
            context = context,
            preferencesRepository = preferencesRepository,
            providerDao = providerDao,
            categoryRepository = categoryRepository,
            storedProviders = listOf(targetProvider),
            combinedM3uProfileDao = profileDao,
            combinedM3uProfileMemberDao = memberDao
        ).importConfig("content://portable-combined-category-order", preferencesOnlyPlan())

        assertThat(result).isInstanceOf(Result.Success::class.java)
        assertThat((result as Result.Success).data.unresolvedReferences).isEmpty()
        val capture = argumentCaptor<LiveCategoryOrder>()
        verify(preferencesRepository).saveCombinedLiveCategoryOrder(eq(profileIdentity), eq(6L), capture.capture())
        val restored = capture.firstValue
        assertThat(restored.sortMode).isEqualTo(com.streamvault.domain.model.CategorySortMode.MANUAL)
        assertThat(restored.normalIds).containsExactly(
            com.streamvault.domain.model.CombinedCategoryIdentity.idForName("Sports"),
            com.streamvault.domain.model.CombinedCategoryIdentity.idForName("News")
        ).inOrder()
        assertThat(restored.pinnedIds).containsExactly(com.streamvault.domain.model.CombinedCategoryIdentity.idForName("News"))
        assertThat(restored.pinnedCategoryIds)
            .containsExactly(com.streamvault.domain.model.CombinedCategoryIdentity.idForName("News"))
        Unit
    }

    @Test
    fun `portable combined favorites order resolves only current profile members and favorite rows`(): Unit = runBlocking {
        val context: Context = mock()
        val contentResolver: ContentResolver = mock()
        val providerDao: ProviderDao = mock()
        val favoriteDao: FavoriteDao = mock()
        val channelDao: ChannelDao = mock()
        val preferencesRepository: PreferencesRepository = mock()
        val categoryRepository: CategoryRepository = mock()
        val profileDao: com.streamvault.data.local.dao.CombinedM3uProfileDao = mock()
        val memberDao: com.streamvault.data.local.dao.CombinedM3uProfileMemberDao = mock()
        val orders: LiveChannelOrderRepository = mock()
        val sourceProvider = Provider(
            id = 2L,
            name = "Source playlist",
            type = ProviderType.M3U,
            serverUrl = "https://playlist.example.test/list.m3u"
        )
        val targetProvider = sourceProvider.copy(id = 91L, name = "Restored playlist")
        val providerReference = BackupProviderReference(
            sourceProvider.serverUrl,
            sourceProvider.username,
            providerType = sourceProvider.type
        )
        val profileIdentity = "combined-favorites-portable-key"
        val profile = com.streamvault.data.local.entity.CombinedM3uProfileEntity(
            id = 45L, identityKey = profileIdentity, name = "Family", createdAt = 1L, updatedAt = 2L
        )
        val portable = PortableProviderPreferencesBackup(
            providers = listOf(providerReference),
            combinedLiveChannelOrdersSpecified = true,
            combinedLiveChannelOrders = listOf(
                PortableCombinedLiveChannelOrderBackup(
                    profileIdentityKey = profileIdentity,
                    categoryKey = "live:favorites",
                    mode = LiveChannelOrderMode.MANUAL.name,
                    manualChannels = listOf(PortableLiveChannelIdentity(providerReference, 7401L))
                )
            )
        )
        whenever(context.contentResolver).thenReturn(contentResolver)
        whenever(providerDao.getAllSync()).thenReturn(listOf(targetProvider.toEntity()))
        whenever(profileDao.getAll()).thenReturn(flowOf(listOf(profile)))
        whenever(memberDao.getForProfileSync(profile.id)).thenReturn(listOf(
            com.streamvault.data.local.entity.CombinedM3uProfileMemberWithProvider(
                id = 1L, profileId = profile.id, providerId = targetProvider.id, priority = 0,
                enabled = true, providerName = targetProvider.name
            )
        ))
        whenever(categoryRepository.getCategories(targetProvider.id)).thenReturn(flowOf(emptyList()))
        whenever(channelDao.getSecondaryMembershipsSync(targetProvider.id)).thenReturn(emptyList())
        whenever(channelDao.getByProviderSync(targetProvider.id)).thenReturn(listOf(
            ChannelEntity(id = 405L, streamId = 7401L, name = "One", providerId = targetProvider.id)
        ))
        whenever(favoriteDao.getAllByTypeForProviders(listOf(targetProvider.id), ContentType.LIVE.name)).thenReturn(
            flowOf(listOf(com.streamvault.data.local.entity.FavoriteEntity(
                id = 1L, providerId = targetProvider.id, contentId = 405L,
                contentType = ContentType.LIVE, position = 0
            )))
        )
        whenever(orders.observe(any())).thenReturn(flowOf(LiveChannelOrder(revision = 3L)))
        whenever(orders.save(any(), any(), any())).thenAnswer { invocation ->
            LiveChannelOrderSaveResult.Saved(invocation.getArgument<LiveChannelOrder>(2))
        }
        whenever(contentResolver.openInputStream(Uri.parse("content://portable-combined-favorites-order"))).thenReturn(
            ByteArrayInputStream(Gson().toJson(BackupData(portableProviderPreferences = portable)).toByteArray())
        )

        val result = backupManagerForValidation(
            context = context,
            preferencesRepository = preferencesRepository,
            providerDao = providerDao,
            favoriteDao = favoriteDao,
            channelDao = channelDao,
            categoryRepository = categoryRepository,
            storedProviders = listOf(targetProvider),
            combinedM3uProfileDao = profileDao,
            combinedM3uProfileMemberDao = memberDao,
            liveChannelOrderRepository = orders
        ).importConfig("content://portable-combined-favorites-order", preferencesOnlyPlan())

        assertThat(result).isInstanceOf(Result.Success::class.java)
        assertThat((result as Result.Success).data.unresolvedReferences).isEmpty()
        val orderCaptor = argumentCaptor<LiveChannelOrder>()
        verify(orders).save(
            eq(com.streamvault.domain.model.LiveChannelOrderScope("combined:$profileIdentity", "live:favorites")),
            eq(3L),
            orderCaptor.capture()
        )
        assertThat(orderCaptor.firstValue.mode).isEqualTo(LiveChannelOrderMode.MANUAL)
        assertThat(orderCaptor.firstValue.manualKeys).hasSize(1)
        assertThat(orderCaptor.firstValue.manualKeys.single().substringBefore("|stream:"))
            // M3U's typed snapshot projects playlistUrl into both legacy endpoint fields.
            .isEqualTo(com.streamvault.domain.policy.liveProviderOrderIdentity(
                targetProvider.copy(m3uUrl = targetProvider.serverUrl)
            ))
        assertThat(orderCaptor.firstValue.manualKeys.single()).endsWith("|stream:7401")
    }

    @Test
    fun `portable guide favorite group remaps its local id on import`() = runBlocking {
        val context: Context = mock()
        val contentResolver: ContentResolver = mock()
        val providerDao: ProviderDao = mock()
        val virtualGroupDao: VirtualGroupDao = mock()
        val categoryRepository: CategoryRepository = mock()
        val preferencesRepository: PreferencesRepository = mock()
        val sourceProvider = Provider(
            id = 2L,
            name = "Source",
            type = ProviderType.XTREAM_CODES,
            serverUrl = "https://example.com",
            username = "user"
        )
        val sourceGroup = VirtualGroupEntity(
            id = 24L,
            providerId = sourceProvider.id,
            name = "My Guide Group",
            contentType = ContentType.LIVE,
            identityKey = "portable-guide-group"
        )
        stubGuidePreferenceExport(preferencesRepository, -sourceGroup.id)
        whenever(virtualGroupDao.getById(sourceGroup.id)).thenReturn(sourceGroup)
        whenever(categoryRepository.getCategories(sourceProvider.id)).thenReturn(flowOf(emptyList()))

        val portable = backupManagerForValidation(
            context = context,
            preferencesRepository = preferencesRepository,
            categoryRepository = categoryRepository,
            virtualGroupDao = virtualGroupDao
        ).buildPortableProviderPreferences(listOf(sourceProvider))

        assertThat(portable.guideDefaultVirtualGroup).isEqualTo(
            com.streamvault.domain.manager.PortableVirtualGroupReference(
                BackupProviderReference(
                    sourceProvider.serverUrl,
                    sourceProvider.username,
                    providerType = sourceProvider.type
                ),
                sourceGroup.name,
                ContentType.LIVE,
                "portable-guide-group"
            )
        )
        assertThat(portable.unresolvedReferences).isEmpty()

        val targetProvider = sourceProvider.copy(id = 9L, name = "Target")
        val targetGroup = sourceGroup.copy(id = 88L, providerId = targetProvider.id)
        whenever(context.contentResolver).thenReturn(contentResolver)
        whenever(providerDao.getAllSync()).thenReturn(listOf(targetProvider.toEntity()))
        whenever(virtualGroupDao.getByType(targetProvider.id, ContentType.LIVE.name))
            .thenReturn(flowOf(listOf(targetGroup)))
        whenever(categoryRepository.getCategories(targetProvider.id)).thenReturn(flowOf(emptyList()))
        whenever(contentResolver.openInputStream(anyOrNull())).thenReturn(
            ByteArrayInputStream(
                Gson().toJson(BackupData(portableProviderPreferences = portable)).toByteArray()
            )
        )

        val result = backupManagerForValidation(
            context = context,
            preferencesRepository = preferencesRepository,
            providerDao = providerDao,
            categoryRepository = categoryRepository,
            virtualGroupDao = virtualGroupDao,
            channelDao = mock<ChannelDao>().also { dao ->
                whenever(dao.getByProviderSync(targetProvider.id)).thenReturn(emptyList())
            },
            storedProviders = listOf(targetProvider)
        ).importConfig("content://guide-default-group", preferencesOnlyPlan())

        assertThat(result).isInstanceOf(Result.Success::class.java)
        val imported = (result as Result.Success).data
        assertThat(imported.unresolvedReferences).isEmpty()
        assertThat(imported.outcome).isEqualTo(BackupRestoreOutcome.COMPLETE)
        verify(virtualGroupDao).getByType(targetProvider.id, ContentType.LIVE.name)
        verify(preferencesRepository).setGuideDefaultCategoryId(-targetGroup.id)
    }

    @Test
    fun `portable home default favorite group exports by identity and remaps its local id on import`() = runBlocking {
        val context: Context = mock()
        val contentResolver: ContentResolver = mock()
        val providerDao: ProviderDao = mock()
        val virtualGroupDao: VirtualGroupDao = mock()
        val categoryRepository: CategoryRepository = mock()
        val preferencesRepository: PreferencesRepository = mock()
        val sourceProvider = Provider(
            id = 2L,
            name = "Source",
            type = ProviderType.XTREAM_CODES,
            serverUrl = "https://example.com",
            username = "user"
        )
        // The first custom group gets Room id 1, so Live TV shows it as category -1:
        // the id from the "Home default category id -1" export failure.
        val sourceGroup = VirtualGroupEntity(
            id = 1L,
            providerId = sourceProvider.id,
            name = "My Home Group",
            contentType = ContentType.LIVE,
            identityKey = "portable-home-group"
        )
        stubGuidePreferenceExport(preferencesRepository, 0L)
        whenever(virtualGroupDao.getById(sourceGroup.id)).thenReturn(sourceGroup)
        whenever(categoryRepository.getCategories(sourceProvider.id)).thenReturn(flowOf(emptyList()))

        val exporter = backupManagerForValidation(
            context = context,
            preferencesRepository = preferencesRepository,
            categoryRepository = categoryRepository,
            virtualGroupDao = virtualGroupDao
        )
        whenever(preferencesRepository.defaultCategoryId).thenReturn(flowOf(-sourceGroup.id))
        val portable = exporter.buildPortableProviderPreferences(listOf(sourceProvider))

        assertThat(portable.unresolvedReferences).isEmpty()
        assertThat(portable.homeDefaultCategorySpecified).isTrue()
        assertThat(portable.homeDefaultCategory).isNull()
        assertThat(portable.homeDefaultVirtualGroup).isEqualTo(
            com.streamvault.domain.manager.PortableVirtualGroupReference(
                BackupProviderReference(
                    sourceProvider.serverUrl,
                    sourceProvider.username,
                    providerType = sourceProvider.type
                ),
                sourceGroup.name,
                ContentType.LIVE,
                "portable-home-group"
            )
        )

        val targetProvider = sourceProvider.copy(id = 9L, name = "Target")
        val targetGroup = sourceGroup.copy(id = 88L, providerId = targetProvider.id)
        whenever(context.contentResolver).thenReturn(contentResolver)
        whenever(providerDao.getAllSync()).thenReturn(listOf(targetProvider.toEntity()))
        whenever(virtualGroupDao.getByType(targetProvider.id, ContentType.LIVE.name))
            .thenReturn(flowOf(listOf(targetGroup)))
        whenever(categoryRepository.getCategories(targetProvider.id)).thenReturn(flowOf(emptyList()))
        whenever(contentResolver.openInputStream(anyOrNull())).thenReturn(
            ByteArrayInputStream(
                Gson().toJson(BackupData(portableProviderPreferences = portable)).toByteArray()
            )
        )

        val result = backupManagerForValidation(
            context = context,
            preferencesRepository = preferencesRepository,
            providerDao = providerDao,
            categoryRepository = categoryRepository,
            virtualGroupDao = virtualGroupDao,
            channelDao = mock<ChannelDao>().also { dao ->
                whenever(dao.getByProviderSync(targetProvider.id)).thenReturn(emptyList())
            },
            storedProviders = listOf(targetProvider)
        ).importConfig("content://home-default-group", preferencesOnlyPlan())

        assertThat(result).isInstanceOf(Result.Success::class.java)
        val imported = (result as Result.Success).data
        assertThat(imported.unresolvedReferences).isEmpty()
        assertThat(imported.outcome).isEqualTo(BackupRestoreOutcome.COMPLETE)
        verify(preferencesRepository).setDefaultCategory(-targetGroup.id)
    }

    @Test
    fun `portable home default favorite group matches the device group of the same name when keys differ`() = runBlocking {
        val context: Context = mock()
        val contentResolver: ContentResolver = mock()
        val providerDao: ProviderDao = mock()
        val virtualGroupDao: VirtualGroupDao = mock()
        val categoryRepository: CategoryRepository = mock()
        val preferencesRepository: PreferencesRepository = mock()
        val sourceProvider = Provider(
            id = 2L,
            name = "Source",
            type = ProviderType.XTREAM_CODES,
            serverUrl = "https://example.com",
            username = "user"
        )
        // The first custom group gets Room id 1, so Live TV shows it as category -1:
        // the id from the "Home default category id -1" export failure.
        val sourceGroup = VirtualGroupEntity(
            id = 1L,
            providerId = sourceProvider.id,
            name = "My Home Group",
            contentType = ContentType.LIVE,
            identityKey = "portable-home-group"
        )
        stubGuidePreferenceExport(preferencesRepository, 0L)
        whenever(virtualGroupDao.getById(sourceGroup.id)).thenReturn(sourceGroup)
        whenever(categoryRepository.getCategories(sourceProvider.id)).thenReturn(flowOf(emptyList()))

        val exporter = backupManagerForValidation(
            context = context,
            preferencesRepository = preferencesRepository,
            categoryRepository = categoryRepository,
            virtualGroupDao = virtualGroupDao
        )
        whenever(preferencesRepository.defaultCategoryId).thenReturn(flowOf(-sourceGroup.id))
        val portable = exporter.buildPortableProviderPreferences(listOf(sourceProvider))

        assertThat(portable.unresolvedReferences).isEmpty()
        assertThat(portable.homeDefaultCategorySpecified).isTrue()
        assertThat(portable.homeDefaultCategory).isNull()
        assertThat(portable.homeDefaultVirtualGroup).isEqualTo(
            com.streamvault.domain.manager.PortableVirtualGroupReference(
                BackupProviderReference(
                    sourceProvider.serverUrl,
                    sourceProvider.username,
                    providerType = sourceProvider.type
                ),
                sourceGroup.name,
                ContentType.LIVE,
                "portable-home-group"
            )
        )

        val targetProvider = sourceProvider.copy(id = 9L, name = "Target")
        // "Keep existing" merges into the device's own group, which has its own identity key.
        val targetGroup = sourceGroup.copy(
            id = 88L,
            providerId = targetProvider.id,
            name = "my home group",
            identityKey = "device-group"
        )
        whenever(context.contentResolver).thenReturn(contentResolver)
        whenever(providerDao.getAllSync()).thenReturn(listOf(targetProvider.toEntity()))
        whenever(virtualGroupDao.getByType(targetProvider.id, ContentType.LIVE.name))
            .thenReturn(flowOf(listOf(targetGroup)))
        whenever(categoryRepository.getCategories(targetProvider.id)).thenReturn(flowOf(emptyList()))
        whenever(contentResolver.openInputStream(anyOrNull())).thenReturn(
            ByteArrayInputStream(
                Gson().toJson(BackupData(portableProviderPreferences = portable)).toByteArray()
            )
        )

        val result = backupManagerForValidation(
            context = context,
            preferencesRepository = preferencesRepository,
            providerDao = providerDao,
            categoryRepository = categoryRepository,
            virtualGroupDao = virtualGroupDao,
            channelDao = mock<ChannelDao>().also { dao ->
                whenever(dao.getByProviderSync(targetProvider.id)).thenReturn(emptyList())
            },
            storedProviders = listOf(targetProvider)
        ).importConfig("content://home-default-group", preferencesOnlyPlan())

        assertThat(result).isInstanceOf(Result.Success::class.java)
        val imported = (result as Result.Success).data
        assertThat(imported.unresolvedReferences).isEmpty()
        assertThat(imported.outcome).isEqualTo(BackupRestoreOutcome.COMPLETE)
        verify(preferencesRepository).setDefaultCategory(-targetGroup.id)
    }

    @Test
    fun `missing default hidden and pinned categories are kept by id until the catalog is loaded`() = runBlocking {
        val categoryRepository: CategoryRepository = mock()
        val preferencesRepository: PreferencesRepository = mock()
        val provider = Provider(
            id = 2L,
            name = "Source",
            type = ProviderType.XTREAM_CODES,
            serverUrl = "https://example.com",
            username = "user"
        )
        val manager = backupManagerForValidation(
            context = mock(),
            preferencesRepository = preferencesRepository,
            categoryRepository = categoryRepository
        )
        stubGuidePreferenceExport(preferencesRepository, 7L)
        whenever(preferencesRepository.lastActiveProviderId).thenReturn(flowOf(provider.id))
        whenever(preferencesRepository.defaultCategoryId).thenReturn(flowOf(8L))
        whenever(preferencesRepository.getHiddenCategoryIds(provider.id, ContentType.LIVE)).thenReturn(flowOf(setOf(5L)))
        whenever(preferencesRepository.getPinnedCategoryIds(provider.id, ContentType.LIVE)).thenReturn(flowOf(setOf(6L)))

        whenever(categoryRepository.getCategories(provider.id)).thenReturn(flowOf(emptyList()))
        val unloaded = manager.buildPortableProviderPreferences(listOf(provider))
        assertThat(unloaded.hiddenCategories.map { it.remoteCategoryId }).containsExactly(5L)
        assertThat(unloaded.pinnedCategories.map { it.remoteCategoryId }).containsExactly(6L)
        assertThat(unloaded.guideDefaultCategory?.remoteCategoryId).isEqualTo(7L)
        assertThat(unloaded.homeDefaultCategory?.remoteCategoryId).isEqualTo(8L)
        assertThat(unloaded.unresolvedReferences).isEmpty()

        whenever(categoryRepository.getCategories(provider.id)).thenReturn(
            flowOf(listOf(com.streamvault.domain.model.Category(id = 1L, name = "News", type = ContentType.LIVE)))
        )
        val loaded = manager.buildPortableProviderPreferences(listOf(provider))
        assertThat(loaded.hiddenCategories).isEmpty()
        assertThat(loaded.pinnedCategories).isEmpty()
        assertThat(loaded.guideDefaultCategory).isNull()
        assertThat(loaded.homeDefaultCategory).isNull()
        assertThat(loaded.unresolvedReferences).hasSize(2)
    }

    @Test
    fun `stale home and guide default categories are left out instead of failing export`() = runBlocking {
        val context: Context = mock()
        val virtualGroupDao: VirtualGroupDao = mock()
        val categoryRepository: CategoryRepository = mock()
        val preferencesRepository: PreferencesRepository = mock()
        val provider = Provider(
            id = 2L,
            name = "Source",
            type = ProviderType.XTREAM_CODES,
            serverUrl = "https://example.com",
            username = "user"
        )
        // Both selections point at a custom group that has since been deleted.
        stubGuidePreferenceExport(preferencesRepository, -7L)
        whenever(virtualGroupDao.getById(7L)).thenReturn(null)
        whenever(categoryRepository.getCategories(provider.id)).thenReturn(flowOf(emptyList()))

        val exporter = backupManagerForValidation(
            context = context,
            preferencesRepository = preferencesRepository,
            categoryRepository = categoryRepository,
            virtualGroupDao = virtualGroupDao
        )
        whenever(preferencesRepository.defaultCategoryId).thenReturn(flowOf(-7L))
        val portable = exporter.buildPortableProviderPreferences(listOf(provider))

        assertThat(portable.unresolvedReferences).isEmpty()
        assertThat(portable.homeDefaultCategorySpecified).isFalse()
        assertThat(portable.homeDefaultVirtualGroup).isNull()
        assertThat(portable.homeDefaultCategory).isNull()
        assertThat(portable.guideDefaultCategorySpecified).isFalse()
        assertThat(portable.guideDefaultVirtualGroup).isNull()
        assertThat(portable.guideDefaultCategory).isNull()
    }

    @Test
    fun `portable guide combined category restores from its stable name`() = runBlocking {
        val context: Context = mock()
        val contentResolver: ContentResolver = mock()
        val providerDao: ProviderDao = mock()
        val categoryRepository: CategoryRepository = mock()
        val preferencesRepository: PreferencesRepository = mock()
        val memberDao: com.streamvault.data.local.dao.CombinedM3uProfileMemberDao = mock()
        val sourceProvider = Provider(
            id = 2L,
            name = "Source",
            type = ProviderType.XTREAM_CODES,
            serverUrl = "https://example.com",
            username = "user"
        )
        val category = Category(id = 50L, name = "Sports", type = ContentType.LIVE)
        val categoryId = com.streamvault.domain.model.CombinedCategoryIdentity.idForName(category.name)
        stubGuidePreferenceExport(preferencesRepository, categoryId)
        whenever(preferencesRepository.activeLiveSource).thenReturn(
            flowOf(com.streamvault.domain.model.ActiveLiveSource.CombinedM3uSource(31L))
        )
        whenever(categoryRepository.getCategories(sourceProvider.id)).thenReturn(flowOf(listOf(category)))
        whenever(memberDao.getForProfileSync(31L)).thenReturn(
            listOf(
                com.streamvault.data.local.entity.CombinedM3uProfileMemberWithProvider(
                    id = 1L,
                    profileId = 31L,
                    providerId = sourceProvider.id,
                    priority = 0,
                    enabled = true,
                    providerName = sourceProvider.name
                )
            )
        )

        val portable = backupManagerForValidation(
            context = context,
            preferencesRepository = preferencesRepository,
            categoryRepository = categoryRepository,
            combinedM3uProfileMemberDao = memberDao
        ).buildPortableProviderPreferences(listOf(sourceProvider))

        assertThat(portable.guideDefaultCombinedCategoryName).isEqualTo("Sports")
        assertThat(portable.guideDefaultCategory).isNull()
        assertThat(portable.unresolvedReferences).isEmpty()

        whenever(context.contentResolver).thenReturn(contentResolver)
        whenever(providerDao.getAllSync()).thenReturn(listOf(sourceProvider.toEntity()))
        whenever(categoryRepository.getCategories(sourceProvider.id)).thenReturn(flowOf(listOf(category)))
        whenever(contentResolver.openInputStream(anyOrNull())).thenReturn(
            ByteArrayInputStream(
                Gson().toJson(BackupData(portableProviderPreferences = portable)).toByteArray()
            )
        )
        val channelDao: ChannelDao = mock()
        whenever(channelDao.getSecondaryMembershipsSync(sourceProvider.id)).thenReturn(emptyList())
        whenever(channelDao.getByProviderSync(sourceProvider.id)).thenReturn(emptyList())

        val result = backupManagerForValidation(
            context = context,
            preferencesRepository = preferencesRepository,
            providerDao = providerDao,
            categoryRepository = categoryRepository,
            channelDao = channelDao,
            storedProviders = listOf(sourceProvider)
        ).importConfig("content://guide-default-combined", preferencesOnlyPlan())

        assertThat(result).isInstanceOf(Result.Success::class.java)
        assertThat((result as Result.Success).data.outcome).isEqualTo(BackupRestoreOutcome.COMPLETE)
        assertThat((result as Result.Success).data.unresolvedReferences).isEmpty()
        verify(preferencesRepository).setGuideDefaultCategoryId(categoryId)
    }

    /** Two M3U members of a combined profile whose categories share the raw name "News". */
    private class SplitCombinedFixture(
        mergeLiveCategories: Boolean = false,
        providerBName: String = "Playlist B",
        realOrders: LiveChannelOrderRepository? = null
    ) {
        val providerA = Provider(
            id = 29L, name = "Playlist A", type = ProviderType.M3U,
            serverUrl = "https://a.example.test/list.m3u", m3uUrl = "https://a.example.test/list.m3u", createdAt = 1L
        )
        val providerB = Provider(
            id = 30L, name = providerBName, type = ProviderType.M3U,
            serverUrl = "https://b.example.test/list.m3u", m3uUrl = "https://b.example.test/list.m3u", createdAt = 1L
        )
        val refA = BackupProviderReference(providerA.serverUrl, providerA.username, providerType = providerA.type)
        val refB = BackupProviderReference(providerB.serverUrl, providerB.username, providerType = providerB.type)
        val profile = com.streamvault.data.local.entity.CombinedM3uProfileEntity(
            id = 70L, identityKey = "split-profile", name = "Family", createdAt = 1L, updatedAt = 2L,
            mergeLiveCategories = mergeLiveCategories
        )
        val newsA = Category(id = 81L, name = "News", type = ContentType.LIVE)
        val sportsA = Category(id = 82L, name = "Sports", type = ContentType.LIVE)
        val newsB = Category(id = 91L, name = "News", type = ContentType.LIVE)
        val newsAName = "Playlist A › News"
        val sportsAName = "Playlist A › Sports"
        val newsBName = "$providerBName › News"
        val newsAId = com.streamvault.domain.model.CombinedCategoryIdentity.idForName(newsAName)
        val sportsAId = com.streamvault.domain.model.CombinedCategoryIdentity.idForName(sportsAName)
        val newsBId = com.streamvault.domain.model.CombinedCategoryIdentity.idForName(newsBName)
        val newsAScope = com.streamvault.domain.model.LiveChannelOrderScope(
            "combined:split-profile",
            "live:category:${com.streamvault.domain.model.CombinedCategoryIdentity.keyForName(newsAName)}"
        )
        val identityA = com.streamvault.domain.policy.liveProviderOrderIdentity(providerA)
        val preferencesRepository: PreferencesRepository = mock()
        val orders: LiveChannelOrderRepository = realOrders ?: mock()
        val categoryRepository: CategoryRepository = mock()
        val profileDao: com.streamvault.data.local.dao.CombinedM3uProfileDao = mock()
        val memberDao: com.streamvault.data.local.dao.CombinedM3uProfileMemberDao = mock()

        init {
            runBlocking {
                whenever(profileDao.getAll()).thenReturn(flowOf(listOf(profile)))
                whenever(memberDao.getForProfileSync(profile.id)).thenReturn(
                    listOf(
                        com.streamvault.data.local.entity.CombinedM3uProfileMemberWithProvider(
                            id = 1L, profileId = profile.id, providerId = providerA.id, priority = 0,
                            enabled = true, providerName = providerA.name
                        ),
                        com.streamvault.data.local.entity.CombinedM3uProfileMemberWithProvider(
                            id = 2L, profileId = profile.id, providerId = providerB.id, priority = 1,
                            enabled = true, providerName = providerB.name
                        )
                    )
                )
                whenever(categoryRepository.getCategories(providerA.id)).thenReturn(flowOf(listOf(newsA, sportsA)))
                whenever(categoryRepository.getCategories(providerB.id)).thenReturn(flowOf(listOf(newsB)))
                whenever(preferencesRepository.getCombinedLiveCategoryOrder(profile.identityKey)).thenReturn(
                    flowOf(
                        LiveCategoryOrder(
                            sortMode = com.streamvault.domain.model.CategorySortMode.MANUAL,
                            // Playlists named alike share the id of a category name.
                            normalIds = listOf(newsBId, newsAId, sportsAId).distinct(),
                            pinnedIds = listOf(sportsAId),
                            pinnedCategoryIds = setOf(sportsAId),
                            revision = 6L
                        )
                    )
                )
                if (realOrders == null) {
                whenever(orders.observe(any())).thenReturn(flowOf(LiveChannelOrder()))
                whenever(orders.observe(eq(newsAScope))).thenReturn(
                    flowOf(LiveChannelOrder(LiveChannelOrderMode.MANUAL, listOf("$identityA|stream:7401"), revision = 3L))
                )
                whenever(orders.save(any(), any(), any())).thenAnswer { invocation ->
                    LiveChannelOrderSaveResult.Saved(invocation.getArgument<LiveChannelOrder>(2))
                }
                }
                whenever(preferencesRepository.saveCombinedLiveCategoryOrder(any(), any(), any())).thenReturn(
                    com.streamvault.domain.model.SaveLiveCategoryOrderResult.Saved(LiveCategoryOrder(revision = 7L))
                )
            }
        }

        val references get() = mapOf(providerA.id to refA, providerB.id to refB)
    }

    private fun SplitCombinedFixture.exportManager(context: Context) = backupManagerForValidation(
        context = context,
        preferencesRepository = preferencesRepository,
        categoryRepository = categoryRepository,
        combinedM3uProfileDao = profileDao,
        combinedM3uProfileMemberDao = memberDao,
        liveChannelOrderRepository = orders
    )

    @Test
    fun `same-named split categories keep their own channel order through a backup`() = runBlocking<Unit> {
        // In memory: a file store cannot replace its file in a plain JVM test on Windows.
        class MemoryStore : androidx.datastore.core.DataStore<androidx.datastore.preferences.core.Preferences> {
            override val data = kotlinx.coroutines.flow.MutableStateFlow(
                androidx.datastore.preferences.core.emptyPreferences()
            )
            override suspend fun updateData(
                transform: suspend (androidx.datastore.preferences.core.Preferences) ->
                androidx.datastore.preferences.core.Preferences
            ) = transform(data.value).also { data.value = it }
        }
        fun orderStore(): LiveChannelOrderRepository =
            com.streamvault.data.repository.LiveChannelOrderRepositoryImpl(MemoryStore())
        val sourceOrders = orderStore()
        val source = SplitCombinedFixture(providerBName = "Playlist A", realOrders = sourceOrders)
        val identityB = com.streamvault.domain.policy.liveProviderOrderIdentity(source.providerB)
        val shared = source.newsAScope
        val scopeA = shared.copy(categoryKey = "${shared.categoryKey}\u0000${source.identityA}:81")
        val scopeB = shared.copy(categoryKey = "${shared.categoryKey}\u0000$identityB:91")
        // Saved by an earlier version: one order for both categories.
        sourceOrders.initializeIfAbsent(shared, LiveChannelOrder(
            LiveChannelOrderMode.MANUAL, listOf("${source.identityA}|stream:7401", "$identityB|stream:7501")
        ))
        val context: Context = mock()
        whenever(context.getString(any<Int>())).thenReturn("live order issue")
        val providers = listOf(source.providerA, source.providerB)
        val unresolved = mutableListOf<String>()
        val exporter = source.exportManager(context)
        exporter.buildCombinedLiveChannelOrderBackups(providers, source.references, unresolved)
        val chosen = sourceOrders.observe(scopeB).first()
        sourceOrders.save(scopeB, chosen.revision, chosen.copy(mode = LiveChannelOrderMode.TITLE_ASC))
        val exported = exporter.buildCombinedLiveChannelOrderBackups(providers, source.references, unresolved)!!
        assertThat(unresolved).isEmpty()
        assertThat(exported.map { it.categoryRemoteId }).containsExactly(81L, 91L, null).inOrder()

        suspend fun restore(orders: List<com.streamvault.domain.manager.PortableCombinedLiveChannelOrderBackup>):
            LiveChannelOrderRepository {
            val targetOrders = orderStore()
            val target = SplitCombinedFixture(providerBName = "Playlist A", realOrders = targetOrders)
            val contentResolver: ContentResolver = mock()
            val providerDao: ProviderDao = mock()
            val channelDao: ChannelDao = mock()
            val portable = PortableProviderPreferencesBackup(
                providers = listOf(target.refA, target.refB),
                combinedLiveChannelOrdersSpecified = true,
                combinedLiveChannelOrders = orders
            )
            whenever(context.contentResolver).thenReturn(contentResolver)
            whenever(providerDao.getAllSync()).thenReturn(listOf(target.providerA.toEntity(), target.providerB.toEntity()))
            whenever(channelDao.getSecondaryMembershipsSync(any())).thenReturn(emptyList())
            whenever(channelDao.getByProviderSync(target.providerA.id)).thenReturn(listOf(
                ChannelEntity(id = 405L, streamId = 7401L, name = "One", categoryId = 81L, providerId = target.providerA.id)
            ))
            whenever(channelDao.getByProviderSync(target.providerB.id)).thenReturn(listOf(
                ChannelEntity(id = 505L, streamId = 7501L, name = "Two", categoryId = 91L, providerId = target.providerB.id)
            ))
            whenever(contentResolver.openInputStream(Uri.parse("content://same-named"))).thenReturn(
                ByteArrayInputStream(Gson().toJson(BackupData(portableProviderPreferences = portable)).toByteArray())
            )
            val result = backupManagerForValidation(
                context = context,
                preferencesRepository = target.preferencesRepository,
                providerDao = providerDao,
                channelDao = channelDao,
                categoryRepository = target.categoryRepository,
                storedProviders = providers,
                combinedM3uProfileDao = target.profileDao,
                combinedM3uProfileMemberDao = target.memberDao,
                liveChannelOrderRepository = targetOrders
            ).importConfig("content://same-named", preferencesOnlyPlan())
            assertThat((result as Result.Success).data.unresolvedReferences).isEmpty()
            return targetOrders
        }

        val restored = restore(exported)
        assertThat(restored.observe(scopeA).first().mode).isEqualTo(LiveChannelOrderMode.MANUAL)
        assertThat(restored.observe(scopeA).first().manualKeys).containsExactly("${source.identityA}|stream:7401")
        assertThat(restored.observe(scopeB).first().mode).isEqualTo(LiveChannelOrderMode.TITLE_ASC)

        // An earlier backup holds one order per name, which both categories take.
        val old = restore(listOf(exported.last()))
        assertThat(old.observe(scopeA).first().manualKeys).containsExactly("${source.identityA}|stream:7401")
        assertThat(old.observe(scopeB).first().manualKeys).containsExactly("$identityB|stream:7501")
    }

    @Test
    fun `split combined profile exports composed category names for order pins and channel order`() = runBlocking {
        val fixture = SplitCombinedFixture()
        val context: Context = mock()
        whenever(context.getString(any<Int>())).thenReturn("live order issue")
        val manager = fixture.exportManager(context)
        val unresolved = mutableListOf<String>()
        val providers = listOf(fixture.providerA, fixture.providerB)

        val channelOrders = manager.buildCombinedLiveChannelOrderBackups(providers, fixture.references, unresolved)!!
        val categoryOrders = manager.buildCombinedCategoryOrderBackups(providers, unresolved)!!

        assertThat(unresolved).isEmpty()
        val channelOrder = channelOrders.single()
        assertThat(channelOrder.profileIdentityKey).isEqualTo("split-profile")
        assertThat(channelOrder.categoryKey).isEqualTo("live:category:playlist a › news")
        assertThat(channelOrder.categoryName).isEqualTo(fixture.newsAName)
        assertThat(channelOrder.mode).isEqualTo(LiveChannelOrderMode.MANUAL.name)
        assertThat(channelOrder.manualChannels).containsExactly(PortableLiveChannelIdentity(fixture.refA, 7401L))
        val categoryOrder = categoryOrders.single()
        assertThat(categoryOrder.normalCategoryKeys)
            .containsExactly("playlist b › news", "playlist a › news", "playlist a › sports").inOrder()
        assertThat(categoryOrder.pinnedOrderCategoryKeys).containsExactly("playlist a › sports")
        assertThat(categoryOrder.pinnedCategoryKeys).containsExactly("playlist a › sports")
        Unit
    }

    @Test
    fun `split combined profile restores composed category order pins and channel order`() = runBlocking {
        val fixture = SplitCombinedFixture()
        val context: Context = mock()
        val contentResolver: ContentResolver = mock()
        val providerDao: ProviderDao = mock()
        val channelDao: ChannelDao = mock()
        whenever(context.getString(any<Int>())).thenReturn("live order issue")
        val providers = listOf(fixture.providerA, fixture.providerB)
        val unresolvedOnExport = mutableListOf<String>()
        val exporter = fixture.exportManager(context)
        val exportedChannelOrders = exporter
            .buildCombinedLiveChannelOrderBackups(providers, fixture.references, unresolvedOnExport)!!
        val exportedCategoryOrders = exporter.buildCombinedCategoryOrderBackups(providers, unresolvedOnExport)!!
        assertThat(unresolvedOnExport).isEmpty()
        // A same-named "News" channel from the other provider must not bind to Playlist A's scope.
        val channelOrders = exportedChannelOrders.map {
            it.copy(manualChannels = it.manualChannels + PortableLiveChannelIdentity(fixture.refB, 7401L))
        }
        val portable = PortableProviderPreferencesBackup(
            providers = listOf(fixture.refA, fixture.refB),
            combinedLiveChannelOrdersSpecified = true,
            combinedLiveChannelOrders = channelOrders,
            combinedLiveCategoryOrdersSpecified = true,
            combinedLiveCategoryOrders = exportedCategoryOrders
        )
        whenever(context.contentResolver).thenReturn(contentResolver)
        whenever(providerDao.getAllSync()).thenReturn(listOf(fixture.providerA.toEntity(), fixture.providerB.toEntity()))
        whenever(channelDao.getSecondaryMembershipsSync(fixture.providerA.id)).thenReturn(emptyList())
        whenever(channelDao.getSecondaryMembershipsSync(fixture.providerB.id)).thenReturn(emptyList())
        whenever(channelDao.getByProviderSync(fixture.providerA.id)).thenReturn(
            listOf(ChannelEntity(id = 405L, streamId = 7401L, name = "One", categoryId = 81L, providerId = fixture.providerA.id))
        )
        whenever(channelDao.getByProviderSync(fixture.providerB.id)).thenReturn(
            listOf(ChannelEntity(id = 505L, streamId = 7401L, name = "One B", categoryId = 91L, providerId = fixture.providerB.id))
        )
        whenever(contentResolver.openInputStream(Uri.parse("content://split-combined-order"))).thenReturn(
            ByteArrayInputStream(Gson().toJson(BackupData(portableProviderPreferences = portable)).toByteArray())
        )

        val result = backupManagerForValidation(
            context = context,
            preferencesRepository = fixture.preferencesRepository,
            providerDao = providerDao,
            channelDao = channelDao,
            categoryRepository = fixture.categoryRepository,
            storedProviders = providers,
            combinedM3uProfileDao = fixture.profileDao,
            combinedM3uProfileMemberDao = fixture.memberDao,
            liveChannelOrderRepository = fixture.orders
        ).importConfig("content://split-combined-order", preferencesOnlyPlan())

        assertThat(result).isInstanceOf(Result.Success::class.java)
        assertThat((result as Result.Success).data.unresolvedReferences).isEmpty()
        val categoryCapture = argumentCaptor<LiveCategoryOrder>()
        verify(fixture.preferencesRepository)
            .saveCombinedLiveCategoryOrder(eq("split-profile"), eq(6L), categoryCapture.capture())
        val restoredCategories = categoryCapture.firstValue
        assertThat(restoredCategories.sortMode).isEqualTo(com.streamvault.domain.model.CategorySortMode.MANUAL)
        assertThat(restoredCategories.normalIds)
            .containsExactly(fixture.newsBId, fixture.newsAId, fixture.sportsAId).inOrder()
        assertThat(restoredCategories.pinnedIds).containsExactly(fixture.sportsAId)
        assertThat(restoredCategories.pinnedCategoryIds).containsExactly(fixture.sportsAId)
        val orderCapture = argumentCaptor<LiveChannelOrder>()
        verify(fixture.orders).save(eq(fixture.newsAScope), eq(3L), orderCapture.capture())
        assertThat(orderCapture.firstValue.mode).isEqualTo(LiveChannelOrderMode.MANUAL)
        assertThat(orderCapture.firstValue.manualKeys).containsExactly("${fixture.identityA}|stream:7401")
        Unit
    }

    @Test
    fun `raw category order saved from a merged profile is not applied to a split profile`() = runBlocking {
        val fixture = SplitCombinedFixture()
        val context: Context = mock()
        val contentResolver: ContentResolver = mock()
        val providerDao: ProviderDao = mock()
        whenever(context.getString(any<Int>())).thenReturn("live order issue")
        val portable = PortableProviderPreferencesBackup(
            providers = listOf(fixture.refA, fixture.refB),
            combinedLiveCategoryOrdersSpecified = true,
            combinedLiveCategoryOrders = listOf(
                PortableCombinedCategoryOrderBackup(
                    profileIdentityKey = "split-profile",
                    sortMode = "MANUAL",
                    normalCategoryKeys = listOf("sports", "news"),
                    pinnedOrderCategoryKeys = listOf("news"),
                    pinnedCategoryKeys = listOf("news")
                )
            )
        )
        whenever(context.contentResolver).thenReturn(contentResolver)
        whenever(providerDao.getAllSync()).thenReturn(listOf(fixture.providerA.toEntity(), fixture.providerB.toEntity()))
        whenever(contentResolver.openInputStream(Uri.parse("content://split-combined-raw-order"))).thenReturn(
            ByteArrayInputStream(Gson().toJson(BackupData(portableProviderPreferences = portable)).toByteArray())
        )

        val result = backupManagerForValidation(
            context = context,
            preferencesRepository = fixture.preferencesRepository,
            providerDao = providerDao,
            categoryRepository = fixture.categoryRepository,
            storedProviders = listOf(fixture.providerA, fixture.providerB),
            combinedM3uProfileDao = fixture.profileDao,
            combinedM3uProfileMemberDao = fixture.memberDao
        ).importConfig("content://split-combined-raw-order", preferencesOnlyPlan())

        assertThat(result).isInstanceOf(Result.Success::class.java)
        assertThat((result as Result.Success).data.unresolvedReferences).contains("live order issue")
        verify(fixture.preferencesRepository, never()).saveCombinedLiveCategoryOrder(any(), any(), any())
        Unit
    }

    @Test
    fun `portable guide combined category in a split profile exports its composed name`() = runBlocking {
        val context: Context = mock()
        val preferencesRepository: PreferencesRepository = mock()
        val categoryRepository: CategoryRepository = mock()
        val profileDao: com.streamvault.data.local.dao.CombinedM3uProfileDao = mock()
        val memberDao: com.streamvault.data.local.dao.CombinedM3uProfileMemberDao = mock()
        val provider = Provider(
            id = 2L, name = "Source", type = ProviderType.M3U,
            serverUrl = "https://source.example.test/list.m3u", m3uUrl = "https://source.example.test/list.m3u"
        )
        val profile = com.streamvault.data.local.entity.CombinedM3uProfileEntity(
            id = 31L, identityKey = "split-guide-profile", name = "Family", createdAt = 1L, updatedAt = 2L,
            mergeLiveCategories = false
        )
        val category = Category(id = 50L, name = "Sports", type = ContentType.LIVE)
        val composedId = com.streamvault.domain.model.CombinedCategoryIdentity.idForName("Source › Sports")
        stubGuidePreferenceExport(preferencesRepository, composedId)
        whenever(preferencesRepository.activeLiveSource).thenReturn(
            flowOf(com.streamvault.domain.model.ActiveLiveSource.CombinedM3uSource(profile.id))
        )
        whenever(preferencesRepository.getCombinedLiveCategoryOrder(profile.identityKey)).thenReturn(
            flowOf(LiveCategoryOrder())
        )
        whenever(categoryRepository.getCategories(provider.id)).thenReturn(flowOf(listOf(category)))
        whenever(profileDao.getById(profile.id)).thenReturn(profile)
        whenever(profileDao.getAll()).thenReturn(flowOf(listOf(profile)))
        whenever(memberDao.getForProfileSync(profile.id)).thenReturn(
            listOf(
                com.streamvault.data.local.entity.CombinedM3uProfileMemberWithProvider(
                    id = 1L, profileId = profile.id, providerId = provider.id, priority = 0,
                    enabled = true, providerName = provider.name
                )
            )
        )

        val portable = backupManagerForValidation(
            context = context,
            preferencesRepository = preferencesRepository,
            categoryRepository = categoryRepository,
            combinedM3uProfileDao = profileDao,
            combinedM3uProfileMemberDao = memberDao
        ).buildPortableProviderPreferences(listOf(provider))

        assertThat(portable.guideDefaultCombinedCategoryName).isEqualTo("Source › Sports")
        assertThat(portable.guideDefaultCategory).isNull()
        assertThat(portable.unresolvedReferences).isEmpty()
    }

    @Test
    fun `combined profile backup without source options restores as merge on with movies and series off`() = runBlocking {
        val provider = Provider(
            id = 29L, name = "Playlist", type = ProviderType.M3U,
            serverUrl = "https://playlist.example.test/list.m3u", m3uUrl = "https://playlist.example.test/list.m3u"
        )
        val reference = BackupProviderReference(provider.serverUrl, provider.username, providerType = provider.type)
        val profileDao: com.streamvault.data.local.dao.CombinedM3uProfileDao = mock()
        val memberDao: com.streamvault.data.local.dao.CombinedM3uProfileMemberDao = mock()
        whenever(profileDao.getAll()).thenReturn(flowOf(emptyList()))
        whenever(profileDao.insert(any())).thenReturn(5L)
        // A backup written before the source options existed has none of the three keys.
        val json = Gson().toJsonTree(
            CombinedM3uProfileBackup(
                name = "Family",
                identityKey = "pre-options-profile",
                members = listOf(CombinedM3uProfileMemberBackup(reference, priority = 0))
            )
        ).asJsonObject.apply {
            remove("mergeLiveCategories")
            remove("includeMovies")
            remove("includeSeries")
        }
        val backup = Gson().fromJson(json, CombinedM3uProfileBackup::class.java)
        assertThat(backup.mergeLiveCategories).isNull()
        assertThat(backup.includeMovies).isNull()
        assertThat(backup.includeSeries).isNull()

        val unresolved = backupManagerForValidation(
            context = mock(),
            combinedM3uProfileDao = profileDao,
            combinedM3uProfileMemberDao = memberDao
        ).restoreCombinedM3uProfiles(listOf(backup), null, listOf(provider), BackupConflictStrategy.REPLACE_EXISTING)

        assertThat(unresolved).isEmpty()
        val captor = argumentCaptor<com.streamvault.data.local.entity.CombinedM3uProfileEntity>()
        verify(profileDao).insert(captor.capture())
        assertThat(captor.firstValue.identityKey).isEqualTo("pre-options-profile")
        assertThat(captor.firstValue.mergeLiveCategories).isTrue()
        assertThat(captor.firstValue.includeMovies).isFalse()
        assertThat(captor.firstValue.includeSeries).isFalse()
    }

    @Test
    fun `combined profile source options survive an export and restore round trip`() = runBlocking {
        val provider = Provider(
            id = 29L, name = "Playlist", type = ProviderType.M3U,
            serverUrl = "https://playlist.example.test/list.m3u", m3uUrl = "https://playlist.example.test/list.m3u"
        )
        val profile = com.streamvault.data.local.entity.CombinedM3uProfileEntity(
            id = 70L, identityKey = "options-profile", name = "Family", createdAt = 1L, updatedAt = 2L,
            mergeLiveCategories = false, includeMovies = true, includeSeries = true
        )
        val exportProfileDao: com.streamvault.data.local.dao.CombinedM3uProfileDao = mock()
        val exportMemberDao: com.streamvault.data.local.dao.CombinedM3uProfileMemberDao = mock()
        whenever(exportProfileDao.getAll()).thenReturn(flowOf(listOf(profile)))
        whenever(exportMemberDao.getForProfileSync(profile.id)).thenReturn(
            listOf(
                com.streamvault.data.local.entity.CombinedM3uProfileMemberWithProvider(
                    id = 1L, profileId = profile.id, providerId = provider.id, priority = 0,
                    enabled = true, providerName = provider.name
                )
            )
        )

        val exported = backupManagerForValidation(
            context = mock(),
            combinedM3uProfileDao = exportProfileDao,
            combinedM3uProfileMemberDao = exportMemberDao
        ).buildCombinedM3uProfileBackups(listOf(provider))!!.single()
        assertThat(exported.mergeLiveCategories).isFalse()
        assertThat(exported.includeMovies).isTrue()
        assertThat(exported.includeSeries).isTrue()

        val reparsed = Gson().fromJson(Gson().toJson(exported), CombinedM3uProfileBackup::class.java)
        val importProfileDao: com.streamvault.data.local.dao.CombinedM3uProfileDao = mock()
        val importMemberDao: com.streamvault.data.local.dao.CombinedM3uProfileMemberDao = mock()
        whenever(importProfileDao.getAll()).thenReturn(flowOf(emptyList()))
        whenever(importProfileDao.insert(any())).thenReturn(8L)
        val unresolved = backupManagerForValidation(
            context = mock(),
            combinedM3uProfileDao = importProfileDao,
            combinedM3uProfileMemberDao = importMemberDao
        ).restoreCombinedM3uProfiles(listOf(reparsed), null, listOf(provider), BackupConflictStrategy.REPLACE_EXISTING)

        assertThat(unresolved).isEmpty()
        val captor = argumentCaptor<com.streamvault.data.local.entity.CombinedM3uProfileEntity>()
        verify(importProfileDao).insert(captor.capture())
        assertThat(captor.firstValue.identityKey).isEqualTo("options-profile")
        assertThat(captor.firstValue.mergeLiveCategories).isFalse()
        assertThat(captor.firstValue.includeMovies).isTrue()
        assertThat(captor.firstValue.includeSeries).isTrue()
    }

    @Test
    fun `local backup credentials hydrate redacted provider before restore`() {
        val manager = backupManagerForValidation(mock())
        val provider = Provider(
            id = 9L,
            name = "Source",
            type = ProviderType.XTREAM_CODES,
            serverUrl = "http://EXAMPLE.com:80/",
            username = " user ",
            password = "",
        )
        val backup = BackupData(
            providers = listOf(provider),
            providerCredentials = listOf(
                ProviderCredentials(
                    serverUrl = "HTTP://example.com",
                    username = "user",
                    password = "secret",
                )
            )
        )

        val projectionMethod = BackupManagerImpl::class.java
            .getDeclaredMethod("withLegacyProviderProjection", BackupData::class.java)
            .apply { isAccessible = true }
        val hydrated = projectionMethod.invoke(manager, backup) as BackupData

        assertThat(hydrated.providers?.single()?.password).isEqualTo("secret")
    }

    @Test
    fun `portable export ignores the legacy no-active-provider sentinel`() = runBlocking {
        val context: Context = mock()
        val preferencesRepository: PreferencesRepository = mock()
        val categoryRepository: CategoryRepository = mock()
        val provider = Provider(
            id = 2L,
            name = "Source",
            type = ProviderType.XTREAM_CODES,
            serverUrl = "https://example.com",
            username = "user"
        )
        whenever(preferencesRepository.lastActiveProviderId).thenReturn(flowOf(-1L))
        whenever(preferencesRepository.guideDefaultCategoryId).thenReturn(flowOf(null))
        whenever(preferencesRepository.promotedLiveGroupIds).thenReturn(flowOf(emptySet()))
        whenever(preferencesRepository.getHiddenChannelIds(provider.id)).thenReturn(flowOf(emptySet()))
        whenever(preferencesRepository.getHiddenCategoryIds(eq(provider.id), any()))
            .thenReturn(flowOf(emptySet()))
        whenever(categoryRepository.getCategories(provider.id)).thenReturn(flowOf(emptyList()))

        val portable = backupManagerForValidation(
            context = context,
            preferencesRepository = preferencesRepository,
            categoryRepository = categoryRepository
        ).buildPortableProviderPreferences(listOf(provider))

        assertThat(portable.activeProvider).isNull()
        assertThat(portable.unresolvedReferences)
            .doesNotContain("Active provider id -1 was not found during export")
    }

    @Test
    fun `portable import matches provider identity across harmless url formatting differences`() = runBlocking {
        val context: Context = mock()
        val contentResolver: ContentResolver = mock()
        val preferencesRepository: PreferencesRepository = mock()
        val providerDao: ProviderDao = mock()
        val categoryRepository: CategoryRepository = mock()
        val reference = BackupProviderReference("http://EXAMPLE.com:80/", " user ")
        val targetProvider = Provider(
            id = 7L,
            name = "Target",
            type = ProviderType.XTREAM_CODES,
            serverUrl = "HTTP://example.COM",
            username = "user"
        )
        whenever(context.contentResolver).thenReturn(contentResolver)
        whenever(providerDao.getAllSync()).thenReturn(listOf(targetProvider.toEntity()))
        whenever(categoryRepository.getCategories(targetProvider.id)).thenReturn(flowOf(emptyList()))
        whenever(contentResolver.openInputStream(Uri.parse("content://portable-normalized-identity")))
            .thenReturn(
                ByteArrayInputStream(
                    Gson().toJson(
                        BackupData(
                            portableProviderPreferences = PortableProviderPreferencesBackup(
                                providers = listOf(reference),
                                activeProvider = reference,
                                unresolvedReferences = listOf(
                                    "Active provider id -1 was not found during export"
                                )
                            )
                        )
                    ).toByteArray()
                )
            )

        val result = backupManagerForValidation(
            context = context,
            preferencesRepository = preferencesRepository,
            providerDao = providerDao,
            categoryRepository = categoryRepository,
            storedProviders = listOf(targetProvider)
        ).importConfig("content://portable-normalized-identity", preferencesOnlyPlan())

        val imported = (result as Result.Success).data
        assertThat(imported.outcome).isEqualTo(BackupRestoreOutcome.COMPLETE)
        assertThat(imported.unresolvedReferences).isEmpty()
        verify(preferencesRepository).setLastActiveProviderId(targetProvider.id)
    }

    @Test
    fun `portable import restores hidden category ids before provider catalog is synced`() = runBlocking {
        val context: Context = mock()
        val contentResolver: ContentResolver = mock()
        val preferencesRepository: PreferencesRepository = mock()
        val providerDao: ProviderDao = mock()
        val categoryRepository: CategoryRepository = mock()
        val reference = BackupProviderReference("https://example.com", "user")
        val targetProvider = Provider(
            id = 7L,
            name = "Target",
            type = ProviderType.XTREAM_CODES,
            serverUrl = reference.serverUrl,
            username = reference.username
        )
        whenever(context.contentResolver).thenReturn(contentResolver)
        whenever(providerDao.getAllSync()).thenReturn(listOf(targetProvider.toEntity()))
        whenever(categoryRepository.getCategories(targetProvider.id)).thenReturn(flowOf(emptyList()))
        whenever(contentResolver.openInputStream(Uri.parse("content://portable-hidden-unsynced"))).thenReturn(
            ByteArrayInputStream(
                Gson().toJson(
                    BackupData(
                        portableProviderPreferences = PortableProviderPreferencesBackup(
                            providers = listOf(reference),
                            hiddenCategories = listOf(
                                PortableCategoryReference(reference, "News", ContentType.LIVE, 50L)
                            )
                        )
                    )
                ).toByteArray()
            )
        )

        val result = backupManagerForValidation(
            context = context,
            preferencesRepository = preferencesRepository,
            providerDao = providerDao,
            categoryRepository = categoryRepository,
            storedProviders = listOf(targetProvider)
        ).importConfig("content://portable-hidden-unsynced", preferencesOnlyPlan())

        val imported = (result as Result.Success).data
        assertThat(imported.outcome).isEqualTo(BackupRestoreOutcome.COMPLETE)
        assertThat(imported.unresolvedReferences).isEmpty()
        verify(preferencesRepository).addHiddenCategoryIds(7L, ContentType.LIVE, setOf(50L))
    }

    @Test
    fun `portable import restores pinned and guide category ids before provider catalog is synced`() = runBlocking {
        val context: Context = mock()
        val contentResolver: ContentResolver = mock()
        val preferencesRepository: PreferencesRepository = mock()
        val providerDao: ProviderDao = mock()
        val categoryRepository: CategoryRepository = mock()
        val reference = BackupProviderReference("https://example.com", "user")
        val category = PortableCategoryReference(reference, "News", ContentType.LIVE, 50L)
        val targetProvider = Provider(
            id = 7L,
            name = "Target",
            type = ProviderType.XTREAM_CODES,
            serverUrl = reference.serverUrl,
            username = reference.username
        )
        whenever(context.contentResolver).thenReturn(contentResolver)
        whenever(providerDao.getAllSync()).thenReturn(listOf(targetProvider.toEntity()))
        whenever(categoryRepository.getCategories(targetProvider.id)).thenReturn(flowOf(emptyList()))
        whenever(contentResolver.openInputStream(Uri.parse("content://portable-category-settings-unsynced")))
            .thenReturn(
                ByteArrayInputStream(
                    Gson().toJson(
                        BackupData(
                            portableProviderPreferences = PortableProviderPreferencesBackup(
                                providers = listOf(reference),
                                guideDefaultCategory = category,
                                guideDefaultCategorySpecified = true,
                                pinnedCategories = listOf(category),
                                pinnedCategoriesSpecified = true
                            )
                        )
                    ).toByteArray()
                )
            )

        val result = backupManagerForValidation(
            context = context,
            preferencesRepository = preferencesRepository,
            providerDao = providerDao,
            categoryRepository = categoryRepository,
            storedProviders = listOf(targetProvider)
        ).importConfig("content://portable-category-settings-unsynced", preferencesOnlyPlan())

        val imported = (result as Result.Success).data
        assertThat(imported.outcome).isEqualTo(BackupRestoreOutcome.COMPLETE)
        assertThat(imported.unresolvedReferences).isEmpty()
        verify(preferencesRepository).setGuideDefaultCategoryId(50L)
        verify(preferencesRepository).setPinnedCategoryIds(7L, ContentType.LIVE, setOf(50L))
    }

    @Test
    fun `replacing an existing provider preserves catalog rows needed by portable preferences`() = runBlocking {
        val context: Context = mock()
        val contentResolver: ContentResolver = mock()
        val preferencesRepository: PreferencesRepository = mock()
        val providerDao: ProviderDao = mock()
        val categoryRepository: CategoryRepository = mock()
        val channelDao: ChannelDao = mock()
        val credentialCrypto: CredentialCrypto = mock()
        val reference = BackupProviderReference("https://example.com", "user")
        val existingProvider = Provider(
            id = 7L,
            name = "Existing",
            type = ProviderType.XTREAM_CODES,
            serverUrl = reference.serverUrl,
            username = reference.username
        )
        val providerChannels = mutableListOf(
            ChannelEntity(
                id = 140L,
                streamId = 400L,
                name = "World News",
                streamUrl = "https://example.com/live/400",
                providerId = existingProvider.id
            )
        )
        whenever(context.contentResolver).thenReturn(contentResolver)
        whenever(providerDao.getAllSync()).thenReturn(listOf(existingProvider.toEntity()))
        whenever(providerDao.insert(any())).thenAnswer {
            providerChannels.clear()
            existingProvider.id
        }
        whenever(channelDao.getSecondaryMembershipsSync(existingProvider.id)).thenReturn(emptyList())
        whenever(channelDao.getByProviderSync(existingProvider.id)).thenAnswer { providerChannels.toList() }
        whenever(categoryRepository.getCategories(existingProvider.id)).thenReturn(flowOf(emptyList()))
        whenever(credentialCrypto.encryptIfNeeded(any())).thenAnswer { it.arguments.first() as String }
        whenever(credentialCrypto.decryptIfNeeded(any())).thenAnswer { it.arguments.first() as String }
        whenever(contentResolver.openInputStream(Uri.parse("content://replace-provider-portable-preferences")))
            .thenReturn(
                ByteArrayInputStream(
                    Gson().toJson(
                        BackupData(
                            providers = listOf(existingProvider.copy(id = 2L, name = "Backup")),
                            portableProviderPreferences = PortableProviderPreferencesBackup(
                                providers = listOf(reference),
                                hiddenChannels = listOf(
                                    PortableChannelReference(
                                        provider = reference,
                                        streamId = 400L,
                                        name = "World News",
                                        streamUrl = "https://example.com/live/400"
                                    )
                                )
                            )
                        )
                    ).toByteArray()
                )
            )

        val result = backupManagerForValidation(
            context = context,
            preferencesRepository = preferencesRepository,
            providerDao = providerDao,
            categoryRepository = categoryRepository,
            channelDao = channelDao,
            credentialCrypto = credentialCrypto,
            storedProviders = listOf(existingProvider)
        ).importConfig(
            "content://replace-provider-portable-preferences",
            BackupImportPlan(
                importPreferences = true,
                importProviders = true,
                importSavedLibrary = false,
                importPlaybackHistory = false,
                importMultiViewPresets = false,
                importRecordingSchedules = false,
                conflictStrategy = BackupConflictStrategy.REPLACE_EXISTING
            )
        )

        assertThat(result).isInstanceOf(Result.Success::class.java)
        val imported = (result as Result.Success).data
        assertThat(imported.outcome).isEqualTo(BackupRestoreOutcome.COMPLETE)
        assertThat(imported.unresolvedReferences).isEmpty()
        verify(preferencesRepository).setHiddenChannelIds(existingProvider.id, setOf(140L))
    }

    @Test
    fun `active provider decision requires preferences and not keep existing unless device has none`() {
        val keep = BackupConflictStrategy.KEEP_EXISTING
        val replace = BackupConflictStrategy.REPLACE_EXISTING
        assertThat(shouldApplyBackupActiveProvider(true, replace, deviceHadActiveProvider = true)).isTrue()
        assertThat(shouldApplyBackupActiveProvider(true, keep, deviceHadActiveProvider = true)).isFalse()
        assertThat(shouldApplyBackupActiveProvider(false, replace, deviceHadActiveProvider = true)).isFalse()
        assertThat(shouldApplyBackupActiveProvider(false, keep, deviceHadActiveProvider = true)).isFalse()
        // Fresh device: always adopt the backup's active provider.
        assertThat(shouldApplyBackupActiveProvider(false, keep, deviceHadActiveProvider = false)).isTrue()
        assertThat(shouldApplyBackupActiveProvider(true, keep, deviceHadActiveProvider = false)).isTrue()
    }

    @Test
    fun `providers only import with keep existing does not switch the active provider`() = runBlocking {
        val providerDao = importBackupActiveProvider(
            importPreferences = false,
            strategy = BackupConflictStrategy.KEEP_EXISTING,
            deviceActiveId = 7L
        )
        verify(providerDao, never()).setActive(any())
    }

    @Test
    fun `providers only import with replace and no preferences does not switch the active provider`() = runBlocking {
        val providerDao = importBackupActiveProvider(
            importPreferences = false,
            strategy = BackupConflictStrategy.REPLACE_EXISTING,
            deviceActiveId = 7L
        )
        verify(providerDao, never()).setActive(any())
    }

    @Test
    fun `import with preferences and replace switches to the backup active provider`() = runBlocking {
        val providerDao = importBackupActiveProvider(
            importPreferences = true,
            strategy = BackupConflictStrategy.REPLACE_EXISTING,
            deviceActiveId = 7L
        )
        verify(providerDao).setActive(8L)
    }

    @Test
    fun `restore into a device with no active provider adopts the backup active provider`() = runBlocking {
        val providerDao = importBackupActiveProvider(
            importPreferences = false,
            strategy = BackupConflictStrategy.KEEP_EXISTING,
            deviceActiveId = null
        )
        verify(providerDao).setActive(8L)
    }

    /** Device has providers 7 and 8 (7 active when [deviceActiveId] is 7); the backup marks provider 8 as last active. */
    private suspend fun importBackupActiveProvider(
        importPreferences: Boolean,
        strategy: BackupConflictStrategy,
        deviceActiveId: Long?
    ): ProviderDao {
        val context: Context = mock()
        val contentResolver: ContentResolver = mock()
        val preferencesRepository: PreferencesRepository = mock()
        val providerDao: ProviderDao = mock()
        val credentialCrypto: CredentialCrypto = mock()
        val first = Provider(
            id = 7L, name = "First", type = ProviderType.XTREAM_CODES,
            serverUrl = "https://first.example.com", username = "one", isActive = deviceActiveId == 7L
        )
        val second = Provider(
            id = 8L, name = "Second", type = ProviderType.XTREAM_CODES,
            serverUrl = "https://second.example.com", username = "two", isActive = false
        )
        whenever(context.contentResolver).thenReturn(contentResolver)
        whenever(providerDao.getAllSync()).thenReturn(listOf(first.toEntity(), second.toEntity()))
        whenever(credentialCrypto.encryptIfNeeded(any())).thenAnswer { it.arguments.first() as String }
        whenever(credentialCrypto.decryptIfNeeded(any())).thenAnswer { it.arguments.first() as String }
        whenever(contentResolver.openInputStream(Uri.parse("content://active-provider-restore")))
            .thenReturn(
                ByteArrayInputStream(
                    Gson().toJson(
                        BackupData(
                            providers = listOf(second.copy(id = 2L, name = "Backup second")),
                            preferences = mapOf("lastActiveProviderId" to "2")
                        )
                    ).toByteArray()
                )
            )

        val result = backupManagerForValidation(
            context = context,
            preferencesRepository = preferencesRepository,
            providerDao = providerDao,
            credentialCrypto = credentialCrypto,
            storedProviders = listOf(first, second)
        ).importConfig(
            "content://active-provider-restore",
            BackupImportPlan(
                importPreferences = importPreferences,
                importProviders = true,
                importSavedLibrary = false,
                importPlaybackHistory = false,
                importMultiViewPresets = false,
                importRecordingSchedules = false,
                conflictStrategy = strategy
            )
        )
        assertThat(result).isInstanceOf(Result.Success::class.java)
        val imported = (result as Result.Success).data
        assertWithMessage(imported.toString()).that(imported.outcome).isEqualTo(BackupRestoreOutcome.COMPLETE)
        return providerDao
    }

    @Test
    fun `provider replacement does not retain catalog rows from another provider type`() = runBlocking {
        val context: Context = mock()
        val contentResolver: ContentResolver = mock()
        val providerDao: ProviderDao = mock()
        val credentialCrypto: CredentialCrypto = mock()
        val existingProvider = Provider(
            id = 7L,
            name = "Existing M3U",
            type = ProviderType.M3U,
            serverUrl = "https://example.com",
            username = "user"
        )
        val backupProvider = existingProvider.copy(
            id = 2L,
            name = "Backup Xtream",
            type = ProviderType.XTREAM_CODES
        )
        whenever(context.contentResolver).thenReturn(contentResolver)
        whenever(providerDao.getAllSync()).thenReturn(listOf(existingProvider.toEntity()))
        whenever(providerDao.insert(any())).thenReturn(8L)
        whenever(credentialCrypto.encryptIfNeeded(any())).thenAnswer { it.arguments.first() as String }
        whenever(credentialCrypto.decryptIfNeeded(any())).thenAnswer { it.arguments.first() as String }
        whenever(contentResolver.openInputStream(Uri.parse("content://replace-provider-different-type")))
            .thenReturn(
                ByteArrayInputStream(
                    Gson().toJson(BackupData(providers = listOf(backupProvider))).toByteArray()
                )
            )

        val result = backupManagerForValidation(
            context = context,
            providerDao = providerDao,
            credentialCrypto = credentialCrypto,
            storedProviders = listOf(existingProvider)
        ).importConfig(
            "content://replace-provider-different-type",
            BackupImportPlan(
                importPreferences = false,
                importProviders = true,
                importSavedLibrary = false,
                importPlaybackHistory = false,
                importMultiViewPresets = false,
                importRecordingSchedules = false,
                conflictStrategy = BackupConflictStrategy.REPLACE_EXISTING
            )
        )

        assertThat((result as Result.Success).data.outcome).isEqualTo(BackupRestoreOutcome.COMPLETE)
        verify(providerDao).insert(any())
        verify(providerDao, never()).update(any())
    }

    @Test
    fun `import restores an Xtream provider whose backup config still carries the retired fastSyncEnabled key`() = runBlocking<Unit> {
        val context: Context = mock()
        val contentResolver: ContentResolver = mock()
        val providerDao: ProviderDao = mock()
        val credentialCrypto: CredentialCrypto = mock()
        val payload = """
            {
              "version":18,
              "providerSnapshots":[
                {
                  "provider":{"id":1,"name":"News IPTV","type":"XTREAM_CODES","isActive":true,"status":"UNKNOWN","lastSyncedAt":0,"createdAt":1700000000000},
                  "xtreamConfig":{"serverUrl":"https://example.com","username":"user","password":"pass","httpUserAgent":"","httpHeaders":"","epgSyncMode":"BACKGROUND","guideSourcePolicy":"AUTO","channelLogoSourcePolicy":"SUPPLIER_PREFERRED","fastSyncEnabled":true,"liveSyncMode":"AUTO","schemaVersion":1,"preferredLiveStreamFormat":null}
                }
              ]
            }
        """.trimIndent()
        whenever(context.contentResolver).thenReturn(contentResolver)
        whenever(providerDao.getAllSync()).thenReturn(emptyList())
        whenever(providerDao.insert(any())).thenReturn(8L)
        whenever(credentialCrypto.encryptIfNeeded(any())).thenAnswer { it.arguments.first() as String }
        whenever(credentialCrypto.decryptIfNeeded(any())).thenAnswer { it.arguments.first() as String }
        whenever(contentResolver.openInputStream(Uri.parse("content://retired-fast-sync-key")))
            .thenReturn(ByteArrayInputStream(payload.toByteArray()))

        val result = backupManagerForValidation(
            context = context,
            providerDao = providerDao,
            credentialCrypto = credentialCrypto
        ).importConfig(
            "content://retired-fast-sync-key",
            BackupImportPlan(
                importPreferences = false,
                importProviders = true,
                importSavedLibrary = false,
                importPlaybackHistory = false,
                importMultiViewPresets = false,
                importRecordingSchedules = false,
                conflictStrategy = BackupConflictStrategy.KEEP_EXISTING
            )
        )

        assertThat(result).isInstanceOf(Result.Success::class.java)
        assertThat((result as Result.Success).data.outcome).isEqualTo(BackupRestoreOutcome.COMPLETE)
        verify(providerDao).insert(any())
    }

    @Test
    fun `semantic json round trip resolves shifted target ids after room restore`() = runBlocking {
        val context: Context = mock()
        val contentResolver: ContentResolver = mock()
        val preferencesRepository: PreferencesRepository = mock()
        val providerDao: ProviderDao = mock()
        val categoryRepository: CategoryRepository = mock()
        val virtualGroupDao: VirtualGroupDao = mock()
        val channelDao: ChannelDao = mock()
        val providerReference = BackupProviderReference("https://example.com", "user")
        val targetProvider = Provider(
            id = 7L,
            name = "Target",
            type = ProviderType.XTREAM_CODES,
            serverUrl = providerReference.serverUrl,
            username = providerReference.username
        )
        val portable = PortableProviderPreferencesBackup(
            providers = listOf(providerReference),
            activeProvider = providerReference,
            guideDefaultCategory = PortableCategoryReference(
                provider = providerReference,
                name = "News",
                type = ContentType.LIVE,
                remoteCategoryId = 50L
            ),
            guideDefaultCategorySpecified = true,
            promotedLiveGroups = listOf(
                PortableVirtualGroupReference(providerReference, "My News", ContentType.LIVE)
            ),
            hiddenChannels = listOf(
                PortableChannelReference(
                    provider = providerReference,
                    streamId = 400L,
                    name = "World News",
                    streamUrl = "https://example.com/live/400"
                )
            ),
            hiddenCategories = listOf(
                PortableCategoryReference(providerReference, "News", ContentType.LIVE, 50L)
            ),
            pinnedCategories = listOf(
                PortableCategoryReference(providerReference, "News", ContentType.LIVE, 50L)
            ),
            pinnedCategoriesSpecified = true,
            categorySortModes = listOf(
                PortableCategorySortReference(providerReference, ContentType.LIVE, "TITLE_ASC")
            ),
            categorySortModesSpecified = true,
            epgTimeShifts = listOf(PortableEpgTimeShiftReference(providerReference, 30)),
            epgTimeShiftsSpecified = true,
            liveVariantSelections = listOf(
                com.streamvault.domain.manager.PortableVariantSelectionReference(
                    providerReference,
                    "news",
                    400L
                )
            ),
            liveVariantSelectionsSpecified = true,
            vodVariantSelections = listOf(
                com.streamvault.domain.manager.PortableVariantSelectionReference(
                    providerReference,
                    "movie",
                    401L
                )
            ),
            vodVariantSelectionsSpecified = true
        )
        whenever(context.contentResolver).thenReturn(contentResolver)
        whenever(providerDao.getAllSync()).thenReturn(listOf(targetProvider.toEntity()))
        whenever(categoryRepository.getCategories(targetProvider.id)).thenReturn(
            flowOf(listOf(Category(id = 150L, roomId = 1_500L, name = "News", type = ContentType.LIVE)))
        )
        whenever(virtualGroupDao.getByType(targetProvider.id, ContentType.LIVE.name)).thenReturn(
            flowOf(
                listOf(
                    VirtualGroupEntity(
                        id = 160L,
                        providerId = targetProvider.id,
                        name = "My News",
                        contentType = ContentType.LIVE
                    )
                )
            )
        )
        whenever(channelDao.getSecondaryMembershipsSync(targetProvider.id)).thenReturn(emptyList())
        whenever(channelDao.getByProviderSync(targetProvider.id)).thenReturn(
            listOf(
                ChannelEntity(
                    id = 140L,
                    streamId = 400L,
                    name = "World News",
                    streamUrl = "https://example.com/live/400",
                    providerId = targetProvider.id
                )
            )
        )
        whenever(contentResolver.openInputStream(Uri.parse("content://portable-shifted"))).thenReturn(
            ByteArrayInputStream(
                Gson().toJson(
                    BackupData(
                        version = 9,
                        preferences = mapOf(
                            "guideDefaultCategoryId" to "50",
                            "promotedLiveGroupIds" to "60",
                            "hiddenChannels_2" to "40",
                            "hiddenCategories_2_LIVE" to "50"
                        ),
                        portableProviderPreferences = portable,
                        combinedM3uProfiles = listOf(
                            CombinedM3uProfileBackup(
                                name = "All Playlists",
                                members = listOf(
                                    CombinedM3uProfileMemberBackup(
                                        provider = providerReference,
                                        priority = 0
                                    )
                                )
                            )
                        ),
                        activeLiveSource = ActiveLiveSourceBackup(
                            type = "provider",
                            provider = providerReference
                        )
                    )
                ).toByteArray()
            )
        )

        val result = backupManagerForValidation(
            context = context,
            preferencesRepository = preferencesRepository,
            providerDao = providerDao,
            categoryRepository = categoryRepository,
            virtualGroupDao = virtualGroupDao,
            channelDao = channelDao,
            storedProviders = listOf(targetProvider)
        ).importConfig("content://portable-shifted", preferencesOnlyPlan())

        val imported = (result as Result.Success).data
        assertThat(imported.outcome).isEqualTo(BackupRestoreOutcome.COMPLETE)
        assertThat(imported.unresolvedReferences).isEmpty()
        assertThat(imported.skippedSections).contains("Combined M3U Profiles")
        verify(preferencesRepository).setLastActiveProviderId(7L)
        verify(preferencesRepository).setGuideDefaultCategoryId(150L)
        verify(preferencesRepository).setPromotedLiveGroupIds(setOf(160L))
        verify(preferencesRepository).addHiddenChannelIds(7L, setOf(140L))
        verify(preferencesRepository).addHiddenCategoryIds(7L, ContentType.LIVE, setOf(150L))
        verify(preferencesRepository).setPinnedCategoryIds(7L, ContentType.LIVE, setOf(150L))
        verify(preferencesRepository).setCategorySortMode(
            7L,
            ContentType.LIVE,
            com.streamvault.domain.model.CategorySortMode.TITLE_ASC
        )
        verify(preferencesRepository).setEpgTimeShiftMinutes(7L, 30)
        verify(preferencesRepository).replacePreferredLiveVariants(7L, mapOf("news" to 400L))
        verify(preferencesRepository).replacePreferredVodVariants(7L, mapOf("movie" to 401L))
        verify(preferencesRepository, never()).addHiddenChannelIds(2L, setOf(40L))
    }

    @Test
    fun `duplicate semantic group names remain unresolved and are not guessed`() = runBlocking {
        val context: Context = mock()
        val contentResolver: ContentResolver = mock()
        val preferencesRepository: PreferencesRepository = mock()
        val providerDao: ProviderDao = mock()
        val categoryRepository: CategoryRepository = mock()
        val virtualGroupDao: VirtualGroupDao = mock()
        val channelDao: ChannelDao = mock()
        val reference = BackupProviderReference("https://example.com", "user")
        val targetProvider = Provider(
            id = 7L,
            name = "Target",
            type = ProviderType.XTREAM_CODES,
            serverUrl = reference.serverUrl,
            username = reference.username
        )
        whenever(context.contentResolver).thenReturn(contentResolver)
        whenever(providerDao.getAllSync()).thenReturn(listOf(targetProvider.toEntity()))
        whenever(categoryRepository.getCategories(targetProvider.id)).thenReturn(flowOf(emptyList()))
        whenever(channelDao.getSecondaryMembershipsSync(targetProvider.id)).thenReturn(emptyList())
        whenever(channelDao.getByProviderSync(targetProvider.id)).thenReturn(emptyList())
        whenever(virtualGroupDao.getByType(targetProvider.id, ContentType.LIVE.name)).thenReturn(
            flowOf(
                listOf(
                    VirtualGroupEntity(10L, targetProvider.id, "News", contentType = ContentType.LIVE),
                    VirtualGroupEntity(11L, targetProvider.id, "NEWS", contentType = ContentType.LIVE)
                )
            )
        )
        whenever(contentResolver.openInputStream(Uri.parse("content://portable-duplicate-group"))).thenReturn(
            ByteArrayInputStream(
                Gson().toJson(
                    BackupData(
                        portableProviderPreferences = PortableProviderPreferencesBackup(
                            providers = listOf(reference),
                            promotedLiveGroups = listOf(
                                PortableVirtualGroupReference(reference, "News", ContentType.LIVE)
                            )
                        )
                    )
                ).toByteArray()
            )
        )

        val result = backupManagerForValidation(
            context = context,
            preferencesRepository = preferencesRepository,
            providerDao = providerDao,
            categoryRepository = categoryRepository,
            virtualGroupDao = virtualGroupDao,
            channelDao = channelDao,
            storedProviders = listOf(targetProvider)
        ).importConfig("content://portable-duplicate-group", preferencesOnlyPlan())

        val imported = (result as Result.Success).data
        assertThat(imported.outcome).isEqualTo(BackupRestoreOutcome.PARTIAL)
        assertThat(imported.unresolvedReferences)
            .contains("Group News [LIVE] at https://example.com")
        verify(preferencesRepository, never()).setPromotedLiveGroupIds(any())
    }

    @Test
    fun `legacy v8 provider scoped ids remain restorable`() = runBlocking {
        val context: Context = mock()
        val contentResolver: ContentResolver = mock()
        val preferencesRepository: PreferencesRepository = mock()
        val providerDao: ProviderDao = mock()
        whenever(context.contentResolver).thenReturn(contentResolver)
        whenever(providerDao.getAllSync()).thenReturn(emptyList())
        whenever(contentResolver.openInputStream(Uri.parse("content://legacy-v8"))).thenReturn(
            ByteArrayInputStream(
                Gson().toJson(
                    BackupData(
                        version = 8,
                        preferences = mapOf(
                            "guideDefaultCategoryId" to "50",
                            "promotedLiveGroupIds" to "60",
                            "hiddenChannels_2" to "40",
                            "hiddenCategories_2_LIVE" to "50"
                        )
                    )
                ).toByteArray()
            )
        )

        val result = backupManagerForValidation(
            context = context,
            preferencesRepository = preferencesRepository,
            providerDao = providerDao
        ).importConfig("content://legacy-v8", preferencesOnlyPlan())

        assertThat((result as Result.Success).data.outcome).isEqualTo(BackupRestoreOutcome.COMPLETE)
        verify(preferencesRepository).setGuideDefaultCategoryId(50L)
        verify(preferencesRepository).setPromotedLiveGroupIds(setOf(60L))
        verify(preferencesRepository).addHiddenChannelIds(2L, setOf(40L))
        verify(preferencesRepository).addHiddenCategoryIds(2L, ContentType.LIVE, setOf(50L))
    }

    @Test
    fun `portable preferences map to the target provider for keep and replace conflicts`() = runBlocking {
        BackupConflictStrategy.entries.forEach { conflictStrategy ->
            val context: Context = mock()
            val contentResolver: ContentResolver = mock()
            val preferencesRepository: PreferencesRepository = mock()
            val providerDao: ProviderDao = mock()
            val categoryRepository: CategoryRepository = mock()
            val virtualGroupDao: VirtualGroupDao = mock()
            val channelDao: ChannelDao = mock()
            val credentialCrypto: CredentialCrypto = mock()
            val sourceProvider = Provider(
                id = 2L,
                name = "Source",
                type = ProviderType.XTREAM_CODES,
                serverUrl = "https://example.com",
                username = "user"
            )
            val targetProvider = Provider(
                id = 7L,
                name = "Target",
                type = ProviderType.XTREAM_CODES,
                serverUrl = sourceProvider.serverUrl,
                username = sourceProvider.username
            )
            val reference = BackupProviderReference(sourceProvider.serverUrl, sourceProvider.username)
            val uriString = "content://portable-conflict-${conflictStrategy.name}"
            var insertCalls = 0
            var updateCalls = 0
            whenever(context.contentResolver).thenReturn(contentResolver)
            whenever(providerDao.getAllSync()).thenReturn(listOf(targetProvider.toEntity()))
            doAnswer {
                insertCalls += 1
                targetProvider.id
            }.whenever(providerDao).insert(any())
            doAnswer {
                updateCalls += 1
                Unit
            }.whenever(providerDao).update(any())
            whenever(credentialCrypto.encryptIfNeeded(any())).thenReturn("")
            whenever(categoryRepository.getCategories(targetProvider.id)).thenReturn(flowOf(emptyList()))
            whenever(channelDao.getSecondaryMembershipsSync(targetProvider.id)).thenReturn(emptyList())
            whenever(channelDao.getByProviderSync(targetProvider.id)).thenReturn(emptyList())
            whenever(contentResolver.openInputStream(Uri.parse(uriString))).thenReturn(
                ByteArrayInputStream(
                    Gson().toJson(
                        BackupData(
                            providers = listOf(sourceProvider),
                            portableProviderPreferences = PortableProviderPreferencesBackup(
                                providers = listOf(reference)
                            )
                        )
                    ).toByteArray()
                )
            )

            val result = backupManagerForValidation(
                context = context,
                preferencesRepository = preferencesRepository,
                providerDao = providerDao,
                categoryRepository = categoryRepository,
                virtualGroupDao = virtualGroupDao,
                channelDao = channelDao,
                credentialCrypto = credentialCrypto,
                storedProviders = listOf(targetProvider)
            ).importConfig(
                uriString,
                preferencesOnlyPlan().copy(
                    importProviders = true,
                    conflictStrategy = conflictStrategy
                )
            )

            assertThat(result).isInstanceOf(Result.Success::class.java)
            assertThat((result as Result.Success).data.outcome)
                .isEqualTo(BackupRestoreOutcome.COMPLETE)
            // "Keep existing" leaves the hidden channels of this device alone.
            verify(preferencesRepository, if (conflictStrategy == BackupConflictStrategy.KEEP_EXISTING) never() else times(1))
                .setHiddenChannelIds(targetProvider.id, emptySet())
            assertThat(insertCalls).isEqualTo(0)
            assertThat(updateCalls).isEqualTo(
                if (conflictStrategy == BackupConflictStrategy.KEEP_EXISTING) 0 else 1
            )
        }
    }

    @Test
    fun `importConfig checkpoints room completion in the same durable restore`() = runBlocking {
        val context: Context = mock()
        val contentResolver: ContentResolver = mock()
        val providerDao: ProviderDao = mock()
        val checkpointDao: BackupRestoreCheckpointDao = mock()
        val gson = Gson()
        var checkpoint: BackupRestoreCheckpointEntity? = null
        whenever(context.contentResolver).thenReturn(contentResolver)
        whenever(providerDao.getAllSync()).thenReturn(emptyList())
        whenever(contentResolver.openInputStream(Uri.parse("content://backup-checkpoint"))).thenReturn(
            ByteArrayInputStream(
                gson.toJson(
                    BackupData(
                        providers = listOf(
                            Provider(
                                id = 9L,
                                name = "backup provider",
                                type = ProviderType.M3U,
                                serverUrl = "https://example.com"
                            )
                        )
                    )
                ).toByteArray()
            )
        )
        whenever(checkpointDao.get(any())).thenAnswer { checkpoint }
        doAnswer { invocation ->
            checkpoint = invocation.getArgument(0)
            1L
        }.whenever(checkpointDao).insertIfAbsent(any())
        doAnswer { invocation ->
            checkpoint = checkpoint!!.copy(
                roomComplete = invocation.getArgument(1),
                preferencesComplete = invocation.getArgument(2),
                presetsComplete = invocation.getArgument(3),
                schedulesComplete = invocation.getArgument(4),
                state = invocation.getArgument(5),
                lastError = invocation.getArgument(6),
                updatedAt = invocation.getArgument(7)
            )
            1
        }.whenever(checkpointDao).update(any(), any(), any(), any(), any(), any(), anyOrNull(), any())

        val result = backupManagerForValidation(
            context = context,
            providerDao = providerDao,
            checkpointDao = checkpointDao
        ).importConfig(
            uriString = "content://backup-checkpoint",
            plan = BackupImportPlan(
                importPreferences = false,
                importProviders = false,
                importSavedLibrary = true,
                importPlaybackHistory = false,
                importMultiViewPresets = false,
                importRecordingSchedules = false
            )
        )

        assertThat(result).isInstanceOf(Result.Success::class.java)
        assertThat(checkpoint!!.roomComplete).isTrue()
        assertThat(checkpoint!!.state).isEqualTo("COMPLETE")
    }

    @Test
    fun `importConfig replays a completed restore when the same backup is explicitly imported again`() = runBlocking {
        val context: Context = mock()
        val contentResolver: ContentResolver = mock()
        val providerDao: ProviderDao = mock()
        val checkpointDao: BackupRestoreCheckpointDao = mock()
        val credentialCrypto: CredentialCrypto = mock()
        whenever(context.contentResolver).thenReturn(contentResolver)
        whenever(providerDao.getAllSync()).thenReturn(emptyList())
        whenever(providerDao.insert(any())).thenReturn(42L)
        whenever(credentialCrypto.encryptIfNeeded(any())).thenReturn("")
        whenever(contentResolver.openInputStream(Uri.parse("content://backup-complete-retry"))).thenReturn(
            ByteArrayInputStream(
                Gson().toJson(
                    BackupData(
                        providers = listOf(
                            Provider(
                                id = 3L,
                                name = "provider",
                                type = ProviderType.M3U,
                                serverUrl = "https://example.com"
                            )
                        )
                    )
                ).toByteArray()
            )
        )
        whenever(checkpointDao.get(any())).thenReturn(
            BackupRestoreCheckpointEntity(
                restoreKey = "existing",
                roomComplete = true,
                state = "COMPLETE",
                createdAt = 1L,
                updatedAt = 1L
            )
        )

        val result = backupManagerForValidation(
            context = context,
            providerDao = providerDao,
            credentialCrypto = credentialCrypto,
            checkpointDao = checkpointDao
        ).importConfig("content://backup-complete-retry")

        assertThat(result).isInstanceOf(Result.Success::class.java)
        assertThat((result as Result.Success).data.outcome).isEqualTo(BackupRestoreOutcome.COMPLETE)
        verify(providerDao, org.mockito.kotlin.atLeastOnce()).getAllSync()
        verify(providerDao).insert(any())
        verify(checkpointDao).update(
            any(),
            eq(false),
            eq(false),
            eq(false),
            eq(false),
            eq("RUNNING"),
            anyOrNull(),
            any()
        )
        Unit
    }

    @Test
    fun `importConfig restores audio video sync enabled preference`() = runBlocking {
        val context: Context = mock()
        val contentResolver: ContentResolver = mock()
        whenever(context.contentResolver).thenReturn(contentResolver)

        val providerDao: ProviderDao = mock()
        val preferencesRepository: PreferencesRepository = mock()
        val gson = Gson()
        val backupData = BackupData(
            preferences = mapOf(
                "playerAudioVideoSyncEnabled" to "true",
                "playerAudioVideoOffsetMs" to "150"
            )
        )
        whenever(contentResolver.openInputStream(Uri.parse("content://backup-av-sync-preferences"))).thenReturn(
            ByteArrayInputStream(gson.toJson(backupData).toByteArray())
        )
        whenever(providerDao.getAllSync()).thenReturn(emptyList())

        val manager = BackupManagerImpl(
            context = context,
            preferencesRepository = preferencesRepository,
            credentialCrypto = mock<CredentialCrypto>(),
            providerDao = providerDao,
            favoriteDao = mock<FavoriteDao>(),
            virtualGroupDao = mock<VirtualGroupDao>(),
            playbackHistoryDao = mock<PlaybackHistoryDao>(),
            movieDao = mock<MovieDao>(),
            episodeDao = mock<EpisodeDao>(),
            categoryRepository = mock<CategoryRepository>(),
            recordingScheduleDao = mock<RecordingScheduleDao>(),
            recordingManager = mock<RecordingManager>(),
            transactionRunner = object : DatabaseTransactionRunner {
                override suspend fun <T> inTransaction(block: suspend () -> T): T = block()
            },
            gson = gson,
            channelDao = mock(),
            seriesDao = mock()
        )

        val result = manager.importConfig(
            uriString = "content://backup-av-sync-preferences",
            plan = BackupImportPlan(
                importPreferences = true,
                importProviders = false,
                importSavedLibrary = false,
                importPlaybackHistory = false,
                importMultiViewPresets = false,
                importRecordingSchedules = false,
                conflictStrategy = BackupConflictStrategy.KEEP_EXISTING
            )
        )

        assertThat(result).isInstanceOf(Result.Success::class.java)
        verify(preferencesRepository).setPlayerAudioVideoSyncEnabled(true)
        verify(preferencesRepository).setPlayerAudioVideoOffsetMs(150)
    }

    @Test
    fun `importConfig restores separate audio and video decoder preferences`() = runBlocking {
        val context: Context = mock()
        val contentResolver: ContentResolver = mock()
        val providerDao: ProviderDao = mock()
        val preferencesRepository: PreferencesRepository = mock()
        val gson = Gson()
        whenever(context.contentResolver).thenReturn(contentResolver)
        whenever(providerDao.getAllSync()).thenReturn(emptyList())
        whenever(contentResolver.openInputStream(Uri.parse("content://backup-decoder-preferences"))).thenReturn(
            ByteArrayInputStream(
                gson.toJson(
                    BackupData(
                        preferences = mapOf(
                            "playerAudioDecoderMode" to "SOFTWARE",
                            "playerVideoDecoderMode" to "HARDWARE",
                            "playerDecoderMode" to "COMPATIBILITY"
                        )
                    )
                ).toByteArray()
            )
        )
        val manager = backupManagerForValidation(
            context = context,
            preferencesRepository = preferencesRepository,
            providerDao = providerDao
        )

        val result = manager.importConfig(
            uriString = "content://backup-decoder-preferences",
            plan = BackupImportPlan(
                importPreferences = true,
                importProviders = false,
                importSavedLibrary = false,
                importPlaybackHistory = false,
                importMultiViewPresets = false,
                importRecordingSchedules = false,
                conflictStrategy = BackupConflictStrategy.KEEP_EXISTING
            )
        )

        assertThat(result).isInstanceOf(Result.Success::class.java)
        verify(preferencesRepository).setPlayerAudioDecoderMode(DecoderMode.SOFTWARE)
        verify(preferencesRepository).setPlayerVideoDecoderMode(DecoderMode.HARDWARE)
    }

    @Test
    fun `importConfig restores legacy decoder preference to both axes`() = runBlocking {
        val context: Context = mock()
        val contentResolver: ContentResolver = mock()
        val providerDao: ProviderDao = mock()
        val preferencesRepository: PreferencesRepository = mock()
        val gson = Gson()
        whenever(context.contentResolver).thenReturn(contentResolver)
        whenever(providerDao.getAllSync()).thenReturn(emptyList())
        whenever(contentResolver.openInputStream(Uri.parse("content://backup-legacy-decoder-preference"))).thenReturn(
            ByteArrayInputStream(
                gson.toJson(
                    BackupData(
                        preferences = mapOf("playerDecoderMode" to "COMPATIBILITY")
                    )
                ).toByteArray()
            )
        )
        val manager = backupManagerForValidation(
            context = context,
            preferencesRepository = preferencesRepository,
            providerDao = providerDao
        )

        val result = manager.importConfig(
            uriString = "content://backup-legacy-decoder-preference",
            plan = BackupImportPlan(
                importPreferences = true,
                importProviders = false,
                importSavedLibrary = false,
                importPlaybackHistory = false,
                importMultiViewPresets = false,
                importRecordingSchedules = false,
                conflictStrategy = BackupConflictStrategy.KEEP_EXISTING
            )
        )

        assertThat(result).isInstanceOf(Result.Success::class.java)
        verify(preferencesRepository).setPlayerAudioDecoderMode(DecoderMode.COMPATIBILITY)
        verify(preferencesRepository).setPlayerVideoDecoderMode(DecoderMode.COMPATIBILITY)
    }

    @Test
    fun `importConfig restores top navigation destinations preference`() = runBlocking {
        val context: Context = mock()
        val contentResolver: ContentResolver = mock()
        whenever(context.contentResolver).thenReturn(contentResolver)

        val providerDao: ProviderDao = mock()
        val preferencesRepository: PreferencesRepository = mock()
        val gson = Gson()
        val backupData = BackupData(
            preferences = mapOf(
                "appTopLevelDestinations" to "home,search,settings"
            )
        )
        whenever(contentResolver.openInputStream(Uri.parse("content://backup-top-navigation"))).thenReturn(
            ByteArrayInputStream(gson.toJson(backupData).toByteArray())
        )
        whenever(providerDao.getAllSync()).thenReturn(emptyList())

        val manager = BackupManagerImpl(
            context = context,
            preferencesRepository = preferencesRepository,
            credentialCrypto = mock<CredentialCrypto>(),
            providerDao = providerDao,
            favoriteDao = mock<FavoriteDao>(),
            virtualGroupDao = mock<VirtualGroupDao>(),
            playbackHistoryDao = mock<PlaybackHistoryDao>(),
            movieDao = mock<MovieDao>(),
            episodeDao = mock<EpisodeDao>(),
            categoryRepository = mock<CategoryRepository>(),
            recordingScheduleDao = mock<RecordingScheduleDao>(),
            recordingManager = mock<RecordingManager>(),
            transactionRunner = object : DatabaseTransactionRunner {
                override suspend fun <T> inTransaction(block: suspend () -> T): T = block()
            },
            gson = gson,
            channelDao = mock(),
            seriesDao = mock()
        )

        val result = manager.importConfig(
            uriString = "content://backup-top-navigation",
            plan = BackupImportPlan(
                importPreferences = true,
                importProviders = false,
                importSavedLibrary = false,
                importPlaybackHistory = false,
                importMultiViewPresets = false,
                importRecordingSchedules = false,
                conflictStrategy = BackupConflictStrategy.KEEP_EXISTING
            )
        )

        assertThat(result).isInstanceOf(Result.Success::class.java)
        verify(preferencesRepository).setAppTopLevelDestinations(
            listOf(
                AppTopLevelDestination.HOME,
                AppTopLevelDestination.SEARCH,
                AppTopLevelDestination.SETTINGS
            )
        )
    }

    @Test
    fun `importConfig restores home dashboard shelves preference`() = runBlocking {
        val context: Context = mock()
        val contentResolver: ContentResolver = mock()
        val preferencesRepository: PreferencesRepository = mock()
        val providerDao: ProviderDao = mock()
        whenever(context.contentResolver).thenReturn(contentResolver)
        val gson = Gson()
        val backupData = BackupData(
            preferences = mapOf(
                "appHomeDashboardShelves" to "favorite_channels,recommended_movies,top_rated_movies"
            )
        )
        whenever(contentResolver.openInputStream(Uri.parse("content://backup-home-dashboard"))).thenReturn(
            ByteArrayInputStream(gson.toJson(backupData).toByteArray())
        )
        whenever(providerDao.getAllSync()).thenReturn(emptyList())

        val manager = BackupManagerImpl(
            context = context,
            preferencesRepository = preferencesRepository,
            credentialCrypto = mock<CredentialCrypto>(),
            providerDao = providerDao,
            favoriteDao = mock<FavoriteDao>(),
            virtualGroupDao = mock<VirtualGroupDao>(),
            playbackHistoryDao = mock<PlaybackHistoryDao>(),
            movieDao = mock<MovieDao>(),
            episodeDao = mock<EpisodeDao>(),
            categoryRepository = mock<CategoryRepository>(),
            recordingScheduleDao = mock<RecordingScheduleDao>(),
            recordingManager = mock<RecordingManager>(),
            transactionRunner = object : DatabaseTransactionRunner {
                override suspend fun <T> inTransaction(block: suspend () -> T): T = block()
            },
            gson = gson,
            channelDao = mock(),
            seriesDao = mock()
        )

        val result = manager.importConfig(
            uriString = "content://backup-home-dashboard",
            plan = BackupImportPlan(
                importPreferences = true,
                importProviders = false,
                importSavedLibrary = false,
                importPlaybackHistory = false,
                importMultiViewPresets = false,
                importRecordingSchedules = false,
                conflictStrategy = BackupConflictStrategy.KEEP_EXISTING
            )
        )

        assertThat(result).isInstanceOf(Result.Success::class.java)
        verify(preferencesRepository).setAppHomeDashboardShelves(
            listOf(
                AppHomeDashboardShelf.FAVORITE_CHANNELS,
                AppHomeDashboardShelf.RECOMMENDED_MOVIES,
                AppHomeDashboardShelf.TOP_RATED_MOVIES
            )
        )
    }

    @Test
    fun `toScheduledRecordingBackup stores requested window and padding separately`() {
        val provider = Provider(
            id = 7L,
            name = "Provider",
            type = ProviderType.M3U,
            serverUrl = "https://example.com",
            username = "user",
            stalkerMacAddress = ""
        )
        val item = RecordingItem(
            id = "scheduled-1",
            scheduleId = 21L,
            providerId = 7L,
            channelId = 100L,
            channelName = "BBC One",
            streamUrl = "https://example.com/live.ts",
            scheduledStartMs = 1_700_000_000_000L,
            scheduledEndMs = 1_700_000_540_000L,
            programTitle = "World News",
            recurrence = RecordingRecurrence.DAILY,
            status = RecordingStatus.SCHEDULED
        )
        val schedule = RecordingScheduleEntity(
            id = 21L,
            providerId = 7L,
            channelId = 100L,
            channelName = "BBC One",
            streamUrl = "https://example.com/live.ts",
            programTitle = "World News",
            requestedStartMs = 1_700_000_120_000L,
            requestedEndMs = 1_700_000_480_000L,
            recurrence = RecordingRecurrence.DAILY
        )

        val backup = item.toScheduledRecordingBackup(provider, schedule)

        assertThat(backup.scheduledStartMs).isEqualTo(item.scheduledStartMs)
        assertThat(backup.scheduledEndMs).isEqualTo(item.scheduledEndMs)
        assertThat(backup.requestedStartMs).isEqualTo(schedule.requestedStartMs)
        assertThat(backup.requestedEndMs).isEqualTo(schedule.requestedEndMs)
        assertThat(backup.paddingBeforeMs).isEqualTo(120_000L)
        assertThat(backup.paddingAfterMs).isEqualTo(60_000L)
        assertThat(backup.recurringRuleId).isEqualTo(schedule.recurringRuleId)
    }

    @Test
    fun `toRecordingRequest preserves legacy effective backup windows`() {
        val backup = ScheduledRecordingBackup(
            providerServerUrl = "https://example.com",
            providerUsername = "user",
            channelId = 100L,
            channelName = "BBC One",
            streamUrl = "https://example.com/live.ts",
            scheduledStartMs = 1_700_000_000_000L,
            scheduledEndMs = 1_700_000_540_000L,
            programTitle = "World News",
            recurrence = RecordingRecurrence.NONE
        )

        val request = backup.toRecordingRequest(providerId = 7L)

        assertThat(request.scheduledStartMs).isEqualTo(backup.scheduledStartMs)
        assertThat(request.scheduledEndMs).isEqualTo(backup.scheduledEndMs)
        assertThat(request.paddingBeforeMs).isEqualTo(0L)
        assertThat(request.paddingAfterMs).isEqualTo(0L)
    }

    @Test
    fun `toRecordingRequest restores requested window and explicit padding from new backups`() {
        val backup = ScheduledRecordingBackup(
            providerServerUrl = "https://example.com",
            providerUsername = "user",
            channelId = 100L,
            channelName = "BBC One",
            streamUrl = "https://example.com/live.ts",
            scheduledStartMs = 1_700_000_000_000L,
            scheduledEndMs = 1_700_000_540_000L,
            requestedStartMs = 1_700_000_120_000L,
            requestedEndMs = 1_700_000_480_000L,
            paddingBeforeMs = 120_000L,
            paddingAfterMs = 60_000L,
            programTitle = "World News",
            recurrence = RecordingRecurrence.WEEKLY,
            recurringRuleId = "rule-1"
        )

        val request = backup.toRecordingRequest(providerId = 7L)

        assertThat(request.scheduledStartMs).isEqualTo(backup.requestedStartMs)
        assertThat(request.scheduledEndMs).isEqualTo(backup.requestedEndMs)
        assertThat(request.paddingBeforeMs).isEqualTo(backup.paddingBeforeMs)
        assertThat(request.paddingAfterMs).isEqualTo(backup.paddingAfterMs)
        assertThat(request.recurrence).isEqualTo(RecordingRecurrence.WEEKLY)
        assertThat(request.recurringRuleId).isEqualTo("rule-1")
    }

    @Test
    fun `normalizedRecurringBackups collapses duplicate occurrences for the same recurring rule`() {
        val recurringFirst = ScheduledRecordingBackup(
            providerServerUrl = "https://example.com",
            providerUsername = "user",
            channelId = 100L,
            channelName = "BBC One",
            streamUrl = "https://example.com/live.ts",
            scheduledStartMs = 1_700_000_000_000L,
            scheduledEndMs = 1_700_000_540_000L,
            requestedStartMs = 1_700_000_120_000L,
            requestedEndMs = 1_700_000_480_000L,
            programTitle = "World News",
            recurrence = RecordingRecurrence.DAILY,
            recurringRuleId = "rule-1"
        )
        val recurringSecond = recurringFirst.copy(
            scheduledStartMs = 1_700_086_400_000L,
            scheduledEndMs = 1_700_086_940_000L,
            requestedStartMs = 1_700_086_520_000L,
            requestedEndMs = 1_700_086_880_000L
        )
        val oneShot = ScheduledRecordingBackup(
            providerServerUrl = "https://example.com",
            providerUsername = "user",
            channelId = 101L,
            channelName = "BBC Two",
            streamUrl = "https://example.com/other.ts",
            scheduledStartMs = 1_700_010_000_000L,
            scheduledEndMs = 1_700_010_540_000L,
            programTitle = "Documentary",
            recurrence = RecordingRecurrence.NONE
        )

        val normalized = listOf(recurringSecond, oneShot, recurringFirst).normalizedRecurringBackups()

        assertThat(normalized).hasSize(2)
        assertThat(normalized).contains(recurringFirst)
        assertThat(normalized).contains(oneShot)
    }

    @Test
    fun `normalizedRecurringBackups keeps recurring entries without stable identity`() {
        val first = ScheduledRecordingBackup(
            providerServerUrl = "https://example.com",
            providerUsername = "user",
            channelId = 100L,
            channelName = "BBC One",
            streamUrl = "https://example.com/live.ts",
            scheduledStartMs = 1_700_000_000_000L,
            scheduledEndMs = 1_700_000_540_000L,
            programTitle = "World News",
            recurrence = RecordingRecurrence.DAILY
        )
        val second = first.copy(
            scheduledStartMs = 1_700_086_400_000L,
            scheduledEndMs = 1_700_086_940_000L
        )

        val normalized = listOf(first, second).normalizedRecurringBackups()

        assertThat(normalized).containsExactly(first, second)
    }

    @Test
    fun `importScheduledRecordingBackups reports skipped and failed outcomes`() {
        val recordingManager: RecordingManager = mock()
        val provider = Provider(
            id = 7L,
            name = "Provider",
            type = ProviderType.M3U,
            serverUrl = "https://example.com",
            username = "user"
        )
        val existingSchedule = RecordingItem(
            id = "existing-1",
            providerId = 7L,
            channelId = 100L,
            channelName = "BBC One",
            streamUrl = "https://example.com/live.ts",
            scheduledStartMs = 1_700_000_000_000L,
            scheduledEndMs = 1_700_000_540_000L,
            status = RecordingStatus.SCHEDULED
        )
        val keepExisting = ScheduledRecordingBackup(
            providerServerUrl = provider.serverUrl,
            providerUsername = provider.username,
            channelId = 100L,
            channelName = "BBC One",
            streamUrl = "https://example.com/live.ts",
            scheduledStartMs = existingSchedule.scheduledStartMs,
            scheduledEndMs = existingSchedule.scheduledEndMs,
            programTitle = "World News"
        )
        val validationFailure = keepExisting.copy(
            channelId = 101L,
            channelName = "BBC Two",
            streamUrl = "https://example.com/other.ts",
            scheduledStartMs = 1_700_001_000_000L,
            scheduledEndMs = 1_700_001_540_000L
        )

        runBlocking {
            whenever(recordingManager.scheduleRecording(any()))
                .thenReturn(Result.error("Recording conflicts with an existing active recording for World News."))
        }

        val summary = kotlinx.coroutines.runBlocking {
            importScheduledRecordingBackups(
                recordings = listOf(keepExisting, validationFailure),
                storedProviders = listOf(provider),
                existingSchedules = mutableListOf(existingSchedule),
                conflictStrategy = BackupConflictStrategy.KEEP_EXISTING,
                recordingManager = recordingManager,
                nowMs = 1_699_999_000_000L
            )
        }

        assertThat(summary.importedCount).isEqualTo(0)
        assertThat(summary.skippedCount).isEqualTo(1)
        assertThat(summary.failedCount).isEqualTo(1)
        assertThat(summary.outcomes.map { it.disposition }).containsExactly(
            RecordingScheduleImportDisposition.SKIPPED_EXISTING,
            RecordingScheduleImportDisposition.FAILED
        )
        assertThat(summary.outcomes.last().reason).contains("conflicts")
        runBlocking {
            verify(recordingManager).scheduleRecording(any())
        }
    }

    @Test
    fun `importScheduledRecordingBackups reports replaced existing schedules`() {
        val recordingManager: RecordingManager = mock()
        val provider = Provider(
            id = 7L,
            name = "Provider",
            type = ProviderType.M3U,
            serverUrl = "https://example.com",
            username = "user"
        )
        val existingSchedule = RecordingItem(
            id = "existing-1",
            providerId = 7L,
            channelId = 100L,
            channelName = "BBC One",
            streamUrl = "https://example.com/live.ts",
            scheduledStartMs = 1_700_000_000_000L,
            scheduledEndMs = 1_700_000_540_000L,
            status = RecordingStatus.SCHEDULED
        )
        val imported = ScheduledRecordingBackup(
            providerServerUrl = provider.serverUrl,
            providerUsername = provider.username,
            channelId = 100L,
            channelName = "BBC One",
            streamUrl = "https://example.com/live.ts",
            scheduledStartMs = existingSchedule.scheduledStartMs,
            scheduledEndMs = existingSchedule.scheduledEndMs,
            programTitle = "World News"
        )
        val importedItem = existingSchedule.copy(id = "imported-1")

        runBlocking {
            whenever(recordingManager.cancelRecording(existingSchedule.id)).thenReturn(Result.success(Unit))
            whenever(recordingManager.scheduleRecording(any())).thenReturn(Result.success(importedItem))
        }

        val summary = kotlinx.coroutines.runBlocking {
            importScheduledRecordingBackups(
                recordings = listOf(imported),
                storedProviders = listOf(provider),
                existingSchedules = mutableListOf(existingSchedule),
                conflictStrategy = BackupConflictStrategy.REPLACE_EXISTING,
                recordingManager = recordingManager,
                nowMs = 1_699_999_000_000L
            )
        }

        assertThat(summary.importedCount).isEqualTo(1)
        assertThat(summary.failedCount).isEqualTo(0)
        assertThat(summary.outcomes.single().disposition).isEqualTo(RecordingScheduleImportDisposition.REPLACED_EXISTING)
        runBlocking {
            verify(recordingManager).cancelRecording(existingSchedule.id)
            verify(recordingManager).scheduleRecording(any())
        }
    }

    @Test
    fun `importScheduledRecordingBackups keeps old schedule when replacement cancellation fails`() = runBlocking {
        val recordingManager: RecordingManager = mock()
        val provider = Provider(
            id = 7L,
            name = "Provider",
            type = ProviderType.M3U,
            serverUrl = "https://example.com",
            username = "user"
        )
        val existingSchedule = RecordingItem(
            id = "existing-1",
            providerId = 7L,
            channelId = 100L,
            channelName = "BBC One",
            streamUrl = "https://example.com/live.ts",
            scheduledStartMs = 1_700_000_000_000L,
            scheduledEndMs = 1_700_000_540_000L,
            status = RecordingStatus.SCHEDULED
        )
        val imported = ScheduledRecordingBackup(
            providerServerUrl = provider.serverUrl,
            providerUsername = provider.username,
            channelId = 100L,
            channelName = "BBC One",
            streamUrl = "https://example.com/live.ts",
            scheduledStartMs = existingSchedule.scheduledStartMs,
            scheduledEndMs = existingSchedule.scheduledEndMs
        )
        val replacement = existingSchedule.copy(id = "replacement-1")
        whenever(recordingManager.scheduleRecording(any())).thenReturn(Result.success(replacement))
        whenever(recordingManager.cancelRecording(existingSchedule.id)).thenReturn(
            Result.error("old alarm cancellation failed")
        )
        whenever(recordingManager.cancelRecording(replacement.id)).thenReturn(Result.success(Unit))

        val schedules = mutableListOf(existingSchedule)
        val summary = importScheduledRecordingBackups(
            recordings = listOf(imported),
            storedProviders = listOf(provider),
            existingSchedules = schedules,
            conflictStrategy = BackupConflictStrategy.REPLACE_EXISTING,
            recordingManager = recordingManager,
            nowMs = 1_699_999_000_000L
        )

        assertThat(summary.importedCount).isEqualTo(0)
        assertThat(summary.failedCount).isEqualTo(1)
        assertThat(summary.outcomes.single().reason).contains("Could not replace existing schedule")
        assertThat(schedules).containsExactly(existingSchedule)
        verify(recordingManager).cancelRecording(replacement.id)
        Unit
    }

    private class RecordingTransactionRunner : DatabaseTransactionRunner {
        var calls: Int = 0
        private var depth: Int = 0

        val isInTransaction: Boolean
            get() = depth > 0

        override suspend fun <T> inTransaction(block: suspend () -> T): T {
            calls += 1
            depth += 1
            return try {
                block()
            } finally {
                depth -= 1
            }
        }
    }

    private suspend fun inspectAdmissionFailure(name: String, json: String): BackupAdmissionException {
        val context: Context = mock()
        val contentResolver: ContentResolver = mock()
        whenever(context.contentResolver).thenReturn(contentResolver)
        whenever(contentResolver.openInputStream(Uri.parse("content://$name"))).thenReturn(
            ByteArrayInputStream(json.toByteArray())
        )
        val result = backupManagerForValidation(context).inspectBackup("content://$name")
        val error = result as Result.Error
        assertThat(error.exception).isInstanceOf(BackupAdmissionException::class.java)
        return error.exception as BackupAdmissionException
    }

    private class PrefixThenPaddingInputStream(
        private val prefix: ByteArray,
        private val totalBytes: Int
    ) : InputStream() {
        private var position = 0

        override fun read(): Int {
            if (position >= totalBytes) return -1
            val value = if (position < prefix.size) prefix[position].toInt() and 0xff else ' '.code
            position += 1
            return value
        }
    }

    private class CancellingInputStream(
        private val prefix: ByteArray
    ) : InputStream() {
        private var position = 0

        override fun read(): Int {
            if (position >= prefix.size) throw CancellationException("cancelled during read")
            return prefix[position++].toInt() and 0xff
        }
    }

    private fun Provider.backupIdentityForTest(): Triple<String, String, String> =
        Triple(serverUrl, username, stalkerMacAddress)

    @Test
    fun `automatic sync backup uses portable identities instead of local provider ids`() = runBlocking {
        val preferences: PreferencesRepository = mock()
        val settings = com.streamvault.domain.sync.AutomaticSyncSettings(catalogHours = 48, unmeteredOnly = true)
        whenever(preferences.automaticSyncConfiguration).thenReturn(flowOf(
            com.streamvault.domain.sync.AutomaticSyncConfiguration(providers = mapOf(7L to settings))))
        val manager = backupManagerForValidation(mock(), preferencesRepository = preferences)
        val provider = ProviderEntity(id = 7L, name = "Portal", type = ProviderType.STALKER_PORTAL,
            serverUrl = "https://portal.example.test", stalkerMacAddress = "00:11:22:33:44:55")
        val first = manager.automaticSyncPreferenceBackup(listOf(provider))
        whenever(preferences.automaticSyncConfiguration).thenReturn(flowOf(
            com.streamvault.domain.sync.AutomaticSyncConfiguration(providers = mapOf(99L to settings))))
        val remapped = manager.automaticSyncPreferenceBackup(listOf(provider.copy(id = 99L)))
        assertThat(first).isEqualTo(remapped)
        assertThat(first.keys).contains("automaticSyncDefaults")
        assertThat(first.values.any { it.contains("\"catalogHours\":48") }).isTrue()
    }

    @Test
    fun `export leaves out guide assignments and pins whose source is gone`() = runBlocking {
        val provider = Provider(
            id = 2L,
            name = "Source",
            type = ProviderType.XTREAM_CODES,
            serverUrl = "https://example.com",
            username = "user"
        )
        val sources: EpgSourceDao = mock()
        whenever(sources.getById(1L)).thenReturn(
            EpgSourceEntity(id = 1L, name = "Guide", url = "https://example.com/guide.xml")
        )
        val assignments: com.streamvault.data.local.dao.ProviderEpgSourceDao = mock()
        whenever(assignments.getForProviderSync(provider.id)).thenReturn(
            listOf(1L, 9L).map { sourceId ->
                com.streamvault.data.local.entity.ProviderEpgSourceEntity(
                    providerId = provider.id,
                    epgSourceId = sourceId
                )
            }
        )
        val mappings: com.streamvault.data.local.dao.ChannelEpgMappingDao = mock()
        whenever(mappings.getForProvider(provider.id)).thenReturn(
            listOf(40L to 1L, 41L to 9L).map { (channelId, sourceId) ->
                com.streamvault.data.local.entity.ChannelEpgMappingEntity(
                    providerChannelId = channelId,
                    providerId = provider.id,
                    sourceType = "EXTERNAL",
                    epgSourceId = sourceId,
                    xmltvChannelId = "news",
                    isManualOverride = true
                )
            }
        )
        val channelDao: ChannelDao = mock()
        whenever(channelDao.getById(40L)).thenReturn(
            ChannelEntity(id = 40L, streamId = 400L, name = "World News", providerId = provider.id)
        )
        val manager = backupManagerForValidation(
            context = mock(),
            channelDao = channelDao,
            epgSourceDao = sources,
            providerEpgSourceDao = assignments,
            channelEpgMappingDao = mappings
        )
        var channelsMissing = 0

        val exportedAssignments = manager.buildProviderEpgAssignmentBackups(listOf(provider))!!
        val exportedPins = manager.buildManualEpgMappingBackups(listOf(provider)) { channelsMissing++ }!!

        assertThat(exportedAssignments.map { it.sourceUrl }).containsExactly("https://example.com/guide.xml")
        assertThat(exportedPins.map { it.channel.name }).containsExactly("World News")
        assertThat(channelsMissing).isEqualTo(0)
    }

    private fun stubGuidePreferenceExport(
        preferencesRepository: PreferencesRepository,
        guideCategoryId: Long
    ) {
        whenever(preferencesRepository.lastActiveProviderId).thenReturn(flowOf(null))
        whenever(preferencesRepository.guideDefaultCategoryId).thenReturn(flowOf(guideCategoryId))
        whenever(preferencesRepository.promotedLiveGroupIds).thenReturn(flowOf(emptySet()))
        whenever(preferencesRepository.getHiddenChannelIds(any())).thenReturn(flowOf(emptySet()))
        whenever(preferencesRepository.getHiddenCategoryIds(any(), any())).thenReturn(flowOf(emptySet()))
        whenever(preferencesRepository.getPinnedCategoryIds(any(), any())).thenReturn(flowOf(emptySet()))
        whenever(preferencesRepository.getCategorySortMode(any(), any())).thenReturn(
            flowOf(com.streamvault.domain.model.CategorySortMode.DEFAULT)
        )
        whenever(preferencesRepository.epgTimeShiftsByProvider).thenReturn(flowOf(emptyMap()))
        whenever(preferencesRepository.liveVariantSelections).thenReturn(flowOf(emptyMap()))
        whenever(preferencesRepository.vodVariantSelections).thenReturn(flowOf(emptyMap()))
        whenever(preferencesRepository.vodTrackPreferencesByScope).thenReturn(flowOf(emptyMap()))
    }

    private fun backupManagerForValidation(
        context: Context,
        preferencesRepository: PreferencesRepository = mock(),
        providerDao: ProviderDao = mock(),
        favoriteDao: FavoriteDao = mock(),
        checkpointDao: BackupRestoreCheckpointDao? = null,
        restoreLedgerDao: BackupRestoreLedgerDao? = null,
        channelDao: ChannelDao = mock(),
        movieDao: MovieDao = mock(),
        categoryRepository: CategoryRepository = mock(),
        virtualGroupDao: VirtualGroupDao = mock(),
        credentialCrypto: CredentialCrypto = mock(),
        epgSourceDao: EpgSourceDao? = null,
        providerEpgSourceDao: com.streamvault.data.local.dao.ProviderEpgSourceDao? = null,
        channelEpgMappingDao: com.streamvault.data.local.dao.ChannelEpgMappingDao? = null,
        combinedM3uProfileMemberDao: com.streamvault.data.local.dao.CombinedM3uProfileMemberDao? = null,
        combinedM3uProfileDao: com.streamvault.data.local.dao.CombinedM3uProfileDao? = null,
        recordingManager: RecordingManager = mock(),
        storedProviders: List<Provider> = emptyList(),
        categoryDao: CategoryDao? = null,
        liveChannelOrderRepository: LiveChannelOrderRepository? = null,
        applicationScope: kotlinx.coroutines.CoroutineScope? = null,
        providerSnapshotDao: ProviderSnapshotDao = acceptingSnapshotDao(),
        stalkerPortalStateStore: com.streamvault.data.remote.stalker.StalkerPortalStateStore? = null,
    ): BackupManagerImpl {
        whenever(preferencesRepository.defaultCategoryId).thenReturn(flowOf(null))
        whenever(preferencesRepository.hideStremioAddons).thenReturn(flowOf(false))
        whenever(preferencesRepository.tvHomeRecommendations).thenReturn(flowOf(false))
        whenever(recordingManager.observeRecordingItems()).thenReturn(flowOf(emptyList()))
        whenever(recordingManager.observeStorageState()).thenReturn(flowOf(RecordingStorageState()))
        return BackupManagerImpl(
            context = context,
            preferencesRepository = preferencesRepository,
            credentialCrypto = credentialCrypto,
            providerDao = providerDao,
            favoriteDao = favoriteDao,
            virtualGroupDao = virtualGroupDao,
            playbackHistoryDao = mock<PlaybackHistoryDao>(),
            movieDao = movieDao,
            episodeDao = mock<EpisodeDao>(),
            categoryRepository = categoryRepository,
            recordingScheduleDao = mock<RecordingScheduleDao>(),
            recordingManager = recordingManager,
            transactionRunner = object : DatabaseTransactionRunner {
                override suspend fun <T> inTransaction(block: suspend () -> T): T = block()
            },
            gson = Gson(),
            providerSnapshotRepository = object : ProviderSnapshotRepository {
            override suspend fun getSnapshot(providerId: Long) =
                storedProviders.firstOrNull { it.id == providerId }?.toProviderSnapshot()

            override suspend fun compareAndSetStalkerLearning(
                providerId: Long,
                learning: com.streamvault.domain.model.StalkerPortalLearning
            ): Boolean = false

            override suspend fun updateCatalogLayout(
                providerId: Long,
                layout: com.streamvault.domain.model.CatalogLayout,
                detectionVersion: Int
            ) = Unit
            },
            providerSnapshotDao = providerSnapshotDao,
            providerConfigurationCodec = ProviderConfigurationCodec(Gson(), credentialCrypto),
            backupRestoreCheckpointDao = checkpointDao,
            backupRestoreLedgerDao = restoreLedgerDao,
            channelDao = channelDao,
            seriesDao = mock(),
            categoryDao = categoryDao,
            epgSourceDao = epgSourceDao,
            providerEpgSourceDao = providerEpgSourceDao,
            channelEpgMappingDao = channelEpgMappingDao,
            combinedM3uProfileDao = combinedM3uProfileDao,
            combinedM3uProfileMemberDao = combinedM3uProfileMemberDao,
            liveChannelOrderRepository = liveChannelOrderRepository,
            applicationScope = applicationScope,
            stalkerPortalStateStore = stalkerPortalStateStore
        )
    }

    private fun preferencesOnlyPlan() = BackupImportPlan(
        importPreferences = true,
        importProviders = false,
        importSavedLibrary = false,
        importPlaybackHistory = false,
        importMultiViewPresets = false,
        importRecordingSchedules = false
    )

    private fun snapshotRepositoryFor(vararg providers: Provider) = object : ProviderSnapshotRepository {
        override suspend fun getSnapshot(providerId: Long) =
            checkNotNull(providers.firstOrNull { it.id == providerId }) {
                "No typed provider fixture for id=$providerId; available=${providers.map { it.id }}"
            }.toProviderSnapshot()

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

    private fun acceptingSnapshotDao(): ProviderSnapshotDao = mock<ProviderSnapshotDao>().also { dao ->
        runBlocking {
            whenever(dao.getConfig(any())).thenReturn(null)
            whenever(dao.commitConfiguration(any())).thenReturn(true)
        }
    }

    @Test
    fun `re-importing a PARTIAL restore reopens it so the room section runs again`() = runBlocking {
        val (ledgerDao, result) = importV14FavoriteWithPriorAttempt(checkpointState = "PARTIAL", ledgerJobStatus = null)

        assertThat(result).isInstanceOf(Result.Success::class.java)
        val jobId = requireNotNull((result as Result.Success).data.restoreJobId)
        verify(ledgerDao).resetJobForNewAttempt(eq(jobId), any())
        Unit
    }

    private fun preferenceCheckpointDao(state: String, snapshot: Map<String, String>): BackupRestoreCheckpointDao {
        val checkpointDao: BackupRestoreCheckpointDao = mock()
        runBlocking {
            whenever(checkpointDao.get(any())).thenReturn(
                BackupRestoreCheckpointEntity(
                    restoreKey = "snapshot",
                    roomComplete = true,
                    state = state,
                    preferenceSnapshotJson = Gson().toJson(snapshot),
                    createdAt = 1L,
                    updatedAt = 1L
                )
            )
        }
        return checkpointDao
    }

    private suspend fun importPreferencesWithCheckpoint(
        state: String,
        snapshot: Map<String, String>,
        preferences: PreferencesRepository
    ): BackupRestoreCheckpointDao {
        val context: Context = mock()
        val resolver: ContentResolver = mock()
        val providerDao: ProviderDao = mock()
        whenever(context.contentResolver).thenReturn(resolver)
        whenever(providerDao.getAllSync()).thenReturn(emptyList())
        whenever(resolver.openInputStream(Uri.parse("content://stale-snapshot"))).thenReturn(
            ByteArrayInputStream(Gson().toJson(BackupData(preferences = mapOf("movieFeaturedMode" to "RANDOM"))).toByteArray())
        )
        val checkpointDao = preferenceCheckpointDao(state, snapshot)
        backupManagerForValidation(
            context = context,
            preferencesRepository = preferences,
            providerDao = providerDao,
            checkpointDao = checkpointDao
        ).importConfig("content://stale-snapshot", preferencesOnlyPlan())
        return checkpointDao
    }

    @Test
    fun `retrying a finished partial restore does not roll back to the stale preference snapshot`() = runBlocking {
        val preferences: PreferencesRepository = mock()
        val checkpointDao = importPreferencesWithCheckpoint(
            state = "PARTIAL",
            snapshot = mapOf("seriesFeaturedMode" to "UP_NEXT"),
            preferences = preferences
        )

        verify(preferences, never()).setVodFeaturedMode(series = true, mode = "UP_NEXT")
        verify(checkpointDao, org.mockito.kotlin.atLeastOnce()).setPreferenceSnapshot(any(), eq(null), any())
        Unit
    }

    @Test
    fun `resuming a crashed running restore still restores its preference snapshot`() = runBlocking {
        val preferences: PreferencesRepository = mock()
        importPreferencesWithCheckpoint(
            state = "RUNNING",
            snapshot = mapOf("seriesFeaturedMode" to "UP_NEXT"),
            preferences = preferences
        )

        verify(preferences).setVodFeaturedMode(series = true, mode = "UP_NEXT")
        Unit
    }

    @Test
    fun `cancelling a preference import rolls the settings back and rethrows cancellation`() = runBlocking {
        val context: Context = mock()
        val resolver: ContentResolver = mock()
        val preferences: PreferencesRepository = mock()
        val providerDao: ProviderDao = mock()
        whenever(context.contentResolver).thenReturn(resolver)
        whenever(providerDao.getAllSync()).thenReturn(emptyList())
        whenever(resolver.openInputStream(Uri.parse("content://cancel-prefs"))).thenReturn(
            ByteArrayInputStream(
                Gson().toJson(BackupData(preferences = mapOf("movieFeaturedMode" to "RANDOM", "guideFavoritesOnly" to "true"))).toByteArray()
            )
        )
        doThrow(CancellationException("screen closed")).whenever(preferences).setGuideFavoritesOnly(true)

        assertThrows(CancellationException::class.java) {
            runBlocking {
                backupManagerForValidation(
                    context = context,
                    preferencesRepository = preferences,
                    providerDao = providerDao,
                    checkpointDao = preferenceCheckpointDao("RUNNING", mapOf("movieFeaturedMode" to ""))
                ).importConfig("content://cancel-prefs", preferencesOnlyPlan())
            }
        }

        // Rolled back to "unset" even though the surrounding coroutine was cancelled.
        verify(preferences, org.mockito.kotlin.atLeastOnce()).clearVodFeaturedMode(series = false)
    }

    @Test
    fun `import keeps running in the application scope when the caller is cancelled`() = runBlocking {
        val context: Context = mock()
        val resolver: ContentResolver = mock()
        val preferences: PreferencesRepository = mock()
        val providerDao: ProviderDao = mock()
        val started = kotlinx.coroutines.CompletableDeferred<Unit>()
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        whenever(context.contentResolver).thenReturn(resolver)
        whenever(providerDao.getAllSync()).thenAnswer {
            started.complete(Unit)
            runBlocking { gate.await() }
            emptyList<ProviderEntity>()
        }
        whenever(resolver.openInputStream(Uri.parse("content://detached"))).thenReturn(
            ByteArrayInputStream(Gson().toJson(BackupData(preferences = mapOf("parentalControlLevel" to "4"))).toByteArray())
        )
        val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Default)
        val manager = backupManagerForValidation(
            context = context,
            preferencesRepository = preferences,
            providerDao = providerDao,
            applicationScope = scope
        )

        val caller = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Default).launch { manager.importConfig("content://detached", preferencesOnlyPlan()) }
        started.await()
        caller.cancelAndJoin()
        gate.complete(Unit)
        scope.coroutineContext[kotlinx.coroutines.Job]!!.children.toList().forEach { it.join() }

        verify(preferences).setParentalControlLevel(4)
        Unit
    }

    @Test
    fun `inspect turns an out of memory error into a normal error result`() = runBlocking {
        val context: Context = mock()
        val resolver: ContentResolver = mock()
        whenever(context.contentResolver).thenReturn(resolver)
        whenever(resolver.openInputStream(Uri.parse("content://oom"))).thenReturn(
            object : java.io.InputStream() {
                override fun read(): Int = throw OutOfMemoryError("test")
                override fun read(b: ByteArray, off: Int, len: Int): Int = throw OutOfMemoryError("test")
            }
        )

        val result = backupManagerForValidation(context = context).inspectBackup("content://oom")

        assertThat(result).isInstanceOf(Result.Error::class.java)
    }

    @Test
    fun `nested unknown enum in a portable favorite is skipped instead of crashing the restore`() = runBlocking {
        val context: Context = mock()
        val resolver: ContentResolver = mock()
        val provider = BackupProviderReference(
            serverUrl = "https://example.com/",
            username = "user",
            providerType = ProviderType.XTREAM_CODES
        )
        val backup = BackupData(
            version = 14,
            portableFavorites = listOf(
                PortableFavoriteBackup(PortableContentReference(provider, ContentType.LIVE, "42", name = "News"))
            )
        )
        val json = Gson().toJson(backup).replace("\"contentType\":\"LIVE\"", "\"contentType\":\"HOLOGRAM\"")
        assertThat(json).contains("HOLOGRAM")
        whenever(context.contentResolver).thenReturn(resolver)
        whenever(resolver.openInputStream(Uri.parse("content://nested-enum"))).thenReturn(ByteArrayInputStream(json.toByteArray()))
        val providerDao: ProviderDao = mock()
        whenever(providerDao.getAllSync()).thenReturn(emptyList())
        val ledgerDao: BackupRestoreLedgerDao = mock()

        val result = backupManagerForValidation(
            context = context,
            providerDao = providerDao,
            restoreLedgerDao = ledgerDao
        ).importConfig(
            "content://nested-enum",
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
        verify(ledgerDao, never()).insertLedger(any(), any())
        Unit
    }

    @Test
    fun `bundled credentials are applied on a partial outcome with type and MAC aware matching`() = runBlocking {
        val context: Context = mock()
        val resolver: ContentResolver = mock()
        val preferences: PreferencesRepository = mock()
        val providerDao: ProviderDao = mock()
        val credentialCrypto: CredentialCrypto = mock()
        val snapshotDao = acceptingSnapshotDao()
        val stalkerState: com.streamvault.data.remote.stalker.StalkerPortalStateStore = mock()
        whenever(credentialCrypto.encryptIfNeeded(any())).thenReturn("enc")
        val xtream = Provider(id = 1L, name = "X", type = ProviderType.XTREAM_CODES, serverUrl = "https://example.com", username = "alice")
        val stalker = Provider(
            id = 2L, name = "S", type = ProviderType.STALKER_PORTAL, serverUrl = "https://example.com",
            username = "alice", stalkerMacAddress = "00:1A:79:00:00:01"
        )
        whenever(context.contentResolver).thenReturn(resolver)
        whenever(providerDao.getAllSync()).thenReturn(
            listOf(
                ProviderEntity(id = 1L, name = "X", type = ProviderType.XTREAM_CODES, serverUrl = xtream.serverUrl, username = "alice"),
                ProviderEntity(id = 2L, name = "S", type = ProviderType.STALKER_PORTAL, serverUrl = stalker.serverUrl, username = "alice")
            )
        )
        whenever(resolver.openInputStream(Uri.parse("content://creds"))).thenReturn(
            ByteArrayInputStream(Gson().toJson(BackupData(preferences = mapOf("parentalControlLevel" to "4"))).toByteArray())
        )
        // A failing preference section makes the overall outcome PARTIAL.
        doThrow(IllegalStateException("DataStore unavailable")).whenever(preferences).setParentalControlLevel(4)
        val credentials = listOf(
            com.streamvault.domain.manager.ProviderCredentials("https://example.com", "alice", "xtream-pw", ProviderType.XTREAM_CODES),
            com.streamvault.domain.manager.ProviderCredentials("https://example.com", "alice", "stalker-pw", ProviderType.STALKER_PORTAL, "00:1a:79:00:00:01"),
            com.streamvault.domain.manager.ProviderCredentials("https://nowhere.example", "bob", "lost", ProviderType.XTREAM_CODES)
        )

        val result = backupManagerForValidation(
            context = context,
            preferencesRepository = preferences,
            providerDao = providerDao,
            credentialCrypto = credentialCrypto,
            storedProviders = listOf(xtream, stalker),
            providerSnapshotDao = snapshotDao,
            stalkerPortalStateStore = stalkerState
        ).importConfig(
            "content://creds",
            preferencesOnlyPlan().copy(importProviders = true, providerCredentials = credentials)
        )

        assertThat(result).isInstanceOf(Result.Success::class.java)
        val import = (result as Result.Success).data
        assertThat(import.outcome).isEqualTo(BackupRestoreOutcome.PARTIAL)
        assertThat(import.unmatchedCredentialCount).isEqualTo(1)
        val committed = argumentCaptor<com.streamvault.data.local.entity.ProviderConfigEntity>()
        verify(snapshotDao, org.mockito.kotlin.times(2)).commitConfiguration(committed.capture())
        assertThat(committed.allValues.map { it.providerId }).containsExactly(1L, 2L)
        // Only the Stalker provider's learned portal state is dropped after its password changed.
        verify(stalkerState).invalidate(2L)
        verify(stalkerState, never()).invalidate(1L)
        Unit
    }

    @Test
    fun `restoring an EPG time shift entry without a time zone leaves the provider zone alone`() = runBlocking {
        val context: Context = mock()
        val resolver: ContentResolver = mock()
        val preferences: PreferencesRepository = mock()
        val providerDao: ProviderDao = mock()
        val categoryRepository: CategoryRepository = mock()
        val reference = BackupProviderReference("https://example.com", "user")
        val provider = Provider(
            id = 7L, name = "Target", type = ProviderType.XTREAM_CODES,
            serverUrl = reference.serverUrl, username = reference.username
        )
        whenever(context.contentResolver).thenReturn(resolver)
        whenever(providerDao.getAllSync()).thenReturn(listOf(provider.toEntity()))
        whenever(categoryRepository.getCategories(provider.id)).thenReturn(flowOf(emptyList()))
        whenever(resolver.openInputStream(Uri.parse("content://old-epg-shift"))).thenReturn(
            ByteArrayInputStream(
                Gson().toJson(
                    BackupData(
                        portableProviderPreferences = PortableProviderPreferencesBackup(
                            providers = listOf(reference),
                            epgTimeShifts = listOf(
                                com.streamvault.domain.manager.PortableEpgTimeShiftReference(reference, 30),
                                com.streamvault.domain.manager.PortableEpgTimeShiftReference(
                                    BackupProviderReference("https://other.example", "user"), 5, "Europe/Amsterdam"
                                )
                            ),
                            epgTimeShiftsSpecified = true
                        )
                    )
                ).toByteArray()
            )
        )

        backupManagerForValidation(
            context = context,
            preferencesRepository = preferences,
            providerDao = providerDao,
            categoryRepository = categoryRepository,
            storedProviders = listOf(provider)
        ).importConfig("content://old-epg-shift", preferencesOnlyPlan())

        verify(preferences).setEpgTimeShiftMinutes(7L, 30)
        verify(preferences, never()).setEpgTimezoneId(any(), anyOrNull())
        Unit
    }
}
