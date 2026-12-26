package com.streamvault.data.repository

import com.google.common.truth.Truth.assertThat
import com.streamvault.data.playlist.ManagedPlaylistFileStore
import com.streamvault.domain.model.LegacyProvider
import com.streamvault.domain.model.M3uConfig
import com.streamvault.domain.model.ManagedPlaylist
import com.streamvault.domain.model.ManagedPlaylistEntry
import com.streamvault.domain.model.ManagedPlaylistException
import com.streamvault.domain.model.ManagedPlaylistIssue
import com.streamvault.domain.model.ProviderSavedWithSyncErrorException
import com.streamvault.domain.model.ProviderType
import com.streamvault.domain.model.Result
import com.streamvault.domain.repository.ProviderRepository
import com.streamvault.domain.repository.ProviderSetupRequest
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.argumentCaptor
import org.mockito.kotlin.doAnswer
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify

class ManagedPlaylistRepositoryImplTest {

    @get:Rule
    val temp = TemporaryFolder()

    private lateinit var directory: File
    private lateinit var fileStore: ManagedPlaylistFileStore
    private val providers = MutableStateFlow<List<LegacyProvider>>(emptyList())
    private var setupResult: (ProviderSetupRequest) -> Result<LegacyProvider> = { request ->
        val configured = request as ProviderSetupRequest.Configured
        val url = (configured.configuration as M3uConfig).playlistUrl
        val provider = managedProvider(id = 7L, name = configured.name, url = url)
        providers.value = providers.value + provider
        Result.Success(provider)
    }
    private var refreshResult: Result<Unit> = Result.Success(Unit)
    private lateinit var providerRepository: ProviderRepository
    private lateinit var repository: ManagedPlaylistRepositoryImpl

    @Before
    fun setUp() {
        directory = File(temp.root, "user_playlists")
        fileStore = ManagedPlaylistFileStore(directory)
        providerRepository = mock {
            on { getProviders() } doReturn providers
            onBlocking { getProvider(any()) } doAnswer { invocation ->
                providers.value.firstOrNull { it.id == invocation.getArgument<Long>(0) }
            }
            onBlocking { setupProvider(any(), anyOrNull(), anyOrNull()) } doAnswer { invocation ->
                setupResult(invocation.getArgument(0))
            }
            onBlocking { refreshProviderData(any(), any(), anyOrNull(), anyOrNull()) } doAnswer {
                refreshResult
            }
        }
        repository = ManagedPlaylistRepositoryImpl(providerRepository, fileStore)
    }

    @Test
    fun `createPlaylist writes the file and sets up an M3U provider pointing at it`() = runTest {
        val result = repository.createPlaylist(" My streams ", entry("https://a.example/live.m3u8"))

        assertThat(result).isEqualTo(Result.Success(7L))
        val captor = argumentCaptor<ProviderSetupRequest>()
        verify(providerRepository).setupProvider(captor.capture(), anyOrNull(), anyOrNull())
        val request = captor.firstValue as ProviderSetupRequest.Configured
        assertThat(request.name).isEqualTo("My streams")
        val url = (request.configuration as M3uConfig).playlistUrl
        val file = fileStore.fileFor(url)!!
        assertThat(file.parentFile!!.canonicalPath).isEqualTo(directory.canonicalPath)
        assertThat(fileStore.read(file).map { it.url }).containsExactly("https://a.example/live.m3u8")
        assertThat(repository.observePlaylists().first())
            .containsExactly(ManagedPlaylist(providerId = 7L, name = "My streams"))
    }

    @Test
    fun `createPlaylist deletes the file when provider setup fails`() = runTest {
        setupResult = { Result.Error("boom") }

        val result = repository.createPlaylist("Mine", entry("https://a.example/live.m3u8"))

        assertThat(issueOf(result)).isEqualTo(ManagedPlaylistIssue.STORAGE_FAILED)
        assertThat(directory.listFiles().orEmpty().toList()).isEmpty()
    }

