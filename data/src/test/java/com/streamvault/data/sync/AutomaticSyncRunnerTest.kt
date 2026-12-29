package com.streamvault.data.sync

import com.streamvault.data.security.CredentialDecryptionException
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import com.google.common.truth.Truth.assertThat
import com.streamvault.data.local.dao.RecordingRunDao
import com.streamvault.data.local.dao.XtreamIndexJobDao
import com.streamvault.data.local.entity.StalkerIndexJobEntity
import com.streamvault.data.preferences.PreferencesRepository
import com.streamvault.domain.model.*
import com.streamvault.domain.model.Result
import com.streamvault.domain.repository.ProviderSnapshotRepository
import com.streamvault.domain.repository.SyncMetadataRepository
import com.streamvault.domain.sync.*
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.Before
import org.junit.Test
import org.mockito.kotlin.*

class AutomaticSyncRunnerTest {
    private val context: Context = mock()
    private val network: ConnectivityManager = mock()
    private val preferences: PreferencesRepository = mock()
    private val snapshots: ProviderSnapshotRepository = mock()
    private val metadata: SyncMetadataRepository = mock()
    private val commands: ProviderSyncCommands = mock()
    private val xtream: XtreamIndexJobDao = mock()
    private val stalker: StalkerIndexJobStore = mock()
    private val recordings: RecordingRunDao = mock()
    private val runner = AutomaticSyncRunner(context, preferences, snapshots, metadata, commands, xtream, stalker, recordings)
    private val now = System.currentTimeMillis()
    private val fresh = SyncMetadata(7L, lastLiveSuccess = now, lastMovieSuccess = now, lastSeriesSuccess = now, lastEpgSuccess = now)

    @Before fun setup() = runTest {
        whenever(context.getSystemService(ConnectivityManager::class.java)).thenReturn(network)
        whenever(network.activeNetwork).thenReturn(mock<Network>())
        whenever(preferences.automaticSyncConfiguration).thenReturn(flowOf(AutomaticSyncConfiguration()))
        whenever(recordings.getByStatus(RecordingStatus.RECORDING)).thenReturn(emptyList())
        whenever(metadata.getMetadata(7L)).thenReturn(fresh)
        whenever(commands.refreshScheduledSection(any(), any())).thenReturn(Result.success(ProviderSectionSyncResult(catalogChanged = true)))
        whenever(commands.refreshScheduledPlaylist(any(), any(), any())).thenReturn(Result.success(ProviderSectionSyncResult(catalogChanged = true)))
    }

    private suspend fun snapshot(config: ProviderConfiguration, active: Boolean = false) {
        whenever(snapshots.getSnapshot(7L)).thenReturn(ProviderSnapshot(Provider(7L, "Provider", config.type, isActive = active), config, 1L))
    }

    @Test fun `inactive M3U is refreshed with one selected playlist import`() = runTest {
        snapshot(M3uConfig("https://example.test/list"))
        whenever(metadata.getMetadata(7L)).thenReturn(fresh.copy(lastLiveSuccess = 0, lastMovieSuccess = 0))
        assertThat(runner.check(7L)).isInstanceOf(Result.Success::class.java)
        verify(commands).refreshScheduledPlaylist(7L, true, true)
        verify(commands, never()).refreshScheduledSection(any(), any())
    }

    @Test fun `completed scheduled live refresh reconciles ordering`() = runTest {
        val providers: com.streamvault.domain.repository.ProviderRepository = mock()
        val runner = AutomaticSyncRunner(context, preferences, snapshots, metadata, commands, xtream, stalker, recordings, providers)
        snapshot(M3uConfig("https://example.test/list"))
        whenever(metadata.getMetadata(7L)).thenReturn(fresh.copy(lastLiveSuccess = 0, lastMovieSuccess = 0))
        runner.check(7L)
        verify(providers).reconcileLiveOrderingAfterRefresh(7L)
    }

    @Test fun `partial scheduled live refresh does not reconcile ordering`() = runTest {
        val providers: com.streamvault.domain.repository.ProviderRepository = mock()
        val runner = AutomaticSyncRunner(context, preferences, snapshots, metadata, commands, xtream, stalker, recordings, providers)
        snapshot(M3uConfig("https://example.test/list"))
        whenever(metadata.getMetadata(7L)).thenReturn(fresh.copy(lastLiveSuccess = 0, lastMovieSuccess = 0))
        whenever(commands.refreshScheduledPlaylist(any(), any(), any())).thenReturn(
            Result.success(ProviderSectionSyncResult(partial = true, catalogChanged = true)))
        runner.check(7L)
        verify(providers, never()).reconcileLiveOrderingAfterRefresh(any())
    }

