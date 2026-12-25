package com.streamvault.feature.playback.player

import com.streamvault.domain.model.LiveArrow
import com.streamvault.domain.model.LiveTapAction
import com.streamvault.domain.model.LiveKeyMap
import com.streamvault.domain.model.resolveLiveKeyMap
import com.streamvault.domain.model.LiveKeyAction
import com.streamvault.domain.model.LiveRemoteLayout

internal sealed interface PlayerInputKey {
    data object DpadCenter : PlayerInputKey
    data object Enter : PlayerInputKey
    data object NumpadEnter : PlayerInputKey
    data object DpadLeft : PlayerInputKey
    data object DpadRight : PlayerInputKey
    data object DpadUp : PlayerInputKey
    data object DpadDown : PlayerInputKey
    data object DpadUpRight : PlayerInputKey
    data object DpadDownLeft : PlayerInputKey
    data object Back : PlayerInputKey
    data object MediaPlayPause : PlayerInputKey
    data object MediaPlay : PlayerInputKey
    data object MediaPause : PlayerInputKey
    data object MediaFastForward : PlayerInputKey
    data object MediaRewind : PlayerInputKey
    data object MediaNext : PlayerInputKey
    data object MediaStop : PlayerInputKey
    data class Mute(val isRepeat: Boolean) : PlayerInputKey
    data object ChannelUp : PlayerInputKey
    data object ChannelDown : PlayerInputKey
    data object MediaPrevious : PlayerInputKey
    data object Guide : PlayerInputKey
    data object Info : PlayerInputKey
    data object Menu : PlayerInputKey
    data class Digit(val value: Int) : PlayerInputKey
    data object Other : PlayerInputKey
}

internal data class PlayerInputState(
    val contentType: String,
    val isCatchUpPlayback: Boolean,
    val isRtl: Boolean,
    val nextEpisodeCountdownVisible: Boolean = false,
    val showChannelListOverlay: Boolean = false,
    val showCategoryListOverlay: Boolean = false,
    val showEpgOverlay: Boolean = false,
    val showChannelInfoOverlay: Boolean = false,
    val channelInfoSubPanelOpen: Boolean = false,
    val showDiagnostics: Boolean = false,
    val showTrackSelection: Boolean = false,
    val showVariantSelection: Boolean = false,
    val showSpeedSelection: Boolean = false,
    val showAudioVideoOffsetDialog: Boolean = false,
    val showSubtitleOffsetDialog: Boolean = false,
    val showStopPlaybackTimerDialog: Boolean = false,
    val showIdleStandbyTimerDialog: Boolean = false,
    val showProgramHistory: Boolean = false,
    val showSplitDialog: Boolean = false,
    val showEpisodePicker: Boolean = false,
    val showControls: Boolean = false,
    val hasPendingNumericChannelInput: Boolean = false,
    val canOpenEpisodePicker: Boolean = false,
    val showClosePlaybackConfirmation: Boolean = false,
    /** A provider connection-limit dialog is open; it owns the D-pad and Back. */
    val showConnectionPrompt: Boolean = false,
    val showResumePrompt: Boolean = false,
    /** The playback error panel (Retry / Back) is shown and holds focus. */
    val showErrorOverlay: Boolean = false,
    /**
     * The visible channel info overlay is passive (shown by a channel change, no focus). The policy
     * treats it as a clear screen; [showChannelInfoOverlay] then still reports it as visible.
     */
    val channelInfoPassive: Boolean = false,
    val liveRemoteLayout: LiveRemoteLayout = LiveRemoteLayout.DEFAULT,
    /** A phone layout: live TV has touch controls there instead of the channel info overlay. */
    val phoneControls: Boolean = false
) {
    /** The Live TV arrows resolved to physical keys for the current layout direction. */
    val liveKeyMap: LiveKeyMap get() = resolveLiveKeyMap(liveRemoteLayout, isRtl)
}

/**
 * Builds the input snapshot when an event is handled instead of reusing a
 * snapshot captured during composition. This matters for ViewModel-backed
 * buffers, whose value can change before Compose has had a chance to
 * recompose the screen.
 */
internal fun playerInputDecisionAtEvent(
    stateProvider: () -> PlayerInputState,
    key: PlayerInputKey
): PlayerInputDecision = playerInputDecision(stateProvider(), key)

