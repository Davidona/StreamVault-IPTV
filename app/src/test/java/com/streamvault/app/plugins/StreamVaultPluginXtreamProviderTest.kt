package com.streamvault.app.plugins

import android.content.Context
import android.os.Bundle
import com.google.common.truth.Truth.assertThat
import com.streamvault.app.tvinput.TvInputChannelSyncManager
import com.streamvault.data.local.dao.PluginProviderOwnershipDao
import com.streamvault.data.local.entity.PluginProviderOwnershipEntity
import com.streamvault.domain.model.ActiveLiveSource
import com.streamvault.domain.model.ChannelLogoSourcePolicy
import com.streamvault.domain.model.GuideSourcePolicy
import com.streamvault.domain.model.M3uConfig
import com.streamvault.domain.model.LegacyProvider as Provider
import com.streamvault.domain.model.ProviderContentSection
import com.streamvault.domain.model.ProviderEpgSyncMode
import com.streamvault.domain.model.ProviderType
import com.streamvault.domain.model.ProviderXtreamLiveSyncMode
import com.streamvault.domain.model.Result
import com.streamvault.domain.model.XtreamConfig
import com.streamvault.domain.repository.CombinedM3uRepository
import com.streamvault.domain.repository.ProviderDeleteOutcome
import com.streamvault.domain.repository.ProviderRepository
import com.streamvault.domain.repository.ProviderSetupRequest
import com.streamvault.feature.system.api.InstalledStreamVaultPlugin
import com.streamvault.feature.system.api.StreamVaultPluginContract
import com.streamvault.feature.system.api.StreamVaultPluginManifest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.argumentCaptor
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verifyBlocking
import org.mockito.kotlin.whenever
import org.mockito.kotlin.wheneverBlocking
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class StreamVaultPluginXtreamProviderTest {

    private lateinit var context: Context
    private lateinit var messenger: PluginMessengerClient
    private lateinit var providerRepository: ProviderRepository
    private lateinit var combinedM3uRepository: CombinedM3uRepository
    private lateinit var tvInputChannelSyncManager: TvInputChannelSyncManager
    private lateinit var ownershipDao: FakeOwnershipDao
    private lateinit var manager: StreamVaultPluginManager

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        context.getSharedPreferences("streamvault_plugins", Context.MODE_PRIVATE)
            .edit().clear().commit()
        messenger = mock()
        providerRepository = mock()
        combinedM3uRepository = mock()
        tvInputChannelSyncManager = mock()
        ownershipDao = FakeOwnershipDao()
        manager = StreamVaultPluginManager(
            context = context,
            messengerClient = messenger,
            providerRepository = providerRepository,
            pluginProviderOwnershipDao = ownershipDao,
            combinedM3uRepository = combinedM3uRepository,
            tvInputChannelSyncManager = tvInputChannelSyncManager,
            pluginWorkCoordinator = mock(),
            okHttpClient = mock<OkHttpClient>(),
            json = Json { ignoreUnknownKeys = true }
        )
        whenever(combinedM3uRepository.getActiveLiveSource()).thenReturn(flowOf(null))
        wheneverBlocking { combinedM3uRepository.setActiveLiveSource(anyOrNull()) }
            .thenReturn(Result.success(Unit))
        wheneverBlocking { providerRepository.setActiveProvider(any()) }
            .thenReturn(Result.success(Unit))
    }

    @Test
    fun `enable creates Xtream provider and stores ownership`() = runTest {
        val plugin = plugin(
            "com.example.xtream",
            listOf(StreamVaultPluginContract.CAPABILITY_PROVIDER_XTREAM),
            providerName = "Manifest Name"
        )
        stubMessenger(
            providerResponse = providerResponse(
                serverUrl = "http://127.0.0.1:8080",
                username = "alice",
                password = "secret",
                providerName = "Xtream Companion"
            )
        )
        wheneverBlocking { providerRepository.setupProvider(any(), anyOrNull(), anyOrNull()) }
            .thenReturn(Result.success(provider(42L, "Xtream Companion", ProviderType.XTREAM_CODES)))

        val result = manager.setPluginEnabled(plugin, true)

        assertThat(result.success).isTrue()
        val request = capturedSetupRequest()
        assertThat(request.name).isEqualTo("Xtream Companion")
        assertThat(request.existingProviderId).isNull()
        val configuration = request.configuration as XtreamConfig
        assertThat(configuration.serverUrl).isEqualTo("http://127.0.0.1:8080")
        assertThat(configuration.username).isEqualTo("alice")
        assertThat(configuration.password).isEqualTo("secret")
        assertThat(configuration.epgSyncMode).isEqualTo(ProviderEpgSyncMode.BACKGROUND)
        assertThat(ownershipDao.get(plugin.packageName, plugin.serviceClassName, plugin.manifest.id)?.providerId)
            .isEqualTo(42L)
        verifyBlocking(providerRepository) { setupProvider(any(), anyOrNull(), anyOrNull()) }
        verifyBlocking(providerRepository) { setActiveProvider(42L) }
        verifyBlocking(combinedM3uRepository) {
            setActiveLiveSource(ActiveLiveSource.ProviderSource(42L))
        }
        verifyBlocking(messenger) {
            send(
                eq(plugin.packageName),
                eq(plugin.serviceClassName),
                eq(StreamVaultPluginContract.MSG_GET_PROVIDER_URL),
                any(),
                any()
            )
        }
    }

    @Test
    fun `provided credentials are required for Xtream providers`() = runTest {
        val plugin = plugin(
            "com.example.xtream-missing",
            listOf(StreamVaultPluginContract.CAPABILITY_PROVIDER_XTREAM)
        )
        stubMessenger(
            providerResponse = providerResponse(
                serverUrl = "http://127.0.0.1:8080",
                username = "",
                password = "",
                providerName = "Xtream Companion"
            )
        )

        val result = manager.setPluginEnabled(plugin, true)

        assertThat(result.success).isFalse()
        assertThat(result.message)
            .isEqualTo(context.getString(com.streamvault.app.R.string.plugin_error_provider_credentials))
        verifyBlocking(providerRepository, never()) { setupProvider(any(), anyOrNull(), anyOrNull()) }
        assertThat(ownershipDao.getAll()).isEmpty()
    }

    @Test
    fun `update existing Xtream provider reuses id and preserves user settings`() = runTest {
        val plugin = plugin(
            "com.example.xtream-update",
            listOf(StreamVaultPluginContract.CAPABILITY_PROVIDER_XTREAM)
        )
        val existing = provider(42L, "Old Name", ProviderType.XTREAM_CODES).copy(
            serverUrl = "http://old.example:8080",
            username = "old-user",
            password = "old-password",
            httpUserAgent = "CustomAgent/1.0",
            httpHeaders = "X-Custom: one",
            guideSourcePolicy = GuideSourcePolicy.EXTERNAL_ONLY,
            channelLogoSourcePolicy = ChannelLogoSourcePolicy.EPG_PREFERRED,
            xtreamLiveSyncMode = ProviderXtreamLiveSyncMode.STREAM_ALL,
            disabledContentSections = setOf(ProviderContentSection.LIVE)
        )
        ownershipDao.upsert(ownership(plugin, 42L))
        wheneverBlocking { providerRepository.getProvider(42L) }.thenReturn(existing)
        stubMessenger(
            providerResponse = providerResponse(
                serverUrl = "http://new.example:8080",
                username = "new-user",
                password = "new-password",
                providerName = "Updated Companion"
            )
        )
        wheneverBlocking { providerRepository.setupProvider(any(), anyOrNull(), anyOrNull()) }
            .thenReturn(Result.success(provider(42L, "Updated Companion", ProviderType.XTREAM_CODES)))

        val result = manager.setPluginEnabled(plugin, true)

        assertThat(result.success).isTrue()
        val request = capturedSetupRequest()
        assertThat(request.name).isEqualTo("Updated Companion")
        assertThat(request.existingProviderId).isEqualTo(42L)
        val configuration = request.configuration as XtreamConfig
        assertThat(configuration.serverUrl).isEqualTo("http://new.example:8080")
        assertThat(configuration.username).isEqualTo("new-user")
        assertThat(configuration.password).isEqualTo("new-password")
        assertThat(configuration.httpUserAgent).isEqualTo("CustomAgent/1.0")
        assertThat(configuration.httpHeaders).isEqualTo("X-Custom: one")
        assertThat(configuration.guideSourcePolicy).isEqualTo(GuideSourcePolicy.EXTERNAL_ONLY)
        assertThat(configuration.channelLogoSourcePolicy).isEqualTo(ChannelLogoSourcePolicy.EPG_PREFERRED)
        assertThat(configuration.liveSyncMode).isEqualTo(ProviderXtreamLiveSyncMode.STREAM_ALL)
        assertThat(configuration.disabledContentSections).containsExactly(ProviderContentSection.LIVE)
        assertThat(ownershipDao.get(plugin.packageName, plugin.serviceClassName, plugin.manifest.id)?.providerId)
            .isEqualTo(42L)
        verifyBlocking(providerRepository, never()) { updateProvider(any()) }
    }

    @Test
    fun `disable removes owned Xtream provider and active live source`() = runTest {
        val plugin = plugin(
            "com.example.xtream-disable",
            listOf(StreamVaultPluginContract.CAPABILITY_PROVIDER_XTREAM)
        )
        ownershipDao.upsert(ownership(plugin, 42L))
        whenever(combinedM3uRepository.getActiveLiveSource())
            .thenReturn(flowOf(ActiveLiveSource.ProviderSource(42L)))
        wheneverBlocking { providerRepository.deleteProvider(eq(42L), anyOrNull()) }
            .thenReturn(Result.success(ProviderDeleteOutcome(42L, 0, false)))
        stubMessenger()

        val result = manager.setPluginEnabled(plugin, false)

        assertThat(result.success).isTrue()
        verifyBlocking(providerRepository) { deleteProvider(eq(42L), anyOrNull()) }
        verifyBlocking(combinedM3uRepository) { setActiveLiveSource(null) }
        assertThat(ownershipDao.getAll()).isEmpty()
    }

    @Test
    fun `M3U provider capability still creates and updates M3U providers`() = runTest {
        val plugin = plugin(
            "com.example.m3u",
            listOf(StreamVaultPluginContract.CAPABILITY_PROVIDER_M3U)
        )
        stubMessenger(
            providerResponse = Bundle().apply {
                putBoolean(StreamVaultPluginContract.KEY_SUCCESS, true)
                putString(StreamVaultPluginContract.KEY_URL, "http://127.0.0.1:8080/playlist.m3u")
                putString(StreamVaultPluginContract.KEY_PROVIDER_NAME, "M3U Companion")
            }
        )
        wheneverBlocking { providerRepository.setupProvider(any(), anyOrNull(), anyOrNull()) }
            .thenReturn(Result.success(provider(7L, "M3U Companion", ProviderType.M3U)))

        val createResult = manager.setPluginEnabled(plugin, true)

        assertThat(createResult.success).isTrue()
        val createRequest = capturedSetupRequest()
        assertThat(createRequest.name).isEqualTo("M3U Companion")
        assertThat(createRequest.existingProviderId).isNull()
        val createdConfig = createRequest.configuration as M3uConfig
        assertThat(createdConfig.playlistUrl).isEqualTo("http://127.0.0.1:8080/playlist.m3u")
        assertThat(ownershipDao.get(plugin.packageName, plugin.serviceClassName, plugin.manifest.id)?.providerId)
            .isEqualTo(7L)

        val existing = provider(7L, "M3U Companion", ProviderType.M3U).copy(
            serverUrl = "http://127.0.0.1:8080/playlist.m3u",
            m3uUrl = "http://127.0.0.1:8080/playlist.m3u"
        )
        val updatePlugin = plugin.copy(packageName = "com.example.m3u-update", serviceClassName = "m3u-update.Service")
        val updateOwnership = ownership(updatePlugin, 8L)
        ownershipDao.upsert(updateOwnership)
        wheneverBlocking { providerRepository.getProvider(8L) }.thenReturn(existing.copy(id = 8L))
        wheneverBlocking { providerRepository.updateProvider(any()) }.thenReturn(Result.success(Unit))
        wheneverBlocking { providerRepository.refreshProviderData(any(), any(), anyOrNull(), anyOrNull()) }
            .thenReturn(Result.success(Unit))
        stubMessenger(
            providerResponse = Bundle().apply {
                putBoolean(StreamVaultPluginContract.KEY_SUCCESS, true)
                putString(StreamVaultPluginContract.KEY_URL, "http://127.0.0.1:8080/new.m3u")
                putString(StreamVaultPluginContract.KEY_PROVIDER_NAME, "M3U Updated")
            }
        )

        val updateResult = manager.setPluginEnabled(updatePlugin, true)

        assertThat(updateResult.success).isTrue()
        val updatedProvider = argumentCaptor<Provider>()
        verifyBlocking(providerRepository) { updateProvider(updatedProvider.capture()) }
        assertThat(updatedProvider.firstValue.id).isEqualTo(8L)
        assertThat(updatedProvider.firstValue.m3uUrl).isEqualTo("http://127.0.0.1:8080/new.m3u")
        verifyBlocking(providerRepository) {
            refreshProviderData(eq(8L), eq(true), eq(ProviderEpgSyncMode.BACKGROUND), anyOrNull())
        }
    }

    @Test
    fun `plugin advertising both provider capabilities prefers Xtream`() = runTest {
        val plugin = plugin(
            "com.example.both",
            listOf(
                StreamVaultPluginContract.CAPABILITY_PROVIDER_M3U,
                StreamVaultPluginContract.CAPABILITY_PROVIDER_XTREAM
            )
        )
        stubMessenger(
            providerResponse = providerResponse(
                serverUrl = "http://127.0.0.1:8080",
                username = "alice",
                password = "secret",
                providerName = "Both Companion"
            ).apply {
                putString(
                    StreamVaultPluginContract.KEY_URL,
                    "http://127.0.0.1:8080/playlist.m3u"
                )
            }
        )
        wheneverBlocking { providerRepository.setupProvider(any(), anyOrNull(), anyOrNull()) }
            .thenReturn(Result.success(provider(9L, "Both Companion", ProviderType.XTREAM_CODES)))

        val result = manager.setPluginEnabled(plugin, true)

        assertThat(result.success).isTrue()
        val request = capturedSetupRequest()
        val configuration = request.configuration as XtreamConfig
        assertThat(configuration.serverUrl).isEqualTo("http://127.0.0.1:8080")
        assertThat(configuration.username).isEqualTo("alice")
        assertThat(configuration.password).isEqualTo("secret")
        verifyBlocking(providerRepository, never()) { updateProvider(any()) }
    }

    @Test
    fun `provider capability preference is deterministic`() {
        val both = StreamVaultPluginManifest(
            id = "both",
            name = "Both",
            capabilities = listOf(
                StreamVaultPluginContract.CAPABILITY_PROVIDER_M3U,
                StreamVaultPluginContract.CAPABILITY_PROVIDER_XTREAM
            )
        )
        val m3u = both.copy(
            capabilities = listOf(StreamVaultPluginContract.CAPABILITY_PROVIDER_M3U)
        )
        val none = both.copy(capabilities = emptyList())

        assertThat(both.preferredProviderKind()).isEqualTo(PluginProviderKind.XTREAM)
        assertThat(m3u.preferredProviderKind()).isEqualTo(PluginProviderKind.M3U)
        assertThat(none.preferredProviderKind()).isNull()
    }

    private suspend fun capturedSetupRequest(): ProviderSetupRequest.Configured {
        val request = argumentCaptor<ProviderSetupRequest>()
        verifyBlocking(providerRepository) { setupProvider(request.capture(), anyOrNull(), anyOrNull()) }
        return request.firstValue as ProviderSetupRequest.Configured
    }

    private suspend fun stubMessenger(providerResponse: Bundle? = null) {
        wheneverBlocking { messenger.send(any(), any(), any(), any(), any()) }.thenAnswer { invocation ->
            when (invocation.getArgument<Int>(2)) {
                StreamVaultPluginContract.MSG_SET_ENABLED -> Bundle().apply {
                    putBoolean(StreamVaultPluginContract.KEY_SUCCESS, true)
                    putString(StreamVaultPluginContract.KEY_MESSAGE, "Enabled")
                }
                StreamVaultPluginContract.MSG_GET_PROVIDER_URL -> providerResponse ?: Bundle().apply {
                    putBoolean(StreamVaultPluginContract.KEY_SUCCESS, false)
                    putString(StreamVaultPluginContract.KEY_MESSAGE, "No provider")
                }
                else -> Bundle().apply { putBoolean(StreamVaultPluginContract.KEY_SUCCESS, false) }
            }
        }
    }

    private fun providerResponse(
        serverUrl: String,
        username: String,
        password: String,
        providerName: String
    ) = Bundle().apply {
        putBoolean(StreamVaultPluginContract.KEY_SUCCESS, true)
        putString(StreamVaultPluginContract.KEY_SERVER_URL, serverUrl)
        putString(StreamVaultPluginContract.KEY_USERNAME, username)
        putString(StreamVaultPluginContract.KEY_PASSWORD, password)
        putString(StreamVaultPluginContract.KEY_PROVIDER_NAME, providerName)
    }

    private fun plugin(
        packageName: String,
        capabilities: List<String>,
        providerName: String? = null
    ) = InstalledStreamVaultPlugin(
        packageName = packageName,
        serviceClassName = "$packageName.PluginService",
        appLabel = "Example plugin",
        manifest = StreamVaultPluginManifest(
            id = "$packageName-id",
            name = "Example plugin",
            capabilities = capabilities,
            providerName = providerName
        ),
        enabled = false
    )

    private fun ownership(plugin: InstalledStreamVaultPlugin, providerId: Long) =
        PluginProviderOwnershipEntity(
            packageName = plugin.packageName,
            serviceClassName = plugin.serviceClassName,
            manifestId = plugin.manifest.id,
            providerId = providerId,
            createdAt = 1L
        )

    private fun provider(id: Long, name: String, type: ProviderType) = Provider(
        id = id,
        name = name,
        type = type,
        serverUrl = "",
        isActive = true
    )

    private class FakeOwnershipDao : PluginProviderOwnershipDao {
        private val ownerships = mutableListOf<PluginProviderOwnershipEntity>()

        override suspend fun get(
            packageName: String,
            serviceClassName: String,
            manifestId: String
        ): PluginProviderOwnershipEntity? = ownerships.firstOrNull {
            it.packageName == packageName &&
                it.serviceClassName == serviceClassName &&
                it.manifestId == manifestId
        }

        override suspend fun getAll(): List<PluginProviderOwnershipEntity> = ownerships.toList()

        override suspend fun getByComponent(
            packageName: String,
            serviceClassName: String
        ): List<PluginProviderOwnershipEntity> = ownerships.filter {
            it.packageName == packageName && it.serviceClassName == serviceClassName
        }

        override suspend fun upsert(ownership: PluginProviderOwnershipEntity) {
            ownerships.removeAll {
                it.packageName == ownership.packageName &&
                    it.serviceClassName == ownership.serviceClassName &&
                    it.manifestId == ownership.manifestId
            }
            ownerships += ownership
        }

        override suspend fun delete(
            packageName: String,
            serviceClassName: String,
            manifestId: String
        ) {
            ownerships.removeAll {
                it.packageName == packageName &&
                    it.serviceClassName == serviceClassName &&
                    it.manifestId == manifestId
            }
        }
    }
}