    @Test fun `Xtream live backfill is not run while Live is switched off`() = runTest {
        snapshot(XtreamConfig("https://example.test", "user", "password", disabledContentSections = setOf(ProviderContentSection.LIVE)))
        whenever(xtream.get(7L, ContentType.LIVE.name)).thenReturn(
            com.streamvault.data.local.entity.XtreamIndexJobEntity(7L, "LIVE", "QUEUED", lastSuccessAt = now)
        )
        assertThat(runner.check(7L)).isInstanceOf(Result.Success::class.java)
        verify(commands, never()).scheduleXtreamIndexSync(any(), any(), any())
        verify(commands, never()).refreshScheduledSection(any(), eq(SyncRepairSection.LIVE))
        verify(preferences).recordAutomaticSyncStatus(eq(7L), argThat { outcome == AutomaticSyncOutcome.UP_TO_DATE })
    }

    @Test fun `Xtream live backfill still runs while Live is on`() = runTest {
        snapshot(XtreamConfig("https://example.test", "user", "password"))
        whenever(xtream.get(7L, ContentType.LIVE.name)).thenReturn(
            com.streamvault.data.local.entity.XtreamIndexJobEntity(7L, "LIVE", "QUEUED", lastSuccessAt = now)
        )
        runner.check(7L)
        verify(commands).scheduleXtreamIndexSync(7L, ContentType.LIVE, false)
    }

    @Test fun `M3U ignores a stored disabled set and still refreshes Live and Movies`() = runTest {
        snapshot(M3uConfig("https://example.test/list",
            disabledContentSections = setOf(ProviderContentSection.LIVE, ProviderContentSection.MOVIES)))
        whenever(metadata.getMetadata(7L)).thenReturn(fresh.copy(lastLiveSuccess = 0, lastMovieSuccess = 0))
        runner.check(7L)
        verify(commands).refreshScheduledPlaylist(7L, true, true)
    }

    @Test fun `M3U plans a guide pass with the guide policy Disabled as before the content switches`() = runTest {
        snapshot(M3uConfig("https://example.test/list",
            epgSyncMode = ProviderEpgSyncMode.BACKGROUND, guideSourcePolicy = GuideSourcePolicy.DISABLED))
        whenever(metadata.getMetadata(7L)).thenReturn(fresh.copy(lastEpgSuccess = 0))
        runner.check(7L)
        verify(commands).refreshScheduledSection(7L, SyncRepairSection.EPG)
    }

    @Test fun `a disabled guide policy plans no guide pass even in background mode`() = runTest {
        snapshot(XtreamConfig("https://example.test", "user", "password",
            epgSyncMode = ProviderEpgSyncMode.BACKGROUND, guideSourcePolicy = GuideSourcePolicy.DISABLED))
        whenever(metadata.getMetadata(7L)).thenReturn(fresh.copy(lastEpgSuccess = 0))
        runner.check(7L)
        verify(commands, never()).refreshScheduledSection(any(), eq(SyncRepairSection.EPG))
    }

    @Test fun `fresh Jellyfin performs no catalog fetch`() = runTest {
        snapshot(JellyfinConfig("https://example.test", "user", "token"))
        runner.check(7L)
        verify(commands, never()).refreshScheduledSection(any(), any())
        verify(preferences).recordAutomaticSyncStatus(eq(7L), argThat { outcome == AutomaticSyncOutcome.UP_TO_DATE })
    }

    @Test fun `pending Xtream movies resume even when their last success is recent`() = runTest {
        snapshot(XtreamConfig("https://example.test", "user", "password"))
        whenever(xtream.get(7L, ContentType.MOVIE.name)).thenReturn(
            com.streamvault.data.local.entity.XtreamIndexJobEntity(7L, "MOVIE", "QUEUED", lastSuccessAt = now)
        )
        runner.check(7L)
        verify(commands).refreshScheduledSection(7L, SyncRepairSection.MOVIES)
    }

