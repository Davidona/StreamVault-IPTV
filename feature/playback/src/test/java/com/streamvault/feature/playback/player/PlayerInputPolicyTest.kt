package com.streamvault.feature.playback.player

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class PlayerInputPolicyTest {

    @Test
    fun `a tap opens the live overlay and the next tap closes it`() {
        assertThat(tap()).isEqualTo(PlayerTapAction.OPEN_CHANNEL_INFO)
        assertThat(tap(channelInfoOnTop = true, anyOverlayVisible = true))
            .isEqualTo(PlayerTapAction.CLOSE_CHANNEL_INFO)
    }

    @Test
    fun `a tap under another overlay does nothing`() {
        assertThat(tap(anyOverlayVisible = true)).isEqualTo(PlayerTapAction.NONE)
        assertThat(tap(isLiveTv = false, anyOverlayVisible = true, showControls = true))
            .isEqualTo(PlayerTapAction.NONE)
    }

    @Test
    fun `a tap toggles the controls of videos and replays`() {
        assertThat(tap(isLiveTv = false)).isEqualTo(PlayerTapAction.TOGGLE_CONTROLS)
        assertThat(tap(isLiveTv = false, showControls = true)).isEqualTo(PlayerTapAction.TOGGLE_CONTROLS)
        assertThat(tap(showControls = true)).isEqualTo(PlayerTapAction.TOGGLE_CONTROLS)
    }

    private fun tap(
        isLiveTv: Boolean = true,
        channelInfoOnTop: Boolean = false,
        anyOverlayVisible: Boolean = false,
        showControls: Boolean = false
    ) = playerTapAction(isLiveTv, channelInfoOnTop, anyOverlayVisible, showControls)

    @Test
    fun `preview zaps live channels and reports channel info interaction`() {
        val decision = playerPreviewInputDecision(
            state = liveState(showChannelInfoOverlay = true),
            key = PlayerInputKey.DpadUp
        )

        assertThat(decision.action).isEqualTo(PlayerInputAction.PlayNext)
        assertThat(decision.notifyLiveOverlayInteraction).isTrue()
    }

    @Test
    fun `catch-up dpad up and down show controls instead of zapping`() {
        val state = liveState(isCatchUpPlayback = true)

        assertThat(playerPreviewInputDecision(state, PlayerInputKey.DpadUp).action)
            .isEqualTo(PlayerInputAction.Pass)
        assertThat(playerPreviewInputDecision(state, PlayerInputKey.DpadDown).action)
            .isEqualTo(PlayerInputAction.Pass)
        assertThat(playerInputDecision(state, PlayerInputKey.DpadUp).action)
            .isEqualTo(PlayerInputAction.ToggleControls)
        assertThat(playerInputDecision(state, PlayerInputKey.DpadDown).action)
            .isEqualTo(PlayerInputAction.ToggleControls)
    }

    @Test
    fun `catch-up keeps dedicated channel keys as an explicit channel switch`() {
        val state = liveState(isCatchUpPlayback = true)

        assertThat(playerPreviewInputDecision(state, PlayerInputKey.ChannelUp).action)
            .isEqualTo(PlayerInputAction.Pass)
        assertThat(playerInputDecision(state, PlayerInputKey.ChannelUp).action)
            .isEqualTo(PlayerInputAction.PlayNext)
        assertThat(playerInputDecision(state, PlayerInputKey.ChannelDown).action)
            .isEqualTo(PlayerInputAction.PlayPrevious)
    }

    @Test
    fun `preview blocks zapping while a modal is visible`() {
        val decision = playerPreviewInputDecision(
            state = liveState(showSpeedSelection = true),
            key = PlayerInputKey.DpadUp
        )

        assertThat(decision).isEqualTo(PlayerInputDecision(PlayerInputAction.Pass))
    }

    @Test
    fun `preview ignores channel zapping for non-live content`() {
        val decision = playerPreviewInputDecision(
            state = liveState(contentType = "MOVIE"),
            key = PlayerInputKey.ChannelUp
        )

        assertThat(decision.action).isEqualTo(PlayerInputAction.Pass)
    }

    @Test
    fun `preview leaves vertical navigation to focused controls while controls are visible`() {
        val state = liveState(showControls = true)

        assertThat(playerPreviewInputDecision(state, PlayerInputKey.DpadUp).action)
            .isEqualTo(PlayerInputAction.Pass)
        assertThat(playerPreviewInputDecision(state, PlayerInputKey.DpadDown).action)
            .isEqualTo(PlayerInputAction.Pass)
    }

    @Test
    fun `focused controls keep vertical navigation while live controls are visible`() {
        val state = liveState(showControls = true)

        assertThat(playerInputDecision(state, PlayerInputKey.DpadUp).action)
            .isEqualTo(PlayerInputAction.Pass)
        assertThat(playerInputDecision(state, PlayerInputKey.DpadDown).action)
            .isEqualTo(PlayerInputAction.Pass)
    }

    @Test
    fun `focused controls keep horizontal navigation while live controls are visible`() {
        val state = liveState(showControls = true)

        assertThat(playerInputDecision(state, PlayerInputKey.DpadLeft).action)
            .isEqualTo(PlayerInputAction.Pass)
        assertThat(playerInputDecision(state, PlayerInputKey.DpadRight).action)
            .isEqualTo(PlayerInputAction.Pass)
    }

    @Test
    fun `resume prompt keeps horizontal keys from seeking`() {
        val state = liveState(contentType = "MOVIE", showResumePrompt = true)

        assertThat(playerInputDecision(state, PlayerInputKey.DpadLeft).action)
            .isEqualTo(PlayerInputAction.Pass)
        assertThat(playerInputDecision(state, PlayerInputKey.DpadRight).action)
            .isEqualTo(PlayerInputAction.Pass)
    }

    @Test
    fun `audio video offset leaves Back and directional keys alone`() {
        val state = liveState(showAudioVideoOffsetDialog = true)

        assertThat(playerInputDecision(state, PlayerInputKey.Back).action)
            .isEqualTo(PlayerInputAction.Pass)
        assertThat(playerInputDecision(state, PlayerInputKey.DpadRight).action)
            .isEqualTo(PlayerInputAction.Pass)
    }

    @Test
    fun `subtitle offset leaves Back and directional keys alone`() {
        val state = liveState(showSubtitleOffsetDialog = true)

        assertThat(playerInputDecision(state, PlayerInputKey.Back).action)
            .isEqualTo(PlayerInputAction.Pass)
        assertThat(playerInputDecision(state, PlayerInputKey.DpadRight).action)
            .isEqualTo(PlayerInputAction.Pass)
    }

    @Test
    fun `speed modal consumes unrelated keys but passes navigation`() {
        val state = liveState(showSpeedSelection = true)

        assertThat(playerInputDecision(state, PlayerInputKey.Back).action)
            .isEqualTo(PlayerInputAction.Pass)
        assertThat(playerInputDecision(state, PlayerInputKey.Info).action)
            .isEqualTo(PlayerInputAction.Consume)
        assertThat(playerInputDecision(state, PlayerInputKey.DpadCenter).action)
            .isEqualTo(PlayerInputAction.Pass)
    }

    @Test
    fun `center commits pending numeric live input before opening channel info`() {
        val decision = playerInputDecision(
            liveState(hasPendingNumericChannelInput = true),
            PlayerInputKey.DpadCenter
        )

        assertThat(decision.action).isEqualTo(PlayerInputAction.CommitNumericChannelInput)
    }

    @Test
    fun `event-time decision reads a pending numeric input that changed since the prior event`() {
        var hasPendingNumericInput = false
        val stateProvider = {
            liveState(hasPendingNumericChannelInput = hasPendingNumericInput)
        }

        assertThat(
            playerInputDecisionAtEvent(stateProvider, PlayerInputKey.DpadCenter).action
        ).isEqualTo(PlayerInputAction.OpenChannelInfo)

        hasPendingNumericInput = true

        assertThat(
            playerInputDecisionAtEvent(stateProvider, PlayerInputKey.DpadCenter).action
        ).isEqualTo(PlayerInputAction.CommitNumericChannelInput)
    }

    @Test
    fun `center opens or closes live channel info`() {
        assertThat(playerInputDecision(liveState(), PlayerInputKey.DpadCenter).action)
            .isEqualTo(PlayerInputAction.OpenChannelInfo)
        assertThat(
            playerInputDecision(
                liveState(showChannelInfoOverlay = true),
                PlayerInputKey.Enter
            ).action
        ).isEqualTo(PlayerInputAction.CloseChannelInfo)
    }

    @Test
    fun `center and info close the open channel info panel before the overlay`() {
        val state = liveState(showChannelInfoOverlay = true, channelInfoSubPanelOpen = true)

        assertThat(playerInputDecision(state, PlayerInputKey.DpadCenter).action)
            .isEqualTo(PlayerInputAction.CloseChannelInfoPanel)
        assertThat(playerInputDecision(state, PlayerInputKey.Enter).action)
            .isEqualTo(PlayerInputAction.CloseChannelInfoPanel)
        assertThat(playerInputDecision(state, PlayerInputKey.Info).action)
            .isEqualTo(PlayerInputAction.CloseChannelInfoPanel)
    }

    @Test
    fun `a stale subpanel flag does not swallow info or center`() {
        val state = liveState(showChannelInfoOverlay = false, channelInfoSubPanelOpen = true)

        assertThat(playerInputDecision(state, PlayerInputKey.Info).action)
            .isEqualTo(PlayerInputAction.OpenChannelInfo)
        assertThat(playerInputDecision(state, PlayerInputKey.DpadCenter).action)
            .isEqualTo(PlayerInputAction.OpenChannelInfo)
    }

    @Test
    fun `numpad enter remains unhandled like the original root key branch`() {
        assertThat(playerInputDecision(liveState(), PlayerInputKey.NumpadEnter).action)
            .isEqualTo(PlayerInputAction.Pass)
    }

    @Test
    fun `channel info overlay blocks up but allows down channel navigation without subpanel`() {
        val state = liveState(showChannelInfoOverlay = true)

        assertThat(playerInputDecision(state, PlayerInputKey.DpadUp).action)
            .isEqualTo(PlayerInputAction.Pass)
        assertThat(playerInputDecision(state, PlayerInputKey.DpadDown).action)
            .isEqualTo(PlayerInputAction.PlayPrevious)
    }

    @Test
    fun `left and right map channel list and EPG according to layout direction`() {
        assertThat(playerInputDecision(liveState(), PlayerInputKey.DpadLeft).action)
            .isEqualTo(PlayerInputAction.OpenChannelList)
        assertThat(playerInputDecision(liveState(), PlayerInputKey.DpadRight).action)
            .isEqualTo(PlayerInputAction.OpenEpg)
        assertThat(playerInputDecision(liveState(isRtl = true), PlayerInputKey.DpadLeft).action)
            .isEqualTo(PlayerInputAction.OpenEpg)
        assertThat(playerInputDecision(liveState(isRtl = true), PlayerInputKey.DpadRight).action)
            .isEqualTo(PlayerInputAction.OpenChannelList)
    }

    @Test
    fun `left opens categories from channel list and right stays in the category list`() {
        assertThat(
            playerInputDecision(
                liveState(showChannelListOverlay = true),
                PlayerInputKey.DpadLeft
            ).action
        ).isEqualTo(PlayerInputAction.OpenCategoryList)
        // #385: Right opens the focused category in the list; it must not open the guide over it.
        assertThat(
            playerInputDecision(
                liveState(showCategoryListOverlay = true),
                PlayerInputKey.DpadRight
            ).action
        ).isEqualTo(PlayerInputAction.Pass)
    }

    @Test
    fun `left and right seek when non-live overlays are absent`() {
        val state = liveState(contentType = "MOVIE")

        assertThat(playerInputDecision(state, PlayerInputKey.DpadLeft).action)
            .isEqualTo(PlayerInputAction.SeekBackward)
        assertThat(playerInputDecision(state, PlayerInputKey.DpadRight).action)
            .isEqualTo(PlayerInputAction.SeekForward)
        assertThat(playerInputDecision(state.copy(isRtl = true), PlayerInputKey.DpadLeft).action)
            .isEqualTo(PlayerInputAction.SeekForward)
    }

    @Test
    fun `up opens episode picker for eligible non-live content`() {
        val decision = playerInputDecision(
            liveState(contentType = "SERIES_EPISODE", canOpenEpisodePicker = true),
            PlayerInputKey.DpadUp
        )

        assertThat(decision.action).isEqualTo(PlayerInputAction.ShowEpisodePicker)
    }

    @Test
    fun `media guide info menu previous and mute map to typed actions`() {
        assertThat(playerInputDecision(liveState(), PlayerInputKey.MediaPlayPause).action)
            .isEqualTo(PlayerInputAction.TogglePlayback)
        assertThat(playerInputDecision(liveState(), PlayerInputKey.Guide).action)
            .isEqualTo(PlayerInputAction.OpenEpg)
        assertThat(playerInputDecision(liveState(), PlayerInputKey.Info).action)
            .isEqualTo(PlayerInputAction.OpenChannelInfo)
        assertThat(playerInputDecision(liveState(), PlayerInputKey.MediaPrevious).action)
            .isEqualTo(PlayerInputAction.ZapToLastChannel)
        assertThat(playerInputDecision(liveState(), PlayerInputKey.Mute(isRepeat = false)).action)
            .isEqualTo(PlayerInputAction.ToggleMute)
        assertThat(playerInputDecision(liveState(), PlayerInputKey.Mute(isRepeat = true)).action)
            .isEqualTo(PlayerInputAction.Consume)
    }

    @Test
    fun `menu opens and closes the live overlay instead of a second set of controls`() {
        val open = liveState().copy(showChannelInfoOverlay = true)

        assertThat(playerInputDecision(liveState(), PlayerInputKey.Menu).action)
            .isEqualTo(PlayerInputAction.OpenChannelInfo)
        assertThat(playerInputDecision(open, PlayerInputKey.Menu).action)
            .isEqualTo(PlayerInputAction.CloseChannelInfo)
        assertThat(playerInputDecision(open.copy(channelInfoSubPanelOpen = true), PlayerInputKey.Menu).action)
            .isEqualTo(PlayerInputAction.CloseChannelInfoPanel)
    }

    @Test
    fun `menu keeps toggling the controls for a replay, a movie and the phone layouts`() {
        listOf(
            liveState().copy(isCatchUpPlayback = true),
            liveState(contentType = "MOVIE"),
            liveState().copy(phoneControls = true)
        ).forEach { state ->
            assertThat(playerInputDecision(state, PlayerInputKey.Menu).action)
                .isEqualTo(PlayerInputAction.ToggleControls)
        }
    }

    @Test
    fun `discrete media keys map to typed actions`() {
        assertThat(playerInputDecision(liveState(), PlayerInputKey.MediaPlay).action)
            .isEqualTo(PlayerInputAction.Play)
        assertThat(playerInputDecision(liveState(), PlayerInputKey.MediaPause).action)
            .isEqualTo(PlayerInputAction.Pause)
        assertThat(playerInputDecision(liveState(), PlayerInputKey.MediaFastForward).action)
            .isEqualTo(PlayerInputAction.SeekForward)
        assertThat(playerInputDecision(liveState(), PlayerInputKey.MediaRewind).action)
            .isEqualTo(PlayerInputAction.SeekBackward)
        assertThat(playerInputDecision(liveState(), PlayerInputKey.MediaStop).action)
            .isEqualTo(PlayerInputAction.StopPlayback)
        assertThat(playerInputDecision(liveState(), PlayerInputKey.MediaNext).action)
            .isEqualTo(PlayerInputAction.PlayNext)
        assertThat(playerInputDecision(liveState(contentType = "SERIES_EPISODE"), PlayerInputKey.MediaNext).action)
            .isEqualTo(PlayerInputAction.PlayNextEpisode)
    }

    @Test
    fun `media stop ends playback whatever is open`() {
        val open = listOf(
            liveState(showControls = true),
            liveState(showClosePlaybackConfirmation = true),
            liveState().copy(showChannelListOverlay = true),
            liveState().copy(showEpgOverlay = true),
            liveState().copy(showTrackSelection = true),
            liveState().copy(showConnectionPrompt = true),
            liveState(contentType = "SERIES_EPISODE").copy(nextEpisodeCountdownVisible = true),
        )

        open.forEach { state ->
            assertThat(playerPreviewInputDecision(state, PlayerInputKey.MediaStop).action)
                .isEqualTo(PlayerInputAction.Pass)
            assertThat(playerInputDecision(state, PlayerInputKey.MediaStop).action)
                .isEqualTo(PlayerInputAction.StopPlayback)
        }
    }

    @Test
    fun `close playback confirmation leaves back alone and consumes other keys`() {
        val state = liveState(showClosePlaybackConfirmation = true)

        assertThat(playerInputDecision(state, PlayerInputKey.Back).action)
            .isEqualTo(PlayerInputAction.Pass)
        assertThat(playerInputDecision(state, PlayerInputKey.DpadCenter).action)
            .isEqualTo(PlayerInputAction.Pass)
        assertThat(playerInputDecision(state, PlayerInputKey.Info).action)
            .isEqualTo(PlayerInputAction.Consume)
    }

    @Test
    fun `preview passes while close playback confirmation is visible`() {
        val state = liveState(showClosePlaybackConfirmation = true)

        assertThat(playerPreviewInputDecision(state, PlayerInputKey.DpadUp).action)
            .isEqualTo(PlayerInputAction.Pass)
    }

    @Test
    fun `numeric digits become actions only for live content`() {
        assertThat(playerInputDecision(liveState(), PlayerInputKey.Digit(7)).action)
            .isEqualTo(PlayerInputAction.InputNumericDigit(7))
        assertThat(
            playerInputDecision(liveState(contentType = "MOVIE"), PlayerInputKey.Digit(7)).action
        ).isEqualTo(PlayerInputAction.Pass)
    }

    @Test
    fun `vod error panel lets dpad keys reach its buttons`() {
        val state = liveState(contentType = "MOVIE", showErrorOverlay = true)

        listOf(
            PlayerInputKey.DpadLeft,
            PlayerInputKey.DpadRight,
            PlayerInputKey.DpadUp,
            PlayerInputKey.DpadDown,
            PlayerInputKey.DpadCenter,
            PlayerInputKey.Enter
        ).forEach { key ->
            assertThat(playerInputDecision(state, key).action).isEqualTo(PlayerInputAction.Pass)
        }
        assertThat(playerInputDecision(state, PlayerInputKey.Back).action)
            .isEqualTo(PlayerInputAction.Pass)
    }

    @Test
    fun `vod without error panel still seeks on dpad left`() {
        assertThat(playerInputDecision(liveState(contentType = "MOVIE"), PlayerInputKey.DpadLeft).action)
            .isEqualTo(PlayerInputAction.SeekBackward)
    }

    @Test
    fun `live error panel keeps up and down zapping`() {
        val state = liveState(showErrorOverlay = true)

        assertThat(playerPreviewInputDecision(state, PlayerInputKey.DpadUp).action)
            .isEqualTo(PlayerInputAction.PlayNext)
        assertThat(playerInputDecision(state, PlayerInputKey.DpadRight).action)
            .isEqualTo(PlayerInputAction.Pass)
    }

    private fun liveState(
        contentType: String = "LIVE",
        isCatchUpPlayback: Boolean = false,
        isRtl: Boolean = false,
        nextEpisodeCountdownVisible: Boolean = false,
        showChannelListOverlay: Boolean = false,
        showCategoryListOverlay: Boolean = false,
        showEpgOverlay: Boolean = false,
        showChannelInfoOverlay: Boolean = false,
        channelInfoSubPanelOpen: Boolean = false,
        showDiagnostics: Boolean = false,
        showTrackSelection: Boolean = false,
        showVariantSelection: Boolean = false,
        showSpeedSelection: Boolean = false,
        showAudioVideoOffsetDialog: Boolean = false,
        showSubtitleOffsetDialog: Boolean = false,
        showStopPlaybackTimerDialog: Boolean = false,
        showIdleStandbyTimerDialog: Boolean = false,
        showProgramHistory: Boolean = false,
        showSplitDialog: Boolean = false,
        showEpisodePicker: Boolean = false,
        showControls: Boolean = false,
        hasPendingNumericChannelInput: Boolean = false,
        canOpenEpisodePicker: Boolean = false,
        showClosePlaybackConfirmation: Boolean = false,
        showResumePrompt: Boolean = false,
        showErrorOverlay: Boolean = false
    ) = PlayerInputState(
        contentType = contentType,
        isCatchUpPlayback = isCatchUpPlayback,
        isRtl = isRtl,
        nextEpisodeCountdownVisible = nextEpisodeCountdownVisible,
        showChannelListOverlay = showChannelListOverlay,
        showCategoryListOverlay = showCategoryListOverlay,
        showEpgOverlay = showEpgOverlay,
        showChannelInfoOverlay = showChannelInfoOverlay,
        channelInfoSubPanelOpen = channelInfoSubPanelOpen,
        showDiagnostics = showDiagnostics,
        showTrackSelection = showTrackSelection,
        showVariantSelection = showVariantSelection,
        showSpeedSelection = showSpeedSelection,
        showAudioVideoOffsetDialog = showAudioVideoOffsetDialog,
        showSubtitleOffsetDialog = showSubtitleOffsetDialog,
        showStopPlaybackTimerDialog = showStopPlaybackTimerDialog,
        showIdleStandbyTimerDialog = showIdleStandbyTimerDialog,
        showProgramHistory = showProgramHistory,
        showSplitDialog = showSplitDialog,
        showEpisodePicker = showEpisodePicker,
        showControls = showControls,
        hasPendingNumericChannelInput = hasPendingNumericChannelInput,
        canOpenEpisodePicker = canOpenEpisodePicker,
        showClosePlaybackConfirmation = showClosePlaybackConfirmation,
        showResumePrompt = showResumePrompt,
        showErrorOverlay = showErrorOverlay
    )
}