internal sealed interface PlayerInputAction {
    data object Pass : PlayerInputAction
    data object Consume : PlayerInputAction
    data object PlayNext : PlayerInputAction
    data object PlayPrevious : PlayerInputAction
    data object CancelAutoPlay : PlayerInputAction
    data object DismissAudioVideoOffset : PlayerInputAction
    data object DismissSubtitleOffset : PlayerInputAction
    data object CloseSpeedSelection : PlayerInputAction
    data object CloseVariantSelection : PlayerInputAction
    data object CloseStopIdleTimersAndTrackSelection : PlayerInputAction
    data object CommitNumericChannelInput : PlayerInputAction
    data object OpenChannelInfo : PlayerInputAction
    data object CloseChannelInfoPanel : PlayerInputAction
    data object CloseChannelInfo : PlayerInputAction
    data object OpenChannelList : PlayerInputAction
    data object OpenCategoryList : PlayerInputAction
    data object OpenEpg : PlayerInputAction
    data object SeekBackward : PlayerInputAction
    data object SeekForward : PlayerInputAction
    data object ToggleControls : PlayerInputAction
    data object TogglePlayback : PlayerInputAction
    data object Play : PlayerInputAction
    data object Pause : PlayerInputAction
    data object PlayNextEpisode : PlayerInputAction
    data object ToggleMute : PlayerInputAction
    data object ZapToLastChannel : PlayerInputAction
    /** A Live TV panel key mapped to the last channel: says so when there is none yet. */
    data object ZapToLastChannelOrNotify : PlayerInputAction
    data object OpenAudioTracks : PlayerInputAction
    data object OpenSubtitleTracks : PlayerInputAction
    data object ShowEpisodePicker : PlayerInputAction
    data class InputNumericDigit(val digit: Int) : PlayerInputAction
    data object DelegateBack : PlayerInputAction
    data object CancelClosePlayback : PlayerInputAction
    /** The Stop key: ends playback, whatever is open over the video. */
    data object StopPlayback : PlayerInputAction
}

internal data class PlayerInputDecision(
    val action: PlayerInputAction,
    val notifyLiveOverlayInteraction: Boolean = false
)

internal fun playerPreviewInputDecision(
    state: PlayerInputState,
    key: PlayerInputKey
): PlayerInputDecision = previewInputDecision(state.withPassiveChannelInfoAsClear(), key)

private fun previewInputDecision(
    state: PlayerInputState,
    key: PlayerInputKey
): PlayerInputDecision {
    // Catch-up replays run as LIVE content, but D-pad Up/Down must not drop the replay. Passing
    // here lets playerInputDecision handle the key: Up/Down show the controls (as for VOD), while
    // the dedicated CH+/CH- keys still switch channel because that is an explicit request.
    if (state.nextEpisodeCountdownVisible || state.contentType != "LIVE" || state.isCatchUpPlayback) {
        return PlayerInputDecision(PlayerInputAction.Pass)
    }
    if (
        state.showChannelListOverlay ||
        state.showCategoryListOverlay ||
        state.showEpgOverlay ||
        state.showDiagnostics ||
        state.showTrackSelection ||
        state.showVariantSelection ||
        state.showSpeedSelection ||
        state.showAudioVideoOffsetDialog ||
        state.showSubtitleOffsetDialog ||
        state.showStopPlaybackTimerDialog ||
        state.showIdleStandbyTimerDialog ||
        state.showProgramHistory ||
        state.showSplitDialog ||
        state.showEpisodePicker ||
        state.showControls ||
        state.showClosePlaybackConfirmation ||
        state.showConnectionPrompt ||
        (state.showChannelInfoOverlay && state.channelInfoSubPanelOpen)
    ) {
        return PlayerInputDecision(PlayerInputAction.Pass)
    }

    val notifyInteraction = state.showChannelInfoOverlay || state.showDiagnostics
    return when (key) {
        PlayerInputKey.ChannelUp,
        PlayerInputKey.DpadUpRight -> PlayerInputDecision(channelKeyAction(state, isUp = true), notifyInteraction)
        PlayerInputKey.ChannelDown,
        PlayerInputKey.DpadDownLeft -> PlayerInputDecision(channelKeyAction(state, isUp = false), notifyInteraction)
        else -> {
            val arrow = key.liveArrow() ?: return PlayerInputDecision(PlayerInputAction.Pass)
            val tap = state.liveKeyMap.binding(arrow).tap
            when {
                !tap.isZap -> PlayerInputDecision(PlayerInputAction.Pass)
                // Left/Right move focus in the channel info quick actions, the error panel and the
                // resume prompt; zapping on them would make those buttons unreachable.
                !arrow.isVertical &&
                    (state.showChannelInfoOverlay || state.showErrorOverlay || state.showResumePrompt) ->
                    PlayerInputDecision(PlayerInputAction.Pass)
                else -> PlayerInputDecision(tap.toInputAction(), notifyInteraction)
            }
        }
    }
}

