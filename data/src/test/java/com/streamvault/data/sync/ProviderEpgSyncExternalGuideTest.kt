package com.streamvault.data.sync

import com.google.common.truth.Truth.assertThat
import com.streamvault.data.local.DatabaseTransactionRunner
import com.streamvault.data.local.dao.ProgramDao
import com.streamvault.data.preferences.PreferencesRepository
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.EpgResolutionSummary
import com.streamvault.domain.model.GuideSourcePolicy
import com.streamvault.domain.model.LegacyProvider
import com.streamvault.domain.model.ProviderEpgSyncMode
import com.streamvault.domain.model.ProviderType
import com.streamvault.domain.model.Result
import com.streamvault.domain.model.SyncMetadata
import com.streamvault.domain.repository.EpgRepository
import com.streamvault.domain.repository.EpgSourceRepository
import com.streamvault.domain.repository.SyncMetadataRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.Before
import org.junit.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.argThat
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever

/** External guide refresh and mapping resolution failures when the provider guide is skipped. */
class ProviderEpgSyncExternalGuideTest {

    private val preferences: PreferencesRepository = mock()
    private val metadata: SyncMetadataRepository = mock()
    private val sources: EpgSourceRepository = mock()
    private val guide: EpgRepository = mock()
    private val programs: ProgramDao = mock()

    @Before
    fun setup() = runTest {
        whenever(programs.countByProvider(7L)).thenReturn(0)
        whenever(preferences.getHiddenCategoryIds(7L, ContentType.LIVE)).thenReturn(flowOf(setOf(3L)))
        whenever(sources.refreshAllForProvider(7L)).thenReturn(Result.success(Unit))
        whenever(sources.resolveForProvider(7L, setOf(3L))).thenReturn(EpgResolutionSummary())
    }

    private fun provider(
        mode: ProviderEpgSyncMode = ProviderEpgSyncMode.BACKGROUND,
        // A former SKIP + AUTO provider is stored as EXTERNAL_ONLY + BACKGROUND.
        policy: GuideSourcePolicy = GuideSourcePolicy.EXTERNAL_ONLY,
        epgUrl: String = ""
    ) = LegacyProvider(
        id = 7L,
        name = "Playlist",
        type = ProviderType.M3U,
        serverUrl = "https://example.test/list.m3u",
        epgUrl = epgUrl,
        epgSyncMode = mode,
        guideSourcePolicy = policy
    )

    private fun executor() = ProviderEpgSyncExecutor(
        preferencesRepository = preferences,
        epgRepository = guide,
        epgSourceRepository = sources,
        channelDao = mock(),
        programDao = programs,
        transactionRunner = object : DatabaseTransactionRunner {
            override suspend fun <T> inTransaction(block: suspend () -> T): T = block()
        },
        syncMetadataRepository = metadata,
        stalkerPortalStateStore = mock(),
        stalkerRequestCoordinator = mock(),
        createStalkerProvider = { error("Unexpected Stalker client") },
        xtreamSupport = SyncManagerXtreamSupport(
            adaptiveSyncPolicy = mock(),
            shouldRememberSequentialPreference = { false },
            sanitizeThrowableMessage = { it?.message.orEmpty() },
            progress = { _, _, _ -> },
            movieRequestTimeoutMillis = 1000L,
            seriesRequestTimeoutMillis = 1000L
        ),
        progress = { _, _, _ -> },
        sanitizeThrowableMessage = { it?.message.orEmpty() }
    )

    private suspend fun run(provider: LegacyProvider) =
        executor().syncM3uProviderEpg(provider, SyncMetadata(7L), 1_000L, true, null)

    @Test
    fun `a failing external refresh warns and does not mark the guide fresh`() = runTest {
        whenever(sources.refreshAllForProvider(7L)).thenReturn(Result.error("HTTP 500"))

        val result = run(provider())

        assertThat(result.warnings.map(com.streamvault.domain.sync.SyncMessages::english)).containsExactly("External EPG source refresh failed.")
        verify(sources).resolveForProvider(7L, setOf(3L))
        verify(metadata, never()).updateMetadata(any())
    }

    @Test
    fun `a failing resolution warns separately and does not mark the guide fresh`() = runTest {
        whenever(sources.resolveForProvider(7L, setOf(3L))).thenThrow(IllegalStateException("database closed"))

        val result = run(provider())

        assertThat(result.warnings.map(com.streamvault.domain.sync.SyncMessages::english)).containsExactly("External EPG resolution failed.")
        verify(sources).refreshAllForProvider(7L)
        verify(metadata, never()).updateMetadata(any())
    }

    @Test
    fun `refresh and resolution failures are both reported`() = runTest {
        whenever(sources.refreshAllForProvider(7L)).thenReturn(Result.error("HTTP 500"))
        whenever(sources.resolveForProvider(7L, setOf(3L))).thenThrow(IllegalStateException("database closed"))

        val result = run(provider())

        assertThat(result.warnings.map(com.streamvault.domain.sync.SyncMessages::english))
            .containsExactly("External EPG source refresh failed.", "External EPG resolution failed.").inOrder()
        verify(metadata, never()).updateMetadata(any())
    }

    @Test
    fun `cancelling the external refresh is not swallowed and skips resolution`() = runTest {
        whenever(sources.refreshAllForProvider(7L)).thenAnswer { throw CancellationException("cancelled") }

        val failure = runCatching { run(provider()) }.exceptionOrNull()

        assertThat(failure).isInstanceOf(CancellationException::class.java)
        verify(sources, never()).resolveForProvider(any(), any())
    }

    @Test
    fun `cancelling the resolution is not swallowed`() = runTest {
        whenever(sources.resolveForProvider(7L, setOf(3L))).thenAnswer { throw CancellationException("cancelled") }

        val failure = runCatching { run(provider()) }.exceptionOrNull()

        assertThat(failure).isInstanceOf(CancellationException::class.java)
    }

    @Test
    fun `a clean external-only pass marks the guide fresh using the hidden categories`() = runTest {
        val result = run(provider())

        assertThat(result.warnings).isEmpty()
        assertThat(result.hasRetryableFailure).isFalse()
        verify(sources).resolveForProvider(7L, setOf(3L))
        verify(metadata).updateMetadata(argThat { lastEpgSuccess == 1_000L && lastEpgSync == 1_000L })
    }

    @Test
    fun `a disabled guide only resolves and never refreshes external sources`() = runTest {
        val result = run(provider(mode = ProviderEpgSyncMode.BACKGROUND, policy = GuideSourcePolicy.DISABLED))

        assertThat(result.warnings).isEmpty()
        verify(sources, never()).refreshAllForProvider(any())
        verify(sources).resolveForProvider(7L, setOf(3L))
        verify(guide, never()).refreshEpg(any(), any())
        verify(metadata, never()).updateMetadata(any())
    }

    @Test
    fun `provider only policy resolves without refreshing external sources`() = runTest {
        run(provider(mode = ProviderEpgSyncMode.BACKGROUND, policy = GuideSourcePolicy.PROVIDER_ONLY))

        verify(sources, never()).refreshAllForProvider(any())
        verify(sources).resolveForProvider(7L, setOf(3L))
    }

    @Test
    fun `an external-only guide never downloads the provider guide even with a url`() = runTest {
        run(provider(epgUrl = "https://example.test/guide.xml"))

        verify(guide, never()).refreshEpg(any(), any())
        verify(sources).refreshAllForProvider(7L)
    }
}
