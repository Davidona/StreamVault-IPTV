package com.streamvault.data.sync.progress

import com.google.common.truth.Truth.assertThat
import com.streamvault.data.manager.DriveAppDataAccess
import com.streamvault.data.manager.DriveAppDataFile
import com.streamvault.data.manager.DriveAppDataSession
import com.streamvault.data.manager.ResolvedHistoryTarget
import com.streamvault.data.manager.providerSyncKey
import com.streamvault.domain.manager.DriveSyncError
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.LegacyProvider
import com.streamvault.domain.model.PlaybackHistory
import com.streamvault.domain.model.PlaybackWatchedStatus
import com.streamvault.domain.model.ProviderType
import com.streamvault.domain.model.Result
import com.streamvault.domain.repository.PlaybackHistoryRepository
import com.streamvault.domain.sync.progress.PlaybackHistoryRemoval
import com.streamvault.domain.sync.progress.RemoteProgressChange
import com.streamvault.domain.sync.progress.SyncedProgressEntry
import com.streamvault.domain.sync.progress.SyncedProgressRemoval
import com.streamvault.domain.sync.progress.WatchProgressSyncSettings
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever

@OptIn(ExperimentalCoroutinesApi::class)
class DriveWatchProgressSyncTest {
    private val now = 1_800_000_000_000L
    private val day = 24L * 60 * 60 * 1000

    private class FakeDrive : DriveAppDataAccess {
        var signedIn = true
        var runBlockTwice = false
        var error: String? = null
        var nextId = 1
        /** Google's clock at upload time; 0 means the upload time is unknown. */
        var serverNow = 0L
        val files = LinkedHashMap<String, DriveAppDataFile>()
        val contents = HashMap<String, ByteArray>()
        val uploads = mutableListOf<String>()
        val deleted = mutableListOf<String>()
        val downloads = mutableListOf<String>()
        override val isSignedIn get() = signedIn

        fun put(name: String, modified: Long, bytes: ByteArray = ByteArray(0)): String {
            val id = "id${nextId++}"
            files[id] = DriveAppDataFile(id, name, modified, bytes.size.toLong())
            contents[id] = bytes
            return id
        }

        private val session = object : DriveAppDataSession {
            override suspend fun list(namePrefix: String) = files.values.filter { it.name.startsWith(namePrefix) }
            override suspend fun download(fileId: String, maxBytes: Long): ByteArray {
                downloads += fileId
                return contents.getValue(fileId)
            }
            override suspend fun upload(name: String, existingId: String?, bytes: ByteArray): String {
                uploads += "$name:${existingId ?: "new"}"
                val id = existingId ?: "id${nextId++}"
                files[id] = DriveAppDataFile(id, name, serverNow, bytes.size.toLong())
                contents[id] = bytes
                return id
            }
            override suspend fun delete(fileId: String) {
                deleted += fileId
                files.remove(fileId)
            }
        }

        override suspend fun <T> withSession(block: suspend (DriveAppDataSession) -> T): Result<T> {
            error?.let { return Result.Error(it) }
            if (runBlockTwice) block(session)
            return Result.success(block(session))
        }
    }

    private class FakeState : WatchProgressSyncState {
        var markers = emptyMap<String, String>()
        var hash: String? = null
        var lastSynced: Long? = null
        override suspend fun deviceId() = "me"
        override suspend fun lastUploadHash() = hash
        override suspend fun setLastUploadHash(hash: String) { this.hash = hash }
        override suspend fun appliedMarkers() = markers
        override suspend fun setAppliedMarkers(markers: Map<String, String>) { this.markers = markers }
        var clockOffset = 0L
        override suspend fun clockOffsetMs() = clockOffset
        override suspend fun setClockOffsetMs(value: Long) { clockOffset = value }
        override suspend fun setLastSyncedAtMs(value: Long) { lastSynced = value }
    }

    private class FakeSettings(initial: Boolean = true) : WatchProgressSyncSettings {
        val flow = MutableStateFlow(initial)
        override val enabled = flow
        override suspend fun setEnabled(enabled: Boolean) { flow.value = enabled }
        override val lastSyncedAtMs = MutableStateFlow<Long?>(null)
    }

