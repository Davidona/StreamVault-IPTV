package com.streamvault.data.manager

import android.content.ContentResolver
import android.content.Context
import com.google.common.truth.Truth.assertThat
import com.google.gson.Gson
import com.streamvault.data.local.DatabaseTransactionRunner
import com.streamvault.data.local.dao.ProviderDao
import com.streamvault.data.local.dao.ProviderSnapshotDao
import com.streamvault.data.local.entity.ProviderConfigEntity
import com.streamvault.data.local.entity.ProviderEntity
import com.streamvault.data.preferences.PreferencesRepository
import com.streamvault.data.provider.ProviderConfigurationCodec
import com.streamvault.data.security.CredentialCrypto
import com.streamvault.domain.manager.BackupImportPlan
import com.streamvault.domain.manager.RecordingManager
import com.streamvault.domain.model.GuideSourcePolicy
import com.streamvault.domain.model.ProviderEpgSyncMode
import com.streamvault.domain.model.RecordingStorageState
import com.streamvault.domain.model.Result
import com.streamvault.domain.repository.ProviderSnapshotRepository
import java.io.ByteArrayInputStream
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever

/** A backup written before SKIP was retired restores with the guide settings from decision D4. */
class BackupLegacyEpgSkipImportTest {
    private val gson = Gson()
    private val committed = mutableListOf<ProviderConfigEntity>()
    private val nextId = AtomicLong(1L)
    private val crypto: CredentialCrypto = mock()
    private val codec: ProviderConfigurationCodec

    init {
        whenever(crypto.encryptIfNeeded(any())).thenAnswer { it.arguments.first() as String }
        whenever(crypto.decryptIfNeeded(any())).thenAnswer { it.arguments.first() as String }
        codec = ProviderConfigurationCodec(gson, crypto)
    }

    private val plan = BackupImportPlan(
        importPreferences = false,
        importProviders = true,
        importSavedLibrary = false,
        importPlaybackHistory = false,
        importMultiViewPresets = false,
        importRecordingSchedules = false
    )

    private fun snapshot(id: Int, name: String, url: String, mode: String, policy: String) =
        """{"provider":{"id":$id,"name":"$name","type":"XTREAM_CODES","isActive":true,"status":"ACTIVE","lastSyncedAt":0,"createdAt":1},""" +
            """"accountRuntime":{"maxConnections":1,"allowedOutputFormats":[],"catalogLayout":"SPLIT"},""" +
            """"xtreamConfig":{"serverUrl":"$url","username":"u$id","password":"pw","httpUserAgent":"","httpHeaders":"","epgSyncMode":"$mode","guideSourcePolicy":"$policy",""" +
            """"channelLogoSourcePolicy":"SUPPLIER_PREFERRED","liveSyncMode":"AUTO","schemaVersion":1}}"""

    @Test
    fun `a v1_2_x backup with SKIP restores as decision D4 for every policy`() = runBlocking<Unit> {
        // No checksum: backups without one skip verification, so the fixture can be edited freely.
        val payload = """{"version":19,"providerSnapshots":[""" + listOf(
            snapshot(1, "Auto", "http://a.test", "SKIP", "AUTO"),
            snapshot(2, "Provider only", "http://b.test", "SKIP", "PROVIDER_ONLY"),
            snapshot(3, "External only", "http://c.test", "SKIP", "EXTERNAL_ONLY"),
            snapshot(4, "Disabled", "http://d.test", "SKIP", "DISABLED"),
            snapshot(5, "Background", "http://e.test", "BACKGROUND", "PROVIDER_ONLY")
        ).joinToString(",") + """]}"""

        val result = manager(payload).importConfig("content://skip-backup", plan)

        assertThat(result).isInstanceOf(Result.Success::class.java)
        val byUrl = committed.associateBy { (codec.decode(it.type, it.encryptedConfigJson) as com.streamvault.domain.model.XtreamConfig).serverUrl }
        fun check(url: String, policy: GuideSourcePolicy, mode: ProviderEpgSyncMode) {
            val entity = byUrl.getValue(url)
            val config = codec.decode(entity.type, entity.encryptedConfigJson) as com.streamvault.domain.model.XtreamConfig
            assertThat(entity.guideSourcePolicy).isEqualTo(policy)
            assertThat(config.guideSourcePolicy).isEqualTo(policy)
            assertThat(config.epgSyncMode).isEqualTo(mode)
            assertThat(entity.encryptedConfigJson).doesNotContain("SKIP")
        }
        check("http://a.test", GuideSourcePolicy.EXTERNAL_ONLY, ProviderEpgSyncMode.BACKGROUND)
        check("http://b.test", GuideSourcePolicy.DISABLED, ProviderEpgSyncMode.BACKGROUND)
        check("http://c.test", GuideSourcePolicy.EXTERNAL_ONLY, ProviderEpgSyncMode.BACKGROUND)
        check("http://d.test", GuideSourcePolicy.DISABLED, ProviderEpgSyncMode.BACKGROUND)
        // A provider that never used SKIP is not changed.
        check("http://e.test", GuideSourcePolicy.PROVIDER_ONLY, ProviderEpgSyncMode.BACKGROUND)
    }

