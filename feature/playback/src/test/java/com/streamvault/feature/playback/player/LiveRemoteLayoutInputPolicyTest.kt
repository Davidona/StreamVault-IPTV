package com.streamvault.feature.playback.player

import com.streamvault.domain.model.LiveArrow
import com.streamvault.domain.model.LiveKeyAction
import com.streamvault.domain.model.LiveTapAction
import com.streamvault.domain.model.resolveLiveKeyMap
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import com.streamvault.domain.model.LiveRemoteLayout
import com.streamvault.domain.model.LiveZapAxis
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
                    LiveTapAction.LAST_CHANNEL -> PlayerInputAction.ZapToLastChannelOrNotify
                    LiveTapAction.CATEGORIES -> PlayerInputAction.OpenCategoryList
                    LiveTapAction.AUDIO_TRACK -> PlayerInputAction.OpenAudioTracks
                    LiveTapAction.SUBTITLES -> PlayerInputAction.OpenSubtitleTracks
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

    @Test
    fun `passive channel info overlay behaves like a clear screen for arrows and channel keys`() {
        val keys = arrows.values + listOf(
            PlayerInputKey.ChannelUp,
            PlayerInputKey.ChannelDown,
            PlayerInputKey.MediaNext,
            PlayerInputKey.Guide
        )
        allLayouts().forEach { (layout, isRtl) ->
            val clear = state(layout, isRtl)
            val passive = clear.copy(showChannelInfoOverlay = true, channelInfoPassive = true)
            keys.forEach { key ->
                assertWithMessage("$layout rtl=$isRtl $key")
                    .that(playerPreviewInputDecision(passive, key).action)
                    .isEqualTo(playerPreviewInputDecision(clear, key).action)
                assertWithMessage("$layout rtl=$isRtl $key")
                    .that(handled(passive, key)).isEqualTo(handled(clear, key))
            }
        }
    }

    @Test
    fun `ok and info make a passive channel info overlay active`() {
        val passive = state(LiveRemoteLayout.DEFAULT, isRtl = false)
            .copy(showChannelInfoOverlay = true, channelInfoPassive = true)

        listOf(PlayerInputKey.DpadCenter, PlayerInputKey.Enter, PlayerInputKey.Info).forEach { key ->
            assertThat(playerInputDecision(passive, key).action).isEqualTo(PlayerInputAction.OpenChannelInfo)
        }
    }

    @Test
    fun `an active channel info overlay still closes on ok and info`() {
        val active = state(LiveRemoteLayout.DEFAULT, isRtl = false).copy(showChannelInfoOverlay = true)

        assertThat(playerInputDecision(active, PlayerInputKey.DpadCenter).action)
            .isEqualTo(PlayerInputAction.CloseChannelInfo)
        assertThat(playerInputDecision(active, PlayerInputKey.Info).action)
            .isEqualTo(PlayerInputAction.CloseChannelInfo)
    }

    @Test
    fun `an open sub-panel keeps the overlay active even when flagged passive`() {
        allLayouts().forEach { (layout, isRtl) ->
            val state = state(layout, isRtl).copy(
                showChannelInfoOverlay = true,
                channelInfoSubPanelOpen = true,
                channelInfoPassive = true
            )
            arrows.values.forEach { key ->
                assertThat(playerPreviewInputDecision(state, key).action).isEqualTo(PlayerInputAction.Pass)
                assertThat(playerInputDecision(state, key).action).isEqualTo(PlayerInputAction.Pass)
            }
        }
    }

    @Test
    fun `horizontal zap keeps zapping through a passive overlay`() {
        val layout = LiveRemoteLayout(zapAxis = LiveZapAxis.HORIZONTAL)
        val passive = state(layout, isRtl = false).copy(showChannelInfoOverlay = true, channelInfoPassive = true)
        val active = passive.copy(channelInfoPassive = false)

        // The second press after a zap: the overlay is up but passive, so Right zaps again.
        assertThat(handled(passive, PlayerInputKey.DpadRight)).isEqualTo(PlayerInputAction.PlayNext)
        // Opened with OK, the overlay's buttons own Left/Right.
        assertThat(handled(active, PlayerInputKey.DpadRight)).isEqualTo(PlayerInputAction.Pass)
    }

    /** What the screen ends up doing: the preview pass first, then the regular key pass. */
    @Test
    fun `inside the channel list the arrow toward its side opens categories`() {
        allLayouts().forEach { (layout, isRtl) ->
            val map = resolveLiveKeyMap(layout, isRtl)
            val toward = arrows.getValue(map.categoriesArrow)
            val away = arrows.getValue(if (map.categoriesArrow == LiveArrow.LEFT) LiveArrow.RIGHT else LiveArrow.LEFT)
            val listOpen = state(layout, isRtl).copy(showChannelListOverlay = true)

            assertWithMessage("$layout rtl=$isRtl").that(playerInputDecision(listOpen, toward).action)
                .isEqualTo(PlayerInputAction.OpenCategoryList)
            assertWithMessage("$layout rtl=$isRtl").that(handled(listOpen, away))
                .isNotEqualTo(PlayerInputAction.OpenCategoryList)
        }
    }

    @Test
    fun `the category list owns both horizontal arrows and never zaps behind it`() {
        allLayouts().forEach { (layout, isRtl) ->
            val categoriesOpen = state(layout, isRtl).copy(showCategoryListOverlay = true)

            // #385: the arrow away from the list opens the focused category in the list itself, so
            // neither arrow may open the guide, another panel or a seek behind it.
            listOf(PlayerInputKey.DpadLeft, PlayerInputKey.DpadRight).forEach { key ->
                val decision = playerInputDecision(categoriesOpen, key)
                assertWithMessage("$layout rtl=$isRtl $key").that(decision.action).isEqualTo(PlayerInputAction.Pass)
                assertWithMessage("$layout rtl=$isRtl $key").that(decision.notifyLiveOverlayInteraction).isTrue()
            }
            arrows.values.forEach { key ->
                assertWithMessage("$layout rtl=$isRtl $key").that(playerInputDecision(categoriesOpen, key).action)
                    .isNotIn(zapActions)
            }
        }
    }

    @Test
    fun `a panel key press runs its mapped action on a clear live screen`() {
        val expected = mapOf(
            LiveKeyAction.LAST_CHANNEL to PlayerInputAction.ZapToLastChannelOrNotify,
            LiveKeyAction.AUDIO_TRACK to PlayerInputAction.OpenAudioTracks,
            LiveKeyAction.SUBTITLES to PlayerInputAction.OpenSubtitleTracks,
            LiveKeyAction.CATEGORIES to PlayerInputAction.OpenCategoryList,
            LiveKeyAction.CHANNEL_LIST to PlayerInputAction.OpenChannelList,
            LiveKeyAction.GUIDE to PlayerInputAction.OpenEpg
        )
        expected.forEach { (press, action) ->
            val ltr = state(LiveRemoteLayout(secondKeyPress = press), isRtl = false)
            assertWithMessage("right press=$press").that(handled(ltr, PlayerInputKey.DpadRight)).isEqualTo(action)

            val rtl = state(LiveRemoteLayout(secondKeyPress = press), isRtl = true)
            assertWithMessage("rtl left press=$press").that(handled(rtl, PlayerInputKey.DpadLeft)).isEqualTo(action)

            val horizontal = state(
                LiveRemoteLayout(zapAxis = LiveZapAxis.HORIZONTAL, secondKeyPress = press),
                isRtl = false
            )
            assertWithMessage("down press=$press").that(handled(horizontal, PlayerInputKey.DpadDown)).isEqualTo(action)
        }
    }

    @Test
    fun `a last channel press never switches channels behind an open list`() {
        val layouts = listOf(
            LiveRemoteLayout(secondKeyPress = LiveKeyAction.LAST_CHANNEL),
            LiveRemoteLayout(firstKeyPress = LiveKeyAction.LAST_CHANNEL, secondKeyPress = LiveKeyAction.CHANNEL_LIST)
        )
        layouts.forEach { layout ->
            listOf(false, true).forEach { isRtl ->
                val map = resolveLiveKeyMap(layout, isRtl)
                val lastChannelArrow = LiveArrow.entries.first { map.binding(it).tap == LiveTapAction.LAST_CHANNEL }
                val key = arrows.getValue(lastChannelArrow)

                // With the category list open the tap passes, like a zap key.
                val categoriesOpen = state(layout, isRtl).copy(showCategoryListOverlay = true)
                assertWithMessage("$layout rtl=$isRtl categories").that(playerInputDecision(categoriesOpen, key).action)
                    .isEqualTo(PlayerInputAction.Pass)
                assertWithMessage("$layout rtl=$isRtl categories").that(handled(categoriesOpen, key))
                    .isNotEqualTo(PlayerInputAction.ZapToLastChannelOrNotify)

                // The channel list and the guide own the key too.
                listOf(
                    state(layout, isRtl).copy(showChannelListOverlay = true),
                    state(layout, isRtl).copy(showEpgOverlay = true)
                ).forEach { open ->
                    assertWithMessage("$layout rtl=$isRtl").that(handled(open, key))
                        .isNotEqualTo(PlayerInputAction.ZapToLastChannelOrNotify)
                }
            }
        }
    }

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