    private val drive = FakeDrive()
    private val state = FakeState()
    private val settings = FakeSettings()
    private val history = mock<PlaybackHistoryRepository>()
    private val provider = LegacyProvider(
        id = 7, name = "p", type = ProviderType.XTREAM_CODES,
        serverUrl = "http://example.com", username = "alice",
    )
    private val key = providerSyncKey(provider)
    private var providers = listOf(provider)
    private var resolved: ResolvedHistoryTarget? = ResolvedHistoryTarget(
        contentId = 100, title = "Local title", posterUrl = "https://local/p.jpg",
        streamUrl = "http://example.com/movie/alice/secret/1.mkv",
    )
    private val scheduler = object : WatchProgressSyncScheduler {
        val pushes = mutableListOf<Boolean>()
        var pulls = 0
        override fun requestPush(immediate: Boolean) { pushes += immediate }
        override fun requestPull(force: Boolean) { pulls++ }
        var periodic: Boolean? = null
        override fun setPeriodicPull(enabled: Boolean) { periodic = enabled }
    }
    private val seriesLoads = mutableListOf<String>()
    private var onSeriesLoaded: () -> Unit = {}
    private val logs = mutableListOf<String>()

    init {
        // Pull reads this device's removal records; most tests have none.
        kotlinx.coroutines.runBlocking { whenever(history.getHistoryRemovals(any())).thenReturn(emptyList()) }
    }

