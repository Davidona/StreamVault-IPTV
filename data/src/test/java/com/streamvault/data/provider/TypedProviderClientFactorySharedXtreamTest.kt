package com.streamvault.data.provider

import com.google.common.truth.Truth.assertThat
import com.streamvault.data.preferences.PreferencesRepository
import com.streamvault.data.remote.dto.XtreamVodInfoResponse
import com.streamvault.data.remote.dto.XtreamVodMovieData
import com.streamvault.data.remote.jellyfin.JellyfinProvider
import com.streamvault.data.remote.stalker.StalkerApiService
import com.streamvault.data.remote.stalker.StalkerPortalStateStore
import com.streamvault.data.remote.stalker.StalkerRemoteIdentityResolver
import com.streamvault.data.remote.xtream.XtreamApiService
import com.streamvault.data.remote.xtream.XtreamProvider
import com.streamvault.domain.model.Provider
import com.streamvault.domain.model.ProviderSnapshot
import com.streamvault.domain.model.ProviderType
import com.streamvault.domain.model.XtreamConfig
import com.streamvault.domain.provider.CapabilityResolution
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.mock
import org.mockito.kotlin.times
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever

class TypedProviderClientFactorySharedXtreamTest {
    private val api = mock<XtreamApiService>()

    private val detection = kotlinx.coroutines.flow.MutableStateFlow(true)

    @Test
    fun `details calls for the same provider reuse one client and fetch categories once`() = runTest {
        whenever(api.getVodInfo(any(), any())).thenReturn(
            XtreamVodInfoResponse(movieData = XtreamVodMovieData(streamId = 5, name = "Movie"))
        )
        whenever(api.getVodCategories(any(), any())).thenReturn(emptyList())
        val factory = factory()
        val capabilities = XtreamCapabilityFactory(factory)

        repeat(2) {
            // A new capability set per details open, as production does.
            val vod = capabilities.create(snapshot()).vodCatalog() as CapabilityResolution.Available
            vod.capability.getVodInfo(5L)
        }

        verify(api, times(1)).getVodCategories(any(), any())
    }

    @Test
    fun `switching name based adult detection off produces a new client`() = runTest {
        val factory = factory()
        val original = factory.xtreamShared(snapshot()).client()

        detection.value = false

        assertThat(factory.xtreamShared(snapshot()).client()).isNotSameInstanceAs(original)
    }

    @Test
    fun `changed credentials or server produce a new client`() = runTest {
        val factory = factory()
        val original = factory.xtreamShared(snapshot()).client()

        assertThat(factory.xtreamShared(snapshot(password = "other")).client()).isNotSameInstanceAs(original)
        assertThat(factory.xtreamShared(snapshot(server = "https://other.example")).client()).isNotSameInstanceAs(original)
        assertThat(factory.xtreamShared(snapshot(providerId = 2L)).client()).isNotSameInstanceAs(original)
        assertThat(factory.xtreamShared(snapshot()).client()).isSameInstanceAs(original)
    }

    @Test
    fun `entries expire after the ttl and the cache is bounded`() = runTest {
        val factory = factory()
        var now = 0L
        factory.clockMs = { now }
        val original = factory.xtreamShared(snapshot()).client()
        now = 11L * 60L * 1000L
        assertThat(factory.xtreamShared(snapshot()).client()).isNotSameInstanceAs(original)

        now = 0L
        val first = factory.xtreamShared(snapshot(providerId = 100L)).client()
        for (id in 101L..120L) factory.xtreamShared(snapshot(providerId = id))
        assertThat(factory.xtreamShared(snapshot(providerId = 100L)).client()).isNotSameInstanceAs(first)
    }

    private fun CapabilityResolution<XtreamProvider>.client(): XtreamProvider =
        (this as CapabilityResolution.Available).capability

    private fun factory(): TypedProviderClientFactory {
        val preferences = mock<PreferencesRepository>().apply {
            whenever(xtreamBase64TextCompatibility).thenReturn(flowOf(false))
            whenever(useXtreamTextClassification).thenReturn(detection)
        }
        return TypedProviderClientFactory(
            xtreamApiService = api,
            stalkerApiService = mock<StalkerApiService>(),
            jellyfinProvider = mock<JellyfinProvider>(),
            preferencesRepository = preferences,
            stalkerRemoteIdentityResolver = mock<StalkerRemoteIdentityResolver>(),
            stalkerPortalStateStore = mock<StalkerPortalStateStore>()
        )
    }

    private fun snapshot(
        providerId: Long = 1L,
        server: String = "https://provider.example",
        password: String = "pass"
    ) = ProviderSnapshot(
        provider = Provider(id = providerId, name = "Xtream", type = ProviderType.XTREAM_CODES),
        configuration = XtreamConfig(serverUrl = server, username = "user", password = password),
        configurationGeneration = 1L
    )
}
