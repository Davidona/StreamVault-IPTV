package com.streamvault.data.manager

import com.google.common.truth.Truth.assertThat
import com.google.gson.Gson
import com.streamvault.data.local.DatabaseTransactionRunner
import com.streamvault.data.local.dao.BackupRestoreLedgerDao
import com.streamvault.data.local.dao.ChannelDao
import com.streamvault.data.local.dao.CategoryDao
import com.streamvault.data.local.dao.ChannelPreferenceDao
import com.streamvault.data.local.dao.ChannelEpgMappingDao
import com.streamvault.data.local.dao.EpgSourceDao
import com.streamvault.data.local.dao.EpisodeDao
import com.streamvault.data.local.dao.FavoriteDao
import com.streamvault.data.local.dao.MovieDao
import com.streamvault.data.local.dao.PlaybackHistoryDao
import com.streamvault.data.local.dao.ProviderDao
import com.streamvault.data.local.dao.SearchHistoryDao
import com.streamvault.data.local.dao.SeriesDao
import com.streamvault.data.local.dao.VirtualGroupDao
import com.streamvault.data.local.entity.BackupRestoreItemEntity
import com.streamvault.data.local.entity.ChannelEntity
import com.streamvault.data.local.entity.CategoryEntity
import com.streamvault.data.local.entity.EpisodeEntity
import com.streamvault.data.local.entity.FavoriteEntity
import com.streamvault.data.local.entity.ProviderEntity
import com.streamvault.data.local.entity.SeriesEntity
import com.streamvault.data.local.entity.VirtualGroupEntity
import com.streamvault.data.provider.toProviderSnapshot
import com.streamvault.domain.manager.ScheduledRecordingBackup
import com.streamvault.domain.model.RecordingItem
import com.streamvault.domain.model.Result
import com.streamvault.domain.manager.BackupProviderReference
import com.streamvault.domain.manager.PortableContentReference
import com.streamvault.domain.manager.PortableCategoryReference
import com.streamvault.domain.manager.PortableCustomGroupBackup
import com.streamvault.domain.manager.PortableFavoriteBackup
import com.streamvault.domain.manager.PortableMultiViewPresetV14Backup
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.ProviderType
import com.streamvault.domain.model.LegacyProvider
import com.streamvault.data.preferences.PreferencesRepository
import com.streamvault.domain.repository.ProviderSnapshotRepository
import com.streamvault.domain.manager.RecordingManager
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.flowOf
import org.junit.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.argThat
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.isNull
import org.mockito.kotlin.verify
import org.mockito.kotlin.inOrder
import org.mockito.kotlin.atLeastOnce
import org.mockito.kotlin.whenever
import org.mockito.kotlin.never

class PendingBackupRestoreCoordinatorTest {
    @Test
    fun `every deferred section must have state matrix or replace scope coverage`() {
        val implemented = PendingBackupRestoreCoordinator::class.java.declaredFields
            .filter { it.name.startsWith("SECTION_") }
            .map { field -> field.isAccessible = true; field.get(null) as String }
        val covered = PendingBackupRestoreStateMatrixTest.cases().map { it[0] }.toSet() + "REPLACE_SCOPE"
        assertThat(implemented).containsExactlyElementsIn(covered)
    }

    @Test
    fun `cancellation leaves restore instruction retryable`() = runBlocking {
        val ledger: BackupRestoreLedgerDao = mock()
        val providerDao: ProviderDao = mock()
        val channelDao: ChannelDao = mock()
        val gson = Gson()
        val reference = PortableContentReference(
            BackupProviderReference("https://example.com", "user", providerType = ProviderType.XTREAM_CODES),
            ContentType.LIVE,
            "42"
        )
        val item = BackupRestoreItemEntity(
            id = 10,
            jobId = "job",
            providerIdentityKey = "provider",
            localProviderId = 77,
            section = "FAVORITES",
            contentType = "LIVE",
            stableReferenceKey = "LIVE:42",
            referenceJson = gson.toJson(reference),
            payloadJson = gson.toJson(PortableFavoriteBackup(reference)),
            createdAt = System.currentTimeMillis(),
            updatedAt = 1
        )
        whenever(providerDao.getById(77)).thenReturn(
            ProviderEntity(id = 77, name = "Provider", type = ProviderType.XTREAM_CODES)
        )
        whenever(ledger.getRetryableItemsByLocalProviderId(77)).thenReturn(listOf(item))
        whenever(channelDao.getByStreamId(77, 42)).thenThrow(CancellationException("cancelled"))

        var cancelled = false
        try {
            coordinator(ledger, providerDao, mock(), channelDao, gson).applyForProvider(77, countAttempt = true)
        } catch (_: CancellationException) {
            cancelled = true
        }

        assertThat(cancelled).isTrue()
        verify(ledger, never()).updateItemStatus(any(), any(), any(), any(), any(), any())
    }

    @Test
    fun `replace scope clears existing favorites only after every backup reference resolves`() = runBlocking {
        val ledger: BackupRestoreLedgerDao = mock()
        val providerDao: ProviderDao = mock()
        val favoriteDao: FavoriteDao = mock()
        val channelDao: ChannelDao = mock()
        val gson = Gson()
        val provider = ProviderEntity(id = 77, name = "Provider", type = ProviderType.XTREAM_CODES)
        val reference = PortableContentReference(
            provider = BackupProviderReference("https://example.com", "user", providerType = ProviderType.XTREAM_CODES),
            contentType = ContentType.LIVE,
            remoteContentId = "42"
        )
        val marker = BackupRestoreItemEntity(
            id = 1, jobId = "job", providerIdentityKey = "provider", localProviderId = 77,
            section = "REPLACE_SCOPE", contentType = "LIVE", stableReferenceKey = "scope:FAVORITES:LIVE",
            referenceJson = "{}",
            payloadJson = """{"provider":null,"targetSection":"FAVORITES","contentType":"LIVE"}""",
            createdAt = System.currentTimeMillis(), updatedAt = 1
        )
        val favorite = BackupRestoreItemEntity(
            id = 2, jobId = "job", providerIdentityKey = "provider", localProviderId = 77,
            section = "FAVORITES", contentType = "LIVE", stableReferenceKey = "LIVE:42",
            referenceJson = gson.toJson(reference), payloadJson = gson.toJson(PortableFavoriteBackup(reference)),
            createdAt = System.currentTimeMillis(), updatedAt = 1
        )
        val otherProviderFavorite = favorite.copy(
            id = 3,
            providerIdentityKey = "other-provider",
            stableReferenceKey = "LIVE:99",
            referenceJson = gson.toJson(reference.copy(remoteContentId = "99")),
            payloadJson = gson.toJson(PortableFavoriteBackup(reference.copy(remoteContentId = "99")))
        )
        whenever(providerDao.getById(77)).thenReturn(provider)
        whenever(ledger.getRetryableItemsByLocalProviderId(77)).thenReturn(listOf(marker, favorite))
        whenever(ledger.getRetryableItems("__GLOBAL__")).thenReturn(emptyList())
        whenever(ledger.getItems("job")).thenReturn(listOf(marker, favorite, otherProviderFavorite))
        whenever(channelDao.getByStreamId(77, 42)).thenReturn(ChannelEntity(id = 900, streamId = 42, name = "News", providerId = 77))
        whenever(favoriteDao.get(77, 900, "LIVE", null)).thenReturn(null)

        coordinator(ledger, providerDao, favoriteDao, channelDao, gson).applyForProvider(77, countAttempt = true)

        inOrder(favoriteDao) {
            verify(favoriteDao).deleteGlobalByProviderAndType(77, "LIVE")
            verify(favoriteDao, atLeastOnce()).insert(any())
        }
    }