    private fun m3uSnapshot(id: Int, name: String, url: String, mode: String, policy: String) =
        """{"provider":{"id":$id,"name":"$name","type":"M3U","isActive":true,"status":"ACTIVE","lastSyncedAt":0,"createdAt":1},""" +
            """"accountRuntime":{"maxConnections":1,"allowedOutputFormats":[],"catalogLayout":"SPLIT"},""" +
            """"m3uConfig":{"playlistUrl":"$url","epgUrl":"","httpUserAgent":"","httpHeaders":"","epgSyncMode":"$mode","guideSourcePolicy":"$policy",""" +
            """"channelLogoSourcePolicy":"SUPPLIER_PREFERRED","schemaVersion":1}}"""

    @Test
    fun `an M3U backup entry with SKIP restores exactly as stored`() = runBlocking<Unit> {
        val payload = """{"version":19,"providerSnapshots":[""" + listOf(
            m3uSnapshot(1, "Auto", "http://a.test/l.m3u", "SKIP", "AUTO"),
            m3uSnapshot(2, "Provider only", "http://b.test/l.m3u", "SKIP", "PROVIDER_ONLY"),
            m3uSnapshot(3, "Disabled", "http://c.test/l.m3u", "SKIP", "DISABLED")
        ).joinToString(",") + """]}"""

        val result = manager(payload).importConfig("content://skip-backup-m3u", plan)

        assertThat(result).isInstanceOf(Result.Success::class.java)
        val byUrl = committed.associateBy { (codec.decode(it.type, it.encryptedConfigJson) as com.streamvault.domain.model.M3uConfig).playlistUrl }
        mapOf(
            "http://a.test/l.m3u" to GuideSourcePolicy.AUTO,
            "http://b.test/l.m3u" to GuideSourcePolicy.PROVIDER_ONLY,
            "http://c.test/l.m3u" to GuideSourcePolicy.DISABLED
        ).forEach { (url, policy) ->
            val entity = byUrl.getValue(url)
            val config = codec.decode(entity.type, entity.encryptedConfigJson) as com.streamvault.domain.model.M3uConfig
            assertThat(config.epgSyncMode).isEqualTo(ProviderEpgSyncMode.SKIP)
            assertThat(config.guideSourcePolicy).isEqualTo(policy)
            assertThat(entity.guideSourcePolicy).isEqualTo(policy)
        }
    }

    private fun manager(payload: String): BackupManagerImpl {
        val bytes = payload.toByteArray()
        val context: Context = mock()
        val resolver: ContentResolver = mock()
        whenever(context.contentResolver).thenReturn(resolver)
        whenever(resolver.openInputStream(anyOrNull())).thenAnswer { ByteArrayInputStream(bytes) }

        val providerDao: ProviderDao = mock()
        runBlocking {
            whenever(providerDao.getAllSync()).thenReturn(emptyList<ProviderEntity>())
            whenever(providerDao.insert(any())).thenAnswer { nextId.getAndIncrement() }
        }
        val snapshotDao: ProviderSnapshotDao = mock()
        runBlocking {
            whenever(snapshotDao.getConfig(any())).thenReturn(null)
            whenever(snapshotDao.commitConfiguration(any())).thenAnswer {
                synchronized(committed) { committed += it.arguments.first() as ProviderConfigEntity }
                true
            }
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
            credentialCrypto = crypto,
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
                override suspend fun getSnapshot(providerId: Long) = null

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
            providerConfigurationCodec = codec,
            channelDao = mock(),
            seriesDao = mock()
        )
    }
}
