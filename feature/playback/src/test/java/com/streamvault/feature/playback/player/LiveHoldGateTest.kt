package com.streamvault.feature.playback.player

import com.streamvault.domain.model.LiveArrow
import com.streamvault.domain.model.LiveTapAction
import com.streamvault.domain.model.resolveLiveKeyMap
import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.LiveKeyAction
import com.streamvault.domain.model.LiveRemoteLayout
import com.streamvault.domain.model.LiveZapAxis
import org.junit.Test

class LiveHoldGateTest {

    private val request = LiveHoldRequest(PlayerInputAction.OpenEpg, LiveKeyAction.LAST_CHANNEL)

    @Test
    fun `tap runs on key-up, not on key-down`() {
        val gate = LiveHoldGate()

        assertThat(gate.onKeyDown(LiveArrow.RIGHT, 0, false, request)).isEqualTo(LiveHoldVerdict.Swallow)
        assertThat(gate.onKeyUp(LiveArrow.RIGHT)).isEqualTo(LiveHoldVerdict.RunTap(PlayerInputAction.OpenEpg))
        assertThat(gate.hasPending).isFalse()
    }

    @Test
    fun `first repeat fires the hold once and the release is swallowed`() {
        val gate = LiveHoldGate()
        gate.onKeyDown(LiveArrow.RIGHT, 0, false, request)

        assertThat(gate.onKeyDown(LiveArrow.RIGHT, 1, false, request))
            .isEqualTo(LiveHoldVerdict.RunHold(LiveKeyAction.LAST_CHANNEL))
        assertThat(gate.onKeyDown(LiveArrow.RIGHT, 2, true, request)).isEqualTo(LiveHoldVerdict.Swallow)
        assertThat(gate.onKeyDown(LiveArrow.RIGHT, 3, false, null)).isEqualTo(LiveHoldVerdict.Swallow)
        assertThat(gate.onKeyUp(LiveArrow.RIGHT)).isEqualTo(LiveHoldVerdict.Swallow)
        assertThat(gate.hasPending).isFalse()
    }

    @Test
    fun `long-press flag alone also counts as a hold`() {
        val gate = LiveHoldGate()
        gate.onKeyDown(LiveArrow.LEFT, 0, false, request)

        assertThat(gate.onKeyDown(LiveArrow.LEFT, 0, true, request))
            .isEqualTo(LiveHoldVerdict.RunHold(LiveKeyAction.LAST_CHANNEL))
    }

    @Test
    fun `another key going down abandons the pending press without acting`() {
        val gate = LiveHoldGate()
        gate.onKeyDown(LiveArrow.RIGHT, 0, false, request)

        assertThat(gate.onKeyDown(null, 0, false, null)).isEqualTo(LiveHoldVerdict.NotGated)
        assertThat(gate.onKeyUp(LiveArrow.RIGHT)).isEqualTo(LiveHoldVerdict.NotGated)
    }

    @Test
    fun `a fresh press of the same key after a lost key-up starts over`() {
        val gate = LiveHoldGate()
        gate.onKeyDown(LiveArrow.RIGHT, 0, false, request)
        gate.onKeyDown(LiveArrow.RIGHT, 1, false, request) // hold fired; key-up never arrives

        assertThat(gate.onKeyDown(LiveArrow.RIGHT, 0, false, request)).isEqualTo(LiveHoldVerdict.Swallow)
        assertThat(gate.onKeyUp(LiveArrow.RIGHT)).isEqualTo(LiveHoldVerdict.RunTap(PlayerInputAction.OpenEpg))
    }

    @Test
    fun `keys without a request are never gated`() {
        val gate = LiveHoldGate()

        assertThat(gate.onKeyDown(LiveArrow.UP, 0, false, null)).isEqualTo(LiveHoldVerdict.NotGated)
        assertThat(gate.onKeyDown(LiveArrow.UP, 1, false, null)).isEqualTo(LiveHoldVerdict.NotGated)
        assertThat(gate.onKeyUp(LiveArrow.UP)).isEqualTo(LiveHoldVerdict.NotGated)
    }

    @Test
    fun `a repeat arriving with nothing pending neither taps nor holds`() {
        val gate = LiveHoldGate()

        // The key was held while an overlay was up, then the overlay closed mid-hold.
        assertThat(gate.onKeyDown(LiveArrow.RIGHT, 5, false, request)).isEqualTo(LiveHoldVerdict.Swallow)
        assertThat(gate.onKeyUp(LiveArrow.RIGHT)).isEqualTo(LiveHoldVerdict.NotGated)
    }

    @Test
    fun `an overlay opening drops a pending tap but keeps a fired hold swallowing`() {
        val gate = LiveHoldGate()
        gate.onKeyDown(LiveArrow.RIGHT, 0, false, request)
        gate.cancelPendingTap()
        assertThat(gate.onKeyUp(LiveArrow.RIGHT)).isEqualTo(LiveHoldVerdict.NotGated)

        gate.onKeyDown(LiveArrow.RIGHT, 0, false, request)
        gate.onKeyDown(LiveArrow.RIGHT, 1, false, request)
        gate.cancelPendingTap()
        assertThat(gate.onKeyDown(LiveArrow.RIGHT, 2, false, null)).isEqualTo(LiveHoldVerdict.Swallow)
        assertThat(gate.onKeyUp(LiveArrow.RIGHT)).isEqualTo(LiveHoldVerdict.Swallow)
    }

