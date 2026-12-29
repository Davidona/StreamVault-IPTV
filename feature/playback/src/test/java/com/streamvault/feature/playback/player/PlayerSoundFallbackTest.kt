package com.streamvault.feature.playback.player

import com.google.common.truth.Truth.assertThat
import com.streamvault.feature.playback.cast.CastConnectionState
import com.streamvault.feature.playback.player.overlay.ChannelInfoPanel
import com.streamvault.feature.playback.player.overlay.TvTrackSheetRowKind
import com.streamvault.feature.playback.player.overlay.tvTrackSheetRows
import com.streamvault.player.AppDecodedAudioFormat
import com.streamvault.player.PlayerEngine
import com.streamvault.player.PlayerTrack
import com.streamvault.player.SoundFallback
import com.streamvault.player.TrackType
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.mock
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever

class PlayerSoundFallbackTest {

    private val engine: PlayerEngine = mock()
    private val fallback = SoundFallback(AppDecodedAudioFormat.DOLBY_DIGITAL_PLUS, isSaved = false)
    private val tracks = listOf(
        PlayerTrack("aac", "AAC", null, TrackType.AUDIO, isSelected = false, mimeType = "audio/mp4a-latm"),
        PlayerTrack("eac3", "Dolby", null, TrackType.AUDIO, isSelected = true, mimeType = "audio/eac3")
    )

    private fun viewModel(cast: CastConnectionState): PlayerViewModel {
        val viewModel: PlayerViewModel = mock()
        whenever(viewModel.playerEngine).thenReturn(engine)
        whenever(viewModel.castControlsState).thenReturn(MutableStateFlow(cast))
        whenever(engine.soundFallback("audio/eac3")).thenReturn(fallback)
        return viewModel
    }

    @Test
    fun `the offer follows the selected track`() {
        assertThat(viewModel(CastConnectionState.DISCONNECTED).soundFallback(tracks)).isEqualTo(fallback)
    }

    @Test
    fun `nothing is offered while casting`() {
        assertThat(viewModel(CastConnectionState.CONNECTED).soundFallback(tracks)).isNull()
    }

    @Test
    fun `choosing the row saves an offer and undoes a saved one`() {
        val viewModel = viewModel(CastConnectionState.DISCONNECTED)

        viewModel.toggleSoundFallback(fallback)
        verify(engine).setSoundFallback(fallback.format, true)

        viewModel.toggleSoundFallback(fallback.copy(isSaved = true))
        verify(engine).setSoundFallback(fallback.format, false)
    }

    @Test
    fun `the TV audio sheet has the row only when there is an offer`() {
        fun kinds(offered: Boolean) =
            tvTrackSheetRows(ChannelInfoPanel.AUDIO, tracks, false, false, offered).map { it.kind }

        assertThat(kinds(offered = true).last()).isEqualTo(TvTrackSheetRowKind.SOUND_FALLBACK)
        assertThat(kinds(offered = false)).doesNotContain(TvTrackSheetRowKind.SOUND_FALLBACK)
    }
}
