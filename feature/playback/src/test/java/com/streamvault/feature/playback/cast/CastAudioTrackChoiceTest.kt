package com.streamvault.feature.playback.cast

import com.google.android.gms.cast.MediaInfo
import com.google.android.gms.cast.MediaLoadRequestData
import com.google.android.gms.cast.framework.CastContext
import com.google.android.gms.cast.framework.CastSession
import com.google.android.gms.cast.framework.SessionManager
import com.google.android.gms.cast.framework.media.RemoteMediaClient
import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.PlaybackHistory
import com.streamvault.domain.model.StreamInfo
import com.streamvault.domain.repository.DownloadManager
import com.streamvault.domain.util.LivePlaybackSessionRegistry
import com.streamvault.feature.playback.api.CastMediaRequest
import com.streamvault.feature.playback.api.CastUrlRewriter
import com.streamvault.player.castbridge.CastAudioBridge
import com.streamvault.player.castbridge.CastBridgeAudioTrack
import com.streamvault.player.castbridge.CastBridgeRequest
import com.streamvault.player.castbridge.CastBridgeResource
import com.streamvault.player.castbridge.CastBridgeSession
import com.streamvault.player.castbridge.CastBridgeState
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.any
import org.mockito.kotlin.argThat
import org.mockito.kotlin.atLeastOnce
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.mock
import org.mockito.kotlin.verifyBlocking
import org.mockito.kotlin.whenever
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class CastAudioTrackChoiceTest {

    private val languages = listOf("en", "en", "fr")

    private inner class FakeSession(val request: CastBridgeRequest) : CastBridgeSession {
        override val state = MutableStateFlow(nextState)
        override val isLive = request.isLive
        override val audioTracks = MutableStateFlow(
            languages.mapIndexed { index, language ->
                val id = "track$index"
                CastBridgeAudioTrack(
                    id = id,
                    formatId = id,
                    language = language,
                    label = null,
                    isSelected = id == (request.audioTrack?.id ?: "track0")
                )
            }
        )
        @Volatile var stopped = false
        override fun read(name: String): CastBridgeResource? = null
        override fun stop() {
            stopped = true
        }
    }

    private var nextState: CastBridgeState = CastBridgeState.Ready
    private val sessions = CopyOnWriteArrayList<FakeSession>()
    /** Conversions that were running when another one started. */
    private var overlaps = 0
    private val loads = CopyOnWriteArrayList<MediaLoadRequestData>()
    private var released = 0

    private val bridge = object : CastAudioBridge {
        override fun start(request: CastBridgeRequest): CastBridgeSession {
            overlaps += sessions.count { !it.stopped }
            return FakeSession(request).also { sessions += it }
        }
    }
    private val client: RemoteMediaClient = mock()
    private val progressSaver: CastProgressSaver = mock()
    private lateinit var manager: CastManager

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        whenever(client.load(any<MediaLoadRequestData>())).thenAnswer {
            loads += it.getArgument<MediaLoadRequestData>(0)
            mock<com.google.android.gms.common.api.PendingResult<RemoteMediaClient.MediaChannelResult>>()
        }
        whenever(client.mediaInfo).thenAnswer { loads.lastOrNull()?.mediaInfo as MediaInfo? }
        val session: CastSession = mock {
            on { isConnected } doReturn true
            on { remoteMediaClient } doReturn client
        }
        val sessionManager: SessionManager = mock { on { currentCastSession } doReturn session }
        val castContext: CastContext = mock { on { this.sessionManager } doReturn sessionManager }
        val rewriter = object : CastUrlRewriter {
            override suspend fun rewrite(request: CastMediaRequest): String = request.url
        }
        val subtitles: CastSubtitlePreparer = mock { onBlocking { prepare(any()) } doReturn emptyList() }
        manager = CastManager(
            RuntimeEnvironment.getApplication(),
            rewriter,
            subtitles,
            bridge,
            CastMediaServer { "127.0.0.1" },
            object : CastBridgeForegroundController {
                override fun start(receiverName: String?) = Unit
                override fun stop() = Unit
            },
            LivePlaybackSessionRegistry(),
            mock<DownloadManager>(),
            progressSaver
        )
        set("castContext", castContext)
        set("initialized", true)
    }

    @After
    fun tearDown() {
        manager.stopMedia()
        Dispatchers.resetMain()
    }

    private fun set(field: String, value: Any) {
        CastManager::class.java.getDeclaredField(field).apply { isAccessible = true }.set(manager, value)
    }

    private fun await(condition: () -> Boolean) {
        val end = System.currentTimeMillis() + 5_000
        while (!condition()) {
            check(System.currentTimeMillis() < end) { "timed out" }
            Thread.sleep(5)
        }
    }

    private val request = CastMediaRequest(
        url = "http://provider.test/film.m3u8",
        title = "Film",
        mimeType = CastMediaRequestFactory.MIME_HLS,
        isLive = false,
        startPositionMs = 10_000L
    )
    private val item = PlaybackHistory(
        contentId = 7L,
        contentType = ContentType.MOVIE,
        providerId = 1L,
        title = "Film",
        streamUrl = "http://provider.test/film.m3u8",
        totalDurationMs = 3_600_000L
    )

    private fun cast(convert: Boolean = true, live: Boolean = false) = runBlocking {
        manager.startCasting(
            request = request.copy(isLive = live, startPositionMs = if (live) 0L else 10_000L),
            bridge = CastAudioBridgeSource(
                streamInfo = StreamInfo(url = request.url),
                durationMs = 3_600_000L.takeUnless { live },
                audioLanguage = "en",
                releaseLocalPlayback = {}
            ).takeIf { convert },
            progressItem = item.takeUnless { live },
            itemKey = "movie:7"
        )
    }

    private fun choose(id: String, itemKey: String = "movie:7") =
        manager.selectAudioTrack(id, itemKey) { released++ }

    private fun marked() = manager.audioTracks.value.filter { it.isSelected }.map { it.id }

    @Test
    fun `a converted cast lists the tracks and marks the one being cast`() {
        cast()

        await { manager.audioTracks.value.size == 3 }
        assertThat(marked()).containsExactly("track0")
    }

    @Test
    fun `another track of the same language restarts the conversion where the TV is`() {
        cast()
        await { manager.audioTracks.value.isNotEmpty() }
        whenever(client.approximateStreamPosition).thenReturn(90_000L)

        assertThat(choose("track1")).isTrue()
        await { loads.size == 2 }

        assertThat(sessions).hasSize(2)
        assertThat(sessions[0].stopped).isTrue()
        assertThat(overlaps).isEqualTo(0)
        assertThat(sessions[1].request.audioTrack?.id).isEqualTo("track1")
        assertThat(sessions[1].request.startPositionMs).isEqualTo(90_000L)
        assertThat(loads[1].currentTime).isEqualTo(90_000L)
        assertThat(released).isEqualTo(1)
        assertThat(marked()).containsExactly("track1")
        verifyBlocking(progressSaver, atLeastOnce()) { save(argThat { resumePositionMs == 90_000L }) }
    }

    @Test
    fun `a live cast restarts at the live edge`() {
        cast(live = true)
        await { manager.audioTracks.value.isNotEmpty() }
        whenever(client.approximateStreamPosition).thenReturn(90_000L)

        choose("track2")
        await { loads.size == 2 }

        assertThat(sessions[1].request.startPositionMs).isEqualTo(0L)
    }

    @Test
    fun `quick choices end on the last one with one connection`() {
        cast()
        await { manager.audioTracks.value.isNotEmpty() }
        whenever(client.approximateStreamPosition).thenReturn(90_000L)
        nextState = CastBridgeState.Starting

        choose("track1")
        // The receiver lost its stream meanwhile.
        whenever(client.approximateStreamPosition).thenReturn(0L)
        choose("track2")
        await { sessions.size == 3 }
        sessions[2].state.value = CastBridgeState.Ready
        await { loads.size == 2 }

        assertThat(sessions[2].request.audioTrack?.id).isEqualTo("track2")
        assertThat(sessions[2].request.startPositionMs).isEqualTo(90_000L)
        assertThat(sessions.map { it.stopped }).containsExactly(true, true, false).inOrder()
        assertThat(overlaps).isEqualTo(0)
        assertThat(marked()).containsExactly("track2")
    }

    @Test
    fun `the track being cast and another item's choice change nothing`() {
        cast()
        await { manager.audioTracks.value.isNotEmpty() }

        assertThat(choose("track0")).isFalse()
        assertThat(choose("track1", itemKey = "movie:8")).isFalse()
        assertThat(sessions).hasSize(1)
    }

    @Test
    fun `a direct cast has no tracks to choose`() {
        cast(convert = false)

        assertThat(manager.audioTracks.value).isEmpty()
        assertThat(choose("track1")).isFalse()
        assertThat(loads).hasSize(1)
        assertThat(released).isEqualTo(0)
    }
}
