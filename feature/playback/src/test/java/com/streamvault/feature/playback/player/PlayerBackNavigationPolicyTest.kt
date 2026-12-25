package com.streamvault.feature.playback.player

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class PlayerBackNavigationPolicyTest {

    @Test
    fun `numeric input has priority over every visible layer`() {
        val state = PlayerBackNavigationState(
            hasPendingNumericChannelInput = true,
            hasAutoPlayCountdown = true,
            showControls = true
        )

        assertThat(playerBackAction(state)).isEqualTo(PlayerBackAction.CLEAR_NUMERIC_CHANNEL_INPUT)
    }

    @Test
    fun `event-time Back decision sees numeric input added after the previous composition`() {
        var hasPendingNumericInput = false
        val stateProvider = {
            PlayerBackNavigationState(hasPendingNumericChannelInput = hasPendingNumericInput)
        }

        assertThat(playerBackActionAtEvent(stateProvider))
            .isEqualTo(PlayerBackAction.NAVIGATE_BACK)

        hasPendingNumericInput = true

        assertThat(playerBackActionAtEvent(stateProvider))
            .isEqualTo(PlayerBackAction.CLEAR_NUMERIC_CHANNEL_INPUT)
    }

    @Test
    fun `Back on a touch-locked player only shows the unlock button`() {
        val state = PlayerBackNavigationState(touchLocked = true, hasAutoPlayCountdown = true, showControls = true)

        assertThat(playerBackAction(state)).isEqualTo(PlayerBackAction.SHOW_UNLOCK_BUTTON)
    }

    @Test
    fun `dialogs close before live overlays`() {
        val state = PlayerBackNavigationState(
            showChannelInfoOverlay = true,
            showAudioVideoOffsetDialog = true
        )

        assertThat(playerBackAction(state)).isEqualTo(PlayerBackAction.CLOSE_AUDIO_VIDEO_OFFSET_DIALOG)
    }

    @Test
    fun `subtitle delay dialog closes before returning to playback`() {
        assertThat(playerBackAction(PlayerBackNavigationState(showSubtitleOffsetDialog = true)))
            .isEqualTo(PlayerBackAction.CLOSE_SUBTITLE_OFFSET_DIALOG)
    }

    @Test
    fun `live overlays close before controls`() {
        val state = PlayerBackNavigationState(
            showChannelListOverlay = true,
            showControls = true
        )

        assertThat(playerBackAction(state)).isEqualTo(PlayerBackAction.CLOSE_LIVE_OVERLAYS)
    }

    @Test
    fun `an open dialog closes before the live overlay under it`() {
        val overlay = PlayerBackNavigationState(showChannelInfoOverlay = true, showControls = true)
        assertThat(playerBackAction(overlay.copy(hasTrackSelection = true)))
            .isEqualTo(PlayerBackAction.CLOSE_TRACK_SELECTION)
        assertThat(playerBackAction(overlay.copy(showAudioVideoOffsetDialog = true)))
            .isEqualTo(PlayerBackAction.CLOSE_AUDIO_VIDEO_OFFSET_DIALOG)
        assertThat(playerBackAction(overlay.copy(hasAutoPlayCountdown = true)))
            .isEqualTo(PlayerBackAction.CANCEL_AUTO_PLAY)
        assertThat(playerBackAction(overlay)).isEqualTo(PlayerBackAction.CLOSE_CHANNEL_INFO)
    }

    @Test
    fun `chapter sheet closes before controls`() {
        val state = PlayerBackNavigationState(
            showChapterSelection = true,
            showControls = true
        )

        assertThat(playerBackAction(state)).isEqualTo(PlayerBackAction.CLOSE_CHAPTER_SELECTION)
    }

    @Test
    fun `playback settings close before controls`() {
        val state = PlayerBackNavigationState(
            showPlaybackSettings = true,
            showControls = true
        )

        assertThat(playerBackAction(state)).isEqualTo(PlayerBackAction.CLOSE_PLAYBACK_SETTINGS)
    }

    @Test
    fun `subtitle search closes before returning to playback controls`() {
        val state = PlayerBackNavigationState(
            showSubtitleSearch = true,
            showControls = true,
        )

        assertThat(playerBackAction(state)).isEqualTo(PlayerBackAction.CLOSE_SUBTITLE_SEARCH)
    }

    @Test
    fun `empty player state navigates back`() {
        assertThat(playerBackAction(PlayerBackNavigationState()))
            .isEqualTo(PlayerBackAction.NAVIGATE_BACK)
    }

    @Test
    fun `close playback confirmation cancels before every other layer`() {
        val state = PlayerBackNavigationState(
            showClosePlaybackConfirmation = true,
            hasPendingNumericChannelInput = true,
            showChannelInfoOverlay = true,
            showControls = true
        )

        assertThat(playerBackAction(state)).isEqualTo(PlayerBackAction.CANCEL_CLOSE_PLAYBACK)
    }

    @Test
    fun `channel info panel closes before the channel info overlay`() {
        val state = PlayerBackNavigationState(
            showChannelInfoOverlay = true,
            channelInfoSubPanelOpen = true
        )

        assertThat(playerBackAction(state)).isEqualTo(PlayerBackAction.CLOSE_CHANNEL_INFO_PANEL)
        assertThat(playerBackAction(state.copy(channelInfoSubPanelOpen = false)))
            .isEqualTo(PlayerBackAction.CLOSE_CHANNEL_INFO)
    }

    @Test
    fun `a stale panel flag without the overlay does not swallow back`() {
        val state = PlayerBackNavigationState(channelInfoSubPanelOpen = true)

        assertThat(playerBackAction(state)).isEqualTo(PlayerBackAction.NAVIGATE_BACK)
    }

    @Test
    fun `connection prompt answers Back before every other layer`() {
        val state = PlayerBackNavigationState(
            hasConnectionPrompt = true,
            showClosePlaybackConfirmation = true,
            hasPendingNumericChannelInput = true,
            showControls = true
        )

        assertThat(playerBackAction(state)).isEqualTo(PlayerBackAction.ANSWER_CONNECTION_PROMPT)
    }
}