    @Test
    fun `provider pass rebinds pending items when local provider id changes again`() = runBlocking {
        val ledger: BackupRestoreLedgerDao = mock()
        val providerDao: ProviderDao = mock()
        val channelDao: ChannelDao = mock()
        val favoriteDao: FavoriteDao = mock()
        val snapshots: ProviderSnapshotRepository = mock()
        val gson = Gson()
        val provider = LegacyProvider(
            id = 88,
            name = "Recreated",
            type = ProviderType.XTREAM_CODES,
            serverUrl = "https://example.com",
            username = "user"
        )
        val reference = PortableContentReference(
            provider = BackupProviderReference(
                serverUrl = "https://example.com",
                username = "user",
                providerType = ProviderType.XTREAM_CODES
            ),
            contentType = ContentType.LIVE,
            remoteContentId = "42"
        )
        val item = BackupRestoreItemEntity(
            id = 7,
            jobId = "job",
            providerIdentityKey = "https://example.com|user|XTREAM_CODES|",
            localProviderId = 77,
            section = "FAVORITES",
            contentType = "LIVE",
            stableReferenceKey = "LIVE:42",
            referenceJson = gson.toJson(reference),
            payloadJson = gson.toJson(PortableFavoriteBackup(reference)),
            createdAt = System.currentTimeMillis(),
            updatedAt = 1
        )
        whenever(providerDao.getById(88)).thenReturn(provider.copy().let {
            ProviderEntity(id = it.id, name = it.name, type = it.type, serverUrl = it.serverUrl, username = it.username)
        })
        whenever(snapshots.getSnapshot(88)).thenReturn(provider.toProviderSnapshot())
        whenever(ledger.getRetryableItemsByLocalProviderId(88)).thenReturn(emptyList())
        whenever(ledger.getRetryableItems(item.providerIdentityKey)).thenReturn(listOf(item))
        whenever(channelDao.getByStreamId(88, 42)).thenReturn(
            ChannelEntity(id = 901, streamId = 42, name = "News", providerId = 88)
        )
        whenever(favoriteDao.get(88, 901, "LIVE", null)).thenReturn(null)

        val coordinator = PendingBackupRestoreCoordinator(
            ledger, providerDao, favoriteDao, mock(), mock(), channelDao, mock(), mock(), mock(),
            mock(), mock(), mock(), mock(), mock(), snapshots, mock(), gson
        )

        assertThat(coordinator.applyForProvider(88, countAttempt = true).appliedCount).isEqualTo(1)
        verify(ledger).updateItemStatus(eq(7), eq(BackupRestoreItemEntity.STATUS_APPLIED), eq(88), eq(1), isNull(), any())
    }

    @Test
    fun `hidden category fetch requirements include only categories referenced by pending restore items`() = runBlocking {
        val ledger: BackupRestoreLedgerDao = mock()
        val preferences: PreferencesRepository = mock()
        val gson = Gson()
        val reference = PortableContentReference(
            provider = BackupProviderReference("https://example.com", "user", providerType = ProviderType.XTREAM_CODES),
            contentType = ContentType.LIVE,
            remoteContentId = "42",
            remoteCategoryId = "9",
            name = "News"
        )
        whenever(preferences.getHiddenCategoryIds(77, ContentType.LIVE)).thenReturn(flowOf(setOf(9, 10)))
        whenever(ledger.getRetryableItemsByLocalProviderId(77)).thenReturn(
            listOf(
                BackupRestoreItemEntity(
                    id = 1,
                    jobId = "job",
                    providerIdentityKey = "provider",
                    localProviderId = 77,
                    section = "FAVORITES",
                    contentType = "LIVE",
                    stableReferenceKey = "LIVE:42",
                    referenceJson = gson.toJson(reference),
                    payloadJson = gson.toJson(PortableFavoriteBackup(reference)),
                    createdAt = System.currentTimeMillis(),
                    updatedAt = 1
                )
            )
        )
        whenever(ledger.getRetryableItems("__GLOBAL__")).thenReturn(emptyList())

        val coordinator = PendingBackupRestoreCoordinator(
            ledgerDao = ledger,
            providerDao = mock(),
            favoriteDao = mock(),
            virtualGroupDao = mock(),
            playbackHistoryDao = mock(),
            channelDao = mock(),
            movieDao = mock(),
            seriesDao = mock(),
            episodeDao = mock(),
            searchHistoryDao = mock(),
            channelPreferenceDao = mock(),
            channelEpgMappingDao = mock(),
            epgSourceDao = mock(),
            preferencesRepository = preferences,
            providerSnapshotRepository = mock(),
            recordingManager = mock(),
            gson = gson
        )

        assertThat(coordinator.requiredHiddenCategoryIds(77, ContentType.LIVE)).containsExactly(9L)
        Unit
    }

    @Test
    fun `hidden category requirements inspect nested provider and global restore payloads`() = runBlocking {
        val ledger: BackupRestoreLedgerDao = mock()
        val providerDao: ProviderDao = mock()
        val preferences: PreferencesRepository = mock()
        val snapshots: ProviderSnapshotRepository = mock()
        val gson = Gson()
        val provider = LegacyProvider(
            id = 77,
            name = "Provider",
            type = ProviderType.XTREAM_CODES,
            serverUrl = "https://example.com",
            username = "user"
        )
        val providerReference = BackupProviderReference(
            provider.serverUrl,
            provider.username,
            providerType = provider.type
        )
        val groupMember = PortableContentReference(
            providerReference,
            ContentType.LIVE,
            remoteContentId = "42",
            remoteCategoryId = "9"
        )
        val multiviewChannel = groupMember.copy(remoteContentId = "43", remoteCategoryId = "10")
        val customGroup = PortableCustomGroupBackup(
            provider = providerReference,
            contentType = ContentType.LIVE,
            name = "News",
            members = listOf(PortableFavoriteBackup(groupMember))
        )
        val multiview = PortableMultiViewPresetV14Backup("preset_1", listOf(multiviewChannel))
        whenever(preferences.getHiddenCategoryIds(77, ContentType.LIVE)).thenReturn(flowOf(setOf(9, 10, 11)))
        whenever(ledger.getRetryableItemsByLocalProviderId(77)).thenReturn(
            listOf(restoreItem(1, "CUSTOM_GROUPS", gson.toJson(customGroup)))
        )
        whenever(ledger.getRetryableItems("__GLOBAL__")).thenReturn(
            listOf(restoreItem(2, "MULTIVIEW", gson.toJson(multiview), providerKey = "__GLOBAL__"))
        )
        whenever(ledger.getRetryableItems("https://example.com|user|XTREAM_CODES|"))
            .thenReturn(emptyList())
        whenever(providerDao.getAllSync()).thenReturn(
            listOf(ProviderEntity(id = 77, name = provider.name, type = provider.type))
        )
        whenever(snapshots.getSnapshot(77)).thenReturn(provider.toProviderSnapshot())

        val coordinator = PendingBackupRestoreCoordinator(
            ledger, providerDao, mock(), mock(), mock(), mock(), mock(), mock(), mock(), mock(),
            mock(), mock(), mock(), preferences, snapshots, mock(), gson
        )

        assertThat(coordinator.requiredHiddenCategoryIds(77, ContentType.LIVE))
            .containsExactly(9L, 10L)
        Unit
    }

    private fun restoreItem(
        id: Long,
        section: String,
        payloadJson: String,
        providerKey: String = "provider"
    ) = BackupRestoreItemEntity(
        id = id,
        jobId = "job",
        providerIdentityKey = providerKey,
        localProviderId = if (providerKey == "__GLOBAL__") null else 77,
        section = section,
        contentType = "LIVE",
        stableReferenceKey = "$section:$id",
        referenceJson = "{}",
        payloadJson = payloadJson,
        createdAt = System.currentTimeMillis(),
        updatedAt = 1
    )

