package com.streamvault.feature.playback.player

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import com.streamvault.domain.model.LiveRemoteLayout
import org.junit.Test

/** Runs the input policy against every Live TV remote layout (spec section 7, test 2). */
class LiveRemoteLayoutInputPolicyTest {

    private val arrows = mapOf(
        LiveArrow.UP to PlayerInputKey.DpadUp,
        LiveArrow.DOWN to PlayerInputKey.DpadDown,
        LiveArrow.LEFT to PlayerInputKey.DpadLeft,
        LiveArrow.RIGHT to PlayerInputKey.DpadRight
    )

    private val zapActions = setOf(PlayerInputAction.PlayNext, PlayerInputAction.PlayPrevious)

    @Test
    fun `clear live screen zaps on the zap pair and opens panels on the other pair`() {
        allLayouts().forEach { (layout, isRtl) ->
            val state = state(layout, isRtl)
            val map = resolveLiveKeyMap(layout, isRtl)
            arrows.forEach { (arrow, key) ->
                val expected = when (map.binding(arrow).tap) {
                    LiveTapAction.NEXT_CHANNEL -> PlayerInputAction.PlayNext
                    LiveTapAction.PREVIOUS_CHANNEL -> PlayerInputAction.PlayPrevious
                    LiveTapAction.CHANNEL_LIST -> PlayerInputAction.OpenChannelList
                    LiveTapAction.GUIDE -> PlayerInputAction.OpenEpg
                }
                val handled = handled(state, key)
                assertWithMessage("$layout rtl=$isRtl $arrow").that(handled).isEqualTo(expected)
                // Zaps are taken in the preview pass, before focused children see the key.
                val preview = playerPreviewInputDecision(state, key).action
                if (expected in zapActions) {
                    assertWithMessage("$layout rtl=$isRtl $arrow").that(preview).isEqualTo(expected)
                } else {
                    assertWithMessage("$layout rtl=$isRtl $arrow").that(preview).isEqualTo(PlayerInputAction.Pass)
                }
            }
        }
    }

    @Test
    fun `channel keys follow only the channel key swap`() {
        allLayouts().forEach { (layout, isRtl) ->
            val next = if (layout.swapChannelKeys) PlayerInputAction.PlayPrevious else PlayerInputAction.PlayNext
            val previous = if (layout.swapChannelKeys) PlayerInputAction.PlayNext else PlayerInputAction.PlayPrevious
            val state = state(layout, isRtl)

            listOf(PlayerInputKey.ChannelUp, PlayerInputKey.DpadUpRight).forEach { key ->
                assertThat(playerPreviewInputDecision(state, key).action).isEqualTo(next)
                assertThat(playerInputDecision(state, key).action).isEqualTo(next)
            }
            listOf(PlayerInputKey.ChannelDown, PlayerInputKey.DpadDownLeft).forEach { key ->
                assertThat(playerPreviewInputDecision(state, key).action).isEqualTo(previous)
                assertThat(playerInputDecision(state, key).action).isEqualTo(previous)
            }
            // Media Next mirrors CH+.
            assertThat(playerInputDecision(state, PlayerInputKey.MediaNext).action).isEqualTo(next)
            // Catch-up keeps the dedicated keys as an explicit channel switch, with the same swap.
            assertThat(playerInputDecision(state.copy(isCatchUpPlayback = true), PlayerInputKey.ChannelUp).action)
                .isEqualTo(next)
        }
    }

    @Test
    fun `catch-up and vod ignore the layout`() {
        val baseStates = listOf(
            PlayerInputState(contentType = "LIVE", isCatchUpPlayback = true, isRtl = false),
            PlayerInputState(contentType = "MOVIE", isCatchUpPlayback = false, isRtl = false),
            PlayerInputState(contentType = "SERIES_EPISODE", isCatchUpPlayback = false, isRtl = false, canOpenEpisodePicker = true)
        )
        allLayouts().forEach { (layout, isRtl) ->
            baseStates.forEach { base ->
                val reference = base.copy(isRtl = isRtl)
                val withLayout = reference.copy(liveRemoteLayout = layout)
                (arrows.values + PlayerInputKey.MediaNext).forEach { key ->
                    assertWithMessage("$layout ${base.contentType} $key").that(playerInputDecision(withLayout, key))
                        .isEqualTo(playerInputDecision(reference, key))
                    assertThat(playerPreviewInputDecision(withLayout, key))
                        .isEqualTo(playerPreviewInputDecision(reference, key))
                }
            }
        }
    }