    @Test fun `upgrade catchup refreshes inherited fresh catalogs and records completion only after success`() = runTest {
        snapshot(M3uConfig("https://example.test/list"))
        whenever(preferences.catalogSyncUpgradeStartedAt(7L)).thenReturn(now)
        whenever(metadata.getMetadata(7L)).thenReturn(
            fresh.copy(lastLiveSuccess = now - 1, lastMovieSuccess = now - 1), fresh
        )
        runner.check(7L)
        verify(commands).refreshScheduledPlaylist(7L, true, true)
        verify(preferences).completeCatalogSyncUpgrade(7L)
    }

    @Test fun `failed upgrade catchup stays pending for recovery`() = runTest {
        snapshot(M3uConfig("https://example.test/list"))
        whenever(preferences.catalogSyncUpgradeStartedAt(7L)).thenReturn(now)
        whenever(metadata.getMetadata(7L)).thenReturn(fresh.copy(lastLiveSuccess = now - 1, lastMovieSuccess = now - 1))
        whenever(commands.refreshScheduledPlaylist(any(), any(), any())).thenReturn(Result.error("offline", java.io.IOException()))
        runner.check(7L)
        verify(preferences, never()).completeCatalogSyncUpgrade(any())
    }

    @Test fun `Stalker freshness reads Stalker jobs rather than Xtream jobs`() = runTest {
        snapshot(StalkerConfig(portalUrl = "https://example.test", device = StalkerDeviceIdentity(macAddress = "00:11:22:33:44:55"), catalogMode = StalkerCatalogMode.BACKGROUND_INDEX))
        whenever(metadata.getMetadata(7L)).thenReturn(fresh.copy(lastMovieSuccess = 0, lastSeriesSuccess = 0))
        whenever(stalker.get(7L, ContentType.MOVIE)).thenReturn(StalkerIndexJobEntity(7L, ContentType.MOVIE, StalkerIndexState.COMPLETE, lastSuccessAt = now))
        whenever(stalker.get(7L, ContentType.SERIES)).thenReturn(StalkerIndexJobEntity(7L, ContentType.SERIES, StalkerIndexState.COMPLETE, lastSuccessAt = now))
        runner.check(7L)
        verify(commands, never()).refreshScheduledSection(any(), any())
        verify(xtream, never()).get(any(), any())
    }

    @Test fun `disabled automatic sync never reaches the network or engine`() = runTest {
        snapshot(M3uConfig("https://example.test/list"))
        whenever(preferences.automaticSyncConfiguration).thenReturn(flowOf(AutomaticSyncConfiguration(AutomaticSyncSettings(enabled = false))))
        runner.check(7L)
        verify(context, never()).getSystemService(ConnectivityManager::class.java)
        verify(commands, never()).refreshScheduledPlaylist(any(), any(), any())
        verify(preferences).recordAutomaticSyncStatus(eq(7L), argThat { outcome == AutomaticSyncOutcome.DISABLED })
    }

    @Test fun `playback defers all automatic provider requests`() = runTest {
        snapshot(M3uConfig("https://example.test/list"))
        whenever(preferences.automaticSyncConfiguration).thenReturn(flowOf(AutomaticSyncConfiguration(AutomaticSyncSettings(deferWhileBusy = true))))
        whenever(metadata.getMetadata(7L)).thenReturn(null)
        val player = Any()
        try {
            AutomaticSyncActivity.started(player)
            runner.check(7L)
            verify(commands, never()).refreshScheduledPlaylist(any(), any(), any())
            verify(preferences).recordAutomaticSyncStatus(eq(7L), argThat { outcome == AutomaticSyncOutcome.WAITING_PLAYBACK })
        } finally { AutomaticSyncActivity.stopped(player) }
    }

    @Test fun `default automatic sync runs during playback`() = runTest {
        snapshot(M3uConfig("https://example.test/list"))
        whenever(metadata.getMetadata(7L)).thenReturn(null)
        val player = Any()
        try {
            AutomaticSyncActivity.started(player)
            runner.check(7L)
            verify(commands).refreshScheduledPlaylist(7L, true, true)
        } finally { AutomaticSyncActivity.stopped(player) }
    }

    @Test fun `skipped provider guide still schedules the external guide pass when due`() = runTest {
        snapshot(XtreamConfig("https://example.test", "user", "password", epgSyncMode = ProviderEpgSyncMode.SKIP))
        whenever(metadata.getMetadata(7L)).thenReturn(fresh.copy(lastEpgSuccess = 0))
        runner.check(7L)
        // The guide pass gates the provider XMLTV on SKIP; it still refreshes external sources.
        verify(commands).refreshScheduledSection(7L, SyncRepairSection.EPG)
    }