    @Test
    fun `hold request only for panel keys with a hold action on a clear live screen`() {
        allLayouts(
            firstKeyHold = LiveKeyAction.CATEGORIES,
            secondKeyHold = LiveKeyAction.LAST_CHANNEL
        ).forEach { (layout, isRtl) ->
            val clear = PlayerInputState(contentType = "LIVE", isCatchUpPlayback = false, isRtl = isRtl, liveRemoteLayout = layout)
            val map = resolveLiveKeyMap(layout, isRtl)
            LiveArrow.entries.forEach { arrow ->
                val key = arrow.toKey()
                val binding = map.binding(arrow)
                val expected = when (binding.tap) {
                    LiveTapAction.CHANNEL_LIST -> LiveHoldRequest(PlayerInputAction.OpenChannelList, binding.hold)
                    LiveTapAction.GUIDE -> LiveHoldRequest(PlayerInputAction.OpenEpg, binding.hold)
                    else -> null
                }
                assertThat(liveHoldRequest(clear, key)).isEqualTo(expected)
                // A passive channel info overlay counts as clear.
                val passive = clear.copy(showChannelInfoOverlay = true, channelInfoPassive = true)
                assertThat(liveHoldRequest(passive, key)).isEqualTo(expected)
                // Anywhere else the key keeps its own meaning.
                listOf(
                    clear.copy(showChannelInfoOverlay = true),
                    clear.copy(showChannelListOverlay = true),
                    clear.copy(showCategoryListOverlay = true),
                    clear.copy(showEpgOverlay = true),
                    clear.copy(showControls = true),
                    clear.copy(showTrackSelection = true),
                    clear.copy(isCatchUpPlayback = true),
                    clear.copy(contentType = "MOVIE")
                ).forEach { state ->
                    assertThat(liveHoldRequest(state, key)).isNull()
                }
            }
        }
    }

    @Test
    fun `no hold request when hold actions are off`() {
        allLayouts().forEach { (layout, isRtl) ->
            val clear = PlayerInputState(contentType = "LIVE", isCatchUpPlayback = false, isRtl = isRtl, liveRemoteLayout = layout)
            LiveArrow.entries.forEach { arrow ->
                assertThat(liveHoldRequest(clear, arrow.toKey())).isNull()
            }
        }
    }

    @Test
    fun `holds land on up and down when left and right switch channels`() {
        val layout = LiveRemoteLayout(zapAxis = LiveZapAxis.HORIZONTAL, secondKeyHold = LiveKeyAction.AUDIO_TRACK)
        val clear = PlayerInputState(contentType = "LIVE", isCatchUpPlayback = false, isRtl = false, liveRemoteLayout = layout)

        assertThat(liveHoldRequest(clear, PlayerInputKey.DpadDown))
            .isEqualTo(LiveHoldRequest(PlayerInputAction.OpenEpg, LiveKeyAction.AUDIO_TRACK))
        assertThat(liveHoldRequest(clear, PlayerInputKey.DpadUp)).isNull() // channel list key: hold off
        assertThat(liveHoldRequest(clear, PlayerInputKey.DpadRight)).isNull() // zap key
        assertThat(liveHoldRequest(clear, PlayerInputKey.DpadLeft)).isNull() // zap key
    }

    @Test
    fun `a last channel press with a guide hold is gated with the last channel tap`() {
        val layout = LiveRemoteLayout(secondKeyPress = LiveKeyAction.LAST_CHANNEL, secondKeyHold = LiveKeyAction.GUIDE)
        val clear = PlayerInputState(contentType = "LIVE", isCatchUpPlayback = false, isRtl = false, liveRemoteLayout = layout)

        assertThat(liveHoldRequest(clear, PlayerInputKey.DpadRight))
            .isEqualTo(LiveHoldRequest(PlayerInputAction.ZapToLastChannelOrNotify, LiveKeyAction.GUIDE))
        assertThat(liveHoldRequest(clear, PlayerInputKey.DpadLeft)).isNull() // channel list, no hold
        // With the category list open the tap passes, so the key is not gated.
        assertThat(liveHoldRequest(clear.copy(showCategoryListOverlay = true), PlayerInputKey.DpadRight)).isNull()
    }

    @Test
    fun `each panel press action is gated with its own tap action`() {
        val expected = mapOf(
            LiveKeyAction.AUDIO_TRACK to PlayerInputAction.OpenAudioTracks,
            LiveKeyAction.SUBTITLES to PlayerInputAction.OpenSubtitleTracks,
            LiveKeyAction.CATEGORIES to PlayerInputAction.OpenCategoryList
        )
        expected.forEach { (press, action) ->
            val layout = LiveRemoteLayout(firstKeyPress = press, firstKeyHold = LiveKeyAction.LAST_CHANNEL)
            val clear = PlayerInputState(contentType = "LIVE", isCatchUpPlayback = false, isRtl = false, liveRemoteLayout = layout)

            assertThat(liveHoldRequest(clear, PlayerInputKey.DpadLeft))
                .isEqualTo(LiveHoldRequest(action, LiveKeyAction.LAST_CHANNEL))
        }
    }

    private fun LiveArrow.toKey(): PlayerInputKey = when (this) {
        LiveArrow.UP -> PlayerInputKey.DpadUp
        LiveArrow.DOWN -> PlayerInputKey.DpadDown
        LiveArrow.LEFT -> PlayerInputKey.DpadLeft
        LiveArrow.RIGHT -> PlayerInputKey.DpadRight
    }
}
