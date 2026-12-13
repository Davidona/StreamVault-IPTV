package com.streamvault.domain.model

/** A physical arrow on the remote. Never mirrored: Left is the key on the left. */
enum class LiveArrow(val isVertical: Boolean) {
    UP(true), DOWN(true), LEFT(false), RIGHT(false)
}

/** What pressing an arrow does on a clear Live TV screen. */
enum class LiveTapAction(val isZap: Boolean) {
    NEXT_CHANNEL(true),
    PREVIOUS_CHANNEL(true),
    CHANNEL_LIST(false),
    GUIDE(false),
    LAST_CHANNEL(false),
    CATEGORIES(false),
    AUDIO_TRACK(false),
    SUBTITLES(false)
}

data class LiveArrowBinding(
    val tap: LiveTapAction,
    /** Always [LiveKeyAction.NONE] on zap keys: holding a zap key already scrolls through channels. */
    val hold: LiveKeyAction = LiveKeyAction.NONE
)

/** A physical side of the screen. Never mirrored. */
enum class PanelSide { LEFT, RIGHT }

/** [LiveRemoteLayout] resolved to physical keys for one layout direction. */
data class LiveKeyMap(
    val up: LiveArrowBinding,
    val down: LiveArrowBinding,
    val left: LiveArrowBinding,
    val right: LiveArrowBinding,
    val swapChannelKeys: Boolean,
    /** Where the channel list (and the category list that replaces it) docks. */
    val channelListSide: PanelSide,
    /** Where the mini guide docks. */
    val guideSide: PanelSide
) {
    /**
     * Inside the channel list, the arrow toward its side opens the categories ("press again to go
     * deeper"). With Left/Right panel keys this is the key that opened the list.
     */
    val categoriesArrow: LiveArrow get() = channelListSide.arrow

    fun binding(arrow: LiveArrow): LiveArrowBinding = when (arrow) {
        LiveArrow.UP -> up
        LiveArrow.DOWN -> down
        LiveArrow.LEFT -> left
        LiveArrow.RIGHT -> right
    }
}

fun resolveLiveKeyMap(layout: LiveRemoteLayout, isRtl: Boolean): LiveKeyMap {
    // "Start" and "end" follow the reading direction; the result is expressed in physical keys.
    val startArrow = if (isRtl) LiveArrow.RIGHT else LiveArrow.LEFT
    val endArrow = if (isRtl) LiveArrow.LEFT else LiveArrow.RIGHT

    val next = LiveArrowBinding(LiveTapAction.NEXT_CHANNEL)
    val previous = LiveArrowBinding(LiveTapAction.PREVIOUS_CHANNEL)
    val (zapForward, zapBackward) = if (layout.swapZap) previous to next else next to previous
    // A press of NONE is never offered; treat it as the slot's default everywhere below.
    val firstPress = layout.firstKeyPress.takeIf { it != LiveKeyAction.NONE } ?: LiveKeyAction.CHANNEL_LIST
    val secondPress = layout.secondKeyPress.takeIf { it != LiveKeyAction.NONE } ?: LiveKeyAction.GUIDE
    val first = LiveArrowBinding(firstPress.toTapAction(), layout.firstKeyHold)
    val second = LiveArrowBinding(secondPress.toTapAction(), layout.secondKeyHold)

    val (firstArrow, secondArrow) = layout.panelArrows(isRtl)
    val bindings: Map<LiveArrow, LiveArrowBinding> = when (layout.zapAxis) {
        // Up/Down zap (Up = next); Left/Right are the panel keys.
        LiveZapAxis.VERTICAL -> mapOf(
            LiveArrow.UP to zapForward,
            LiveArrow.DOWN to zapBackward,
            firstArrow to first,
            secondArrow to second
        )
        // Left/Right zap (end side = next, mirrored like seeking); Up/Down are the panel keys.
        LiveZapAxis.HORIZONTAL -> mapOf(
            endArrow to zapForward,
            startArrow to zapBackward,
            firstArrow to first,
            secondArrow to second
        )
    }

    // Horizontal panel keys dock a panel on the side of the key that opens it, so the key points at
    // the panel. Vertical panel keys (Left/Right zap) keep the default sides: channel list on the start side.
    val (channelListSide, guideSide) = when (layout.zapAxis) {
        LiveZapAxis.VERTICAL -> {
            fun sideOf(action: LiveKeyAction): PanelSide? = when {
                firstPress == action -> firstArrow.side
                secondPress == action -> secondArrow.side
                layout.firstKeyHold == action -> firstArrow.side
                layout.secondKeyHold == action -> secondArrow.side
                else -> null
            }
            val list = sideOf(LiveKeyAction.CHANNEL_LIST) ?: sideOf(LiveKeyAction.CATEGORIES) ?: firstArrow.side
            list to (sideOf(LiveKeyAction.GUIDE) ?: list.opposite)
        }
        LiveZapAxis.HORIZONTAL -> startArrow.side to endArrow.side
    }
    return LiveKeyMap(
        up = bindings.getValue(LiveArrow.UP),
        down = bindings.getValue(LiveArrow.DOWN),
        left = bindings.getValue(LiveArrow.LEFT),
        right = bindings.getValue(LiveArrow.RIGHT),
        swapChannelKeys = layout.swapChannelKeys,
        channelListSide = channelListSide,
        guideSide = guideSide
    )
}

/**
 * The physical arrows of the first and second panel keys: Left and Right (mirrored in RTL) when
 * Up/Down switch channels, Up and Down when Left/Right do.
 */
fun LiveRemoteLayout.panelArrows(isRtl: Boolean): Pair<LiveArrow, LiveArrow> = when (zapAxis) {
    LiveZapAxis.VERTICAL -> if (isRtl) LiveArrow.RIGHT to LiveArrow.LEFT else LiveArrow.LEFT to LiveArrow.RIGHT
    LiveZapAxis.HORIZONTAL -> LiveArrow.UP to LiveArrow.DOWN
}

private fun LiveKeyAction.toTapAction(): LiveTapAction = when (this) {
    LiveKeyAction.NONE -> error("A press of NONE is resolved to the slot's default first")
    LiveKeyAction.CHANNEL_LIST -> LiveTapAction.CHANNEL_LIST
    LiveKeyAction.GUIDE -> LiveTapAction.GUIDE
    LiveKeyAction.LAST_CHANNEL -> LiveTapAction.LAST_CHANNEL
    LiveKeyAction.CATEGORIES -> LiveTapAction.CATEGORIES
    LiveKeyAction.AUDIO_TRACK -> LiveTapAction.AUDIO_TRACK
    LiveKeyAction.SUBTITLES -> LiveTapAction.SUBTITLES
}

private val PanelSide.arrow: LiveArrow get() = if (this == PanelSide.LEFT) LiveArrow.LEFT else LiveArrow.RIGHT
private val PanelSide.opposite: PanelSide get() = if (this == PanelSide.LEFT) PanelSide.RIGHT else PanelSide.LEFT
private val LiveArrow.side: PanelSide get() = if (this == LiveArrow.LEFT) PanelSide.LEFT else PanelSide.RIGHT