    @Test fun `skipped provider guide with provider-only policy plans no guide pass`() = runTest {
        snapshot(XtreamConfig("https://example.test", "user", "password",
            epgSyncMode = ProviderEpgSyncMode.SKIP, guideSourcePolicy = GuideSourcePolicy.PROVIDER_ONLY))
        whenever(metadata.getMetadata(7L)).thenReturn(fresh.copy(lastEpgSuccess = 0))
        runner.check(7L)
        verify(commands, never()).refreshScheduledSection(any(), any())
    }

    @Test fun `skipped provider guide re-maps channels after a live catalog change`() = runTest {
        snapshot(M3uConfig("https://example.test/list", epgSyncMode = ProviderEpgSyncMode.SKIP))
        whenever(metadata.getMetadata(7L)).thenReturn(fresh.copy(lastLiveSuccess = 0, lastMovieSuccess = 0))
        runner.check(7L)
        verify(commands).refreshScheduledPlaylist(7L, true, true)
        // The background guide pass skips the provider guide but refreshes external sources and re-resolves.
        verify(commands).scheduleBackgroundEpgSync(7L)
    }

    @Test fun `skipped provider guide does not queue a second pass when the guide pass already ran`() = runTest {
        snapshot(XtreamConfig("https://example.test", "user", "password", epgSyncMode = ProviderEpgSyncMode.SKIP))
        whenever(metadata.getMetadata(7L)).thenReturn(fresh.copy(lastLiveSuccess = 0, lastEpgSuccess = 0))
        runner.check(7L)
        verify(commands).refreshScheduledSection(7L, SyncRepairSection.LIVE)
        verify(commands).refreshScheduledSection(7L, SyncRepairSection.EPG)
        verify(commands, never()).scheduleBackgroundEpgSync(any())
    }

    @Test fun `background guide mode does not add a separate re-mapping pass`() = runTest {
        snapshot(M3uConfig("https://example.test/list"))
        whenever(metadata.getMetadata(7L)).thenReturn(fresh.copy(lastLiveSuccess = 0, lastMovieSuccess = 0))
        runner.check(7L)
        verify(commands, never()).scheduleBackgroundEpgSync(any())
        verify(commands, never()).refreshScheduledSection(any(), any())
    }

    @Test fun `background guide mode schedules the guide pass when due`() = runTest {
        snapshot(XtreamConfig("https://example.test", "user", "password"))
        whenever(metadata.getMetadata(7L)).thenReturn(fresh.copy(lastEpgSuccess = 0))
        runner.check(7L)
        verify(commands).refreshScheduledSection(7L, SyncRepairSection.EPG)
    }

    @Test fun `permanent Stalker failure is not reset by automatic checks`() = runTest {
        snapshot(StalkerConfig(portalUrl = "https://example.test", device = StalkerDeviceIdentity(macAddress = "00:11:22:33:44:55"), catalogMode = StalkerCatalogMode.BACKGROUND_INDEX))
        whenever(metadata.getMetadata(7L)).thenReturn(fresh.copy(lastMovieSuccess = 0))
        whenever(stalker.get(7L, ContentType.MOVIE)).thenReturn(StalkerIndexJobEntity(7L, ContentType.MOVIE, StalkerIndexState.FAILED))
        whenever(stalker.get(7L, ContentType.SERIES)).thenReturn(StalkerIndexJobEntity(7L, ContentType.SERIES, StalkerIndexState.COMPLETE, lastSuccessAt = now))
        runner.check(7L)
        verify(commands, never()).refreshScheduledSection(7L, SyncRepairSection.MOVIES)
        verify(preferences).recordAutomaticSyncStatus(eq(7L), argThat { outcome == AutomaticSyncOutcome.PARTIAL })
    }

    @Test fun `unreadable credentials are reported as a failed check`() = runTest {
        whenever(snapshots.getSnapshot(7L)).thenThrow(CredentialDecryptionException())
        val result = runner.check(7L)
        assertThat((result as Result.Error).exception).isInstanceOf(CredentialDecryptionException::class.java)
        verify(preferences).recordAutomaticSyncStatus(eq(7L), argThat { outcome == AutomaticSyncOutcome.FAILED })
        verify(commands, never()).refreshScheduledSection(any(), any())
    }
}
