package com.streamvault.feature.provider.singlestream

import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.ManagedPlaylist
import com.streamvault.domain.model.DrmScheme
import com.streamvault.domain.model.ManagedPlaylistEntry
import com.streamvault.domain.model.ManagedPlaylistException
import com.streamvault.domain.model.ManagedPlaylistIssue
import com.streamvault.domain.model.Result
import com.streamvault.domain.repository.ManagedPlaylistRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ManagedPlaylistEditorViewModelTest {

    private val repo = FakeRepo()
    private lateinit var viewModel: ManagedPlaylistEditorViewModel

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        viewModel = ManagedPlaylistEditorViewModel(repo)
        viewModel.load(7L)
    }

    @After
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun `load fills name and entries`() {
        val state = viewModel.state.value
        assertThat(state.loading).isFalse()
        assertThat(state.playlistName).isEqualTo("Mine")
        assertThat(state.entries.map { it.name }).containsExactly("A", "B").inOrder()
        assertThat(state.canRename).isFalse()
    }

    @Test
    fun `move, remove and rename call the repository and refresh`() {
        viewModel.onMove(0, 1)
        assertThat(viewModel.state.value.entries.map { it.name }).containsExactly("B", "A").inOrder()
        viewModel.onMove(1, 1) // past the end: ignored
        assertThat(repo.moves).hasSize(1)

        viewModel.onRemove(0)
        assertThat(viewModel.state.value.entries.map { it.name }).containsExactly("A")

        viewModel.onNameDraftChange(" Sports ")
        viewModel.onRename()
        assertThat(repo.renamedTo).isEqualTo(" Sports ")
        assertThat(viewModel.state.value.playlistName).isEqualTo("Sports")
    }

    @Test
    fun `removing the last stream reports LAST_ENTRY`() {
        repo.removeResult = Result.Error("last", ManagedPlaylistException(ManagedPlaylistIssue.LAST_ENTRY))
        viewModel.onRemove(0)
        assertThat(viewModel.state.value.error).isEqualTo(ManagedPlaylistEditorError.LAST_ENTRY)
        assertThat(viewModel.state.value.busy).isFalse()
    }

    @Test
    fun `stream dialog validates, then adds or updates`() {
        viewModel.onAddStream()
        viewModel.onDraftChange { it.copy(url = "ftp://x") }
        viewModel.onDraftSave()
        assertThat(viewModel.state.value.draft?.urlInvalid).isTrue()

        viewModel.onDraftChange { it.copy(url = " https://c.example/x ", name = "C") }
        viewModel.onDraftSave()
        assertThat(viewModel.state.value.draft).isNull()
        assertThat(repo.entries.value.last()).isEqualTo(ManagedPlaylistEntry("C", "https://c.example/x"))

        viewModel.onEditStream(0)
        assertThat(viewModel.state.value.draft?.url).isEqualTo("https://a.example/a")
        viewModel.onDraftChange { it.copy(name = "A2") }
        viewModel.onDraftSave()
        assertThat(repo.entries.value.first().name).isEqualTo("A2")
    }

    @Test
    fun `stream dialog takes a pasted drm link, validates drm, and keeps it when editing`() {
        viewModel.onAddStream()
        viewModel.onDraftChange { it.copy(url = "https://c.example/x.mpd|drmScheme=widevine&drmLicense=00112233445566778899aabbccddeeff:ffeeddccbbaa99887766554433221100") }
        val pasted = viewModel.state.value.draft!!
        assertThat(pasted.url).isEqualTo("https://c.example/x.mpd")
        assertThat(pasted.drmScheme).isEqualTo(DrmScheme.WIDEVINE)
        assertThat(pasted.showAdvanced).isTrue()

        // Keys are ClearKey only, so the Widevine license is refused.
        viewModel.onDraftSave()
        assertThat(viewModel.state.value.draft?.drmInvalid).isTrue()

        viewModel.onDraftChange { it.copy(drmScheme = DrmScheme.CLEARKEY) }
        viewModel.onDraftSave()
        val saved = repo.entries.value.last()
        assertThat(saved.drmScheme).isEqualTo(DrmScheme.CLEARKEY)
        assertThat(saved.drmLicense).isEqualTo("00112233445566778899aabbccddeeff:ffeeddccbbaa99887766554433221100")

        viewModel.onEditStream(repo.entries.value.lastIndex)
        assertThat(viewModel.state.value.draft?.drmScheme).isEqualTo(DrmScheme.CLEARKEY)
        viewModel.onDraftChange { it.copy(name = "Renamed") }
        viewModel.onDraftSave()
        assertThat(repo.entries.value.last().headers).isEmpty()
        assertThat(repo.entries.value.last().drmLicense).isEqualTo("00112233445566778899aabbccddeeff:ffeeddccbbaa99887766554433221100")
    }

    @Test
    fun `stream dialog keeps cookie and other headers and refuses malformed ones`() {
        viewModel.onAddStream()
        viewModel.onDraftChange { it.copy(url = "https://c.example/h.m3u8|Cookie=a=b&X-Token=t") }
        assertThat(viewModel.state.value.draft?.headerFields).isEqualTo(HeaderFields(cookie = "a=b", other = "X-Token=t"))

        viewModel.onDraftChange { it.copy(headerFields = it.headerFields.copy(other = "broken")) }
        viewModel.onDraftSave()
        assertThat(viewModel.state.value.draft?.otherHeadersInvalid).isTrue()

        viewModel.onDraftChange { it.copy(headerFields = it.headerFields.copy(other = "X-Token=t", origin = "https://o.example")) }
        viewModel.onDraftSave()
        assertThat(repo.entries.value.last().headers)
            .containsExactly("X-Token", "t", "Cookie", "a=b", "Origin", "https://o.example")

        viewModel.onEditStream(repo.entries.value.lastIndex)
        assertThat(viewModel.state.value.draft?.headerFields?.cookie).isEqualTo("a=b")
    }

    @Test
    fun `delete needs confirmation and then reports deleted`() {
        viewModel.onRequestDelete()
        assertThat(viewModel.state.value.confirmingDelete).isTrue()
        viewModel.onCancelDelete()
        assertThat(repo.deleted).isFalse()

        viewModel.onRequestDelete()
        viewModel.onConfirmDelete()
        assertThat(repo.deleted).isTrue()
        assertThat(viewModel.state.value.deleted).isTrue()
    }

    private class FakeRepo : ManagedPlaylistRepository {
        val entries = MutableStateFlow(
            listOf(ManagedPlaylistEntry("A", "https://a.example/a"), ManagedPlaylistEntry("B", "https://b.example/b"))
        )
        val moves = mutableListOf<Pair<Int, Int>>()
        var removeResult: Result<Unit> = Result.Success(Unit)
        var renamedTo: String? = null
        var deleted = false

        override fun observePlaylists(): Flow<List<ManagedPlaylist>> = MutableStateFlow(listOf(ManagedPlaylist(7L, "Mine")))
        override suspend fun createPlaylist(name: String, firstEntry: ManagedPlaylistEntry): Result<Long> = Result.Success(1L)
        override suspend fun getEntries(providerId: Long): Result<List<ManagedPlaylistEntry>> = Result.Success(entries.value)
        override suspend fun addEntry(providerId: Long, entry: ManagedPlaylistEntry): Result<Unit> {
            entries.value = entries.value + entry; return Result.Success(Unit)
        }
        override suspend fun updateEntry(providerId: Long, index: Int, entry: ManagedPlaylistEntry): Result<Unit> {
            entries.value = entries.value.toMutableList().also { it[index] = entry }; return Result.Success(Unit)
        }
        override suspend fun removeEntry(providerId: Long, index: Int): Result<Unit> {
            if (removeResult is Result.Success) entries.value = entries.value.toMutableList().also { it.removeAt(index) }
            return removeResult
        }
        override suspend fun moveEntry(providerId: Long, fromIndex: Int, toIndex: Int): Result<Unit> {
            moves += fromIndex to toIndex
            entries.value = entries.value.toMutableList().also { it.add(toIndex, it.removeAt(fromIndex)) }
            return Result.Success(Unit)
        }
        override suspend fun renamePlaylist(providerId: Long, name: String): Result<Unit> {
            renamedTo = name; return Result.Success(Unit)
        }
        override suspend fun deletePlaylist(providerId: Long): Result<Unit> {
            deleted = true; return Result.Success(Unit)
        }
    }
}
