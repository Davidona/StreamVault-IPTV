package com.streamvault.feature.playback.player

import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.ContentType
import com.streamvault.feature.playback.cast.CastPlaybackReportMode
import com.streamvault.feature.playback.cast.castAudioMenuTracks
import com.streamvault.player.PlayerEngine
import com.streamvault.player.castbridge.CastBridgeAudioTrack
import java.util.Locale
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever

class PlayerCastAudioTrackTest {

    private val engine: PlayerEngine = mock()
    private val cast: PlayerCastCoordinator = mock()

    private fun track(id: String, language: String? = "en", mimeType: String? = null, channels: Int = 0) =
        CastBridgeAudioTrack(id, id, language, null, mimeType, channels)

    private fun viewModel(tracks: List<CastBridgeAudioTrack>): PlayerViewModel {
        whenever(cast.audioTracks).thenReturn(MutableStateFlow(tracks))
        whenever(engine.availableAudioTracks).thenReturn(MutableStateFlow(emptyList()))
        val viewModel: PlayerViewModel = mock()
        whenever(viewModel.playerCastCoordinator).thenReturn(cast)
        whenever(viewModel.playerEngine).thenReturn(engine)
        whenever(viewModel.castingFromThisPlayer).thenReturn(true)
        whenever(viewModel.currentContentType).thenReturn(ContentType.MOVIE)
        whenever(viewModel.isSingleStreamFlow).thenReturn(MutableStateFlow(false))
        return viewModel
    }

    @Test
    fun `during a converted cast a choice restarts the conversion, not the phone's player`() {
        val viewModel = viewModel(listOf(track("a"), track("b")))
        whenever(cast.selectAudioTrack(eq("b"), anyOrNull(), any())).thenReturn(true)

        viewModel.selectAudioTrack("b")

        verify(cast).selectAudioTrack(eq("b"), anyOrNull(), any())
        verify(viewModel).castPlaybackReportMode = CastPlaybackReportMode.SUCCESS_AND_FAILURE
        verify(engine, never()).selectAudioTrack(any())
    }

    @Test
    fun `a direct cast keeps choosing on the phone's player`() {
        val viewModel = viewModel(emptyList())

        viewModel.selectAudioTrack("a")

        verify(engine).selectAudioTrack("a")
        verify(cast, never()).selectAudioTrack(any(), anyOrNull(), any())
    }

    @Test
    fun `tracks of one language read differently in the menu`() {
        fun names(vararg tracks: CastBridgeAudioTrack) =
            castAudioMenuTracks(tracks.toList(), Locale.ENGLISH) { "Audio $it" }.map { it.name }

        assertThat(names(track("a", mimeType = "audio/ac3", channels = 6), track("b", mimeType = "audio/mpeg-L2", channels = 2)))
            .containsExactly("English (AC-3 5.1)", "English (MP2 2.0)").inOrder()
        assertThat(names(track("a"), track("b"), track("c", language = null)))
            .containsExactly("English 1", "English 2", "Audio 3").inOrder()
    }
}