    @Test
    fun `provider pass resolves favorite by remote id after local ids changed`() = runBlocking {
        val ledger: BackupRestoreLedgerDao = mock()
        val providerDao: ProviderDao = mock()
        val channelDao: ChannelDao = mock()
        val favoriteDao: FavoriteDao = mock()
        val gson = Gson()
        val provider = ProviderEntity(
            id = 77,
            name = "Provider",
            type = ProviderType.XTREAM_CODES
        )
        val reference = PortableContentReference(
            provider = BackupProviderReference(
                serverUrl = "https://example.com/",
                username = "user",
                providerType = provider.type
            ),
            contentType = ContentType.LIVE,
            remoteContentId = "42",
            name = "News"
        )
        val payload = PortableFavoriteBackup(reference, position = 4, addedAt = 123)
        val item = BackupRestoreItemEntity(
            id = 5,
            jobId = "job",
            providerIdentityKey = "https://example.com|user|XTREAM_CODES|",
            section = "FAVORITES",
            contentType = "LIVE",
            stableReferenceKey = "provider|LIVE:42",
            referenceJson = gson.toJson(reference),
            payloadJson = gson.toJson(payload),
            createdAt = System.currentTimeMillis(),
            updatedAt = 1
        )
        whenever(providerDao.getById(77)).thenReturn(provider)
        whenever(ledger.getRetryableItemsByLocalProviderId(77)).thenReturn(listOf(item))
        whenever(ledger.getRetryableItems("__GLOBAL__")).thenReturn(emptyList())
        whenever(channelDao.getByStreamId(77, 42)).thenReturn(
            ChannelEntity(id = 900, streamId = 42, name = "News", providerId = 77)
        )
        whenever(favoriteDao.get(77, 900, "LIVE", null)).thenReturn(null)

        val result = PendingBackupRestoreCoordinator(
            ledgerDao = ledger,
            providerDao = providerDao,
            favoriteDao = favoriteDao,
            virtualGroupDao = mock<VirtualGroupDao>(),
            playbackHistoryDao = mock<PlaybackHistoryDao>(),
            channelDao = channelDao,
            movieDao = mock<MovieDao>(),
            seriesDao = mock<SeriesDao>(),
            episodeDao = mock<EpisodeDao>(),
            searchHistoryDao = mock<SearchHistoryDao>(),
            channelPreferenceDao = mock<ChannelPreferenceDao>(),
            channelEpgMappingDao = mock<ChannelEpgMappingDao>(),
            epgSourceDao = mock<EpgSourceDao>(),
            preferencesRepository = mock<PreferencesRepository>(),
            providerSnapshotRepository = mock<ProviderSnapshotRepository>(),
            recordingManager = mock<RecordingManager>(),
            gson = gson
        ).applyForProvider(77, countAttempt = true)

        assertThat(result.appliedCount).isEqualTo(1)
        assertThat(result.unresolvedCount).isEqualTo(0)
        verify(favoriteDao).insert(
            argThat<FavoriteEntity> {
                providerId == 77L && contentId == 900L && contentType == ContentType.LIVE && position == 4
            }
        )
        verify(ledger).updateItemStatus(
            itemId = eq(5),
            status = eq(BackupRestoreItemEntity.STATUS_APPLIED),
            localProviderId = eq(77),
            attemptIncrement = eq(1),
            lastError = isNull(),
            updatedAt = any()
        )
        verify(ledger).refreshJobCounts(eq("job"), any())
        Unit
    }

    @Test
    fun `favorite resolves by URL key when only the stream token changed`() = runBlocking {
        val ledger: BackupRestoreLedgerDao = mock()
        val providerDao: ProviderDao = mock()
        val channelDao: ChannelDao = mock()
        val favoriteDao: FavoriteDao = mock()
        val gson = Gson()
        val reference = PortableContentReference(
            provider = BackupProviderReference(
                serverUrl = "https://example.com/",
                username = "user",
                providerType = ProviderType.XTREAM_CODES
            ),
            contentType = ContentType.LIVE,
            remoteContentId = "4242",
            name = "News",
            urlFallback = "HTTP://CDN.Example.com:80/live/news.m3u8?b=2&token=old-token&a=1"
        )
        val item = BackupRestoreItemEntity(
            id = 8,
            jobId = "job",
            providerIdentityKey = "https://example.com|user|XTREAM_CODES|",
            section = "FAVORITES",
            contentType = "LIVE",
            stableReferenceKey = "provider|LIVE:4242",
            referenceJson = gson.toJson(reference),
            payloadJson = gson.toJson(PortableFavoriteBackup(reference, position = 1, addedAt = 1)),
            createdAt = System.currentTimeMillis(),
            updatedAt = 1
        )
        whenever(providerDao.getById(77)).thenReturn(ProviderEntity(id = 77, name = "Provider", type = ProviderType.XTREAM_CODES))
        whenever(ledger.getRetryableItemsByLocalProviderId(77)).thenReturn(listOf(item))
        whenever(ledger.getRetryableItems("__GLOBAL__")).thenReturn(emptyList())
        whenever(channelDao.getByStreamId(77, 4242)).thenReturn(null)
        // Two channels share the title, so only the URL key can decide.
        whenever(channelDao.getByProviderSync(77)).thenReturn(
            listOf(
                ChannelEntity(
                    id = 901, streamId = 9001, name = "News", providerId = 77,
                    streamUrl = "http://cdn.example.com/live/news.m3u8?a=1&token=new-token&b=2"
                ),
                ChannelEntity(
                    id = 902, streamId = 9002, name = "News", providerId = 77,
                    streamUrl = "http://cdn.example.com/live/other.m3u8?token=new-token"
                )
            )
        )
        whenever(favoriteDao.get(77, 901, "LIVE", null)).thenReturn(null)

        val result = coordinator(ledger, providerDao, favoriteDao, channelDao, gson).applyForProvider(77, countAttempt = true)

        assertThat(result.appliedCount).isEqualTo(1)
        verify(favoriteDao).insert(argThat<FavoriteEntity> { contentId == 901L && contentType == ContentType.LIVE })
        Unit
    }

    @Test
    fun `episode favorite resolves within its parent series when episode ids collide`() = runBlocking {
        val fixture = EpisodeFavoriteFixture()
        whenever(fixture.seriesDao.getBySeriesId(77, 3002)).thenReturn(
            SeriesEntity(id = 31, seriesId = 3002, name = "Owner", providerId = 77)
        )
        whenever(fixture.episodeDao.getByProviderSeriesAndEpisodeId(77, 31, 10001)).thenReturn(
            EpisodeEntity(id = 501, episodeId = 10001, title = "S01E01", episodeNumber = 1, seasonNumber = 1, seriesId = 31, providerId = 77)
        )

        val result = fixture.coordinator().applyForProvider(77, countAttempt = true)

        assertThat(result.appliedCount).isEqualTo(1)
        verify(fixture.favoriteDao).insert(
            argThat<FavoriteEntity> { contentId == 501L && contentType == ContentType.SERIES_EPISODE }
        )
        verify(fixture.episodeDao, never()).getAllByProviderAndEpisodeId(any(), any())
        Unit
    }

    @Test
    fun `episode favorite stays pending when its parent series cannot be resolved`() = runBlocking {
        val fixture = EpisodeFavoriteFixture()
        // Another series' episode shares the synthesized id; it must not be picked.
        whenever(fixture.episodeDao.getAllByProviderAndEpisodeId(77, 10001)).thenReturn(
            listOf(EpisodeEntity(id = 400, episodeId = 10001, title = "S01E01", episodeNumber = 1, seasonNumber = 1, seriesId = 30, providerId = 77))
        )

        val result = fixture.coordinator().applyForProvider(77, countAttempt = true)

        assertThat(result.appliedCount).isEqualTo(0)
        verify(fixture.favoriteDao, never()).insert(any())
        Unit
    }

    @Test
    fun `episode favorite without parent ignores ambiguous remote ids`() = runBlocking {
        val fixture = EpisodeFavoriteFixture(parentRemoteContentId = null)
        whenever(fixture.episodeDao.getAllByProviderAndEpisodeId(77, 10001)).thenReturn(
            listOf(
                EpisodeEntity(id = 400, episodeId = 10001, title = "Pilot A", episodeNumber = 1, seasonNumber = 1, seriesId = 30, providerId = 77),
                EpisodeEntity(id = 501, episodeId = 10001, title = "Pilot B", episodeNumber = 1, seasonNumber = 1, seriesId = 31, providerId = 77)
            )
        )

        val result = fixture.coordinator().applyForProvider(77, countAttempt = true)

        assertThat(result.appliedCount).isEqualTo(0)
        verify(fixture.favoriteDao, never()).insert(any())
        Unit
    }

