package com.streamvault.domain.model

/** Which arrow pair switches channels on Live TV. The panels (channel list, guide) take the other pair. */
enum class LiveZapAxis { VERTICAL, HORIZONTAL }

/** Action run when a panel key (the one opening the channel list or the guide) is held. */
enum class LiveHoldAction { OFF, LAST_CHANNEL, CATEGORIES, FULL_GUIDE, AUDIO_TRACK, SUBTITLES }

/**
 * How the remote's arrows behave on Live TV. A small set of switches instead of free key remapping,
 * so every combination has one tested outcome. See docs/superpowers/specs/2026-12-11-live-tv-remote-layout.md.
 *
 * Swaps are relative to the locale's default layout: in RTL the horizontal defaults are mirrored.
 */
data class LiveRemoteLayout(
    val zapAxis: LiveZapAxis = LiveZapAxis.VERTICAL,
    val swapZap: Boolean = false,
    val swapPanels: Boolean = false,
    /** Hold action of the key that opens the channel list; follows the panel when the layout changes. */
    val holdChannelListKey: LiveHoldAction = LiveHoldAction.OFF,
    /** Hold action of the key that opens the guide; follows the panel when the layout changes. */
    val holdGuideKey: LiveHoldAction = LiveHoldAction.OFF,
    /** Swaps CH+ and CH-. Media Next and the diagonal keys follow CH+. */
    val swapChannelKeys: Boolean = false
) {
    companion object {
        val DEFAULT = LiveRemoteLayout()

        /**
         * The old "Reverse channel switching direction" setting reversed the D-pad and the CH keys
         * together; this keeps exactly that behaviour.
         */
        fun fromLegacyInvert(inverted: Boolean): LiveRemoteLayout =
            if (inverted) LiveRemoteLayout(swapZap = true, swapChannelKeys = true) else DEFAULT
    }
}
