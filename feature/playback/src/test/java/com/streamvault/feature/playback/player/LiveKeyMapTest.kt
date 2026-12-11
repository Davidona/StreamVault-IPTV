package com.streamvault.feature.playback.player

import com.streamvault.domain.model.LiveArrow
import com.streamvault.domain.model.LiveTapAction
import com.streamvault.domain.model.PanelSide
import com.streamvault.domain.model.resolveLiveKeyMap
import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.LiveHoldAction
import com.streamvault.domain.model.LiveRemoteLayout
import com.streamvault.domain.model.LiveZapAxis
import org.junit.Test

class LiveKeyMapTest {

    @Test
    fun `default layout reproduces today's LTR keys`() {
        val map = resolveLiveKeyMap(LiveRemoteLayout.DEFAULT, isRtl = false)

        assertThat(map.up.tap).isEqualTo(LiveTapAction.NEXT_CHANNEL)
        assertThat(map.down.tap).isEqualTo(LiveTapAction.PREVIOUS_CHANNEL)
        assertThat(map.left.tap).isEqualTo(LiveTapAction.CHANNEL_LIST)
        assertThat(map.right.tap).isEqualTo(LiveTapAction.GUIDE)
        assertThat(map.swapChannelKeys).isFalse()
    }

    @Test
    fun `default layout reproduces today's RTL keys`() {
        val map = resolveLiveKeyMap(LiveRemoteLayout.DEFAULT, isRtl = true)

        assertThat(map.up.tap).isEqualTo(LiveTapAction.NEXT_CHANNEL)
        assertThat(map.down.tap).isEqualTo(LiveTapAction.PREVIOUS_CHANNEL)
        assertThat(map.left.tap).isEqualTo(LiveTapAction.GUIDE)
        assertThat(map.right.tap).isEqualTo(LiveTapAction.CHANNEL_LIST)
    }

    @Test
    fun `horizontal zap puts next on the end side and panels on up and down`() {
        val layout = LiveRemoteLayout(zapAxis = LiveZapAxis.HORIZONTAL)

        val ltr = resolveLiveKeyMap(layout, isRtl = false)
        assertThat(ltr.right.tap).isEqualTo(LiveTapAction.NEXT_CHANNEL)
        assertThat(ltr.left.tap).isEqualTo(LiveTapAction.PREVIOUS_CHANNEL)
        assertThat(ltr.up.tap).isEqualTo(LiveTapAction.CHANNEL_LIST)
        assertThat(ltr.down.tap).isEqualTo(LiveTapAction.GUIDE)

        val rtl = resolveLiveKeyMap(layout, isRtl = true)
        assertThat(rtl.left.tap).isEqualTo(LiveTapAction.NEXT_CHANNEL)
        assertThat(rtl.right.tap).isEqualTo(LiveTapAction.PREVIOUS_CHANNEL)
        assertThat(rtl.up.tap).isEqualTo(LiveTapAction.CHANNEL_LIST)
        assertThat(rtl.down.tap).isEqualTo(LiveTapAction.GUIDE)
    }

    @Test
    fun `swaps are relative to the locale default`() {
        val swapped = LiveRemoteLayout(swapZap = true, swapPanels = true)

        val ltr = resolveLiveKeyMap(swapped, isRtl = false)
        assertThat(ltr.up.tap).isEqualTo(LiveTapAction.PREVIOUS_CHANNEL)
        assertThat(ltr.down.tap).isEqualTo(LiveTapAction.NEXT_CHANNEL)
        assertThat(ltr.left.tap).isEqualTo(LiveTapAction.GUIDE)
        assertThat(ltr.right.tap).isEqualTo(LiveTapAction.CHANNEL_LIST)

        // RTL's default already has the channel list on the right, so swapping moves it to the left.
        val rtl = resolveLiveKeyMap(swapped, isRtl = true)
        assertThat(rtl.left.tap).isEqualTo(LiveTapAction.CHANNEL_LIST)
        assertThat(rtl.right.tap).isEqualTo(LiveTapAction.GUIDE)
    }

    @Test
    fun `every layout has one next, one previous, one channel list and one guide on separate axes`() {
        allLayouts().forEach { (layout, isRtl) ->
            val map = resolveLiveKeyMap(layout, isRtl)
            val bindings = LiveArrow.entries.associateWith(map::binding)

            assertThat(bindings.values.map { it.tap }).containsExactlyElementsIn(LiveTapAction.entries)
            val zapArrows = bindings.filterValues { it.tap.isZap }.keys
            val expectVertical = layout.zapAxis == LiveZapAxis.VERTICAL
            assertThat(zapArrows.map { it.isVertical }.toSet()).containsExactly(expectVertical)
        }
    }

    @Test
    fun `hold actions follow their panel and never land on zap keys`() {
        allLayouts(
            holdChannelListKey = LiveHoldAction.LAST_CHANNEL,
            holdGuideKey = LiveHoldAction.AUDIO_TRACK
        ).forEach { (layout, isRtl) ->
            val map = resolveLiveKeyMap(layout, isRtl)
            LiveArrow.entries.map(map::binding).forEach { binding ->
                val expected = when (binding.tap) {
                    LiveTapAction.CHANNEL_LIST -> LiveHoldAction.LAST_CHANNEL
                    LiveTapAction.GUIDE -> LiveHoldAction.AUDIO_TRACK
                    LiveTapAction.NEXT_CHANNEL, LiveTapAction.PREVIOUS_CHANNEL -> LiveHoldAction.OFF
                }
                assertThat(binding.hold).isEqualTo(expected)
            }
        }
    }