    private class EpisodeFavoriteFixture(parentRemoteContentId: String? = "3002") {
        val ledger: BackupRestoreLedgerDao = mock()
        val providerDao: ProviderDao = mock()
        val favoriteDao: FavoriteDao = mock()
        val seriesDao: SeriesDao = mock()
        val episodeDao: EpisodeDao = mock()
        val gson = Gson()

        init {
            val reference = PortableContentReference(
                provider = BackupProviderReference(
                    serverUrl = "https://example.com/",
                    username = "user",
                    providerType = ProviderType.XTREAM_CODES
                ),
                contentType = ContentType.SERIES_EPISODE,
                remoteContentId = "10001",
                parentRemoteContentId = parentRemoteContentId,
                name = "S01E01"
            )
            val item = BackupRestoreItemEntity(
                id = 6,
                jobId = "job",
                providerIdentityKey = "https://example.com|user|XTREAM_CODES|",
                section = "FAVORITES",
                contentType = "SERIES_EPISODE",
                stableReferenceKey = "provider|SERIES_EPISODE:10001",
                referenceJson = gson.toJson(reference),
                payloadJson = gson.toJson(PortableFavoriteBackup(reference, position = 1, addedAt = 1)),
                createdAt = System.currentTimeMillis(),
                updatedAt = 1
            )
            runBlocking {
                whenever(providerDao.getById(77)).thenReturn(
                    ProviderEntity(id = 77, name = "Provider", type = ProviderType.XTREAM_CODES)
                )
                whenever(ledger.getRetryableItemsByLocalProviderId(77)).thenReturn(listOf(item))
                whenever(ledger.getRetryableItems("__GLOBAL__")).thenReturn(emptyList())
            }
        }
    }

    private fun EpisodeFavoriteFixture.coordinator() = coordinator(
        ledger = ledger,
        providerDao = providerDao,
        favoriteDao = favoriteDao,
        channelDao = mock(),
        gson = gson,
        seriesDao = seriesDao,
        episodeDao = episodeDao
    )

    @Test
    fun `provider pass applies hidden category after category catalog is available`() = runBlocking {
        val ledger: BackupRestoreLedgerDao = mock()
        val providerDao: ProviderDao = mock()
        val preferences: PreferencesRepository = mock()
        val categoryDao: CategoryDao = mock()
        val gson = Gson()
        val provider = ProviderEntity(id = 77, name = "Provider", type = ProviderType.XTREAM_CODES)
        val reference = PortableCategoryReference(
            provider = BackupProviderReference(
                serverUrl = "https://example.com",
                username = "user",
                providerType = provider.type
            ),
            name = "News",
            type = ContentType.LIVE,
            remoteCategoryId = 55
        )
        val item = BackupRestoreItemEntity(
            id = 12,
            jobId = "job",
            providerIdentityKey = "https://example.com|user|XTREAM_CODES|",
            localProviderId = 77,
            section = "HIDDEN_CATEGORIES",
            contentType = "LIVE",
            stableReferenceKey = "provider|LIVE:CATEGORY:55",
            referenceJson = gson.toJson(reference),
            payloadJson = gson.toJson(reference),
            createdAt = System.currentTimeMillis(),
            updatedAt = 1
        )
        whenever(providerDao.getById(77)).thenReturn(provider)
        whenever(ledger.getRetryableItemsByLocalProviderId(77)).thenReturn(listOf(item))
        whenever(ledger.getRetryableItems("__GLOBAL__")).thenReturn(emptyList())
        whenever(categoryDao.getByProviderAndTypeSync(77, ContentType.LIVE.name)).thenReturn(
            listOf(CategoryEntity(categoryId = 55, name = "News", type = ContentType.LIVE, providerId = 77))
        )

        val coordinator = PendingBackupRestoreCoordinator(
            ledgerDao = ledger,
            providerDao = providerDao,
            favoriteDao = mock(),
            virtualGroupDao = mock(),
            playbackHistoryDao = mock(),
            channelDao = mock(),
            movieDao = mock(),
            seriesDao = mock(),
            episodeDao = mock(),
            searchHistoryDao = mock(),
            channelPreferenceDao = mock(),
            channelEpgMappingDao = mock(),
            epgSourceDao = mock(),
            categoryDao = categoryDao,
            preferencesRepository = preferences,
            providerSnapshotRepository = mock(),
            recordingManager = mock(),
            gson = gson
        )

        val result = coordinator.applyForProvider(77, countAttempt = true)

        assertThat(result.appliedCount).isEqualTo(1)
        verify(preferences).setCategoryHidden(77, ContentType.LIVE, 55L, true)
        verify(ledger).updateItemStatus(
            itemId = eq(12),
            status = eq(BackupRestoreItemEntity.STATUS_APPLIED),
            localProviderId = eq(77),
            attemptIncrement = eq(1),
            lastError = isNull(),
            updatedAt = any()
        )
        Unit
    }

    @Test
    fun `replace scope never clears favorites while any target is unavailable`() = runBlocking {
        val ledger: BackupRestoreLedgerDao = mock()
        val providers: ProviderDao = mock()
        val favorites: FavoriteDao = mock()
        val channels: ChannelDao = mock()
        val gson = Gson()
        val reference = PortableContentReference(
            BackupProviderReference("https://example.com", "user", providerType = ProviderType.XTREAM_CODES),
            ContentType.LIVE, "42"
        )
        val marker = BackupRestoreItemEntity(
            id = 1, jobId = "job", providerIdentityKey = "provider", localProviderId = 77,
            section = "REPLACE_SCOPE", contentType = "LIVE", stableReferenceKey = "scope",
            referenceJson = "{}",
            payloadJson = """{"targetSection":"FAVORITES","contentType":"LIVE"}""",
            createdAt = System.currentTimeMillis(), updatedAt = 1
        )
        val target = marker.copy(id = 2, section = "FAVORITES", stableReferenceKey = "LIVE:42",
            referenceJson = gson.toJson(reference), payloadJson = gson.toJson(PortableFavoriteBackup(reference)))
        whenever(providers.getById(77)).thenReturn(ProviderEntity(id = 77, name = "Provider", type = ProviderType.XTREAM_CODES))
        whenever(ledger.getRetryableItemsByLocalProviderId(77)).thenReturn(listOf(marker, target))
        whenever(ledger.getItems("job")).thenReturn(listOf(marker, target))
        whenever(channels.getByProviderSync(77)).thenReturn(emptyList())
        val subject = coordinator(ledger, providers, favorites, channels, gson)
        assertThat(subject.applyForProvider(77, countAttempt = true)).isEqualTo(RestoreResolutionSummary(unresolvedCount = 2))
        verify(favorites, never()).deleteGlobalByProviderAndType(any(), any())
        verify(favorites, never()).insert(any())

        whenever(channels.getByStreamId(77, 42)).thenReturn(ChannelEntity(id = 900, streamId = 42, name = "News", providerId = 77))
        assertThat(subject.applyForProvider(77, countAttempt = true)).isEqualTo(RestoreResolutionSummary(appliedCount = 1))
        verify(favorites).deleteGlobalByProviderAndType(77, "LIVE")
        verify(favorites, org.mockito.kotlin.times(1)).insert(any())
        verify(ledger).updateItemStatus(eq(2), eq(BackupRestoreItemEntity.STATUS_APPLIED), eq(77), eq(1), isNull(), any())
    }