internal fun playerInputDecision(
    state: PlayerInputState,
    key: PlayerInputKey
): PlayerInputDecision = inputDecision(state.withPassiveChannelInfoAsClear(), key)

private fun inputDecision(
    state: PlayerInputState,
    key: PlayerInputKey
): PlayerInputDecision {
    // Before the countdown and the dialogs: Stop never only closes what is on top.
    if (key == PlayerInputKey.MediaStop) return PlayerInputDecision(PlayerInputAction.StopPlayback)

    if (state.nextEpisodeCountdownVisible) {
        // Play Now / Cancel own Left, Right and OK; transport keys stay usable (pausing holds the countdown and
        // seeking backward cancels it); everything else must not reach the player behind.
        return when (key) {
            PlayerInputKey.Back -> PlayerInputDecision(PlayerInputAction.CancelAutoPlay)
            PlayerInputKey.MediaPlayPause -> PlayerInputDecision(PlayerInputAction.TogglePlayback)
            PlayerInputKey.MediaPlay -> PlayerInputDecision(PlayerInputAction.Play)
            PlayerInputKey.MediaPause -> PlayerInputDecision(PlayerInputAction.Pause)
            PlayerInputKey.MediaFastForward -> PlayerInputDecision(PlayerInputAction.SeekForward)
            PlayerInputKey.MediaRewind -> PlayerInputDecision(PlayerInputAction.SeekBackward)
            PlayerInputKey.DpadLeft,
            PlayerInputKey.DpadRight,
            PlayerInputKey.DpadCenter,
            PlayerInputKey.Enter,
            PlayerInputKey.NumpadEnter -> PlayerInputDecision(PlayerInputAction.Pass)
            else -> PlayerInputDecision(PlayerInputAction.Consume)
        }
    }

    when {
        state.showConnectionPrompt ->
            return modalInputDecision(PlayerInputAction.DelegateBack, key)
        state.showClosePlaybackConfirmation ->
            return modalInputDecision(PlayerInputAction.CancelClosePlayback, key)
        state.showAudioVideoOffsetDialog ->
            return modalInputDecision(PlayerInputAction.DismissAudioVideoOffset, key)
        state.showSubtitleOffsetDialog ->
            return modalInputDecision(PlayerInputAction.DismissSubtitleOffset, key)
        state.showSpeedSelection ->
            return modalInputDecision(PlayerInputAction.CloseSpeedSelection, key)
        state.showVariantSelection ->
            return modalInputDecision(PlayerInputAction.CloseVariantSelection, key)
        state.showTrackSelection || state.showStopPlaybackTimerDialog || state.showIdleStandbyTimerDialog ->
            return modalInputDecision(PlayerInputAction.CloseStopIdleTimersAndTrackSelection, key)
    }

    // The error panel's buttons own D-pad navigation; seeking or toggling the controls here
    // would swallow the keys before focus can reach Retry or Back.
    if (
        state.showErrorOverlay &&
        !state.showControls &&
        !state.showChannelListOverlay &&
        !state.showCategoryListOverlay &&
        !state.showEpgOverlay &&
        !state.showChannelInfoOverlay &&
        key.isDialogNavigationKey()
    ) {
        return PlayerInputDecision(PlayerInputAction.Pass)
    }

    return when (key) {
        PlayerInputKey.DpadCenter,
        PlayerInputKey.Enter -> {
            val notifyInteraction = state.showChannelListOverlay ||
                state.showEpgOverlay ||
                state.showChannelInfoOverlay ||
                state.showDiagnostics
            val action = when {
                state.contentType == "LIVE" && !state.isCatchUpPlayback && state.hasPendingNumericChannelInput ->
                    PlayerInputAction.CommitNumericChannelInput
                state.contentType == "LIVE" && !state.isCatchUpPlayback -> when {
                    state.showChannelInfoOverlay && state.channelInfoSubPanelOpen ->
                        PlayerInputAction.CloseChannelInfoPanel
                    state.showChannelInfoOverlay -> PlayerInputAction.CloseChannelInfo
                    else -> PlayerInputAction.OpenChannelInfo
                }
                state.showControls -> PlayerInputAction.Pass
                else -> PlayerInputAction.ToggleControls
            }
            PlayerInputDecision(action, notifyInteraction)
        }

        PlayerInputKey.DpadLeft -> directionalInputDecision(state, LiveArrow.LEFT)
        PlayerInputKey.DpadRight -> directionalInputDecision(state, LiveArrow.RIGHT)
        PlayerInputKey.DpadUp -> verticalInputDecision(state, LiveArrow.UP)
        PlayerInputKey.DpadDown -> verticalInputDecision(state, LiveArrow.DOWN)
        PlayerInputKey.Back -> PlayerInputDecision(PlayerInputAction.DelegateBack)
        PlayerInputKey.MediaPlayPause -> PlayerInputDecision(PlayerInputAction.TogglePlayback)
        PlayerInputKey.MediaPlay -> PlayerInputDecision(PlayerInputAction.Play)
        PlayerInputKey.MediaPause -> PlayerInputDecision(PlayerInputAction.Pause)
        PlayerInputKey.MediaFastForward -> PlayerInputDecision(PlayerInputAction.SeekForward)
        PlayerInputKey.MediaRewind -> PlayerInputDecision(PlayerInputAction.SeekBackward)
        // NEXT mirrors CH+ on live TV and skips to the next episode for VOD.
        PlayerInputKey.MediaNext -> when {
            state.channelInfoSubPanelOpen -> PlayerInputDecision(PlayerInputAction.Consume)
            state.contentType == "LIVE" && !state.isCatchUpPlayback ->
                PlayerInputDecision(channelKeyAction(state, isUp = true))
            state.contentType == "LIVE" -> PlayerInputDecision(PlayerInputAction.Pass)
            else -> PlayerInputDecision(PlayerInputAction.PlayNextEpisode)
        }
        is PlayerInputKey.Mute -> PlayerInputDecision(
            if (key.isRepeat) PlayerInputAction.Consume else PlayerInputAction.ToggleMute
        )
        PlayerInputKey.ChannelUp,
        PlayerInputKey.DpadUpRight -> channelStepDecision(state, isUp = true)
        PlayerInputKey.ChannelDown,
        PlayerInputKey.DpadDownLeft -> channelStepDecision(state, isUp = false)
        PlayerInputKey.MediaPrevious -> if (state.channelInfoSubPanelOpen) {
            PlayerInputDecision(PlayerInputAction.Consume)
        } else if (state.contentType == "LIVE") {
            PlayerInputDecision(PlayerInputAction.ZapToLastChannel)
        } else {
            PlayerInputDecision(PlayerInputAction.Pass)
        }
        PlayerInputKey.Guide -> if (state.contentType == "LIVE") {
            PlayerInputDecision(PlayerInputAction.OpenEpg)
        } else {
            PlayerInputDecision(PlayerInputAction.Pass)
        }
        PlayerInputKey.Info -> PlayerInputDecision(
            action = if (state.contentType == "LIVE") toggleChannelInfoAction(state) else PlayerInputAction.ToggleControls,
            notifyLiveOverlayInteraction = state.showChannelListOverlay ||
                state.showEpgOverlay ||
                state.showChannelInfoOverlay ||
                state.showDiagnostics
        )
        PlayerInputKey.Menu -> PlayerInputDecision(
            // Live TV has one overlay: Menu opens the same one as OK and Info. A replay has the video controls.
            action = if (state.contentType == "LIVE" && !state.isCatchUpPlayback && !state.phoneControls) {
                toggleChannelInfoAction(state)
            } else {
                PlayerInputAction.ToggleControls
            },
            notifyLiveOverlayInteraction = state.showChannelListOverlay ||
                state.showEpgOverlay ||
                state.showChannelInfoOverlay ||
                state.showDiagnostics
        )
        is PlayerInputKey.Digit -> if (state.contentType == "LIVE") {
            PlayerInputDecision(PlayerInputAction.InputNumericDigit(key.value))
        } else {
            PlayerInputDecision(PlayerInputAction.Pass)
        }
        PlayerInputKey.NumpadEnter,
        PlayerInputKey.MediaStop,
        PlayerInputKey.Other -> PlayerInputDecision(PlayerInputAction.Pass)
    }
}