    @Test
    fun `createPlaylist removes the saved provider when its first sync fails`() = runTest {
        setupResult = { request ->
            val configured = request as ProviderSetupRequest.Configured
            val url = (configured.configuration as M3uConfig).playlistUrl
            val provider = managedProvider(id = 7L, name = configured.name, url = url)
            Result.Error("sync failed", ProviderSavedWithSyncErrorException(provider, "sync failed"))
        }
        org.mockito.kotlin.whenever(providerRepository.deleteProvider(eq(7L), anyOrNull())).thenReturn(
            Result.Success(com.streamvault.domain.repository.ProviderDeleteOutcome(7L, 0, false))
        )

        val result = repository.createPlaylist("Mine", entry("https://a.example/live.m3u8"))

        assertThat(issueOf(result)).isEqualTo(ManagedPlaylistIssue.STORAGE_FAILED)
        verify(providerRepository).deleteProvider(eq(7L), anyOrNull())
        assertThat(directory.listFiles().orEmpty().toList()).isEmpty()
    }

    @Test
    fun `createPlaylist rejects a blank name and invalid urls before writing anything`() = runTest {
        assertThat(issueOf(repository.createPlaylist(" ", entry("https://a.example/x"))))
            .isEqualTo(ManagedPlaylistIssue.INVALID_INPUT)
        assertThat(issueOf(repository.createPlaylist("Mine", entry("file:///sdcard/x.ts"))))
            .isEqualTo(ManagedPlaylistIssue.INVALID_INPUT)
        verify(providerRepository, never()).setupProvider(any(), anyOrNull(), anyOrNull())
    }

    @Test
    fun `createPlaylist prunes files no provider references`() = runTest {
        directory.mkdirs()
        val orphan = File(directory, "orphan.m3u").apply { writeText("#EXTM3U\n") }

        repository.createPlaylist("Mine", entry("https://a.example/x"))

        assertThat(orphan.exists()).isFalse()
        assertThat(directory.listFiles().orEmpty().map { it.name }).hasSize(1)
    }

    @Test
    fun `addEntry appends, syncs, and refuses a duplicate url`() = runTest {
        val id = created("https://a.example/one.m3u8")

        assertThat(repository.addEntry(id, entry("https://a.example/two.m3u8", name = "Two")).isSuccess).isTrue()
        assertThat(issueOf(repository.addEntry(id, entry("HTTPS://A.example/two.m3u8"))))
            .isEqualTo(ManagedPlaylistIssue.DUPLICATE_URL)

        val entries = repository.getEntries(id).getOrNull()!!
        assertThat(entries.map { it.name }).containsExactly("a.example", "Two").inOrder()
        verify(providerRepository).refreshProviderData(eq(id), eq(true), anyOrNull(), anyOrNull())
    }

    @Test
    fun `a failed sync restores the previous file`() = runTest {
        val id = created("https://a.example/one.m3u8")
        refreshResult = Result.Error("offline")

        val result = repository.addEntry(id, entry("https://a.example/two.m3u8"))

        assertThat(issueOf(result)).isEqualTo(ManagedPlaylistIssue.STORAGE_FAILED)
        assertThat(repository.getEntries(id).getOrNull()!!.map { it.url })
            .containsExactly("https://a.example/one.m3u8")
    }

    @Test
    fun `removeEntry refuses to empty the playlist`() = runTest {
        val id = created("https://a.example/one.m3u8")

        assertThat(issueOf(repository.removeEntry(id, 0))).isEqualTo(ManagedPlaylistIssue.LAST_ENTRY)

        repository.addEntry(id, entry("https://a.example/two.m3u8"))
        assertThat(repository.removeEntry(id, 0).isSuccess).isTrue()
        assertThat(repository.getEntries(id).getOrNull()!!.map { it.url })
            .containsExactly("https://a.example/two.m3u8")
    }