    @Test
    fun `global multiview waits for every provider and restores channels in saved order`() = runBlocking {
        val ledger: BackupRestoreLedgerDao = mock()
        val providers: ProviderDao = mock()
        val snapshots: ProviderSnapshotRepository = mock()
        val channels: ChannelDao = mock()
        val preferences: PreferencesRepository = mock()
        val gson = Gson()
        val first = LegacyProvider(id = 77, name = "First", type = ProviderType.XTREAM_CODES,
            serverUrl = "https://first.example", username = "user")
        val second = first.copy(id = 88, name = "Second", serverUrl = "https://second.example")
        fun reference(provider: LegacyProvider) = PortableContentReference(
            BackupProviderReference(provider.serverUrl, provider.username, providerType = provider.type),
            ContentType.LIVE, "42"
        )
        val item = BackupRestoreItemEntity(
            id = 1, jobId = "job", providerIdentityKey = "__GLOBAL__", section = "MULTIVIEW",
            stableReferenceKey = "preset_2", referenceJson = "{}",
            payloadJson = gson.toJson(PortableMultiViewPresetV14Backup("preset_2", listOf(reference(second), reference(first)))),
            createdAt = System.currentTimeMillis(), updatedAt = 1
        )
        fun entity(provider: LegacyProvider) = ProviderEntity(id = provider.id, name = provider.name, type = provider.type)
        whenever(ledger.getRetryableItems("__GLOBAL__")).thenReturn(listOf(item))
        whenever(channels.getByProviderSync(77)).thenReturn(emptyList())
        whenever(providers.getAllSync()).thenReturn(listOf(entity(first)))
        whenever(snapshots.getSnapshot(77)).thenReturn(first.toProviderSnapshot())
        whenever(snapshots.getSnapshot(88)).thenReturn(second.toProviderSnapshot())
        whenever(channels.getByStreamId(77, 42)).thenReturn(ChannelEntity(id = 900, streamId = 42, name = "First news", providerId = 77))
        whenever(channels.getByStreamId(88, 42)).thenReturn(ChannelEntity(id = 901, streamId = 42, name = "Second news", providerId = 88))
        val subject = PendingBackupRestoreCoordinator(
            ledger, providers, mock(), mock(), mock(), channels, mock(), mock(), mock(),
            mock(), mock(), mock(), mock(), preferences, snapshots, mock(), gson
        )
        assertThat(subject.applyGlobal(countAttempt = true)).isEqualTo(RestoreResolutionSummary(unresolvedCount = 1))
        verify(preferences, never()).setMultiViewPreset(any(), any())
        whenever(providers.getAllSync()).thenReturn(listOf(entity(first), entity(second)))
        assertThat(subject.applyGlobal(countAttempt = true)).isEqualTo(RestoreResolutionSummary(appliedCount = 1))
        verify(preferences).setMultiViewPreset(1, listOf(901L, 900L))
        verify(ledger).updateItemStatus(eq(1), eq(BackupRestoreItemEntity.STATUS_APPLIED), isNull(), eq(1), isNull(), any())
    }

    private val liveReference = PortableContentReference(
        BackupProviderReference("https://example.com", "user", providerType = ProviderType.XTREAM_CODES),
        ContentType.LIVE,
        "42"
    )

    private fun scopeMarker(targetSection: String) = BackupRestoreItemEntity(
        id = 1, jobId = "job", providerIdentityKey = "provider", localProviderId = 77,
        section = "REPLACE_SCOPE", contentType = "LIVE", stableReferenceKey = "scope:$targetSection",
        referenceJson = "{}",
        payloadJson = """{"targetSection":"$targetSection","contentType":"LIVE"}""",
        createdAt = System.currentTimeMillis(), updatedAt = 1
    )

    private class RecordingTransactionRunner : DatabaseTransactionRunner {
        var depth = 0
        var transactions = 0
        override suspend fun <T> inTransaction(block: suspend () -> T): T {
            transactions += 1
            depth += 1
            try { return block() } finally { depth -= 1 }
        }
    }

    @Test
    fun `replace scope clears and applies database scopes inside one transaction`() = runBlocking {
        val ledger: BackupRestoreLedgerDao = mock()
        val providers: ProviderDao = mock()
        val favorites: FavoriteDao = mock()
        val channels: ChannelDao = mock()
        val gson = Gson()
        val runner = RecordingTransactionRunner()
        val marker = scopeMarker("FAVORITES")
        val target = marker.copy(id = 2, section = "FAVORITES", stableReferenceKey = "LIVE:42",
            payloadJson = gson.toJson(PortableFavoriteBackup(liveReference)))
        whenever(providers.getById(77)).thenReturn(ProviderEntity(id = 77, name = "Provider", type = ProviderType.XTREAM_CODES))
        whenever(ledger.getRetryableItemsByLocalProviderId(77)).thenReturn(listOf(marker, target))
        whenever(ledger.getItems("job")).thenReturn(listOf(marker, target))
        whenever(channels.getByStreamId(77, 42)).thenReturn(ChannelEntity(id = 900, streamId = 42, name = "News", providerId = 77))
        var clearedInTransaction = false
        whenever(favorites.deleteGlobalByProviderAndType(77, "LIVE")).thenAnswer {
            clearedInTransaction = runner.depth > 0
            Unit
        }
        // The destination write fails after the clear: the transaction must carry the failure.
        whenever(favorites.insert(any())).thenThrow(IllegalStateException("disk full"))

        val result = PendingBackupRestoreCoordinator(
            ledger, providers, favorites, mock(), mock(), channels, mock(), mock(), mock(),
            mock(), mock(), mock(), mock(), mock(), mock(), mock(), gson, null, runner
        ).applyForProvider(77, countAttempt = true)

        assertThat(clearedInTransaction).isTrue()
        assertThat(runner.transactions).isEqualTo(1)
        // The marker fails, and its target (retried on its own in the same pass) fails too.
        assertThat(result.failedCount).isEqualTo(2)
        verify(ledger).updateItemStatus(eq(1), eq(BackupRestoreItemEntity.STATUS_FAILED_RETRYABLE), eq(77), eq(1), any(), any())
        verify(ledger, never()).updateItemStatus(eq(2), eq(BackupRestoreItemEntity.STATUS_APPLIED), any(), any(), anyOrNull(), any())
    }

    @Test
    fun `replace of custom groups removes former members before deleting the groups`() = runBlocking {
        val ledger: BackupRestoreLedgerDao = mock()
        val providers: ProviderDao = mock()
        val favorites: FavoriteDao = mock()
        val groups: VirtualGroupDao = mock()
        val channels: ChannelDao = mock()
        val gson = Gson()
        val marker = scopeMarker("CUSTOM_GROUPS")
        val group = PortableCustomGroupBackup(liveReference.provider, ContentType.LIVE, "News",
            members = listOf(PortableFavoriteBackup(liveReference)), identityKey = "group-a")
        val target = marker.copy(id = 2, section = "CUSTOM_GROUPS", stableReferenceKey = "group",
            payloadJson = gson.toJson(group))
        whenever(providers.getById(77)).thenReturn(ProviderEntity(id = 77, name = "Provider", type = ProviderType.XTREAM_CODES))
        whenever(ledger.getRetryableItemsByLocalProviderId(77)).thenReturn(listOf(marker, target))
        whenever(ledger.getItems("job")).thenReturn(listOf(marker, target))
        whenever(channels.getByStreamId(77, 42)).thenReturn(ChannelEntity(id = 900, streamId = 42, name = "News", providerId = 77))
        whenever(groups.getByTypeSync(77, "LIVE")).thenReturn(emptyList())
        whenever(groups.insert(any())).thenReturn(500)

        val result = PendingBackupRestoreCoordinator(
            ledger, providers, favorites, groups, mock(), channels, mock(), mock(), mock(),
            mock(), mock(), mock(), mock(), mock(), mock(), mock(), gson
        ).applyForProvider(77, countAttempt = true)

        assertThat(result.appliedCount).isEqualTo(1)
        inOrder(favorites, groups) {
            verify(favorites).deleteGroupedByProviderAndType(77, "LIVE")
            verify(groups).deleteByProviderAndType(77, "LIVE")
            verify(favorites).insert(argThat { groupId == 500L && contentId == 900L })
        }
    }