private fun toggleChannelInfoAction(state: PlayerInputState): PlayerInputAction = when {
    state.showChannelInfoOverlay && state.channelInfoSubPanelOpen -> PlayerInputAction.CloseChannelInfoPanel
    state.showChannelInfoOverlay -> PlayerInputAction.CloseChannelInfo
    else -> PlayerInputAction.OpenChannelInfo
}

private fun modalInputDecision(
    backAction: PlayerInputAction,
    key: PlayerInputKey
): PlayerInputDecision = when {
    key == PlayerInputKey.Back -> PlayerInputDecision(backAction)
    key.isDialogNavigationKey() -> PlayerInputDecision(PlayerInputAction.Pass)
    else -> PlayerInputDecision(PlayerInputAction.Consume)
}

private fun PlayerInputKey.isDialogNavigationKey(): Boolean = when (this) {
    PlayerInputKey.DpadUp,
    PlayerInputKey.DpadDown,
    PlayerInputKey.DpadLeft,
    PlayerInputKey.DpadRight,
    PlayerInputKey.DpadCenter,
    PlayerInputKey.Enter,
    PlayerInputKey.NumpadEnter -> true
    else -> false
}

private fun directionalInputDecision(
    state: PlayerInputState,
    arrow: LiveArrow
): PlayerInputDecision {
    val isLeft = arrow == LiveArrow.LEFT
    // The arrow pointing at the channel list's docking side opens its categories. The category list
    // (docked on the same side) owns both horizontal arrows: the one away from its side opens the
    // focused category, so neither may open another panel, zap or seek behind it (#385).
    val towardChannelList = arrow == state.liveKeyMap.categoriesArrow
    val notifyInteraction = state.showChannelListOverlay ||
        state.showCategoryListOverlay ||
        state.showEpgOverlay ||
        state.showChannelInfoOverlay ||
        state.showDiagnostics

    // The prompt's buttons own D-pad navigation; a seek here would move the video behind it.
    if (state.showControls || state.showResumePrompt) {
        return PlayerInputDecision(PlayerInputAction.Pass, notifyInteraction)
    }

    if (towardChannelList && state.showChannelListOverlay && state.contentType == "LIVE" && !state.isCatchUpPlayback) {
        return PlayerInputDecision(PlayerInputAction.OpenCategoryList, notifyInteraction)
    }
    val liveWithoutOverlay = state.contentType == "LIVE" &&
        !state.isCatchUpPlayback &&
        !state.showChannelListOverlay &&
        !state.showEpgOverlay &&
        !state.showChannelInfoOverlay &&
        !state.showCategoryListOverlay
    if (liveWithoutOverlay) {
        return PlayerInputDecision(state.liveKeyMap.binding(arrow).tap.toInputAction(), notifyInteraction)
    }

    val noSeekBlockingOverlay = !state.showChannelListOverlay &&
        !state.showCategoryListOverlay &&
        !state.showEpgOverlay &&
        !state.showChannelInfoOverlay
    if (!noSeekBlockingOverlay) {
        return PlayerInputDecision(PlayerInputAction.Pass, notifyInteraction)
    }

    val seekBackward = if (isLeft) !state.isRtl else state.isRtl
    return PlayerInputDecision(
        if (seekBackward) PlayerInputAction.SeekBackward else PlayerInputAction.SeekForward,
        notifyInteraction
    )
}

