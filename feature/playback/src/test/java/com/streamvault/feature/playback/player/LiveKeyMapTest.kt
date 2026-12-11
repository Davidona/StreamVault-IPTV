package com.streamvault.feature.playback.player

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
            holdGuideKey = LiveHoldAction.FULL_GUIDE
        ).forEach { (layout, isRtl) ->
            val map = resolveLiveKeyMap(layout, isRtl)
            LiveArrow.entries.map(map::binding).forEach { binding ->
                val expected = when (binding.tap) {
                    LiveTapAction.CHANNEL_LIST -> LiveHoldAction.LAST_CHANNEL
                    LiveTapAction.GUIDE -> LiveHoldAction.FULL_GUIDE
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