    @Test
    fun `moveEntry and updateEntry reorder and edit in place`() = runTest {
        val id = created("https://a.example/one.m3u8")
        repository.addEntry(id, entry("https://a.example/two.m3u8"))
        repository.addEntry(id, entry("https://a.example/three.m3u8"))

        assertThat(repository.moveEntry(id, 2, 0).isSuccess).isTrue()
        assertThat(
            repository.updateEntry(id, 1, entry("https://a.example/one.m3u8", name = "First", referer = "https://r/"))
                .isSuccess
        ).isTrue()
        assertThat(issueOf(repository.updateEntry(id, 1, entry("https://a.example/two.m3u8"))))
            .isEqualTo(ManagedPlaylistIssue.DUPLICATE_URL)
        assertThat(issueOf(repository.moveEntry(id, 0, 5))).isEqualTo(ManagedPlaylistIssue.INVALID_ENTRY)

        val entries = repository.getEntries(id).getOrNull()!!
        assertThat(entries.map { it.url }).containsExactly(
            "https://a.example/three.m3u8", "https://a.example/one.m3u8", "https://a.example/two.m3u8"
        ).inOrder()
        assertThat(entries[1].name).isEqualTo("First")
        assertThat(entries[1].referer).isEqualTo("https://r/")
    }

    @Test
    fun `renaming an entry keeps the first name as its identity`() = runTest {
        val id = created("https://a.example/one.m3u8")

        repository.updateEntry(id, 0, entry("https://a.example/one.m3u8", name = "First"))
        repository.updateEntry(id, 0, entry("https://a.example/one.m3u8", name = "Second"))

        val renamed = repository.getEntries(id).getOrNull()!!.single()
        assertThat(renamed.name).isEqualTo("Second")
        assertThat(renamed.identityName).isEqualTo("a.example")

        repository.updateEntry(id, 0, entry("https://a.example/other.m3u8", name = "Second"))
        assertThat(repository.getEntries(id).getOrNull()!!.single().identityName).isEmpty()
    }

    @Test
    fun `normal providers are not managed playlists`() = runTest {
        providers.value = listOf(
            LegacyProvider(id = 3L, name = "Remote", type = ProviderType.M3U, serverUrl = "https://h/list.m3u"),
            LegacyProvider(
                id = 4L, name = "Imported", type = ProviderType.M3U,
                serverUrl = "file://${temp.root.absolutePath}/m3u_1.m3u",
                m3uUrl = "file://${temp.root.absolutePath}/m3u_1.m3u"
            )
        )

        assertThat(repository.observePlaylists().first()).isEmpty()
        assertThat(issueOf(repository.addEntry(3L, entry("https://a.example/x")))).isEqualTo(ManagedPlaylistIssue.NOT_FOUND)
        assertThat(issueOf(repository.addEntry(4L, entry("https://a.example/x")))).isEqualTo(ManagedPlaylistIssue.NOT_FOUND)
    }

    @Test
    fun `renamePlaylist updates the provider name and rejects blank names`() = runTest {
        val id = created("https://a.example/one.m3u8")
        var updated: LegacyProvider? = null
        org.mockito.kotlin.whenever(providerRepository.updateProvider(any())).thenAnswer { invocation ->
            updated = invocation.getArgument(0)
            Result.Success(Unit)
        }

        assertThat(repository.renamePlaylist(id, "  Sports ").isSuccess).isTrue()
        assertThat(updated?.name).isEqualTo("Sports")
        assertThat(issueOf(repository.renamePlaylist(id, " "))).isEqualTo(ManagedPlaylistIssue.INVALID_INPUT)
    }

    @Test
    fun `deletePlaylist deletes the provider and its file`() = runTest {
        val id = created("https://a.example/one.m3u8")
        val file = fileStore.fileFor(providers.value.single().m3uUrl)!!
        org.mockito.kotlin.whenever(providerRepository.deleteProvider(eq(id), anyOrNull())).thenReturn(
            Result.Success(com.streamvault.domain.repository.ProviderDeleteOutcome(id, 0, false))
        )

        assertThat(repository.deletePlaylist(id).isSuccess).isTrue()
        assertThat(file.exists()).isFalse()
    }

    private suspend fun created(url: String): Long =
        repository.createPlaylist("Mine", entry(url)).getOrNull()!!

    private fun entry(url: String, name: String = "", referer: String = "") =
        ManagedPlaylistEntry(name = name, url = url, referer = referer)

    private fun managedProvider(id: Long, name: String, url: String) =
        LegacyProvider(id = id, name = name, type = ProviderType.M3U, serverUrl = url, m3uUrl = url)

    private fun issueOf(result: Result<*>): ManagedPlaylistIssue? =
        ((result as? Result.Error)?.exception as? ManagedPlaylistException)?.issue
}