private fun channelStepDecision(
    state: PlayerInputState,
    isUp: Boolean
): PlayerInputDecision = when {
    state.showDiagnostics || (state.showChannelInfoOverlay && state.channelInfoSubPanelOpen) ->
        PlayerInputDecision(PlayerInputAction.Consume)
    state.contentType == "LIVE" -> PlayerInputDecision(channelKeyAction(state, isUp))
    else -> PlayerInputDecision(PlayerInputAction.Pass)
}

private fun verticalInputDecision(
    state: PlayerInputState,
    arrow: LiveArrow
): PlayerInputDecision {
    val isUp = arrow == LiveArrow.UP
    val notifyInteraction = state.showChannelListOverlay ||
        state.showCategoryListOverlay ||
        state.showEpgOverlay ||
        state.showChannelInfoOverlay ||
        state.showDiagnostics
    if (state.showChannelInfoOverlay && state.channelInfoSubPanelOpen) {
        return PlayerInputDecision(PlayerInputAction.Pass, notifyInteraction)
    }
    if (state.showControls) {
        return PlayerInputDecision(PlayerInputAction.Pass, notifyInteraction)
    }
    val blocksVerticalNavigation = state.showChannelListOverlay ||
        state.showCategoryListOverlay ||
        state.showEpgOverlay ||
        state.showDiagnostics ||
        (isUp && state.showChannelInfoOverlay)
    if (blocksVerticalNavigation) {
        return PlayerInputDecision(PlayerInputAction.Pass, notifyInteraction)
    }
    val action = if (state.contentType == "LIVE" && !state.isCatchUpPlayback) {
        val tap = state.liveKeyMap.binding(arrow).tap
        // With Up/Down as panel keys the channel info overlay owns them for focus navigation.
        if (!tap.isZap && state.showChannelInfoOverlay) {
            return PlayerInputDecision(PlayerInputAction.Pass, notifyInteraction)
        }
        tap.toInputAction()
    } else if (isUp && state.canOpenEpisodePicker) {
        PlayerInputAction.ShowEpisodePicker
    } else {
        PlayerInputAction.ToggleControls
    }
    return PlayerInputDecision(action, notifyInteraction)
}