    @Test
    fun `channel key swap is passed through untouched by the arrow layout`() {
        allLayouts().forEach { (layout, isRtl) ->
            assertThat(resolveLiveKeyMap(layout, isRtl).swapChannelKeys).isEqualTo(layout.swapChannelKeys)
        }
    }

    @Test
    fun `legacy reverse setting swaps both the d-pad zap and the channel keys`() {
        assertThat(LiveRemoteLayout.fromLegacyInvert(false)).isEqualTo(LiveRemoteLayout.DEFAULT)

        val legacy = LiveRemoteLayout.fromLegacyInvert(true)
        val map = resolveLiveKeyMap(legacy, isRtl = false)
        assertThat(map.up.tap).isEqualTo(LiveTapAction.PREVIOUS_CHANNEL)
        assertThat(map.down.tap).isEqualTo(LiveTapAction.NEXT_CHANNEL)
        assertThat(map.left.tap).isEqualTo(LiveTapAction.CHANNEL_LIST)
        assertThat(map.swapChannelKeys).isTrue()
    }
}

/** All 16 arrow/CH layouts in LTR and RTL: the 32 resolved maps of the spec. */
class LiveKeyMapPanelSideTest {

    @Test
    fun `default panels dock where they do today`() {
        val ltr = resolveLiveKeyMap(LiveRemoteLayout.DEFAULT, isRtl = false)
        assertThat(ltr.channelListSide).isEqualTo(PanelSide.LEFT)
        assertThat(ltr.guideSide).isEqualTo(PanelSide.RIGHT)
        assertThat(ltr.categoriesArrow).isEqualTo(LiveArrow.LEFT)

        val rtl = resolveLiveKeyMap(LiveRemoteLayout.DEFAULT, isRtl = true)
        assertThat(rtl.channelListSide).isEqualTo(PanelSide.RIGHT)
        assertThat(rtl.guideSide).isEqualTo(PanelSide.LEFT)
        assertThat(rtl.categoriesArrow).isEqualTo(LiveArrow.RIGHT)
    }

    @Test
    fun `swapped horizontal panels dock on the side of the key that opens them`() {
        val map = resolveLiveKeyMap(LiveRemoteLayout(swapPanels = true), isRtl = false)

        assertThat(map.right.tap).isEqualTo(LiveTapAction.CHANNEL_LIST)
        assertThat(map.channelListSide).isEqualTo(PanelSide.RIGHT)
        assertThat(map.guideSide).isEqualTo(PanelSide.LEFT)
        assertThat(map.categoriesArrow).isEqualTo(LiveArrow.RIGHT)
    }

    @Test
    fun `every layout docks the panels on opposite sides`() {
        allLayouts().forEach { (layout, isRtl) ->
            val map = resolveLiveKeyMap(layout, isRtl)
            assertThat(map.guideSide).isNotEqualTo(map.channelListSide)
            assertThat(map.categoriesArrow.isVertical).isFalse()
        }
    }

    @Test
    fun `with left and right panels the opening key points at its panel`() {
        allLayouts().filter { it.first.zapAxis == LiveZapAxis.VERTICAL }.forEach { (layout, isRtl) ->
            val map = resolveLiveKeyMap(layout, isRtl)
            val channelListArrow = if (map.left.tap == LiveTapAction.CHANNEL_LIST) LiveArrow.LEFT else LiveArrow.RIGHT
            // Press the same key again to go deeper.
            assertThat(map.categoriesArrow).isEqualTo(channelListArrow)
        }
    }

    @Test
    fun `with up and down panels the docking sides stay the locale default`() {
        allLayouts().filter { it.first.zapAxis == LiveZapAxis.HORIZONTAL }.forEach { (layout, isRtl) ->
            val map = resolveLiveKeyMap(layout, isRtl)
            assertThat(map.channelListSide).isEqualTo(if (isRtl) PanelSide.RIGHT else PanelSide.LEFT)
        }
    }
}

internal fun allLayouts(
    holdChannelListKey: LiveHoldAction = LiveHoldAction.OFF,
    holdGuideKey: LiveHoldAction = LiveHoldAction.OFF
): List<Pair<LiveRemoteLayout, Boolean>> = buildList {
    for (axis in LiveZapAxis.entries) for (swapZap in listOf(false, true)) for (swapPanels in listOf(false, true))
        for (swapChannelKeys in listOf(false, true)) for (isRtl in listOf(false, true)) {
            add(
                LiveRemoteLayout(
                    zapAxis = axis,
                    swapZap = swapZap,
                    swapPanels = swapPanels,
                    holdChannelListKey = holdChannelListKey,
                    holdGuideKey = holdGuideKey,
                    swapChannelKeys = swapChannelKeys
                ) to isRtl
            )
        }
}