    @Test
    fun `same-named groups with different identities restore as separate groups`() = runBlocking {
        val ledger: BackupRestoreLedgerDao = mock()
        val providers: ProviderDao = mock()
        val favorites: FavoriteDao = mock()
        val groups: VirtualGroupDao = mock()
        val channels: ChannelDao = mock()
        val gson = Gson()
        fun groupItem(id: Long, name: String, identity: String) = BackupRestoreItemEntity(
            id = id, jobId = "job", providerIdentityKey = "provider", localProviderId = 77,
            section = "CUSTOM_GROUPS", contentType = "LIVE", stableReferenceKey = "group:$identity",
            referenceJson = "{}",
            payloadJson = gson.toJson(PortableCustomGroupBackup(liveReference.provider, ContentType.LIVE, name,
                members = listOf(PortableFavoriteBackup(liveReference)), identityKey = identity)),
            createdAt = id, updatedAt = id
        )
        val first = groupItem(1, "Kids", "group-a")
        val second = groupItem(2, "kids", "group-b")
        whenever(providers.getById(77)).thenReturn(ProviderEntity(id = 77, name = "Provider", type = ProviderType.XTREAM_CODES))
        whenever(ledger.getRetryableItemsByLocalProviderId(77)).thenReturn(listOf(first, second))
        whenever(ledger.getItems("job")).thenReturn(listOf(first, second))
        whenever(channels.getByStreamId(77, 42)).thenReturn(ChannelEntity(id = 900, streamId = 42, name = "News", providerId = 77))
        whenever(groups.getByTypeSync(77, "LIVE")).thenReturn(emptyList()).thenReturn(listOf(
            VirtualGroupEntity(id = 500, providerId = 77, name = "Kids", contentType = ContentType.LIVE, identityKey = "group-a")
        ))
        whenever(groups.insert(any())).thenReturn(500).thenReturn(501)

        val result = PendingBackupRestoreCoordinator(
            ledger, providers, favorites, groups, mock(), channels, mock(), mock(), mock(),
            mock(), mock(), mock(), mock(), mock(), mock(), mock(), gson
        ).applyForProvider(77, countAttempt = true)

        assertThat(result.appliedCount).isEqualTo(2)
        verify(groups).insert(argThat { identityKey == "group-a" })
        verify(groups).insert(argThat { identityKey == "group-b" && name == "kids" })
        verify(groups, never()).updateIdentityKey(any(), any())
        verify(favorites).insert(argThat { groupId == 501L })
    }

    @Test
    fun `replace of recordings keeps existing schedules when a new one cannot be armed`(): Unit = runBlocking {
        val ledger: BackupRestoreLedgerDao = mock()
        val providers: ProviderDao = mock()
        val channels: ChannelDao = mock()
        val recordings: RecordingManager = mock()
        val gson = Gson()
        val end = System.currentTimeMillis() + 3_600_000
        val marker = scopeMarker("RECORDING_SCHEDULES")
        val target = marker.copy(id = 2, section = "RECORDING_SCHEDULES", stableReferenceKey = "recording",
            payloadJson = gson.toJson(ScheduledRecordingBackup("https://example.com", "user",
                channelId = 1, channelName = "News", streamUrl = "https://example.com/live",
                scheduledStartMs = end - 60_000, scheduledEndMs = end, channel = liveReference)))
        val existing = RecordingItem(id = "old", providerId = 77, channelId = 900, channelName = "News",
            streamUrl = "https://example.com/live", scheduledStartMs = end + 1_000, scheduledEndMs = end + 2_000)
        whenever(providers.getById(77)).thenReturn(ProviderEntity(id = 77, name = "Provider", type = ProviderType.XTREAM_CODES))
        whenever(ledger.getRetryableItemsByLocalProviderId(77)).thenReturn(listOf(marker, target))
        whenever(ledger.getItems("job")).thenReturn(listOf(marker, target))
        whenever(channels.getByStreamId(77, 42)).thenReturn(ChannelEntity(id = 900, streamId = 42, name = "News", providerId = 77))
        whenever(recordings.observeRecordingItems()).thenReturn(flowOf(listOf(existing)))
        whenever(recordings.scheduleRecording(any())).thenReturn(Result.error("storage not configured"))

        val result = PendingBackupRestoreCoordinator(
            ledger, providers, mock(), mock(), mock(), channels, mock(), mock(), mock(),
            mock(), mock(), mock(), mock(), mock(), mock(), recordings, gson
        ).applyForProvider(77, countAttempt = true)

        assertThat(result.failedCount).isEqualTo(1)
        verify(recordings, never()).cancelRecording(any())
    }

    @Test
    fun `provider identity keys keep query and lowercase host-less urls`() {
        val queryKey = providerIdentityKey(
            "HTTP://Example.COM:80/get.php/?username=U&password=P", "u", "M3U", null
        )
        assertThat(queryKey).isEqualTo("http://example.com/get.php?username=U&password=P|u|M3U|")
        // Keys written by older versions used exactly this form, so queued rows keep matching.
        val fileKey = providerIdentityKey("File:///Storage/List.M3U/", "", "M3U", null)
        assertThat(fileKey).isEqualTo("file:///storage/list.m3u||M3U|")
        assertThat(normalizeProviderIdentityUrl("https://a.com:443/x/?k=v")).isEqualTo("https://a.com/x?k=v")
    }

    @Test
    fun `provider pass matches ledger rows queued under a query url identity key`() = runBlocking {
        val ledger: BackupRestoreLedgerDao = mock()
        val providerDao: ProviderDao = mock()
        val snapshots: ProviderSnapshotRepository = mock()
        val provider = LegacyProvider(
            id = 77, name = "P", type = ProviderType.M3U,
            serverUrl = "http://example.com/get.php?username=u&password=p"
        )
        whenever(providerDao.getById(77)).thenReturn(
            ProviderEntity(id = provider.id, name = provider.name, type = provider.type, serverUrl = provider.serverUrl)
        )
        whenever(ledger.getRetryableItemsByLocalProviderId(77)).thenReturn(emptyList())
        whenever(ledger.getRetryableItems("__GLOBAL__")).thenReturn(emptyList())
        whenever(snapshots.getSnapshot(77)).thenReturn(provider.toProviderSnapshot())
        PendingBackupRestoreCoordinator(
            ledgerDao = ledger, providerDao = providerDao, favoriteDao = mock(),
            virtualGroupDao = mock(), playbackHistoryDao = mock(), channelDao = mock(),
            movieDao = mock(), seriesDao = mock(), episodeDao = mock(), searchHistoryDao = mock(),
            channelPreferenceDao = mock(), channelEpgMappingDao = mock(), epgSourceDao = mock(),
            preferencesRepository = mock(), providerSnapshotRepository = snapshots,
            recordingManager = mock(), gson = Gson()
        ).applyForProvider(77, countAttempt = true)
        verify(ledger).getRetryableItems("http://example.com/get.php?username=u&password=p||M3U|")
        Unit
    }

    @Test
    fun `legacy local id is not trusted when the row does not match name hints`() = runBlocking {
        val ledger: BackupRestoreLedgerDao = mock()
        val providerDao: ProviderDao = mock()
        val channelDao: ChannelDao = mock()
        val favoriteDao: FavoriteDao = mock()
        val gson = Gson()
        val provider = ProviderEntity(id = 77, name = "Provider", type = ProviderType.XTREAM_CODES)
        val reference = PortableContentReference(
            provider = BackupProviderReference("https://example.com/", "user", providerType = provider.type),
            contentType = ContentType.LIVE,
            remoteContentId = "legacy-local-id:5",
            name = "News"
        )
        val item = BackupRestoreItemEntity(
            id = 5, jobId = "job", providerIdentityKey = "k", section = "FAVORITES",
            contentType = "LIVE", stableReferenceKey = "r",
            referenceJson = gson.toJson(reference),
            payloadJson = gson.toJson(PortableFavoriteBackup(reference, position = 0, addedAt = 1)),
            createdAt = System.currentTimeMillis(), updatedAt = 1
        )
        whenever(providerDao.getById(77)).thenReturn(provider)
        whenever(ledger.getRetryableItemsByLocalProviderId(77)).thenReturn(listOf(item))
        whenever(ledger.getRetryableItems("__GLOBAL__")).thenReturn(emptyList())
        whenever(channelDao.getById(5)).thenReturn(
            ChannelEntity(id = 5, streamId = 9, name = "Sports", providerId = 77)
        )

        val result = coordinator(ledger, providerDao, favoriteDao, channelDao, gson).applyForProvider(77, countAttempt = true)

        assertThat(result.appliedCount).isEqualTo(0)
        verify(favoriteDao, never()).insert(any())
        Unit
    }