/**
 * Non-null when [key] is a Live TV panel key with a hold action and, in [state], a tap would run
 * its press action. The screen then lets [LiveHoldGate] tell a tap from a hold. Only on a clear screen (a
 * passive channel info overlay counts as clear), never on zap keys, catch-up or VOD.
 */
internal fun liveHoldRequest(state: PlayerInputState, key: PlayerInputKey): LiveHoldRequest? {
    val arrow = key.liveArrow() ?: return null
    if (state.contentType != "LIVE" || state.isCatchUpPlayback || state.showCategoryListOverlay) return null
    val binding = state.liveKeyMap.binding(arrow)
    if (binding.tap.isZap || binding.hold == LiveKeyAction.NONE) return null
    val tap = binding.tap.toInputAction()
    // Gate only where the tap would really run its press action; anywhere else the key keeps its meaning.
    if (playerPreviewInputDecision(state, key).action != PlayerInputAction.Pass) return null
    if (playerInputDecision(state, key).action != tap) return null
    return LiveHoldRequest(tap, binding.hold)
}

/**
 * A passive channel info overlay holds no focus and shows no buttons the viewer is using, so every
 * key behaves as on a clear screen: arrows zap or open panels, OK and Info make the overlay active.
 * An open sub-panel always counts as active.
 */
private fun PlayerInputState.withPassiveChannelInfoAsClear(): PlayerInputState =
    if (showChannelInfoOverlay && channelInfoPassive && !channelInfoSubPanelOpen) {
        copy(showChannelInfoOverlay = false, channelInfoPassive = false)
    } else {
        this
    }

/** CH+/CH-, Media Next and the diagonal keys: CH+ is next channel unless the CH keys are swapped. */
private fun channelKeyAction(state: PlayerInputState, isUp: Boolean): PlayerInputAction =
    if (isUp != state.liveRemoteLayout.swapChannelKeys) PlayerInputAction.PlayNext else PlayerInputAction.PlayPrevious

internal fun PlayerInputKey.liveArrow(): LiveArrow? = when (this) {
    PlayerInputKey.DpadUp -> LiveArrow.UP
    PlayerInputKey.DpadDown -> LiveArrow.DOWN
    PlayerInputKey.DpadLeft -> LiveArrow.LEFT
    PlayerInputKey.DpadRight -> LiveArrow.RIGHT
    else -> null
}

private fun LiveTapAction.toInputAction(): PlayerInputAction = when (this) {
    LiveTapAction.NEXT_CHANNEL -> PlayerInputAction.PlayNext
    LiveTapAction.PREVIOUS_CHANNEL -> PlayerInputAction.PlayPrevious
    LiveTapAction.CHANNEL_LIST -> PlayerInputAction.OpenChannelList
    LiveTapAction.GUIDE -> PlayerInputAction.OpenEpg
    LiveTapAction.LAST_CHANNEL -> PlayerInputAction.ZapToLastChannelOrNotify
    LiveTapAction.CATEGORIES -> PlayerInputAction.OpenCategoryList
    LiveTapAction.AUDIO_TRACK -> PlayerInputAction.OpenAudioTracks
    LiveTapAction.SUBTITLES -> PlayerInputAction.OpenSubtitleTracks
}