    @Test
    fun `channel info overlay keeps zapping only on a vertical zap pair`() {
        allLayouts().forEach { (layout, isRtl) ->
            val state = state(layout, isRtl).copy(showChannelInfoOverlay = true)
            val map = resolveLiveKeyMap(layout, isRtl)
            arrows.forEach { (arrow, key) ->
                val tap = map.binding(arrow).tap
                val preview = playerPreviewInputDecision(state, key).action
                if (tap.isZap && arrow.isVertical) {
                    assertWithMessage("$layout rtl=$isRtl $arrow").that(preview).isIn(zapActions)
                } else {
                    // The overlay's quick actions own this arrow: nothing may zap or open a panel.
                    assertWithMessage("$layout rtl=$isRtl $arrow").that(preview).isEqualTo(PlayerInputAction.Pass)
                    assertWithMessage("$layout rtl=$isRtl $arrow")
                        .that(playerInputDecision(state, key).action).isEqualTo(PlayerInputAction.Pass)
                }
            }
        }
    }

    @Test
    fun `open panels never zap on arrows`() {
        val panelStates = listOf<(PlayerInputState) -> PlayerInputState>(
            { it.copy(showChannelListOverlay = true) },
            { it.copy(showCategoryListOverlay = true) },
            { it.copy(showEpgOverlay = true) }
        )
        allLayouts().forEach { (layout, isRtl) ->
            panelStates.forEach { open ->
                val state = open(state(layout, isRtl))
                arrows.forEach { (arrow, key) ->
                    assertWithMessage("$layout rtl=$isRtl $arrow").that(playerPreviewInputDecision(state, key).action).isEqualTo(PlayerInputAction.Pass)
                    assertWithMessage("$layout rtl=$isRtl $arrow").that(playerInputDecision(state, key).action).isNotIn(zapActions)
                }
            }
        }
    }

    @Test
    fun `controls, error panel and sub-panel keep their arrows in every layout`() {
        allLayouts().forEach { (layout, isRtl) ->
            listOf(
                state(layout, isRtl).copy(showControls = true),
                state(layout, isRtl).copy(showChannelInfoOverlay = true, channelInfoSubPanelOpen = true)
            ).forEach { state ->
                arrows.values.forEach { key ->
                    assertThat(playerPreviewInputDecision(state, key).action).isEqualTo(PlayerInputAction.Pass)
                    assertThat(playerInputDecision(state, key).action).isEqualTo(PlayerInputAction.Pass)
                }
            }
            val error = state(layout, isRtl).copy(showErrorOverlay = true)
            listOf(PlayerInputKey.DpadLeft, PlayerInputKey.DpadRight).forEach { key ->
                assertThat(playerPreviewInputDecision(error, key).action).isEqualTo(PlayerInputAction.Pass)
                assertThat(playerInputDecision(error, key).action).isEqualTo(PlayerInputAction.Pass)
            }
        }
    }

    /** What the screen ends up doing: the preview pass first, then the regular key pass. */
    private fun handled(state: PlayerInputState, key: PlayerInputKey): PlayerInputAction {
        val preview = playerPreviewInputDecision(state, key).action
        return if (preview != PlayerInputAction.Pass) preview else playerInputDecision(state, key).action
    }

    private fun state(layout: LiveRemoteLayout, isRtl: Boolean) = PlayerInputState(
        contentType = "LIVE",
        isCatchUpPlayback = false,
        isRtl = isRtl,
        liveRemoteLayout = layout
    )
}