    @Test
    fun `legacy local id is trusted when the row matches name hints`() = runBlocking {
        val ledger: BackupRestoreLedgerDao = mock()
        val providerDao: ProviderDao = mock()
        val channelDao: ChannelDao = mock()
        val favoriteDao: FavoriteDao = mock()
        val gson = Gson()
        val provider = ProviderEntity(id = 77, name = "Provider", type = ProviderType.XTREAM_CODES)
        val reference = PortableContentReference(
            provider = BackupProviderReference("https://example.com/", "user", providerType = provider.type),
            contentType = ContentType.LIVE,
            remoteContentId = "legacy-local-id:5",
            name = "News"
        )
        val item = BackupRestoreItemEntity(
            id = 5, jobId = "job", providerIdentityKey = "k", section = "FAVORITES",
            contentType = "LIVE", stableReferenceKey = "r",
            referenceJson = gson.toJson(reference),
            payloadJson = gson.toJson(PortableFavoriteBackup(reference, position = 0, addedAt = 1)),
            createdAt = System.currentTimeMillis(), updatedAt = 1
        )
        whenever(providerDao.getById(77)).thenReturn(provider)
        whenever(ledger.getRetryableItemsByLocalProviderId(77)).thenReturn(listOf(item))
        whenever(ledger.getRetryableItems("__GLOBAL__")).thenReturn(emptyList())
        whenever(channelDao.getById(5)).thenReturn(
            ChannelEntity(id = 5, streamId = 9, name = " news ", providerId = 77)
        )
        whenever(favoriteDao.get(77, 5, "LIVE", null)).thenReturn(null)

        val result = coordinator(ledger, providerDao, favoriteDao, channelDao, gson).applyForProvider(77, countAttempt = true)

        assertThat(result.appliedCount).isEqualTo(1)
        Unit
    }

    @Test
    fun `legacy row guard needs a name or url hint that matches the row`() {
        assertThat(legacyRowMatchesHints("News", null, " news ", null)).isTrue()
        assertThat(legacyRowMatchesHints(null, "http://h/a/1.ts", "Other", "http://H/a/1.ts")).isTrue()
        assertThat(legacyRowMatchesHints("News", null, "Sports", null)).isFalse()
        // No hints at all (legacy favorites): never trusted.
        assertThat(legacyRowMatchesHints(null, null, "Sports", "http://h/x")).isFalse()
        assertThat(legacyRowMatchesHints("", "", "", "")).isFalse()
    }

    private fun coordinator(
        ledger: BackupRestoreLedgerDao,
        providerDao: ProviderDao,
        favoriteDao: FavoriteDao,
        channelDao: ChannelDao,
        gson: Gson,
        seriesDao: SeriesDao = mock(),
        episodeDao: EpisodeDao = mock()
    ) = PendingBackupRestoreCoordinator(
        ledgerDao = ledger,
        providerDao = providerDao,
        favoriteDao = favoriteDao,
        virtualGroupDao = mock(),
        playbackHistoryDao = mock(),
        channelDao = channelDao,
        movieDao = mock(),
        seriesDao = seriesDao,
        episodeDao = episodeDao,
        searchHistoryDao = mock(),
        channelPreferenceDao = mock(),
        channelEpgMappingDao = mock(),
        epgSourceDao = mock(),
        preferencesRepository = mock(),
        providerSnapshotRepository = mock(),
        recordingManager = mock(),
        gson = gson
    ).also { it.clock = { TEST_NOW } }

    private fun coordinatorWithPreferences(
        ledger: BackupRestoreLedgerDao,
        providerDao: ProviderDao,
        channelDao: ChannelDao,
        preferences: PreferencesRepository,
        gson: Gson
    ) = PendingBackupRestoreCoordinator(
        ledgerDao = ledger,
        providerDao = providerDao,
        favoriteDao = mock(),
        virtualGroupDao = mock(),
        playbackHistoryDao = mock(),
        channelDao = channelDao,
        movieDao = mock(),
        seriesDao = mock(),
        episodeDao = mock(),
        searchHistoryDao = mock(),
        channelPreferenceDao = mock(),
        channelEpgMappingDao = mock(),
        epgSourceDao = mock(),
        preferencesRepository = preferences,
        providerSnapshotRepository = mock(),
        recordingManager = mock(),
        gson = gson
    ).also { it.clock = { TEST_NOW } }

    private fun liveRef(id: String) = PortableContentReference(
        BackupProviderReference("https://example.com", "user", providerType = ProviderType.XTREAM_CODES),
        ContentType.LIVE,
        id
    )

    private fun favoriteItem(id: Long, remoteId: String, attempts: Int = 0, createdAt: Long = 1, gson: Gson = Gson()) =
        BackupRestoreItemEntity(
            id = id, jobId = "job", providerIdentityKey = "provider", localProviderId = 77,
            section = "FAVORITES", contentType = "LIVE", stableReferenceKey = "LIVE:$remoteId",
            referenceJson = gson.toJson(liveRef(remoteId)),
            payloadJson = gson.toJson(PortableFavoriteBackup(liveRef(remoteId))),
            attemptCount = attempts, createdAt = createdAt, updatedAt = 1
        )

    @Test
    fun `item is abandoned on its final attempt instead of retrying forever`() = runBlocking {
        val ledger: BackupRestoreLedgerDao = mock()
        val providers: ProviderDao = mock()
        val channels: ChannelDao = mock()
        val item = favoriteItem(5, "42", attempts = 9)
        whenever(providers.getById(77)).thenReturn(ProviderEntity(id = 77, name = "Provider", type = ProviderType.XTREAM_CODES))
        whenever(ledger.getRetryableItemsByLocalProviderId(77)).thenReturn(listOf(item))
        whenever(channels.getByProviderSync(77)).thenReturn(emptyList())

        val summary = coordinator(ledger, providers, mock(), channels, Gson()).applyForProvider(77, countAttempt = true)

        assertThat(summary).isEqualTo(RestoreResolutionSummary(abandonedCount = 1))
        verify(ledger).updateItemStatus(eq(5), eq(BackupRestoreItemEntity.STATUS_ABANDONED), eq(77), eq(1), any(), any())
        verify(ledger, never()).updateItemStatus(eq(5), eq(BackupRestoreItemEntity.STATUS_UNRESOLVED), any(), any(), anyOrNull(), any())
    }

    @Test
    fun `item below the attempt cap stays unresolved but one past the age cap is abandoned`() = runBlocking {
        val ledger: BackupRestoreLedgerDao = mock()
        val providers: ProviderDao = mock()
        val young = favoriteItem(5, "42", attempts = 8)
        val channels: ChannelDao = mock()
        val old = favoriteItem(6, "43", attempts = 0, createdAt = TEST_NOW - 14L * 24 * 60 * 60 * 1000)
        whenever(providers.getById(77)).thenReturn(ProviderEntity(id = 77, name = "Provider", type = ProviderType.XTREAM_CODES))
        whenever(ledger.getRetryableItemsByLocalProviderId(77)).thenReturn(listOf(young, old))
        whenever(channels.getByProviderSync(77)).thenReturn(emptyList())

        val summary = coordinator(ledger, providers, mock(), channels, Gson()).applyForProvider(77, countAttempt = true)

        assertThat(summary).isEqualTo(RestoreResolutionSummary(unresolvedCount = 1, abandonedCount = 1))
        verify(ledger).updateItemStatus(eq(5), eq(BackupRestoreItemEntity.STATUS_UNRESOLVED), eq(77), eq(1), any(), any())
        verify(ledger).updateItemStatus(eq(6), eq(BackupRestoreItemEntity.STATUS_ABANDONED), eq(77), eq(1), any(), any())
    }

