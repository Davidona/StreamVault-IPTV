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

/** A physical side of the screen. Never mirrored. */
internal enum class PanelSide { LEFT, RIGHT }

/** [LiveRemoteLayout] resolved to physical keys for one layout direction. */
internal data class LiveKeyMap(
    val up: LiveArrowBinding,
    val down: LiveArrowBinding,
    val left: LiveArrowBinding,
    val right: LiveArrowBinding,
    val swapChannelKeys: Boolean,
    /** Where the channel list (and the category list that replaces it) docks. */
    val channelListSide: PanelSide,
    /** Where the mini guide docks: always opposite the channel list. */
    val guideSide: PanelSide
) {
    /**
     * Inside the channel list, the arrow toward its side opens the categories ("press again to go
     * deeper"). With Left/Right panels this is the key that opened the list.
     */
    val categoriesArrow: LiveArrow get() = channelListSide.arrow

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
    // Horizontal panels dock on the side of the key that opens them, so the key points at the panel.
    // Vertical panels (Left/Right zap) keep the default sides: channel list on the start side.
    val channelListSide = when (layout.zapAxis) {
        LiveZapAxis.VERTICAL -> if (bindings.getValue(LiveArrow.LEFT).tap == LiveTapAction.CHANNEL_LIST) {
            PanelSide.LEFT
        } else {
            PanelSide.RIGHT
        }
        LiveZapAxis.HORIZONTAL -> startArrow.side
    }
    return LiveKeyMap(
        up = bindings.getValue(LiveArrow.UP),
        down = bindings.getValue(LiveArrow.DOWN),
        left = bindings.getValue(LiveArrow.LEFT),
        right = bindings.getValue(LiveArrow.RIGHT),
        swapChannelKeys = layout.swapChannelKeys,
        channelListSide = channelListSide,
        guideSide = channelListSide.opposite
    )
}

private val PanelSide.arrow: LiveArrow get() = if (this == PanelSide.LEFT) LiveArrow.LEFT else LiveArrow.RIGHT
private val PanelSide.opposite: PanelSide get() = if (this == PanelSide.LEFT) PanelSide.RIGHT else PanelSide.LEFT
private val LiveArrow.side: PanelSide get() = if (this == LiveArrow.LEFT) PanelSide.LEFT else PanelSide.RIGHT
