package com.streamvault.data.repository

import android.content.Context
import com.google.common.truth.Truth.assertThat
import com.streamvault.data.provider.TypedProviderClientFactory
import com.streamvault.data.provider.toProviderSnapshot
import com.streamvault.data.remote.xtream.XtreamProvider
import com.streamvault.domain.manager.ProviderSyncStateReader
import com.streamvault.domain.model.LegacyProvider
import com.streamvault.domain.model.ProviderAvailabilityStatus
import com.streamvault.domain.model.ProviderType
import com.streamvault.domain.model.Result
import com.streamvault.domain.model.SyncState
import com.streamvault.domain.provider.CapabilityResolution
import com.streamvault.domain.repository.ProviderSnapshotRepository
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import org.junit.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.doSuspendableAnswer
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever

/** A probe that times out while this provider is syncing must not be reported as an outage. */
class ProviderAvailabilitySyncAwareTest {
    private val provider = LegacyProvider(
        id = 7L,
        name = "Fixture",
        type = ProviderType.XTREAM_CODES,
        serverUrl = "https://example.test",
        username = "fixture",
        password = "fixture"
    )

    @Test
    fun `slow probe during an active sync reports unknown`() = runTest {
        val status = check(syncState = SyncState.Syncing("Downloading EPG..."), authDelayMillis = 60_000L)
        assertThat(status).isEqualTo(ProviderAvailabilityStatus.UNKNOWN)
    }

    @Test
    fun `slow probe during background indexing reports unknown`() = runTest {
        val status = check(syncState = SyncState.Idle, indexingActive = true, authDelayMillis = 60_000L)
        assertThat(status).isEqualTo(ProviderAvailabilityStatus.UNKNOWN)
    }

    @Test
    fun `slow probe with no sync running still reports unavailable`() = runTest {
        val status = check(syncState = SyncState.Idle, authDelayMillis = 60_000L)
        assertThat(status).isEqualTo(ProviderAvailabilityStatus.UNAVAILABLE)
    }

    @Test
    fun `hard failure during a sync still reports unavailable`() = runTest {
        val status = check(
            syncState = SyncState.Syncing("Downloading EPG..."),
            authDelayMillis = 0L,
            authResult = Result.error("refused", java.io.IOException("Connection refused"))
        )
        assertThat(status).isEqualTo(ProviderAvailabilityStatus.UNAVAILABLE)
    }

    @Test
    fun `a successful login stores the account details and status`() = runTest {
        val renewed = provider.copy(
            status = com.streamvault.domain.model.ProviderStatus.EXPIRED,
            expirationDate = 123L,
            maxConnections = 3
        )
        val snapshots: ProviderSnapshotRepository = mock()

        check(syncState = SyncState.Idle, authDelayMillis = 0L, authResult = Result.success(renewed), snapshots = snapshots)

        org.mockito.kotlin.verify(snapshots).recordAccountObservation(
            org.mockito.kotlin.eq(7L),
            org.mockito.kotlin.argThat { expirationDate == 123L && maxConnections == 3 },
            org.mockito.kotlin.eq(com.streamvault.domain.model.ProviderStatus.EXPIRED)
        )
    }

    private suspend fun check(
        syncState: SyncState,
        indexingActive: Boolean = false,
        authDelayMillis: Long,
        authResult: Result<LegacyProvider> = Result.success(provider),
        snapshots: ProviderSnapshotRepository = mock()
    ): ProviderAvailabilityStatus {
        val snapshot = provider.toProviderSnapshot()
        whenever(snapshots.getSnapshot(7L)).thenReturn(snapshot)
        val xtream: XtreamProvider = mock()
        whenever(xtream.authenticate()).doSuspendableAnswer {
            delay(authDelayMillis)
            authResult
        }
        val clients: TypedProviderClientFactory = mock()
        whenever(clients.xtream(any(), any())).thenReturn(CapabilityResolution.Available(xtream))
        val reader: ProviderSyncStateReader = mock()
        whenever(reader.currentSyncState(7L)).thenReturn(syncState)
        whenever(reader.observeBackgroundIndexingActive(7L)).thenReturn(flowOf(indexingActive))
        val repository = ProviderAvailabilityRepositoryImpl(
            context = mock<Context>(),
            snapshots = snapshots,
            clients = clients,
            jellyfinProvider = mock(),
            okHttpClient = OkHttpClient(),
            syncStateReader = { reader }
        )
        return repository.check(7L).status
    }
}