    @Test
    fun `incidental passes do not spend attempts and only a counted pass reaches the cap`() = runBlocking {
        val ledger: BackupRestoreLedgerDao = mock()
        val providers: ProviderDao = mock()
        val channels: ChannelDao = mock()
        val item = favoriteItem(5, "42", attempts = 9)
        whenever(providers.getById(77)).thenReturn(ProviderEntity(id = 77, name = "Provider", type = ProviderType.XTREAM_CODES))
        whenever(ledger.getRetryableItemsByLocalProviderId(77)).thenReturn(listOf(item))
        whenever(channels.getByProviderSync(77)).thenReturn(emptyList())

        val summary = coordinator(ledger, providers, mock(), channels, Gson()).applyForProvider(77)

        assertThat(summary).isEqualTo(RestoreResolutionSummary(unresolvedCount = 1))
        verify(ledger).updateItemStatus(eq(5), eq(BackupRestoreItemEntity.STATUS_UNRESOLVED), eq(77), eq(0), any(), any())
        verify(ledger, never()).updateItemStatus(eq(5), eq(BackupRestoreItemEntity.STATUS_ABANDONED), any(), any(), anyOrNull(), any())
    }

    @Test
    fun `an item past the age cap is abandoned even on an incidental pass`() = runBlocking {
        val ledger: BackupRestoreLedgerDao = mock()
        val providers: ProviderDao = mock()
        val channels: ChannelDao = mock()
        val old = favoriteItem(6, "43", attempts = 0, createdAt = TEST_NOW - 14L * 24 * 60 * 60 * 1000)
        whenever(providers.getById(77)).thenReturn(ProviderEntity(id = 77, name = "Provider", type = ProviderType.XTREAM_CODES))
        whenever(ledger.getRetryableItemsByLocalProviderId(77)).thenReturn(listOf(old))
        whenever(channels.getByProviderSync(77)).thenReturn(emptyList())

        val summary = coordinator(ledger, providers, mock(), channels, Gson()).applyForProvider(77)

        assertThat(summary).isEqualTo(RestoreResolutionSummary(abandonedCount = 1))
        verify(ledger).updateItemStatus(eq(6), eq(BackupRestoreItemEntity.STATUS_ABANDONED), eq(77), eq(0), any(), any())
    }

    @Test
    fun `replace marker applies after its deadline with the targets that resolve and records the rest`() = runBlocking {
        val ledger: BackupRestoreLedgerDao = mock()
        val providers: ProviderDao = mock()
        val favorites: FavoriteDao = mock()
        val channels: ChannelDao = mock()
        val gson = Gson()
        val marker = scopeMarker("FAVORITES").copy(attemptCount = 9)
        val present = favoriteItem(2, "42", gson = gson)
        val missing = favoriteItem(3, "43", gson = gson)
        whenever(providers.getById(77)).thenReturn(ProviderEntity(id = 77, name = "Provider", type = ProviderType.XTREAM_CODES))
        whenever(ledger.getRetryableItemsByLocalProviderId(77)).thenReturn(listOf(marker, present, missing))
        whenever(ledger.getItems("job")).thenReturn(listOf(marker, present, missing))
        whenever(channels.getByStreamId(77, 42)).thenReturn(ChannelEntity(id = 900, streamId = 42, name = "News", providerId = 77))
        whenever(channels.getByProviderSync(77)).thenReturn(emptyList())

        val summary = coordinator(ledger, providers, favorites, channels, gson).applyForProvider(77, countAttempt = true)

        assertThat(summary).isEqualTo(RestoreResolutionSummary(appliedCount = 1, abandonedCount = 1))
        verify(favorites).deleteGlobalByProviderAndType(77, "LIVE")
        verify(favorites, org.mockito.kotlin.times(1)).insert(any())
        verify(ledger).updateItemStatus(eq(1), eq(BackupRestoreItemEntity.STATUS_APPLIED), eq(77), eq(1), isNull(), any())
        verify(ledger).updateItemStatus(eq(2), eq(BackupRestoreItemEntity.STATUS_APPLIED), eq(77), eq(1), isNull(), any())
        verify(ledger).updateItemStatus(eq(3), eq(BackupRestoreItemEntity.STATUS_ABANDONED), eq(77), eq(1), any(), any())
    }

    @Test
    fun `already abandoned targets do not block a replace marker`() = runBlocking {
        val ledger: BackupRestoreLedgerDao = mock()
        val providers: ProviderDao = mock()
        val favorites: FavoriteDao = mock()
        val channels: ChannelDao = mock()
        val gson = Gson()
        val marker = scopeMarker("FAVORITES")
        val present = favoriteItem(2, "42", gson = gson)
        val gone = favoriteItem(3, "43", gson = gson).copy(status = BackupRestoreItemEntity.STATUS_ABANDONED)
        whenever(providers.getById(77)).thenReturn(ProviderEntity(id = 77, name = "Provider", type = ProviderType.XTREAM_CODES))
        whenever(ledger.getRetryableItemsByLocalProviderId(77)).thenReturn(listOf(marker, present))
        whenever(ledger.getItems("job")).thenReturn(listOf(marker, present, gone))
        whenever(channels.getByStreamId(77, 42)).thenReturn(ChannelEntity(id = 900, streamId = 42, name = "News", providerId = 77))

        val summary = coordinator(ledger, providers, favorites, channels, gson).applyForProvider(77, countAttempt = true)

        assertThat(summary).isEqualTo(RestoreResolutionSummary(appliedCount = 1))
        verify(favorites).deleteGlobalByProviderAndType(77, "LIVE")
    }

    @Test
    fun `failed preference replace keeps old values because the final set is written in one call`() = runBlocking {
        val ledger: BackupRestoreLedgerDao = mock()
        val providers: ProviderDao = mock()
        val channels: ChannelDao = mock()
        val preferences: PreferencesRepository = mock()
        val gson = Gson()
        val marker = scopeMarker("HIDDEN_CONTENT")
        val target = marker.copy(
            id = 2, section = "HIDDEN_CONTENT", stableReferenceKey = "LIVE:42",
            payloadJson = gson.toJson(com.streamvault.domain.manager.PortableHiddenContentBackup(liveReference))
        )
        whenever(providers.getById(77)).thenReturn(ProviderEntity(id = 77, name = "Provider", type = ProviderType.XTREAM_CODES))
        whenever(ledger.getRetryableItemsByLocalProviderId(77)).thenReturn(listOf(marker, target))
        whenever(ledger.getItems("job")).thenReturn(listOf(marker, target))
        whenever(channels.getByStreamId(77, 42)).thenReturn(ChannelEntity(id = 900, streamId = 42, name = "News", providerId = 77))
        whenever(preferences.setHiddenChannelIds(77, setOf(900L))).thenThrow(IllegalStateException("disk full"))

        val summary = coordinatorWithPreferences(ledger, providers, channels, preferences, gson).applyForProvider(77, countAttempt = true)

        assertThat(summary.failedCount).isAtLeast(1)
        // The old set is never cleared first: the only write is the complete final set.
        verify(preferences, never()).setHiddenChannelIds(any(), eq(emptySet()))
        verify(preferences, atLeastOnce()).setHiddenChannelIds(77, setOf(900L))
        verify(ledger, never()).updateItemStatus(eq(1), eq(BackupRestoreItemEntity.STATUS_APPLIED), any(), any(), anyOrNull(), any())
    }

    private companion object {
        const val TEST_NOW = 1_000L
    }
}
