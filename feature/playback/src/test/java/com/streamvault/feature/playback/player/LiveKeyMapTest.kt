package com.streamvault.feature.playback.player

import com.streamvault.domain.model.LiveArrow
import com.streamvault.domain.model.LiveTapAction
import com.streamvault.domain.model.PanelSide
import com.streamvault.domain.model.resolveLiveKeyMap
import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.LiveKeyAction
import com.streamvault.domain.model.LiveRemoteLayout
import com.streamvault.domain.model.LiveZapAxis
import com.streamvault.domain.model.panelArrows
import com.streamvault.domain.model.reachesChannelList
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
        // Holding the guide key goes back to the last channel out of the box.
        assertThat(map.right.hold).isEqualTo(LiveKeyAction.LAST_CHANNEL)
        assertThat(map.left.hold).isEqualTo(LiveKeyAction.NONE)
    }

    @Test
    fun `default layout reproduces today's RTL keys`() {
        val map = resolveLiveKeyMap(LiveRemoteLayout.DEFAULT, isRtl = true)

        assertThat(map.up.tap).isEqualTo(LiveTapAction.NEXT_CHANNEL)
        assertThat(map.down.tap).isEqualTo(LiveTapAction.PREVIOUS_CHANNEL)
        assertThat(map.left.tap).isEqualTo(LiveTapAction.GUIDE)
        assertThat(map.right.tap).isEqualTo(LiveTapAction.CHANNEL_LIST)
        assertThat(map.left.hold).isEqualTo(LiveKeyAction.LAST_CHANNEL)
        assertThat(map.right.hold).isEqualTo(LiveKeyAction.NONE)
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
        val swapped = LiveRemoteLayout(
            swapZap = true,
            firstKeyPress = LiveKeyAction.GUIDE,
            secondKeyPress = LiveKeyAction.CHANNEL_LIST
        )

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
    fun `a remapped second key press with a hold on the guide keeps the hold on that key`() {
        val layout = LiveRemoteLayout(
            secondKeyPress = LiveKeyAction.LAST_CHANNEL,
            secondKeyHold = LiveKeyAction.GUIDE
        )

        val ltr = resolveLiveKeyMap(layout, isRtl = false)
        assertThat(ltr.right.tap).isEqualTo(LiveTapAction.LAST_CHANNEL)
        assertThat(ltr.right.hold).isEqualTo(LiveKeyAction.GUIDE)
        assertThat(ltr.left.tap).isEqualTo(LiveTapAction.CHANNEL_LIST)
        assertThat(ltr.left.hold).isEqualTo(LiveKeyAction.NONE)

        val rtl = resolveLiveKeyMap(layout, isRtl = true)
        assertThat(rtl.left.tap).isEqualTo(LiveTapAction.LAST_CHANNEL)
        assertThat(rtl.left.hold).isEqualTo(LiveKeyAction.GUIDE)
        assertThat(rtl.right.tap).isEqualTo(LiveTapAction.CHANNEL_LIST)
    }

    @Test
    fun `every press action maps to its tap action`() {
        val expected = mapOf(
            LiveKeyAction.CHANNEL_LIST to LiveTapAction.CHANNEL_LIST,
            LiveKeyAction.GUIDE to LiveTapAction.GUIDE,
            LiveKeyAction.LAST_CHANNEL to LiveTapAction.LAST_CHANNEL,
            LiveKeyAction.CATEGORIES to LiveTapAction.CATEGORIES,
            LiveKeyAction.AUDIO_TRACK to LiveTapAction.AUDIO_TRACK,
            LiveKeyAction.SUBTITLES to LiveTapAction.SUBTITLES
        )
        assertThat(LiveRemoteLayout.PRESS_ACTIONS).containsExactlyElementsIn(expected.keys)

        LiveRemoteLayout.PRESS_ACTIONS.forEach { press ->
            val map = resolveLiveKeyMap(LiveRemoteLayout(firstKeyPress = press), isRtl = false)
            assertThat(map.left.tap).isEqualTo(expected.getValue(press))
            assertThat(map.up.tap.isZap).isTrue()
            assertThat(map.left.tap.isZap).isFalse()
        }
    }

    @Test
    fun `a press of none falls back to the key's default`() {
        val layout = LiveRemoteLayout(firstKeyPress = LiveKeyAction.NONE, secondKeyPress = LiveKeyAction.NONE)

        val ltr = resolveLiveKeyMap(layout, isRtl = false)
        assertThat(ltr.left.tap).isEqualTo(LiveTapAction.CHANNEL_LIST)
        assertThat(ltr.right.tap).isEqualTo(LiveTapAction.GUIDE)

        val rtl = resolveLiveKeyMap(layout, isRtl = true)
        assertThat(rtl.right.tap).isEqualTo(LiveTapAction.CHANNEL_LIST)
        assertThat(rtl.left.tap).isEqualTo(LiveTapAction.GUIDE)
    }

    @Test
    fun `horizontal zap takes the first key on up and the second on down`() {
        val layout = LiveRemoteLayout(
            zapAxis = LiveZapAxis.HORIZONTAL,
            firstKeyPress = LiveKeyAction.AUDIO_TRACK,
            firstKeyHold = LiveKeyAction.SUBTITLES,
            secondKeyPress = LiveKeyAction.LAST_CHANNEL,
            secondKeyHold = LiveKeyAction.CATEGORIES
        )

        listOf(false, true).forEach { isRtl ->
            val map = resolveLiveKeyMap(layout, isRtl)
            assertThat(map.up.tap).isEqualTo(LiveTapAction.AUDIO_TRACK)
            assertThat(map.up.hold).isEqualTo(LiveKeyAction.SUBTITLES)
            assertThat(map.down.tap).isEqualTo(LiveTapAction.LAST_CHANNEL)
            assertThat(map.down.hold).isEqualTo(LiveKeyAction.CATEGORIES)
            assertThat(map.left.hold).isEqualTo(LiveKeyAction.NONE)
            assertThat(map.right.hold).isEqualTo(LiveKeyAction.NONE)
        }
    }

    @Test
    fun `panel arrows are the first and second key per axis and direction`() {
        val vertical = LiveRemoteLayout()
        assertThat(vertical.panelArrows(isRtl = false)).isEqualTo(LiveArrow.LEFT to LiveArrow.RIGHT)
        assertThat(vertical.panelArrows(isRtl = true)).isEqualTo(LiveArrow.RIGHT to LiveArrow.LEFT)

        val horizontal = LiveRemoteLayout(zapAxis = LiveZapAxis.HORIZONTAL)
        assertThat(horizontal.panelArrows(isRtl = false)).isEqualTo(LiveArrow.UP to LiveArrow.DOWN)
        assertThat(horizontal.panelArrows(isRtl = true)).isEqualTo(LiveArrow.UP to LiveArrow.DOWN)
    }

    @Test
    fun `the channel list is reachable only when a press or hold opens it`() {
        assertThat(LiveRemoteLayout.DEFAULT.reachesChannelList).isTrue()
        assertThat(
            LiveRemoteLayout(
                firstKeyPress = LiveKeyAction.AUDIO_TRACK,
                secondKeyPress = LiveKeyAction.GUIDE,
                secondKeyHold = LiveKeyAction.LAST_CHANNEL
            ).reachesChannelList
        ).isFalse()
        assertThat(
            LiveRemoteLayout(
                firstKeyPress = LiveKeyAction.AUDIO_TRACK,
                firstKeyHold = LiveKeyAction.CHANNEL_LIST,
                secondKeyPress = LiveKeyAction.GUIDE
            ).reachesChannelList
        ).isTrue()
        assertThat(
            LiveRemoteLayout(
                firstKeyPress = LiveKeyAction.AUDIO_TRACK,
                secondKeyPress = LiveKeyAction.GUIDE,
                secondKeyHold = LiveKeyAction.CHANNEL_LIST
            ).reachesChannelList
        ).isTrue()
    }

    @Test
    fun `press actions never offer none but hold actions do`() {
        assertThat(LiveRemoteLayout.PRESS_ACTIONS).doesNotContain(LiveKeyAction.NONE)
        assertThat(LiveRemoteLayout.HOLD_ACTIONS).contains(LiveKeyAction.NONE)
        assertThat(LiveRemoteLayout.HOLD_ACTIONS).containsExactlyElementsIn(LiveKeyAction.entries)
    }

    @Test
    fun `every layout has one next, one previous, one channel list and one guide on separate axes`() {
        allLayouts().forEach { (layout, isRtl) ->
            val map = resolveLiveKeyMap(layout, isRtl)
            val bindings = LiveArrow.entries.associateWith(map::binding)

            assertThat(bindings.values.map { it.tap }).containsExactly(
                LiveTapAction.NEXT_CHANNEL,
                LiveTapAction.PREVIOUS_CHANNEL,
                LiveTapAction.CHANNEL_LIST,
                LiveTapAction.GUIDE
            )
            val zapArrows = bindings.filterValues { it.tap.isZap }.keys
            val expectVertical = layout.zapAxis == LiveZapAxis.VERTICAL
            assertThat(zapArrows.map { it.isVertical }.toSet()).containsExactly(expectVertical)
        }
    }

    @Test
    fun `hold actions follow their panel key and never land on zap keys`() {
        allLayouts(
            firstKeyHold = LiveKeyAction.SUBTITLES,
            secondKeyHold = LiveKeyAction.AUDIO_TRACK
        ).forEach { (layout, isRtl) ->
            val map = resolveLiveKeyMap(layout, isRtl)
            val (firstArrow, secondArrow) = layout.panelArrows(isRtl)
            LiveArrow.entries.forEach { arrow ->
                val expected = when (arrow) {
                    firstArrow -> LiveKeyAction.SUBTITLES
                    secondArrow -> LiveKeyAction.AUDIO_TRACK
                    else -> LiveKeyAction.NONE
                }
                assertThat(map.binding(arrow).hold).isEqualTo(expected)
                if (map.binding(arrow).tap.isZap) assertThat(map.binding(arrow).hold).isEqualTo(LiveKeyAction.NONE)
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
    fun `remapped panels dock on the side of the key that opens them`() {
        val layout = LiveRemoteLayout(firstKeyPress = LiveKeyAction.GUIDE, secondKeyPress = LiveKeyAction.CHANNEL_LIST)
        val map = resolveLiveKeyMap(layout, isRtl = false)

        assertThat(map.right.tap).isEqualTo(LiveTapAction.CHANNEL_LIST)
        assertThat(map.channelListSide).isEqualTo(PanelSide.RIGHT)
        assertThat(map.guideSide).isEqualTo(PanelSide.LEFT)
        assertThat(map.categoriesArrow).isEqualTo(LiveArrow.RIGHT)
    }

    @Test
    fun `the guide docks on the side of the key whose hold opens it`() {
        val layout = LiveRemoteLayout(
            secondKeyPress = LiveKeyAction.LAST_CHANNEL,
            secondKeyHold = LiveKeyAction.GUIDE
        )

        val ltr = resolveLiveKeyMap(layout, isRtl = false)
        assertThat(ltr.channelListSide).isEqualTo(PanelSide.LEFT)
        assertThat(ltr.guideSide).isEqualTo(PanelSide.RIGHT)

        val rtl = resolveLiveKeyMap(layout, isRtl = true)
        assertThat(rtl.channelListSide).isEqualTo(PanelSide.RIGHT)
        assertThat(rtl.guideSide).isEqualTo(PanelSide.LEFT)
    }

    @Test
    fun `the channel list docks by its hold, then by categories, when no press opens it`() {
        val byHold = resolveLiveKeyMap(
            LiveRemoteLayout(
                firstKeyPress = LiveKeyAction.LAST_CHANNEL,
                secondKeyPress = LiveKeyAction.AUDIO_TRACK,
                secondKeyHold = LiveKeyAction.CHANNEL_LIST
            ),
            isRtl = false
        )
        assertThat(byHold.channelListSide).isEqualTo(PanelSide.RIGHT)
        assertThat(byHold.guideSide).isEqualTo(PanelSide.LEFT)

        val byCategories = resolveLiveKeyMap(
            LiveRemoteLayout(
                firstKeyPress = LiveKeyAction.AUDIO_TRACK,
                secondKeyPress = LiveKeyAction.CATEGORIES
            ),
            isRtl = false
        )
        assertThat(byCategories.channelListSide).isEqualTo(PanelSide.RIGHT)
        assertThat(byCategories.guideSide).isEqualTo(PanelSide.LEFT)

        // Nothing opens a panel: the first key's side, with the guide opposite.
        val none = resolveLiveKeyMap(
            LiveRemoteLayout(firstKeyPress = LiveKeyAction.AUDIO_TRACK, secondKeyPress = LiveKeyAction.SUBTITLES),
            isRtl = false
        )
        assertThat(none.channelListSide).isEqualTo(PanelSide.LEFT)
        assertThat(none.guideSide).isEqualTo(PanelSide.RIGHT)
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
            assertThat(map.guideSide).isEqualTo(if (isRtl) PanelSide.LEFT else PanelSide.RIGHT)
        }
    }

    @Test
    fun `horizontal zap docks the channel list on the start side and the guide on the end side`() {
        val layout = LiveRemoteLayout(
            zapAxis = LiveZapAxis.HORIZONTAL,
            firstKeyPress = LiveKeyAction.GUIDE,
            secondKeyPress = LiveKeyAction.CHANNEL_LIST
        )

        val ltr = resolveLiveKeyMap(layout, isRtl = false)
        assertThat(ltr.up.tap).isEqualTo(LiveTapAction.GUIDE)
        assertThat(ltr.down.tap).isEqualTo(LiveTapAction.CHANNEL_LIST)
        assertThat(ltr.channelListSide).isEqualTo(PanelSide.LEFT)
        assertThat(ltr.guideSide).isEqualTo(PanelSide.RIGHT)

        val rtl = resolveLiveKeyMap(layout, isRtl = true)
        assertThat(rtl.channelListSide).isEqualTo(PanelSide.RIGHT)
        assertThat(rtl.guideSide).isEqualTo(PanelSide.LEFT)
    }
}

internal fun allLayouts(
    firstKeyHold: LiveKeyAction = LiveKeyAction.NONE,
    secondKeyHold: LiveKeyAction = LiveKeyAction.NONE
): List<Pair<LiveRemoteLayout, Boolean>> = buildList {
    for (axis in LiveZapAxis.entries) for (swapZap in listOf(false, true)) for (remapped in listOf(false, true))
        for (swapChannelKeys in listOf(false, true)) for (isRtl in listOf(false, true)) {
            add(
                LiveRemoteLayout(
                    zapAxis = axis,
                    swapZap = swapZap,
                    firstKeyPress = if (remapped) LiveKeyAction.GUIDE else LiveKeyAction.CHANNEL_LIST,
                    firstKeyHold = firstKeyHold,
                    secondKeyPress = if (remapped) LiveKeyAction.CHANNEL_LIST else LiveKeyAction.GUIDE,
                    secondKeyHold = secondKeyHold,
                    swapChannelKeys = swapChannelKeys
                ) to isRtl
            )
        }
}
