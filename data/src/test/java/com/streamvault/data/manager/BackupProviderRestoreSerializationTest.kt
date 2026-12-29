package com.streamvault.data.manager

import android.content.ContentResolver
import android.content.Context
import com.google.common.truth.Truth.assertThat
import com.google.gson.Gson
import com.streamvault.data.local.DatabaseTransactionRunner
import com.streamvault.data.local.dao.ProviderDao
import com.streamvault.data.local.dao.ProviderSnapshotDao
import com.streamvault.data.local.entity.ProviderEntity
import com.streamvault.data.preferences.PreferencesRepository
import com.streamvault.data.provider.ProviderConfigurationCodec
import com.streamvault.data.provider.toProviderSnapshot
import com.streamvault.data.security.CredentialCrypto
import com.streamvault.domain.manager.BackupData
import com.streamvault.domain.manager.BackupImportPlan
import com.streamvault.domain.model.LegacyProvider as Provider
import com.streamvault.domain.model.ProviderType
import com.streamvault.domain.model.RecordingStorageState
import com.streamvault.domain.model.Result
import com.streamvault.domain.manager.RecordingManager
import com.streamvault.domain.repository.ProviderSnapshotRepository
import java.io.ByteArrayInputStream
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever

/** SET-05: restoring the same provider twice (one backup or two racing restores) must not duplicate it. */
class BackupProviderRestoreSerializationTest {
    private val gson = Gson()
    private val rows = mutableListOf<Provider>()
    private val nextId = AtomicLong(1L)
    private val insertCount = AtomicLong(0L)

    private val provider = Provider(
        id = 50L,
        name = "Family IPTV",
        type = ProviderType.XTREAM_CODES,
        serverUrl = "http://iptv.example.test:8080",
        username = "family",
        password = "secret"
    )

    private val plan = BackupImportPlan(
        importPreferences = false,
        importProviders = true,
        importSavedLibrary = false,
        importPlaybackHistory = false,
        importMultiViewPresets = false,
        importRecordingSchedules = false
    )

    @Test
    fun `backup listing the same provider twice restores one provider row`() = runBlocking<Unit> {
        val manager = manager(
            BackupData(providers = listOf(provider, provider.copy(id = 51L, name = "Family IPTV copy")))
        )

        val result = manager.importConfig("content://dup-provider", plan)

        assertThat(result).isInstanceOf(Result.Success::class.java)
        assertThat(synchronized(rows) { rows.size }).isEqualTo(1)
        assertThat(insertCount.get()).isEqualTo(1L)
    }

    @Test
    fun `two concurrent restores of the same backup produce one provider row`() = runBlocking<Unit> {
        val manager = manager(BackupData(providers = listOf(provider)))

        val results = listOf(
            async(Dispatchers.Default) { manager.importConfig("content://race-provider", plan) },
            async(Dispatchers.Default) { manager.importConfig("content://race-provider", plan) }
        ).awaitAll()

        results.forEach { assertThat(it).isInstanceOf(Result.Success::class.java) }
        assertThat(synchronized(rows) { rows.size }).isEqualTo(1)
        assertThat(insertCount.get()).isEqualTo(1L)
    }

    private fun manager(backup: BackupData): BackupManagerImpl {
        val payload = gson.toJson(backup).toByteArray()
        val context: Context = mock()
        val resolver: ContentResolver = mock()
        whenever(context.contentResolver).thenReturn(resolver)
        whenever(resolver.openInputStream(anyOrNull())).thenAnswer { ByteArrayInputStream(payload) }

        val credentialCrypto: CredentialCrypto = mock()
        whenever(credentialCrypto.encryptIfNeeded(any())).thenAnswer { it.arguments.first() as String }
        whenever(credentialCrypto.decryptIfNeeded(any())).thenAnswer { it.arguments.first() as String }

        val providerDao: ProviderDao = mock()
        runBlocking {
            whenever(providerDao.getAllSync()).thenAnswer {
                synchronized(rows) { rows.map { ProviderEntity(id = it.id, name = it.name, type = it.type) } }
            }
            whenever(providerDao.insert(any())).thenAnswer { invocation ->
                val entity = invocation.arguments.first() as ProviderEntity
                // Widen the race window so an unserialized second restore would also see no rows.
                Thread.sleep(50)
                val id = nextId.getAndIncrement()
                insertCount.incrementAndGet()
                synchronized(rows) {
                    rows += provider.copy(id = id, name = entity.name)
                }
                id
            }
        }
        val snapshotDao: ProviderSnapshotDao = mock()
        runBlocking {
            whenever(snapshotDao.getConfig(any())).thenReturn(null)
            whenever(snapshotDao.commitConfiguration(any())).thenReturn(true)
        }
        val recordingManager: RecordingManager = mock()
        whenever(recordingManager.observeRecordingItems()).thenReturn(flowOf(emptyList()))
        whenever(recordingManager.observeStorageState()).thenReturn(flowOf(RecordingStorageState()))
        val preferences: PreferencesRepository = mock()
        whenever(preferences.defaultCategoryId).thenReturn(flowOf(null))
        whenever(preferences.hideStremioAddons).thenReturn(flowOf(false))
        whenever(preferences.tvHomeRecommendations).thenReturn(flowOf(false))

        return BackupManagerImpl(
            context = context,
            preferencesRepository = preferences,
            credentialCrypto = credentialCrypto,
            providerDao = providerDao,
            favoriteDao = mock(),
            virtualGroupDao = mock(),
            playbackHistoryDao = mock(),
            movieDao = mock(),
            episodeDao = mock(),
            categoryRepository = mock(),
            recordingScheduleDao = mock(),
            recordingManager = recordingManager,
            transactionRunner = object : DatabaseTransactionRunner {
                override suspend fun <T> inTransaction(block: suspend () -> T): T = block()
            },
            gson = gson,
            providerSnapshotRepository = object : ProviderSnapshotRepository {
                override suspend fun getSnapshot(providerId: Long) =
                    synchronized(rows) { rows.firstOrNull { it.id == providerId } }?.toProviderSnapshot()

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
            providerSnapshotDao = snapshotDao,
            providerConfigurationCodec = ProviderConfigurationCodec(gson, credentialCrypto),
            channelDao = mock(),
            seriesDao = mock()
        )
    }
}
