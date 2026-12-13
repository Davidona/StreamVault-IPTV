package com.streamvault.domain.model

/** Which arrow pair switches channels on Live TV. The panel keys take the other pair. */
enum class LiveZapAxis { VERTICAL, HORIZONTAL }

/**
 * What a Live TV panel key (an arrow that does not switch channels) does when pressed or held.
 * [NONE] is offered for holds only; a press with [NONE] falls back to that key's default.
 */
enum class LiveKeyAction { NONE, CHANNEL_LIST, GUIDE, LAST_CHANNEL, CATEGORIES, AUDIO_TRACK, SUBTITLES }

/**
 * How the remote's arrows behave on Live TV. The zap pair is chosen from two axes; each of the two
 * other arrows (the panel keys) gets a press action and a hold action from a fixed list, so every
 * combination has one tested outcome. See docs/superpowers/specs/2026-12-11-live-tv-remote-layout.md.
 *
 * The first panel key is Left (Right in RTL) when Up/Down switch channels, and Up when Left/Right do.
 * The second panel key is the opposite arrow.
 */
data class LiveRemoteLayout(
    val zapAxis: LiveZapAxis = LiveZapAxis.VERTICAL,
    val swapZap: Boolean = false,
    val firstKeyPress: LiveKeyAction = LiveKeyAction.CHANNEL_LIST,
    val firstKeyHold: LiveKeyAction = LiveKeyAction.NONE,
    val secondKeyPress: LiveKeyAction = LiveKeyAction.GUIDE,
    /** Defaults to the last channel (Right in LTR), so the hold feature is discoverable out of the box. */
    val secondKeyHold: LiveKeyAction = LiveKeyAction.LAST_CHANNEL,
    /** Swaps CH+ and CH-. Media Next and the diagonal keys follow CH+. */
    val swapChannelKeys: Boolean = false
) {
    companion object {
        val DEFAULT = LiveRemoteLayout()

        /** Actions a panel key can run on a press, in picker order. */
        val PRESS_ACTIONS: List<LiveKeyAction> = LiveKeyAction.entries - LiveKeyAction.NONE

        /** Actions a panel key can run on a hold, in picker order. */
        val HOLD_ACTIONS: List<LiveKeyAction> = LiveKeyAction.entries

        /**
         * The old "Reverse channel switching direction" setting reversed the D-pad and the CH keys
         * together; this keeps exactly that behaviour.
         */
        fun fromLegacyInvert(inverted: Boolean): LiveRemoteLayout =
            if (inverted) LiveRemoteLayout(swapZap = true, swapChannelKeys = true) else DEFAULT
    }
}

/** True when a panel key's press or hold opens the channel list. Settings warns when it is false. */
val LiveRemoteLayout.reachesChannelList: Boolean
    get() = listOf(firstKeyPress, firstKeyHold, secondKeyPress, secondKeyHold)
        .any { it == LiveKeyAction.CHANNEL_LIST }
