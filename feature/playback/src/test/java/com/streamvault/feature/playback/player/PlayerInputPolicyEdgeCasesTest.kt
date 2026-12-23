package com.streamvault.feature.playback.player

import com.google.common.truth.Truth.assertThat
import org.junit.Test

/** Catch-up, media key and modal edge cases that complement [PlayerInputPolicyTest]. */
class PlayerInputPolicyEdgeCasesTest {

    private fun state(
        contentType: String = "LIVE",
        isCatchUpPlayback: Boolean = false,
        isRtl: Boolean = false,
        nextEpisodeCountdownVisible: Boolean = false,
        showChannelListOverlay: Boolean = false,
        showChannelInfoOverlay: Boolean = false,
        channelInfoSubPanelOpen: Boolean = false,
        showDiagnostics: Boolean = false,
        showTrackSelection: Boolean = false,
        showControls: Boolean = false,
        canOpenEpisodePicker: Boolean = false
    ) = PlayerInputState(
        contentType = contentType,
        isCatchUpPlayback = isCatchUpPlayback,
        isRtl = isRtl,
        nextEpisodeCountdownVisible = nextEpisodeCountdownVisible,
        showChannelListOverlay = showChannelListOverlay,
        showChannelInfoOverlay = showChannelInfoOverlay,
        channelInfoSubPanelOpen = channelInfoSubPanelOpen,
        showDiagnostics = showDiagnostics,
        showTrackSelection = showTrackSelection,
        showControls = showControls,
        canOpenEpisodePicker = canOpenEpisodePicker
    )

    private fun action(state: PlayerInputState, key: PlayerInputKey) = playerInputDecision(state, key).action

    @Test
    fun `catch-up up and down toggle controls and never change channel`() {
        val catchUp = state(isCatchUpPlayback = true)

        assertThat(action(catchUp, PlayerInputKey.DpadUp)).isEqualTo(PlayerInputAction.ToggleControls)
        assertThat(action(catchUp, PlayerInputKey.DpadDown)).isEqualTo(PlayerInputAction.ToggleControls)
    }

    @Test
    fun `catch-up up opens the episode picker only when one is available`() {
        val catchUp = state(isCatchUpPlayback = true, canOpenEpisodePicker = true)

        assertThat(action(catchUp, PlayerInputKey.DpadUp)).isEqualTo(PlayerInputAction.ShowEpisodePicker)
        assertThat(action(catchUp, PlayerInputKey.DpadDown)).isEqualTo(PlayerInputAction.ToggleControls)
    }

    @Test
    fun `catch-up dedicated channel keys still switch channel`() {
        val catchUp = state(isCatchUpPlayback = true)

        assertThat(action(catchUp, PlayerInputKey.ChannelUp)).isEqualTo(PlayerInputAction.PlayNext)
        assertThat(action(catchUp, PlayerInputKey.ChannelDown)).isEqualTo(PlayerInputAction.PlayPrevious)
    }

    @Test
    fun `catch-up left and right seek instead of opening live overlays`() {
        val catchUp = state(isCatchUpPlayback = true)

        assertThat(action(catchUp, PlayerInputKey.DpadLeft)).isEqualTo(PlayerInputAction.SeekBackward)
        assertThat(action(catchUp, PlayerInputKey.DpadRight)).isEqualTo(PlayerInputAction.SeekForward)
    }

    @Test
    fun `catch-up seek directions flip in a right to left layout`() {
        val catchUp = state(isCatchUpPlayback = true, isRtl = true)

        assertThat(action(catchUp, PlayerInputKey.DpadLeft)).isEqualTo(PlayerInputAction.SeekForward)
        assertThat(action(catchUp, PlayerInputKey.DpadRight)).isEqualTo(PlayerInputAction.SeekBackward)
    }

    @Test
    fun `catch-up center toggles controls rather than opening channel info`() {
        assertThat(action(state(isCatchUpPlayback = true), PlayerInputKey.DpadCenter))
            .isEqualTo(PlayerInputAction.ToggleControls)
        assertThat(action(state(isCatchUpPlayback = true, showControls = true), PlayerInputKey.DpadCenter))
            .isEqualTo(PlayerInputAction.Pass)
    }

    @Test
    fun `media next on catch-up passes instead of zapping or skipping an episode`() {
        assertThat(action(state(isCatchUpPlayback = true), PlayerInputKey.MediaNext))
            .isEqualTo(PlayerInputAction.Pass)
    }

    @Test
    fun `media next and previous are consumed while the channel info panel is open`() {
        val panel = state(showChannelInfoOverlay = true, channelInfoSubPanelOpen = true)

        assertThat(action(panel, PlayerInputKey.MediaNext)).isEqualTo(PlayerInputAction.Consume)
        assertThat(action(panel, PlayerInputKey.MediaPrevious)).isEqualTo(PlayerInputAction.Consume)
    }

    @Test
    fun `media previous and guide pass for vod`() {
        val vod = state(contentType = "MOVIE")

        assertThat(action(vod, PlayerInputKey.MediaPrevious)).isEqualTo(PlayerInputAction.Pass)
        assertThat(action(vod, PlayerInputKey.Guide)).isEqualTo(PlayerInputAction.Pass)
    }

    @Test
    fun `channel keys on vod pass and on live with diagnostics are consumed`() {
        assertThat(action(state(contentType = "MOVIE"), PlayerInputKey.ChannelUp)).isEqualTo(PlayerInputAction.Pass)
        assertThat(action(state(showDiagnostics = true), PlayerInputKey.ChannelDown))
            .isEqualTo(PlayerInputAction.Consume)
    }

