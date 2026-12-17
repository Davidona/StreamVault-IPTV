package com.streamvault.data.sync

import com.google.common.truth.Truth.assertThat
import com.google.gson.Gson
import com.streamvault.data.local.dao.CatalogSyncDao
import com.streamvault.data.local.dao.MovieDao
import com.streamvault.data.local.dao.SeriesDao
import com.streamvault.data.remote.jellyfin.JellyfinInstallIdProvider
import com.streamvault.data.remote.jellyfin.JellyfinProvider
import com.streamvault.data.security.CredentialCrypto
import com.streamvault.domain.model.LegacyProvider
import com.streamvault.domain.model.ProviderType
import com.streamvault.domain.repository.SyncMetadataRepository
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever

class JellyfinCatalogSyncExecutorTest {
    private val authorizations = mutableListOf<String>()
    private val store: SyncCatalogStore = mock()
    private val catalogDao: CatalogSyncDao = mock()
    private val movieDao: MovieDao = mock()
    private val seriesDao: SeriesDao = mock()
    private val metadata: SyncMetadataRepository = mock()
    private val crypto = object : CredentialCrypto {
        override fun encryptIfNeeded(value: String): String = "enc:$value"
        override fun decryptIfNeeded(value: String): String = value.removePrefix("enc:")
    }
    private val client = OkHttpClient.Builder().addInterceptor { chain ->
        authorizations += chain.request().header("Authorization").orEmpty()
        Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK")
            .body("""{"TotalRecordCount":0,"Items":[]}""".toResponseBody("application/json".toMediaType())).build()
    }.build()
    private val provider = LegacyProvider(
        id = 4L, name = "Jellyfin", type = ProviderType.JELLYFIN,
        serverUrl = "https://demo.example", username = "alice", password = "enc:secret-token"
    )

    private suspend fun executor(previousMovies: Int, previousSeries: Int): JellyfinCatalogSyncExecutor {
        whenever(movieDao.getCount(4L)).thenReturn(flowOf(previousMovies))
        whenever(seriesDao.getCount(4L)).thenReturn(flowOf(previousSeries))
        whenever(catalogDao.countMovieStages(any(), any())).thenReturn(0)
        whenever(catalogDao.countSeriesStages(any(), any())).thenReturn(0)
        return JellyfinCatalogSyncExecutor(
            jellyfinProvider = JellyfinProvider(client, Gson(), JellyfinInstallIdProvider { "install" }),
            credentialCrypto = crypto,
            syncCatalogStore = store,
            catalogSyncDao = catalogDao,
            providerWorkflowDao = null,
            syncMetadataRepository = metadata,
            movieDao = movieDao,
            seriesDao = seriesDao,
            progress = { _, _, _ -> }
        )
    }

    @Test
    fun `empty movie retry keeps the previous catalog`() = runTest {
        val outcome = executor(previousMovies = 5, previousSeries = 0).syncMovies(provider, null)

        assertThat(outcome.activation).isEqualTo(SyncActivation.PRESERVED_ACTIVE_CATALOG)
        verify(store, never()).applyStagedMovieCatalog(any(), any(), anyOrNull(), anyOrNull())
        verify(store).discardStagedImport(any(), any())
    }

    @Test
    fun `empty series retry keeps the previous catalog`() = runTest {
        val outcome = executor(previousMovies = 0, previousSeries = 3).syncSeries(provider, null)

        assertThat(outcome.activation).isEqualTo(SyncActivation.PRESERVED_ACTIVE_CATALOG)
        verify(store, never()).applyStagedSeriesCatalog(any(), any(), anyOrNull(), anyOrNull())
    }

    @Test
    fun `empty full sync keeps the previous catalog`() = runTest {
        val outcome = executor(previousMovies = 5, previousSeries = 2).syncFull(provider, force = true, onProgress = null)

        assertThat(outcome.activation).isEqualTo(SyncActivation.PRESERVED_ACTIVE_CATALOG)
        verify(store, never()).applyStagedJellyfinCatalog(any(), any(), any(), any(), any(), anyOrNull())
    }

    @Test
    fun `full sync with one empty section keeps that section and applies the other`() = runTest {
        val executor = executor(previousMovies = 5, previousSeries = 2)
        // Series staging reads: once for the page check (nothing staged yet), then the final count.
        whenever(catalogDao.countSeriesStages(any(), any())).thenReturn(0, 3)

        val outcome = executor.syncFull(provider, force = true, onProgress = null)

        assertThat(outcome.activation).isEqualTo(SyncActivation.ACTIVATED_CATALOG)
        verify(store, never()).applyStagedJellyfinCatalog(any(), any(), any(), any(), any(), anyOrNull())
        verify(store, never()).applyStagedMovieCatalog(any(), any(), anyOrNull(), anyOrNull())
        verify(store).applyStagedSeriesCatalog(any(), any(), anyOrNull(), anyOrNull())
        verify(store).discardStagedImport(any(), any())
    }

    @Test
    fun `empty response is applied when there was no previous catalog`() = runTest {
        val outcome = executor(previousMovies = 0, previousSeries = 0).syncMovies(provider, null)

        assertThat(outcome.activation).isEqualTo(SyncActivation.ACTIVATED_CATALOG)
        verify(store).applyStagedMovieCatalog(any(), any(), anyOrNull(), anyOrNull())
    }

    @Test
    fun `section retries authenticate with the decrypted credential`() = runTest {
        val executor = executor(previousMovies = 0, previousSeries = 0)
        executor.syncMovies(provider, null)
        executor.syncSeries(provider, null)
        executor.syncFull(provider, force = true, onProgress = null)

        assertThat(authorizations).isNotEmpty()
        authorizations.forEach { header ->
            assertThat(header).contains("Token=\"secret-token\"")
            assertThat(header).doesNotContain("enc:")
        }
    }
}
