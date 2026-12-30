package com.streamvault.data.sync

import com.google.common.truth.Truth.assertThat
import com.streamvault.data.parser.M3uParser
import com.streamvault.domain.model.EpgSource
import com.streamvault.domain.model.EpgSourceOrigin
import com.streamvault.domain.model.LegacyProvider
import com.streamvault.domain.model.ProviderType
import com.streamvault.domain.model.Result
import com.streamvault.domain.repository.EpgSourceRepository
import com.streamvault.domain.repository.SyncMetadataRepository
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.doAnswer
import org.mockito.kotlin.mock
import org.mockito.kotlin.verifyNoInteractions
import org.mockito.kotlin.whenever

class M3uCatalogSyncExecutorEpgSourceTest {
    @Test
    fun `orphan cleanup runs after the playlist guide source was reused and assigned`() = runTest {
        val url = "https://guide.example/epg.xml"
        val events = mutableListOf<String>()
        val orphan = EpgSource(id = 42L, name = "Playlist guide 1", url = url, origin = EpgSourceOrigin.PLAYLIST)
        val epgSourceRepository: EpgSourceRepository = mock {
            on { getAllSources() } doAnswer { flowOf(listOf(orphan)) }
            on { getAssignmentsForProvider(any()) } doAnswer { flowOf(emptyList()) }
        }
        whenever(epgSourceRepository.assignSourceToProvider(any(), any(), any())).thenAnswer {
            events += "assign:${it.getArgument<Long>(1)}"
            Result.success(Unit)
        }
        whenever(epgSourceRepository.cleanupOrphanedSources()).thenAnswer {
            events += "cleanup"
            0
        }
        val importer: SyncManagerM3uImporter = mock()
        whenever(importer.importPlaylist(any(), anyOrNull(), any(), any(), any(), anyOrNull(), any(), any(), any()))
            .thenReturn(M3uImportStats(M3uParser.M3uHeader(tvgUrls = listOf(url)), liveCount = 1, movieCount = 0))

        executor(importer, epgSourceRepository).refreshCatalog(provider(), live = true, movies = false)

        assertThat(events).containsExactly("assign:42", "cleanup").inOrder()
    }

    @Test
    fun `an entered EPG URL leaves the assigned header guides in place`() = runTest {
        val epgSourceRepository: EpgSourceRepository = mock()
        val importer: SyncManagerM3uImporter = mock()
        whenever(importer.importPlaylist(any(), anyOrNull(), any(), any(), any(), anyOrNull(), any(), any(), any()))
            .thenReturn(M3uImportStats(M3uParser.M3uHeader(tvgUrls = listOf("https://header")), liveCount = 1, movieCount = 0))

        executor(importer, epgSourceRepository).refreshCatalog(
            provider().copy(epgUrl = "https://entered"),
            live = true,
            movies = false
        )

        verifyNoInteractions(epgSourceRepository)
    }

    private fun provider() =
        LegacyProvider(id = 7L, name = "P", type = ProviderType.M3U, serverUrl = "https://x/y.m3u", m3uUrl = "https://x/y.m3u")

    private fun executor(importer: SyncManagerM3uImporter, epgSourceRepository: EpgSourceRepository) =
        M3uCatalogSyncExecutor(
            importer = importer,
            syncMetadataRepository = mock<SyncMetadataRepository>(),
            epgSourceRepository = epgSourceRepository,
            countPrograms = { 0 },
            shouldSyncEpgUpfront = { false },
            updateEpgJobState = { _, _, _, _, _, _, _ -> },
            refreshGuide = { _, _, _, _, _ -> throw AssertionError("guide refresh not expected") },
            markBackgroundEpgQueued = { _, _ -> },
            progress = { _, _, _ -> },
            sanitizeThrowableMessage = { it.message.orEmpty() }
        )
}