    @Test
    fun `info toggles controls for vod`() {
        assertThat(action(state(contentType = "MOVIE"), PlayerInputKey.Info))
            .isEqualTo(PlayerInputAction.ToggleControls)
    }

    @Test
    fun `back leaves through the back path and media stop ends playback`() {
        assertThat(action(state(), PlayerInputKey.Back)).isEqualTo(PlayerInputAction.DelegateBack)
        assertThat(action(state(), PlayerInputKey.MediaStop)).isEqualTo(PlayerInputAction.StopPlayback)
        assertThat(action(state(contentType = "MOVIE"), PlayerInputKey.MediaStop))
            .isEqualTo(PlayerInputAction.StopPlayback)
    }

    @Test
    fun `next episode countdown consumes vertical and skip keys and only back cancels it`() {
        val countdown = state(contentType = "SERIES_EPISODE", nextEpisodeCountdownVisible = true)

        assertThat(action(countdown, PlayerInputKey.Back)).isEqualTo(PlayerInputAction.CancelAutoPlay)
        assertThat(action(countdown, PlayerInputKey.MediaNext)).isEqualTo(PlayerInputAction.Consume)
        assertThat(action(countdown, PlayerInputKey.DpadUp)).isEqualTo(PlayerInputAction.Consume)
    }

    @Test
    fun `next episode countdown lets transport and seek keys through`() {
        val countdown = state(contentType = "SERIES_EPISODE", nextEpisodeCountdownVisible = true)

        assertThat(action(countdown, PlayerInputKey.MediaPlayPause)).isEqualTo(PlayerInputAction.TogglePlayback)
        assertThat(action(countdown, PlayerInputKey.MediaPlay)).isEqualTo(PlayerInputAction.Play)
        assertThat(action(countdown, PlayerInputKey.MediaPause)).isEqualTo(PlayerInputAction.Pause)
        assertThat(action(countdown, PlayerInputKey.MediaFastForward)).isEqualTo(PlayerInputAction.SeekForward)
        assertThat(action(countdown, PlayerInputKey.MediaRewind)).isEqualTo(PlayerInputAction.SeekBackward)
    }

    @Test
    fun `next episode countdown lets the buttons own left right and select`() {
        val countdown = state(contentType = "SERIES_EPISODE", nextEpisodeCountdownVisible = true)

        listOf(
            PlayerInputKey.DpadLeft,
            PlayerInputKey.DpadRight,
            PlayerInputKey.DpadCenter,
            PlayerInputKey.Enter,
            PlayerInputKey.NumpadEnter
        ).forEach { key ->
            assertThat(action(countdown, key)).isEqualTo(PlayerInputAction.Pass)
        }
    }

    @Test
    fun `an open track selection closes on back and consumes media keys`() {
        val modal = state(showTrackSelection = true)

        assertThat(action(modal, PlayerInputKey.Back))
            .isEqualTo(PlayerInputAction.CloseStopIdleTimersAndTrackSelection)
        assertThat(action(modal, PlayerInputKey.MediaPlayPause)).isEqualTo(PlayerInputAction.Consume)
        assertThat(action(modal, PlayerInputKey.DpadDown)).isEqualTo(PlayerInputAction.Pass)
    }

    @Test
    fun `preview treats diagonal channel keys like up and down`() {
        val live = state()

        assertThat(playerPreviewInputDecision(live, PlayerInputKey.DpadUpRight).action)
            .isEqualTo(PlayerInputAction.PlayNext)
        assertThat(playerPreviewInputDecision(live, PlayerInputKey.DpadDownLeft).action)
            .isEqualTo(PlayerInputAction.PlayPrevious)
        assertThat(playerPreviewInputDecision(live, PlayerInputKey.MediaPlayPause).action)
            .isEqualTo(PlayerInputAction.Pass)
    }

    @Test
    fun `preview does not zap while the channel info sub panel is open`() {
        val panel = state(showChannelInfoOverlay = true, channelInfoSubPanelOpen = true)

        assertThat(playerPreviewInputDecision(panel, PlayerInputKey.DpadUp).action)
            .isEqualTo(PlayerInputAction.Pass)
    }

    @Test
    fun `event time decision is built from a fresh snapshot for every key`() {
        var calls = 0
        val provider = {
            calls++
            state(contentType = if (calls == 1) "LIVE" else "MOVIE")
        }

        val first = playerInputDecisionAtEvent(provider, PlayerInputKey.Guide)
        val second = playerInputDecisionAtEvent(provider, PlayerInputKey.Guide)

        assertThat(first.action).isEqualTo(PlayerInputAction.OpenEpg)
        assertThat(second.action).isEqualTo(PlayerInputAction.Pass)
        assertThat(calls).isEqualTo(2)
    }

    @Test
    fun `digits on catch-up still feed numeric channel entry`() {
        assertThat(action(state(isCatchUpPlayback = true), PlayerInputKey.Digit(0)))
            .isEqualTo(PlayerInputAction.InputNumericDigit(0))
    }

    @Test
    fun `channel list overlay interaction is reported to keep it open`() {
        val decision = playerInputDecision(state(showChannelListOverlay = true), PlayerInputKey.DpadDown)

        assertThat(decision.action).isEqualTo(PlayerInputAction.Pass)
        assertThat(decision.notifyLiveOverlayInteraction).isTrue()
    }
}
