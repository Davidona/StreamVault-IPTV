package com.streamvault.feature.playback.player

import com.streamvault.domain.model.LiveHoldAction
import com.streamvault.domain.model.LiveRemoteLayout
import com.streamvault.domain.model.LiveZapAxis

/** A physical arrow on the remote. Never mirrored: Left is the key on the left. */
internal enum class LiveArrow(val isVertical: Boolean) {
    UP(true), DOWN(true), LEFT(false), RIGHT(false)
}

internal enum class LiveTapAction(val isZap: Boolean) {
    NEXT_CHANNEL(true),
    PREVIOUS_CHANNEL(true),
    CHANNEL_LIST(false),
    GUIDE(false)
}

internal data class LiveArrowBinding(
    val tap: LiveTapAction,
    /** Always [LiveHoldAction.OFF] on zap keys: holding a zap key already scrolls through channels. */
    val hold: LiveHoldAction = LiveHoldAction.OFF
)

/** [LiveRemoteLayout] resolved to physical keys for one layout direction. */
internal data class LiveKeyMap(
    val up: LiveArrowBinding,
    val down: LiveArrowBinding,
    val left: LiveArrowBinding,
    val right: LiveArrowBinding,
    val swapChannelKeys: Boolean
) {
    fun binding(arrow: LiveArrow): LiveArrowBinding = when (arrow) {
        LiveArrow.UP -> up
        LiveArrow.DOWN -> down
        LiveArrow.LEFT -> left
        LiveArrow.RIGHT -> right
    }
}

internal fun resolveLiveKeyMap(layout: LiveRemoteLayout, isRtl: Boolean): LiveKeyMap {
    // "Start" and "end" follow the reading direction; the result is expressed in physical keys.
    val startArrow = if (isRtl) LiveArrow.RIGHT else LiveArrow.LEFT
    val endArrow = if (isRtl) LiveArrow.LEFT else LiveArrow.RIGHT

    val next = LiveArrowBinding(LiveTapAction.NEXT_CHANNEL)
    val previous = LiveArrowBinding(LiveTapAction.PREVIOUS_CHANNEL)
    val channelList = LiveArrowBinding(LiveTapAction.CHANNEL_LIST, layout.holdChannelListKey)
    val guide = LiveArrowBinding(LiveTapAction.GUIDE, layout.holdGuideKey)

    val (zapForward, zapBackward) = if (layout.swapZap) previous to next else next to previous
    val (panelFirst, panelSecond) = if (layout.swapPanels) guide to channelList else channelList to guide

    val bindings: Map<LiveArrow, LiveArrowBinding> = when (layout.zapAxis) {
        // Up/Down zap (Up = next); Left/Right open panels, channel list on the start side.
        LiveZapAxis.VERTICAL -> mapOf(
            LiveArrow.UP to zapForward,
            LiveArrow.DOWN to zapBackward,
            startArrow to panelFirst,
            endArrow to panelSecond
        )
        // Left/Right zap (end side = next, mirrored like seeking); Up/Down open panels.
        LiveZapAxis.HORIZONTAL -> mapOf(
            endArrow to zapForward,
            startArrow to zapBackward,
            LiveArrow.UP to panelFirst,
            LiveArrow.DOWN to panelSecond
        )
    }
    return LiveKeyMap(
        up = bindings.getValue(LiveArrow.UP),
        down = bindings.getValue(LiveArrow.DOWN),
        left = bindings.getValue(LiveArrow.LEFT),
        right = bindings.getValue(LiveArrow.RIGHT),
        swapChannelKeys = layout.swapChannelKeys
    )
}
