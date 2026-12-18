package com.streamvault.feature.provider.singlestream

import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.ManagedPlaylist
import com.streamvault.domain.model.ManagedPlaylistEntry
import com.streamvault.domain.model.ManagedPlaylistException
import com.streamvault.domain.model.ManagedPlaylistIssue
import com.streamvault.domain.model.Result
import com.streamvault.domain.model.StreamLinkKind
import com.streamvault.domain.phone.PhoneAddKind
import com.streamvault.domain.phone.PhoneAddSession
import com.streamvault.domain.phone.PhoneAddState
import com.streamvault.domain.repository.ManagedPlaylistRepository
import com.streamvault.domain.repository.SingleStreamHistoryRepository
import com.streamvault.domain.repository.StreamLinkProbe
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SingleStreamViewModelTest {

    private val playlists = FakePlaylists()
    private val history = FakeHistory()
    private val phone = FakePhone()
    private val probe = FakeProbe()
    private lateinit var viewModel: SingleStreamViewModel

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        viewModel = SingleStreamViewModel(playlists, history, phone, probe)
        viewModel.start(initial = null, addOnly = false, defaultPlaylistName = "My streams")
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `play builds a single stream request with headers and records it as recent`() = runTest {
        viewModel.onUrlChange(" https://cdn.example/live/index.m3u8 ")
        viewModel.onUserAgentChange("Kodi/21")
        viewModel.onRefererChange("https://site.example/")

        viewModel.onPlay()

        val request = (viewModel.events.value as SingleStreamEvent.Play).request
        assertThat(request.streamUrl).isEqualTo("https://cdn.example/live/index.m3u8")
        assertThat(request.title).isEqualTo("cdn.example")
        assertThat(request.isSingleStream).isTrue()
        assertThat(request.providerId).isNull()
        assertThat(request.requestHeaders)
            .containsExactly("User-Agent", "Kodi/21", "Referer", "https://site.example/")
        assertThat(history.recent.value.map { it.url }).containsExactly("https://cdn.example/live/index.m3u8")
    }

    @Test
    fun `an invalid url or header shows an error and does not play`() {
        viewModel.onUrlChange("ftp://host/file")
        viewModel.onPlay()
        assertThat(viewModel.state.value.inputError).isEqualTo(SingleStreamInputError.INVALID_URL)

        viewModel.onUrlChange("https://host/live")
        viewModel.onUserAgentChange("a\nb")
        viewModel.onPlay()
        assertThat(viewModel.state.value.inputError).isEqualTo(SingleStreamInputError.INVALID_HEADER)

        assertThat(viewModel.events.value).isNull()
    }

    @Test
    fun `a pasted link with options fills the fields and plays with drm`() {
        viewModel.onUrlChange(
            "https://cdn.example/live/cenc.mpd|User-Agent=Mozilla/5.0 (X11; Linux)&drmScheme=clearkey&drmLicense=00112233445566778899aabbccddeeff:ffeeddccbbaa99887766554433221100"
        )

        val state = viewModel.state.value
        assertThat(state.url).isEqualTo("https://cdn.example/live/cenc.mpd")
        assertThat(state.userAgent).isEqualTo("Mozilla/5.0 (X11; Linux)")
        assertThat(state.drmScheme).isEqualTo(com.streamvault.domain.model.DrmScheme.CLEARKEY)
        assertThat(state.drmLicense).isEqualTo("00112233445566778899aabbccddeeff:ffeeddccbbaa99887766554433221100")
        assertThat(state.showAdvanced).isTrue()

        viewModel.onPlay()

        val request = (viewModel.events.value as SingleStreamEvent.Play).request
        assertThat(request.streamUrl).isEqualTo("https://cdn.example/live/cenc.mpd")
        assertThat(request.requestHeaders).containsExactly("User-Agent", "Mozilla/5.0 (X11; Linux)")
        assertThat(request.drmScheme).isEqualTo("CLEARKEY")
        assertThat(request.drmLicense).isEqualTo("00112233445566778899aabbccddeeff:ffeeddccbbaa99887766554433221100")
        assertThat(request.toString()).doesNotContain("ffeeddcc")
        assertThat(history.recent.value.single().drmScheme).isEqualTo(com.streamvault.domain.model.DrmScheme.CLEARKEY)
    }

    @Test
    fun `cookie, origin and other headers from a pasted link reach the player and recent`() {
        viewModel.onUrlChange("https://cdn.example/live.m3u8|Cookie=SESSIONID=abcd&Origin=https://site.example&X-Token=t1")

        val fields = viewModel.state.value.headerFields
        assertThat(fields).isEqualTo(HeaderFields(cookie = "SESSIONID=abcd", origin = "https://site.example", other = "X-Token=t1"))
        assertThat(viewModel.state.value.showAdvanced).isTrue()

        viewModel.onHeaderFieldsChange { it.copy(other = "X-Token=t2&X-Other=o") }
        viewModel.onPlay()

        val request = (viewModel.events.value as SingleStreamEvent.Play).request
        assertThat(request.requestHeaders).containsExactly(
            "X-Token", "t2", "X-Other", "o", "Cookie", "SESSIONID=abcd", "Origin", "https://site.example"
        )
        assertThat(history.recent.value.single().headers).containsEntry("Cookie", "SESSIONID=abcd")
    }

    @Test
    fun `malformed other headers show their own error and do not play`() {
        viewModel.onUrlChange("https://cdn.example/live.m3u8")
        viewModel.onHeaderFieldsChange { it.copy(other = "not a header") }

        viewModel.onPlay()

        assertThat(viewModel.state.value.inputError).isEqualTo(SingleStreamInputError.INVALID_OTHER_HEADERS)
        assertThat(viewModel.events.value).isNull()

        viewModel.onHeaderFieldsChange { it.copy(other = "", cookie = "a\nb") }
        viewModel.onPlay()
        assertThat(viewModel.state.value.inputError).isEqualTo(SingleStreamInputError.INVALID_HEADER)
    }

    @Test
    fun `a bad drm license shows its error and does not play`() {
        viewModel.onUrlChange("https://cdn.example/live/cenc.mpd")
        viewModel.onDrmSchemeChange(com.streamvault.domain.model.DrmScheme.WIDEVINE)
        viewModel.onDrmLicenseChange("00112233445566778899aabbccddeeff:ffeeddccbbaa99887766554433221100")

        viewModel.onPlay()

        assertThat(viewModel.state.value.inputError).isEqualTo(SingleStreamInputError.INVALID_DRM)
        assertThat(viewModel.events.value).isNull()

        viewModel.onDrmSchemeChange(null)
        viewModel.onPlay()
        val request = (viewModel.events.value as SingleStreamEvent.Play).request
        assertThat(request.drmScheme).isNull()
        assertThat(request.drmLicense).isNull()
    }

    @Test
    fun `a pipe link typed character by character is split on play`() {
        "https://h/x.mpd|drmLicense=00112233445566778899aabbccddeeff:ffeeddccbbaa99887766554433221100".forEach { char -> viewModel.onUrlChange(viewModel.state.value.url + char) }
        assertThat(viewModel.state.value.url).contains("|")

        viewModel.onPlay()

        val request = (viewModel.events.value as SingleStreamEvent.Play).request
        assertThat(request.streamUrl).isEqualTo("https://h/x.mpd")
        assertThat(request.drmScheme).isEqualTo("CLEARKEY")
    }

    @Test
    fun `add to playlist with no playlists goes straight to naming a new one`() = runTest {
        viewModel.onUrlChange("https://cdn.example/a.m3u8")

        viewModel.onAddToPlaylist()

        val state = viewModel.state.value
        assertThat(state.step).isEqualTo(SingleStreamStep.NAME)
        assertThat(state.isNewPlaylist).isTrue()
        assertThat(state.newPlaylistName).isEqualTo("My streams")
        assertThat(state.streamName).isEqualTo("cdn.example")

        viewModel.onStreamNameChange("News")
        viewModel.onSave()

        assertThat(playlists.created).containsExactly(
            "My streams" to ManagedPlaylistEntry(name = "News", url = "https://cdn.example/a.m3u8")
        )
        assertThat(viewModel.events.value).isEqualTo(SingleStreamEvent.Saved("My streams"))
    }

    @Test
    fun `with playlists the picker comes first and an existing one receives the entry`() = runTest {
        playlists.list.value = listOf(ManagedPlaylist(providerId = 9L, name = "Sports"))
        viewModel.onUrlChange("https://cdn.example/a.m3u8")

        viewModel.onAddToPlaylist()
        assertThat(viewModel.state.value.step).isEqualTo(SingleStreamStep.CHOOSE_PLAYLIST)

        viewModel.onPlaylistChosen(9L)
        viewModel.onSave()

        assertThat(playlists.added.map { it.first }).containsExactly(9L)
        assertThat(viewModel.events.value).isEqualTo(SingleStreamEvent.Saved("Sports"))
    }

    @Test
    fun `a new playlist starts blank when the default name is already taken`() = runTest {
        playlists.list.value = listOf(ManagedPlaylist(providerId = 9L, name = "my streams "))
        viewModel.onUrlChange("https://cdn.example/a.m3u8")
        viewModel.onAddToPlaylist()

        viewModel.onPlaylistChosen(null)

        assertThat(viewModel.state.value.newPlaylistName).isEmpty()
    }

    @Test
    fun `a name the user typed is kept when they pick new playlist again`() = runTest {
        playlists.list.value = listOf(ManagedPlaylist(providerId = 9L, name = "My streams"))
        viewModel.onUrlChange("https://cdn.example/a.m3u8")
        viewModel.onAddToPlaylist()
        viewModel.onPlaylistChosen(null)
        viewModel.onNewPlaylistNameChange("Cams")
        viewModel.onBack()

        viewModel.onPlaylistChosen(null)

        assertThat(viewModel.state.value.newPlaylistName).isEqualTo("Cams")
    }

    @Test
    fun `duplicate and blank playlist name are reported without saving`() = runTest {
        playlists.list.value = listOf(ManagedPlaylist(providerId = 9L, name = "Sports"))
        playlists.addResult = Result.Error("dup", ManagedPlaylistException(ManagedPlaylistIssue.DUPLICATE_URL))
        viewModel.onUrlChange("https://cdn.example/a.m3u8")
        viewModel.onAddToPlaylist()
        viewModel.onPlaylistChosen(9L)

        viewModel.onSave()
        assertThat(viewModel.state.value.saveError).isEqualTo(SingleStreamSaveError.DUPLICATE)

        viewModel.onBack()
        viewModel.onPlaylistChosen(null)
        viewModel.onNewPlaylistNameChange("  ")
        viewModel.onSave()
        assertThat(viewModel.state.value.saveError).isEqualTo(SingleStreamSaveError.NAME_REQUIRED)
        assertThat(playlists.created).isEmpty()
    }

    @Test
    fun `back walks the pages and then lets the host close the dialog`() {
        playlists.list.value = listOf(ManagedPlaylist(providerId = 9L, name = "Sports"))
        viewModel.onUrlChange("https://cdn.example/a.m3u8")
        viewModel.onAddToPlaylist()
        viewModel.onPlaylistChosen(9L)

        assertThat(viewModel.onBack()).isTrue()
        assertThat(viewModel.state.value.step).isEqualTo(SingleStreamStep.CHOOSE_PLAYLIST)
        assertThat(viewModel.onBack()).isTrue()
        assertThat(viewModel.state.value.step).isEqualTo(SingleStreamStep.INPUT)
        assertThat(viewModel.onBack()).isFalse()
    }

    @Test
    fun `add-only mode starts at the picker and closes instead of showing the url page`() {
        val vm = SingleStreamViewModel(playlists, history, phone, probe)
        vm.start(
            initial = ManagedPlaylistEntry(name = "Cam", url = "rtsp://cam.local/live"),
            addOnly = true,
            defaultPlaylistName = "My streams"
        )

        assertThat(vm.state.value.step).isEqualTo(SingleStreamStep.CHOOSE_PLAYLIST)
        assertThat(vm.state.value.streamName).isEqualTo("Cam")
        assertThat(vm.onBack()).isFalse()
    }

    @Test
    fun `picking a recent entry fills url and headers`() {
        viewModel.onRecentSelected(
            ManagedPlaylistEntry(name = "News", url = "https://n.example/x", userAgent = "UA")
        )

        val state = viewModel.state.value
        assertThat(state.url).isEqualTo("https://n.example/x")
        assertThat(state.userAgent).isEqualTo("UA")
        assertThat(state.showAdvanced).isTrue()
    }

    @Test
    fun `a stream sent from the phone fills the dialog, and only for a session it started`() {
        phone.state.value = PhoneAddState(kind = PhoneAddKind.STREAM, completed = true,
            stream = ManagedPlaylistEntry("Old", "https://old.example/x"))
        assertThat(viewModel.state.value.url).isEmpty()

        viewModel.onTogglePhone()
        assertThat(phone.started).containsExactly(PhoneAddKind.STREAM)
        phone.state.value = PhoneAddState(kind = PhoneAddKind.STREAM, url = "http://10.0.0.2:1234/add?t=x")
        assertThat(viewModel.state.value.phoneStatus).isEqualTo(SingleStreamPhoneStatus.READY)
        assertThat(viewModel.state.value.phoneUrl).isEqualTo("http://10.0.0.2:1234/add?t=x")

        phone.state.value = PhoneAddState(kind = PhoneAddKind.STREAM, completed = true,
            stream = ManagedPlaylistEntry("News", "https://n.example/live", referer = "https://r/"))

        val state = viewModel.state.value
        assertThat(state.phoneStatus).isEqualTo(SingleStreamPhoneStatus.RECEIVED)
        assertThat(state.url).isEqualTo("https://n.example/live")
        assertThat(state.referer).isEqualTo("https://r/")
        assertThat(state.streamName).isEqualTo("News")
    }

    @Test
    fun `hiding the code stops the session and an expired session is reported`() {
        viewModel.onTogglePhone()
        phone.state.value = PhoneAddState(kind = PhoneAddKind.STREAM, url = "http://h/add?t=x")
        phone.state.value = PhoneAddState(kind = PhoneAddKind.STREAM)
        assertThat(viewModel.state.value.phoneStatus).isEqualTo(SingleStreamPhoneStatus.EXPIRED)

        viewModel.onTogglePhone()
        phone.state.value = PhoneAddState(kind = PhoneAddKind.STREAM, url = "http://h/add?t=y")
        viewModel.onTogglePhone()
        assertThat(phone.stopped).containsExactly(PhoneAddKind.STREAM)
        assertThat(viewModel.state.value.phoneStatus).isEqualTo(SingleStreamPhoneStatus.OFF)
    }

    @Test
    fun `a provider playlist link asks before saving as one stream`() = runTest {
        probe.result = StreamLinkKind.PROVIDER_PLAYLIST
        viewModel.onUrlChange("http://p.example/get.php?u=1")
        viewModel.onUserAgentChange("Kodi/21")

        viewModel.onAddToPlaylist()

        assertThat(viewModel.state.value.step).isEqualTo(SingleStreamStep.LOOKS_LIKE_PROVIDER)
        assertThat(viewModel.state.value.checking).isFalse()
        assertThat(probe.calls).containsExactly(Triple("http://p.example/get.php?u=1", "Kodi/21", ""))
    }

    @Test
    fun `save as one stream continues to the picker`() = runTest {
        playlists.list.value = listOf(ManagedPlaylist(providerId = 9L, name = "Sports"))
        probe.result = StreamLinkKind.PROVIDER_PLAYLIST
        viewModel.onUrlChange("http://p.example/list.m3u")
        viewModel.onAddToPlaylist()

        viewModel.onSaveAsOneStream()

        assertThat(viewModel.state.value.step).isEqualTo(SingleStreamStep.CHOOSE_PLAYLIST)
        assertThat(viewModel.state.value.streamName).isEqualTo("p.example")
    }

    @Test
    fun `a stream or unknown link goes to the picker as before`() = runTest {
        playlists.list.value = listOf(ManagedPlaylist(providerId = 9L, name = "Sports"))
        viewModel.onUrlChange("https://cdn.example/a.m3u8")
        probe.result = StreamLinkKind.STREAM
        viewModel.onAddToPlaylist()
        assertThat(viewModel.state.value.step).isEqualTo(SingleStreamStep.CHOOSE_PLAYLIST)

        viewModel.onBack()
        viewModel.onUrlChange("https://cdn.example/b")
        probe.result = StreamLinkKind.UNKNOWN
        viewModel.onAddToPlaylist()
        assertThat(viewModel.state.value.step).isEqualTo(SingleStreamStep.CHOOSE_PLAYLIST)
    }

    @Test
    fun `the same link is probed once, even after going back`() = runTest {
        probe.result = StreamLinkKind.PROVIDER_PLAYLIST
        viewModel.onUrlChange("http://p.example/list.m3u")
        viewModel.onAddToPlaylist()
        assertThat(viewModel.onBack()).isTrue()
        assertThat(viewModel.state.value.step).isEqualTo(SingleStreamStep.INPUT)

        viewModel.onAddToPlaylist()

        assertThat(viewModel.state.value.step).isEqualTo(SingleStreamStep.LOOKS_LIKE_PROVIDER)
        assertThat(probe.calls).hasSize(1)

        viewModel.onBack()
        viewModel.onUserAgentChange("Other")
        viewModel.onAddToPlaylist()
        assertThat(probe.calls).hasSize(2)
    }

    @Test
    fun `add-only mode never probes`() {
        probe.result = StreamLinkKind.PROVIDER_PLAYLIST
        val vm = SingleStreamViewModel(playlists, history, phone, probe)
        vm.start(
            initial = ManagedPlaylistEntry(name = "Cam", url = "http://p.example/list.m3u"),
            addOnly = true,
            defaultPlaylistName = "My streams"
        )

        assertThat(vm.state.value.step).isEqualTo(SingleStreamStep.CHOOSE_PLAYLIST)
        assertThat(probe.calls).isEmpty()
    }

    @Test
    fun `play never probes`() {
        viewModel.onUrlChange("http://p.example/list.m3u")
        viewModel.onPlay()
        assertThat(probe.calls).isEmpty()
    }

    @Test
    fun `an answer for an old link is ignored and the check shows while it runs`() = runTest {
        val gate = CompletableDeferred<StreamLinkKind>()
        probe.gate = gate
        viewModel.onUrlChange("http://old.example/list.m3u")
        viewModel.onAddToPlaylist()
        assertThat(viewModel.state.value.checking).isTrue()

        viewModel.onUrlChange("http://new.example/live")
        assertThat(viewModel.state.value.checking).isFalse()
        gate.complete(StreamLinkKind.PROVIDER_PLAYLIST)

        assertThat(viewModel.state.value.step).isEqualTo(SingleStreamStep.INPUT)
        assertThat(viewModel.state.value.checking).isFalse()
    }

    @Test
    fun `back while checking cancels the check and stays on the url page`() = runTest {
        probe.gate = CompletableDeferred()
        viewModel.onUrlChange("http://p.example/list.m3u")
        viewModel.onAddToPlaylist()
        assertThat(viewModel.state.value.checking).isTrue()

        assertThat(viewModel.onBack()).isTrue()

        assertThat(viewModel.state.value.checking).isFalse()
        assertThat(viewModel.state.value.step).isEqualTo(SingleStreamStep.INPUT)
    }

    @Test
    fun `back from the provider question returns to the url page`() = runTest {
        probe.result = StreamLinkKind.PROVIDER_PLAYLIST
        viewModel.onUrlChange("http://p.example/list.m3u")
        viewModel.onAddToPlaylist()

        assertThat(viewModel.onBack()).isTrue()
        assertThat(viewModel.state.value.step).isEqualTo(SingleStreamStep.INPUT)
    }

    private class FakeProbe : StreamLinkProbe {
        var result: StreamLinkKind = StreamLinkKind.UNKNOWN
        var gate: CompletableDeferred<StreamLinkKind>? = null
        val calls = mutableListOf<Triple<String, String, String>>()
        override suspend fun probe(url: String, userAgent: String, referer: String): StreamLinkKind {
            calls += Triple(url, userAgent, referer)
            return gate?.await() ?: result
        }
    }

    private class FakePhone : PhoneAddSession {
        override val state = MutableStateFlow(PhoneAddState())
        val started = mutableListOf<PhoneAddKind>()
        val stopped = mutableListOf<PhoneAddKind>()
        override suspend fun start(kind: PhoneAddKind) { started += kind }
        override fun stop(kind: PhoneAddKind) { stopped += kind }
    }

    private class FakePlaylists : ManagedPlaylistRepository {
        val list = MutableStateFlow<List<ManagedPlaylist>>(emptyList())
        val created = mutableListOf<Pair<String, ManagedPlaylistEntry>>()
        val added = mutableListOf<Pair<Long, ManagedPlaylistEntry>>()
        var addResult: Result<Unit> = Result.Success(Unit)

        override fun observePlaylists(): Flow<List<ManagedPlaylist>> = list
        override suspend fun createPlaylist(name: String, firstEntry: ManagedPlaylistEntry): Result<Long> {
            created += name to firstEntry
            return Result.Success(1L)
        }
        override suspend fun getEntries(providerId: Long): Result<List<ManagedPlaylistEntry>> = Result.Success(emptyList())
        override suspend fun addEntry(providerId: Long, entry: ManagedPlaylistEntry): Result<Unit> {
            if (addResult is Result.Success) added += providerId to entry
            return addResult
        }
        override suspend fun updateEntry(providerId: Long, index: Int, entry: ManagedPlaylistEntry) = Result.Success(Unit)
        override suspend fun removeEntry(providerId: Long, index: Int) = Result.Success(Unit)
        override suspend fun moveEntry(providerId: Long, fromIndex: Int, toIndex: Int) = Result.Success(Unit)
        override suspend fun renamePlaylist(providerId: Long, name: String) = Result.Success(Unit)
        override suspend fun deletePlaylist(providerId: Long) = Result.Success(Unit)
    }

    private class FakeHistory : SingleStreamHistoryRepository {
        val recent = MutableStateFlow<List<ManagedPlaylistEntry>>(emptyList())
        override fun observeRecent(): Flow<List<ManagedPlaylistEntry>> = recent
        override suspend fun record(entry: ManagedPlaylistEntry) {
            recent.value = listOf(entry) + recent.value.filterNot { it.url == entry.url }
        }
        override suspend fun remove(url: String) {
            recent.value = recent.value.filterNot { it.url == url }
        }
    }
}