    private val sync = DriveWatchProgressSync(
        drive = drive,
        history = history,
        localProviders = { providers },
        resolve = { _, _, _, _ -> resolved },
        loadSeriesEpisodes = { providerId, remoteSeriesId ->
            seriesLoads += "$providerId:$remoteSeriesId"
            onSeriesLoaded()
        },
        settings = settings,
        state = state,
        deviceName = { "Test TV" },
        scheduler = scheduler,
        clock = { now },
        log = { logs += it },
        background = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Unconfined),
    )

    private fun remoteEpisode(remoteId: String = "55", seriesId: String = "9", watchedAt: Long = now - 500) =
        SyncedProgressEntry(
            providerKey = key, contentType = ContentType.SERIES_EPISODE, remoteContentId = remoteId,
            remoteSeriesId = seriesId, seasonNumber = 1, episodeNumber = 2,
            resumePositionMs = 2000, totalDurationMs = 5000, watchedStatus = PlaybackWatchedStatus.IN_PROGRESS,
            watchCount = 1, lastWatchedAt = watchedAt, title = "Episode",
        )

    private fun localHistory(remoteId: String = "1") = PlaybackHistory(
        contentId = 5, contentType = ContentType.MOVIE, providerId = 7, remoteContentId = remoteId,
        title = "Movie", streamUrl = "http://example.com/movie/alice/secret/1.mkv",
        resumePositionMs = 1000, totalDurationMs = 5000, lastWatchedAt = now - 1000,
    )

    private fun remoteEntry(providerKey: String = key, remoteId: String = "1") = SyncedProgressEntry(
        providerKey = providerKey, contentType = ContentType.MOVIE, remoteContentId = remoteId,
        resumePositionMs = 2000, totalDurationMs = 5000, watchedStatus = PlaybackWatchedStatus.IN_PROGRESS,
        watchCount = 1, lastWatchedAt = now - 500, title = "Remote title",
    )

    private fun remoteFile(
        entries: List<SyncedProgressEntry> = listOf(remoteEntry()),
        removed: List<SyncedProgressRemoval> = emptyList(),
        deviceId: String = "other",
    ) = WatchProgressFileCodec.encode(WatchProgressFile(deviceId, "Other", now - 10, entries, removed))

    private suspend fun stubPush(vararg rows: PlaybackHistory) {
        whenever(history.isIncognitoModeEnabled()).thenReturn(false)
        whenever(history.getSyncableHistory(any())).thenReturn(rows.toList())
        whenever(history.getHistoryRemovals(any())).thenReturn(emptyList())
        whenever(history.pruneHistoryRemovals(any())).thenReturn(Result.success(Unit))
    }

    private suspend fun stubApply(count: Int) {
        whenever(history.applyRemoteProgress(any(), any()))
            .thenReturn(Result.success(com.streamvault.domain.sync.progress.RemoteProgressApplyResult(count)))
    }

    // ---- push ----

    @Test
    fun `push is a no-op when the switch is off, signed out or incognito`() = runTest {
        stubPush(localHistory())
        settings.flow.value = false
        assertThat(sync.push()).isEqualTo(Result.success(Unit))
        settings.flow.value = true
        drive.signedIn = false
        sync.push()
        drive.signedIn = true
        whenever(history.isIncognitoModeEnabled()).thenReturn(true)
        sync.push()
        assertThat(drive.uploads).isEmpty()
        verify(history, never()).getSyncableHistory(any())
    }

    @Test
    fun `push creates the own file and contains no stream url or provider url`() = runTest {
        stubPush(localHistory())
        assertThat(sync.push()).isEqualTo(Result.success(Unit))
        assertThat(drive.uploads).containsExactly("streamvault_progress_me.json:new")
        val text = drive.contents.values.single().toString(Charsets.UTF_8)
        assertThat(text).contains(key)
        assertThat(text).doesNotContain("secret")
        assertThat(text).doesNotContain("example.com")
        assertThat(text).doesNotContain("alice")
        assertThat(state.lastSynced).isEqualTo(now)
        assertThat(logs.single()).isEqualTo("progress-push entries=1 removals=0 uploaded=true")
    }

    @Test
    fun `push skips an identical payload and updates the own file when it changes`() = runTest {
        stubPush(localHistory())
        sync.push()
        sync.push()
        assertThat(drive.uploads).hasSize(1)
        assertThat(logs.last()).isEqualTo("progress-push entries=1 removals=0 uploaded=false")
        whenever(history.getSyncableHistory(any())).thenReturn(listOf(localHistory().copy(resumePositionMs = 3000)))
        sync.push()
        val ownId = drive.files.values.single { it.name == "streamvault_progress_me.json" }.id
        assertThat(drive.uploads.last()).isEqualTo("streamvault_progress_me.json:$ownId")
    }

    @Test
    fun `push maps removals and skips rows of unknown providers or without remote id`() = runTest {
        stubPush(localHistory(), localHistory("2").copy(providerId = 99), localHistory().copy(remoteContentId = null))
        whenever(history.getHistoryRemovals(any())).thenReturn(
            listOf(PlaybackHistoryRemoval(7, ContentType.MOVIE, "9", null, now - 5))
        )
        sync.push()
        val decoded = WatchProgressFileCodec.decode(drive.contents.values.single())!!
        assertThat(decoded.entries).hasSize(1)
        assertThat(decoded.removed.single().remoteContentId).isEqualTo("9")
        // The file carries 90 days of removals; this device keeps them for years.
        verify(history).getHistoryRemovals(now - 90 * day)
        verify(history).pruneHistoryRemovals(now - 5 * 365 * day)
    }

    @Test
    fun `push deletes other devices files older than 180 days but never its own`() = runTest {
        stubPush(localHistory())
        drive.put("streamvault_progress_me.json", now - 400 * day)
        val old = drive.put("streamvault_progress_old.json", now - 191 * day)
        drive.put("streamvault_progress_fresh.json", now - 10 * day)
        sync.push()
        assertThat(drive.deleted).containsExactly(old)
        assertThat(drive.files.values.map { it.name }).contains("streamvault_progress_me.json")
    }

    @Test
    fun `push measures file age against the newest file, not this device's clock`() = runTest {
        // This device's clock is a year ahead: every file looks old to it, but none is old next to the newest.
        stubPush(localHistory())
        drive.put("streamvault_progress_a.json", now - 365 * day)
        drive.put("streamvault_progress_b.json", now - 400 * day)
        sync.push()
        assertThat(drive.deleted).isEmpty()
    }

    @Test
    fun `push returns the drive error without throwing`() = runTest {
        stubPush(localHistory())
        drive.error = DriveSyncError.NETWORK
        val result = sync.push()
        assertThat((result as Result.Error).message).isEqualTo(DriveSyncError.NETWORK)
        assertThat(state.hash).isNull()
    }

    // ---- pull ----

    @Test
    fun `pull is a no-op when off or signed out`() = runTest {
        drive.put("streamvault_progress_other.json", now, remoteFile())
        settings.flow.value = false
        assertThat(sync.pull()).isEqualTo(Result.success(0))
        settings.flow.value = true
        drive.signedIn = false
        assertThat(sync.pull()).isEqualTo(Result.success(0))
        assertThat(drive.downloads).isEmpty()
    }

    @Test
    fun `pull skips the own file and applies other files with local ids`() = runTest {
        drive.put("streamvault_progress_me.json", now, remoteFile(deviceId = "me"))
        val otherId = drive.put("streamvault_progress_other.json", now - 10, remoteFile())
        stubApply(1)
        assertThat(sync.pull()).isEqualTo(Result.success(1))
        assertThat(drive.downloads).containsExactly(otherId)
        val captured = org.mockito.kotlin.argumentCaptor<List<RemoteProgressChange>>()
        verify(history).applyRemoteProgress(captured.capture(), eq(now))
        val upsert = captured.firstValue.single() as RemoteProgressChange.Upsert
        assertThat(upsert.candidate.contentId).isEqualTo(100)
        assertThat(upsert.candidate.providerId).isEqualTo(7)
        assertThat(upsert.candidate.title).isEqualTo("Local title")
        assertThat(upsert.candidate.streamUrl).contains("secret")
        assertThat(upsert.candidate.resumePositionMs).isEqualTo(2000)
        assertThat(upsert.candidate.remoteContentId).isEqualTo("1")
        assertThat(state.markers).containsKey(otherId)
        assertThat(state.lastSynced).isEqualTo(now)
        assertThat(logs.single()).isEqualTo(
            "progress-pull files=1 downloaded=1 applied=1 deferred=0 unresolved=0 seriesLoaded=0 skippedProviders=0"
        )
    }

    @Test
    fun `pull skips a file whose marker is unchanged and drops markers of vanished files`() = runTest {
        stubApply(1)
        val id = drive.put("streamvault_progress_other.json", now - 10, remoteFile())
        sync.pull()
        drive.downloads.clear()
        state.markers = state.markers + ("gone" to "1|x")
        sync.pull()
        assertThat(drive.downloads).isEmpty()
        assertThat(state.markers.keys).containsExactly(id)
    }

    @Test
    fun `pull downloads again when the local provider set changes`() = runTest {
        stubApply(0)
        drive.put("streamvault_progress_other.json", now - 10, remoteFile(listOf(remoteEntry("v1:unknown"))))
        sync.pull()
        drive.downloads.clear()
        providers = providers + provider.copy(id = 8, username = "bob")
        sync.pull()
        assertThat(drive.downloads).hasSize(1)
    }

    @Test
    fun `pull skips entries of unknown providers and still stores the marker`() = runTest {
        val id = drive.put("streamvault_progress_other.json", now - 10, remoteFile(listOf(remoteEntry("v1:unknown"))))
        assertThat(sync.pull()).isEqualTo(Result.success(0))
        verify(history, never()).applyRemoteProgress(any(), any())
        assertThat(state.markers).containsKey(id)
        assertThat(logs.single()).isEqualTo(
            "progress-pull files=1 downloaded=1 applied=0 deferred=0 unresolved=0 seriesLoaded=0 skippedProviders=1"
        )
    }

    @Test
    fun `pull does not store the marker when an entry is unresolved`() = runTest {
        resolved = null
        val id = drive.put("streamvault_progress_other.json", now - 10, remoteFile())
        assertThat(sync.pull()).isEqualTo(Result.success(0))
        assertThat(state.markers).doesNotContainKey(id)
        assertThat(logs.single()).contains("unresolved=1")
        drive.downloads.clear()
        sync.pull()
        assertThat(drive.downloads).containsExactly(id)
    }

    @Test
    fun `pull maps removals to Remove`() = runTest {
        stubApply(1)
        drive.put(
            "streamvault_progress_other.json", now - 10,
            remoteFile(entries = emptyList(), removed = listOf(SyncedProgressRemoval(key, ContentType.MOVIE, "1", null, now - 20)))
        )
        sync.pull()
        val captured = org.mockito.kotlin.argumentCaptor<List<RemoteProgressChange>>()
        verify(history).applyRemoteProgress(captured.capture(), any())
        assertThat(captured.firstValue.single())
            .isEqualTo(RemoteProgressChange.Remove(7, ContentType.MOVIE, 100, now - 20, remoteContentId = "1"))
    }

    @Test
    fun `pull drops an entry not watched since this device removed it`() = runTest {
        stubApply(0)
        whenever(history.getHistoryRemovals(any())).thenReturn(
            listOf(PlaybackHistoryRemoval(7, ContentType.MOVIE, "1", null, removedAt = now - 100))
        )
        // The other device last watched it before the removal here: it must not come back.
        drive.put("streamvault_progress_other.json", now - 10, remoteFile(listOf(remoteEntry().copy(lastWatchedAt = now - 200))))
        sync.pull()
        verify(history, never()).applyRemoteProgress(any(), any())
    }

    @Test
    fun `pull keeps an entry watched again after the removal`() = runTest {
        stubApply(1)
        whenever(history.getHistoryRemovals(any())).thenReturn(
            listOf(PlaybackHistoryRemoval(7, ContentType.MOVIE, "1", null, removedAt = now - 1_000))
        )
        drive.put("streamvault_progress_other.json", now - 10, remoteFile(listOf(remoteEntry().copy(lastWatchedAt = now - 500))))
        sync.pull()
        verify(history).applyRemoteProgress(any(), any())
    }

    @Test
    fun `pull drops an older entry removed in another device file`() = runTest {
        stubApply(1)
        drive.put(
            "streamvault_progress_a.json", now - 10,
            remoteFile(entries = emptyList(), removed = listOf(SyncedProgressRemoval(key, ContentType.MOVIE, "1", null, now - 100)), deviceId = "a")
        )
        drive.put("streamvault_progress_b.json", now - 10, remoteFile(listOf(remoteEntry().copy(lastWatchedAt = now - 200)), deviceId = "b"))
        sync.pull()
        val captured = org.mockito.kotlin.argumentCaptor<List<RemoteProgressChange>>()
        verify(history).applyRemoteProgress(captured.capture(), any())
        assertThat(captured.firstValue.single()).isInstanceOf(RemoteProgressChange.Remove::class.java)
    }

    @Test
    fun `push writes an unchanged payload again when the own file is missing`() = runTest {
        stubPush(localHistory())
        sync.push()
        // A different Google account, or the file was deleted: nothing named like ours is there any more.
        drive.files.clear()
        drive.contents.clear()
        sync.push()
        assertThat(drive.uploads).hasSize(2)
        assertThat(logs.last()).isEqualTo("progress-push entries=1 removals=0 uploaded=true")
    }

    @Test
    fun `pull reads the files again when a change was held back for a title playing here`() = runTest {
        whenever(history.applyRemoteProgress(any(), any())).thenReturn(
            Result.success(com.streamvault.domain.sync.progress.RemoteProgressApplyResult(applied = 0, deferred = 1))
        )
        drive.put("streamvault_progress_other.json", now - 10, remoteFile())
        sync.pull()
        assertThat(state.markers).isEmpty()
        assertThat(logs.last()).contains("deferred=1")
        drive.downloads.clear()
        sync.pull()
        assertThat(drive.downloads).hasSize(1)
    }

    @Test
    fun `pull does not store markers when applying fails`() = runTest {
        whenever(history.applyRemoteProgress(any(), any())).thenReturn(Result.Error("db"))
        drive.put("streamvault_progress_other.json", now - 10, remoteFile())
        assertThat(sync.pull()).isInstanceOf(Result.Error::class.java)
        assertThat(state.markers).isEmpty()
    }

    @Test
    fun `remoteChangesApplied emits only when rows changed`() = runTest(UnconfinedTestDispatcher()) {
        val emissions = mutableListOf<Unit>()
        val job = launch { sync.remoteChangesApplied.collect { emissions += it } }
        drive.put("streamvault_progress_other.json", now - 10, remoteFile())
        stubApply(0)
        sync.pull()
        assertThat(emissions).isEmpty()
        state.markers = emptyMap()
        stubApply(2)
        sync.pull()
        assertThat(emissions).hasSize(1)
        job.cancel()
    }

    @Test
    fun `a session block that runs twice does not apply twice`() = runTest {
        drive.runBlockTwice = true
        stubApply(1)
        drive.put("streamvault_progress_other.json", now - 10, remoteFile())
        sync.pull()
        verify(history).applyRemoteProgress(any(), any())
        stubPush(localHistory())
        sync.push()
        assertThat(drive.files.values.count { it.name == "streamvault_progress_me.json" }).isEqualTo(1)
    }

    @Test
    fun `requests are delegated to the scheduler`() {
        sync.requestPush(true)
        sync.requestPush(false)
        sync.requestPull()
        sync.setPeriodicPull(true)
        assertThat(scheduler.pushes).containsExactly(true, false).inOrder()
        assertThat(scheduler.pulls).isEqualTo(1)
        assertThat(scheduler.periodic).isTrue()
    }

    @Test
    fun `nothing is queued while signed out or with the switch off`() {
        drive.signedIn = false
        sync.requestPush(true)
        sync.requestPull(force = true)
        drive.signedIn = true
        settings.flow.value = false
        sync.requestPush(true)
        sync.requestPull(force = true)
        assertThat(scheduler.pushes).isEmpty()
        assertThat(scheduler.pulls).isEqualTo(0)
    }

    // ---- episodes of a series never opened here ----

    @Test
    fun `pull loads the episode list of a series never opened here and then applies the episode`() = runTest {
        resolved = null
        val target = ResolvedHistoryTarget(contentId = 300, seriesId = 30, title = "Ep", posterUrl = null, streamUrl = "http://example.com/e.mkv")
        onSeriesLoaded = { resolved = target }
        stubApply(1)
        val id = drive.put("streamvault_progress_other.json", now - 10, remoteFile(listOf(remoteEpisode())))
        assertThat(sync.pull()).isEqualTo(Result.success(1))
        assertThat(seriesLoads).containsExactly("7:9")
        val captured = org.mockito.kotlin.argumentCaptor<List<RemoteProgressChange>>()
        verify(history).applyRemoteProgress(captured.capture(), any())
        val upsert = captured.firstValue.single() as RemoteProgressChange.Upsert
        assertThat(upsert.candidate.contentId).isEqualTo(300)
        assertThat(upsert.candidate.seriesId).isEqualTo(30)
        assertThat(state.markers).containsKey(id)
        assertThat(logs.single()).contains("unresolved=0 seriesLoaded=1")
    }

    @Test
    fun `pull loads each series once for all its episodes and never loads for a movie`() = runTest {
        resolved = null
        drive.put(
            "streamvault_progress_other.json", now - 10,
            remoteFile(listOf(remoteEpisode("55"), remoteEpisode("56"), remoteEntry()))
        )
        sync.pull()
        assertThat(seriesLoads).containsExactly("7:9")
        assertThat(logs.single()).contains("unresolved=3 seriesLoaded=1")
    }

    @Test
    fun `a series whose episode still matches nothing is not loaded again on the next pull`() = runTest {
        resolved = null
        val id = drive.put("streamvault_progress_other.json", now - 10, remoteFile(listOf(remoteEpisode())))
        sync.pull()
        sync.pull()
        assertThat(seriesLoads).hasSize(1)
        // The file itself is still read again, so the episode arrives once the catalog has it.
        assertThat(state.markers).doesNotContainKey(id)
        assertThat(logs.last()).contains("unresolved=1 seriesLoaded=0")
    }

    @Test
    fun `pull loads at most ten series per pull, newest progress first`() = runTest {
        resolved = null
        val episodes = (1..12).map { remoteEpisode(remoteId = "$it", seriesId = "s$it", watchedAt = now - 1000L * it) }
        drive.put("streamvault_progress_other.json", now - 10, remoteFile(episodes.reversed()))
        sync.pull()
        assertThat(seriesLoads).containsExactlyElementsIn((1..10).map { "7:s$it" }).inOrder()
    }

    @Test
    fun `a provider that fails to load a series does not fail the pull`() = runTest {
        resolved = null
        onSeriesLoaded = { throw java.io.IOException("provider down") }
        drive.put("streamvault_progress_other.json", now - 10, remoteFile(listOf(remoteEpisode())))
        assertThat(sync.pull()).isEqualTo(Result.success(0))
        assertThat(logs.single()).contains("unresolved=1 seriesLoaded=1")
    }

    // ---- clocks, removals of unknown titles, provider added again ----

    @Test
    fun `pull corrects times from a device whose clock runs ahead`() = runTest {
        // The other device's clock is a year ahead: it stamped the viewing and the file a year in the future.
        val year = 365 * day
        val uploadedAt = now - 60_000
        val entry = remoteEntry().copy(lastWatchedAt = uploadedAt + year - 5_000)
        val file = WatchProgressFileCodec.encode(
            WatchProgressFile("other", "Other", writtenAt = uploadedAt + year, entries = listOf(entry), removed = emptyList())
        )
        drive.put("streamvault_progress_other.json", uploadedAt, file)
        stubApply(1)
        sync.pull()
        val captured = org.mockito.kotlin.argumentCaptor<List<RemoteProgressChange>>()
        verify(history).applyRemoteProgress(captured.capture(), any())
        val upsert = captured.firstValue.single() as RemoteProgressChange.Upsert
        assertThat(upsert.candidate.lastWatchedAt).isEqualTo(uploadedAt - 5_000)
    }

    @Test
    fun `push from a slow clock publishes times on Google's clock`() = runTest {
        val slow = 3L * 60 * 60 * 1000
        drive.serverNow = now + slow
        stubPush(localHistory())
        sync.push()
        val written = WatchProgressFileCodec.decode(drive.contents.values.single())!!
        assertThat(written.entries.single().lastWatchedAt).isEqualTo(now - 1000 + slow)
        assertThat(written.writtenAt).isEqualTo(now + slow)
        assertThat(state.clockOffset).isEqualTo(slow)

        // The same history again is not uploaded again.
        drive.uploads.clear()
        sync.push()
        assertThat(drive.uploads).isEmpty()
    }

    @Test
    fun `after a clock change the old correction is dropped and measured again before a pull`() = runTest {
        stubPush(localHistory())
        sync.push()
        // Measured while the clock was three hours fast; it is right now.
        state.clockOffset = -3 * 60 * 60 * 1000L
        drive.uploads.clear()

        sync.onDeviceClockChanged()

        assertThat(state.clockOffset).isEqualTo(0)
        assertThat(scheduler.pushes).containsExactly(true)
        stubApply(0)
        sync.pull()
        assertThat(drive.uploads).hasSize(1)
        assertThat(state.hash).isNotEmpty()
    }

    @Test
    fun `a clock change with no stored correction changes nothing`() = runTest {
        stubPush(localHistory())
        sync.push()
        val hash = state.hash

        sync.onDeviceClockChanged()

        assertThat(state.hash).isEqualTo(hash)
        assertThat(scheduler.pushes).isEmpty()
    }

    @Test
    fun `pull puts remote times on a slow local clock`() = runTest {
        val slow = 3L * 60 * 60 * 1000
        state.clockOffset = slow
        // Watched on another device an hour ago, which this device's clock would have called four hours ago.
        val entry = remoteEntry().copy(lastWatchedAt = now + slow - 3_600_000)
        drive.put("streamvault_progress_other.json", now + slow, remoteFile(listOf(entry)))
        stubApply(1)
        sync.pull()
        val captured = org.mockito.kotlin.argumentCaptor<List<RemoteProgressChange>>()
        verify(history).applyRemoteProgress(captured.capture(), any())
        val upsert = captured.firstValue.single() as RemoteProgressChange.Upsert
        assertThat(upsert.candidate.lastWatchedAt).isEqualTo(now - 3_600_000)
    }

    @Test
    fun `pull keeps a removal of a title that is not in this device's catalog`() = runTest {
        resolved = null
        stubApply(0)
        val id = drive.put(
            "streamvault_progress_other.json", now - 10,
            remoteFile(entries = emptyList(), removed = listOf(SyncedProgressRemoval(key, ContentType.MOVIE, "1", null, now - 20)))
        )
        sync.pull()
        val captured = org.mockito.kotlin.argumentCaptor<List<RemoteProgressChange>>()
        verify(history).applyRemoteProgress(captured.capture(), any())
        assertThat(captured.firstValue.single())
            .isEqualTo(RemoteProgressChange.Remove(7, ContentType.MOVIE, null, now - 20, remoteContentId = "1"))
        assertThat(state.markers).containsKey(id)
    }

    @Test
    fun `pull downloads again when a provider was deleted and added again`() = runTest {
        stubApply(1)
        drive.put("streamvault_progress_other.json", now - 10, remoteFile())
        sync.pull()
        drive.downloads.clear()
        // Same server and user, so the same shared key, but a new local id and an empty history.
        providers = listOf(provider.copy(id = 12))
        sync.pull()
        assertThat(drive.downloads).hasSize(1)
    }
}
