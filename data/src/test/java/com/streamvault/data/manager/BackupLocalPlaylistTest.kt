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
import com.streamvault.data.provider.toProviderSnapshot
import com.streamvault.data.security.CredentialCrypto
import com.streamvault.domain.manager.BackupData
import com.streamvault.domain.manager.BackupExportPlan
import com.streamvault.domain.manager.BackupImportPlan
import com.streamvault.domain.manager.ProviderBackupSnapshot
import com.streamvault.domain.manager.RecordingManager
import com.streamvault.domain.model.LegacyProvider as Provider
import com.streamvault.domain.model.M3uConfig
import com.streamvault.domain.model.Provider as StableProvider
import com.streamvault.domain.model.ProviderType
import com.streamvault.domain.model.RecordingStorageState
import com.streamvault.domain.model.Result
import com.streamvault.domain.repository.ProviderSnapshotRepository
import java.io.ByteArrayInputStream
import java.io.File
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.argumentCaptor
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever

/** Local playlist files (managed playlists, imported M3U files) travel inside the backup. */
class BackupLocalPlaylistTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val gson = Gson()
    private lateinit var filesDir: File
    private lateinit var playlistsDir: File

    private val providersOnlyExport = BackupExportPlan(
        exportPreferences = false,
        exportProviders = true,
        exportSavedLibrary = false,
        exportPlaybackHistory = false,
        exportMultiViewPresets = false,
        exportRecordingSchedules = false,
        exportStremioAddons = false
    )

    private val providersOnlyImport = BackupImportPlan(
        importPreferences = false,
        importProviders = true,
        importSavedLibrary = false,
        importPlaybackHistory = false,
        importMultiViewPresets = false,
        importRecordingSchedules = false
    )

    @Before
    fun setUp() {
        filesDir = temp.newFolder("files")
        playlistsDir = File(filesDir, "user_playlists").also { it.mkdirs() }
    }

    // ---- export ----

    @Test
    fun `export embeds the content of a managed playlist file and an imported m3u file`() = runBlocking<Unit> {
        // Longer than one chunk so chunking is exercised.
        val managedText = "#EXTM3U\n" + (1..120).joinToString("\n") { "#EXTINF:-1,Ch $it\nhttp://h.test/s$it?a=1&b=2" } + "\n"
        val importedText = "#EXTM3U\n#EXTINF:-1,One\nhttp://h.test/one\n"
        File(playlistsDir, "abc.m3u").writeText(managedText)
        File(filesDir, "m3u_1700000000000.m3u").writeText(importedText)
        val managed = m3uProvider(1L, "Mine", fileUrl(File(playlistsDir, "abc.m3u")))
        val imported = m3uProvider(2L, "Imported", fileUrl(File(filesDir, "m3u_1700000000000.m3u")))
        val remote = m3uProvider(3L, "Remote", "https://example.test/list.m3u")
        val out = File(temp.root, "export.json")

        val result = manager(storedProviders = listOf(managed, imported, remote))
            .exportConfig(out.toURI().toString(), providersOnlyExport)

        assertThat(result).isInstanceOf(Result.Success::class.java)
        val exported = gson.fromJson(out.readText(), BackupData::class.java)
        val byName = exported.providerSnapshots.orEmpty().associateBy { it.provider.name }
        val managedChunks = byName.getValue("Mine").localPlaylistContent!!
        assertThat(managedChunks.joinToString("")).isEqualTo(managedText)
        assertThat(managedChunks.size).isGreaterThan(1)
        assertThat(managedChunks.all { it.length <= LocalPlaylistBackup.CHUNK_CHARS }).isTrue()
        assertThat(byName.getValue("Imported").localPlaylistContent!!.joinToString("")).isEqualTo(importedText)
        assertThat(byName.getValue("Remote").localPlaylistContent).isNull()
    }

    @Test
    fun `export skips a local playlist that exceeds the size cap and a missing file`() = runBlocking<Unit> {
        File(playlistsDir, "big.m3u").writeText("#EXTM3U\n" + "x".repeat(LocalPlaylistBackup.MAX_FILE_BYTES))
        val big = m3uProvider(1L, "Big", fileUrl(File(playlistsDir, "big.m3u")))
        val missing = m3uProvider(2L, "Missing", fileUrl(File(playlistsDir, "gone.m3u")))
        val out = File(temp.root, "export-cap.json")

        val result = manager(storedProviders = listOf(big, missing))
            .exportConfig(out.toURI().toString(), providersOnlyExport)

        assertThat(result).isInstanceOf(Result.Success::class.java)
        val exported = gson.fromJson(out.readText(), BackupData::class.java)
        assertThat(exported.providerSnapshots.orEmpty()).hasSize(2)
        assertThat(exported.providerSnapshots.orEmpty().all { it.localPlaylistContent == null }).isTrue()
    }

    // ---- import ----

    @Test
    fun `import writes a file in this device's folder and rewrites the playlist url`() = runBlocking<Unit> {
        val text = "#EXTM3U\n#EXTINF:-1,One\nhttp://h.test/one\n"
        // The backup path is from another device and must not be followed.
        val backup = backupWith(
            url = "file:///data/user/0/other.app/../../evil/files/user_playlists/abc.m3u",
            content = LocalPlaylistBackup.chunk(text)
        )
        val harness = harness(backup)

        val result = harness.manager.importConfig("content://local-playlist", providersOnlyImport)

        assertThat(result).isInstanceOf(Result.Success::class.java)
        assertThat((result as Result.Success).data.failedSections).isEmpty()
        assertThat(File(playlistsDir, "abc.m3u").readText()).isEqualTo(text)
        // Nothing else was written, and nothing outside the app's own folders.
        assertThat(playlistsDir.listFiles().orEmpty().map { it.name }).containsExactly("abc.m3u")
        assertThat(temp.root.listFiles().orEmpty().map { it.name }).containsExactly("files")
        val restoredJson = harness.committedConfigs().single().encryptedConfigJson
        assertThat(restoredJson).contains("user_playlists/abc.m3u")
        assertThat(restoredJson).doesNotContain("evil")
        assertThat(restoredJson).doesNotContain("other.app")
    }

    @Test
    fun `import writes an imported m3u file next to the other imported files`() = runBlocking<Unit> {
        val text = "#EXTM3U\n#EXTINF:-1,One\nhttp://h.test/one\n"
        val backup = backupWith(
            url = "file:///old/device/files/m3u_1700000000000.m3u8",
            content = LocalPlaylistBackup.chunk(text)
        )
        val harness = harness(backup)

        val result = harness.manager.importConfig("content://imported-m3u", providersOnlyImport)

        assertThat((result as Result.Success).data.failedSections).isEmpty()
        assertThat(File(filesDir, "m3u_1700000000000.m3u8").readText()).isEqualTo(text)
        assertThat(harness.committedConfigs().single().encryptedConfigJson).doesNotContain("old/device")
    }

    @Test
    fun `old backup without embedded content restores the provider unchanged`() = runBlocking<Unit> {
        val url = "file:///data/user/0/other.app/files/user_playlists/abc.m3u"
        val harness = harness(backupWith(url = url, content = null))

        val result = harness.manager.importConfig("content://old-backup", providersOnlyImport)

        assertThat((result as Result.Success).data.failedSections).isEmpty()
        assertThat(playlistsDir.listFiles().orEmpty()).isEmpty()
        assertThat(harness.committedConfigs().single().encryptedConfigJson).contains(url)
    }

    @Test
    fun `oversized embedded content is rejected and the provider is not restored`() = runBlocking<Unit> {
        val oversized = LocalPlaylistBackup.chunk("#EXTM3U\n" + "x".repeat(LocalPlaylistBackup.MAX_FILE_BYTES + 1))
        val harness = harness(backupWith("file:///x/files/user_playlists/abc.m3u", oversized))

        val result = harness.manager.importConfig("content://oversized", providersOnlyImport)

        assertRejected(result, harness)
    }

    @Test
    fun `embedded content with NUL bytes is rejected and the provider is not restored`() = runBlocking<Unit> {
        val harness = harness(backupWith("file:///x/files/user_playlists/abc.m3u", listOf("#EXTM3U\n\u0000binary")))

        val result = harness.manager.importConfig("content://nul", providersOnlyImport)

        assertRejected(result, harness)
    }

    @Test
    fun `embedded content for a remote url is rejected and nothing is written`() = runBlocking<Unit> {
        val harness = harness(backupWith("https://example.test/list.m3u", listOf("#EXTM3U\n")))

        val result = harness.manager.importConfig("content://remote-with-content", providersOnlyImport)

        assertRejected(result, harness)
    }

    // ---- file naming and identity ----

    @Test
    fun `classify accepts only plain playlist file names`() {
        assertThat(LocalPlaylistBackup.classify("file:///data/files/user_playlists/3f2a.m3u"))
            .isEqualTo(LocalPlaylistRef(LocalPlaylistKind.MANAGED, "3f2a.m3u"))
        assertThat(LocalPlaylistBackup.classify("file:///data/files/m3u_1700000000000.m3u"))
            .isEqualTo(LocalPlaylistRef(LocalPlaylistKind.IMPORTED, "m3u_1700000000000.m3u"))
        assertThat(LocalPlaylistBackup.classify("file:///data/files/user_playlists/..%2Fa.m3u")).isNull()
        assertThat(LocalPlaylistBackup.classify("file:///data/files/user_playlists/a.m3u.tmp")).isNull()
        assertThat(LocalPlaylistBackup.classify("file:///data/files/other/a.m3u")).isNull()
        assertThat(LocalPlaylistBackup.classify("file:///data/files/user_playlists/../a.m3u")).isNull()
        assertThat(LocalPlaylistBackup.classify("https://h.test/user_playlists/a.m3u")).isNull()
        assertThat(LocalPlaylistBackup.classify(null)).isNull()
    }

    @Test
    fun `identity of a local playlist does not depend on the app folder`() {
        assertThat(normalizeProviderIdentityUrl("file:///data/user/0/app/files/user_playlists/abc.m3u"))
            .isEqualTo(normalizeProviderIdentityUrl("file:///data/user/10/app/files/user_playlists/ABC.m3u"))
        assertThat(normalizeProviderIdentityUrl("file:///data/user/0/app/files/user_playlists/abc.m3u"))
            .isNotEqualTo(normalizeProviderIdentityUrl("file:///data/user/0/app/files/user_playlists/abd.m3u"))
    }

    @Test
    fun `chunks rejoin to the original text and never split a surrogate pair`() {
        val text = "a".repeat(LocalPlaylistBackup.CHUNK_CHARS - 1) + "😀" + "tail"

        val chunks = LocalPlaylistBackup.chunk(text)

        assertThat(chunks.joinToString("")).isEqualTo(text)
        assertThat(chunks.none { it.isNotEmpty() && Character.isHighSurrogate(it.last()) }).isTrue()
        assertThat(LocalPlaylistBackup.assemble(chunks)).isEqualTo(text)
    }

    // ---- helpers ----

    private fun assertRejected(result: Result<com.streamvault.domain.manager.BackupImportResult>, harness: Harness) {
        assertThat(result).isInstanceOf(Result.Success::class.java)
        val imported = (result as Result.Success).data
        assertThat(imported.failedSections).isNotEmpty()
        runBlocking { verify(harness.providerDao, never()).insert(any()) }
        assertThat(harness.committedConfigs()).isEmpty()
        assertThat(playlistsDir.listFiles().orEmpty()).isEmpty()
        assertThat(filesDir.listFiles().orEmpty().filter { it.isFile }).isEmpty()
    }

    private fun fileUrl(file: File) = "file://" + file.absolutePath.replace('\\', '/').let {
        if (it.startsWith("/")) it else "/$it"
    }

    private fun m3uProvider(id: Long, name: String, url: String) = Provider(
        id = id,
        name = name,
        type = ProviderType.M3U,
        serverUrl = url,
        m3uUrl = url
    )

    private fun backupWith(url: String, content: List<String>?) = BackupData(
        version = 19,
        providerSnapshots = listOf(
            ProviderBackupSnapshot(
                provider = StableProvider(id = 7L, name = "Mine", type = ProviderType.M3U),
                m3uConfig = M3uConfig(playlistUrl = url),
                localPlaylistContent = content
            )
        )
    )

    private class Harness(
        val manager: BackupManagerImpl,
        val providerDao: ProviderDao,
        private val snapshotDao: ProviderSnapshotDao
    ) {
        fun committedConfigs(): List<ProviderConfigEntity> = runBlocking {
            val captor = argumentCaptor<ProviderConfigEntity>()
            verify(snapshotDao, org.mockito.kotlin.atLeast(0)).commitConfiguration(captor.capture())
            captor.allValues
        }
    }

    private fun harness(backup: BackupData): Harness {
        val dao: ProviderDao = mock()
        val snapshotDao: ProviderSnapshotDao = mock()
        val manager = manager(
            payload = gson.toJson(backup).toByteArray(),
            providerDao = dao,
            snapshotDao = snapshotDao
        )
        return Harness(manager, dao, snapshotDao)
    }

    private fun manager(
        payload: ByteArray? = null,
        storedProviders: List<Provider> = emptyList(),
        providerDao: ProviderDao = mock(),
        snapshotDao: ProviderSnapshotDao = mock()
    ): BackupManagerImpl {
        val context: Context = mock()
        val resolver: ContentResolver = mock()
        whenever(context.contentResolver).thenReturn(resolver)
        whenever(context.filesDir).thenReturn(filesDir)
        if (payload != null) {
            whenever(resolver.openInputStream(anyOrNull())).thenAnswer { ByteArrayInputStream(payload) }
        }
        val credentialCrypto: CredentialCrypto = mock()
        whenever(credentialCrypto.encryptIfNeeded(any())).thenAnswer { it.arguments.first() as String }
        whenever(credentialCrypto.decryptIfNeeded(any())).thenAnswer { it.arguments.first() as String }
        runBlocking {
            whenever(providerDao.getAllSync()).thenReturn(emptyList())
            whenever(providerDao.getAll()).thenReturn(
                flowOf(storedProviders.map { ProviderEntity(id = it.id, name = it.name, type = it.type) })
            )
            whenever(providerDao.insert(any())).thenReturn(1L)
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
                    storedProviders.firstOrNull { it.id == providerId }?.toProviderSnapshot()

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
