package com.streamvault.feature.playback.player.overlay

import android.view.KeyEvent
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import com.streamvault.domain.model.LiveArrow
import com.streamvault.domain.model.resolveLiveKeyMap
import com.streamvault.feature.playback.player.allLayouts
import org.junit.Test

class PlayerOverlaySwitchKeyTest {

    private fun result(keyCode: Int, action: Int, repeatCount: Int = 0) = overlaySwitchKeyResult(
        keyCode = keyCode,
        action = action,
        repeatCount = repeatCount,
        switchKeyCode = KeyEvent.KEYCODE_DPAD_LEFT
    )

    @Test
    fun `switches on the first key-down of a press`() {
        assertThat(result(KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.ACTION_DOWN))
            .isEqualTo(OverlaySwitchKeyResult.Switch)
    }

    @Test
    fun `the key-up of the press that opened the list is swallowed without switching`() {
        // #385: Left down opens the channel list, a row takes focus, and the same press's key-up
        // must not go on to open the category list.
        assertThat(result(KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.ACTION_UP))
            .isEqualTo(OverlaySwitchKeyResult.Consume)
    }

    @Test
    fun `auto-repeat of a held key is swallowed without switching`() {
        assertThat(result(KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.ACTION_DOWN, repeatCount = 1))
            .isEqualTo(OverlaySwitchKeyResult.Consume)
        assertThat(result(KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.ACTION_DOWN, repeatCount = 12))
            .isEqualTo(OverlaySwitchKeyResult.Consume)
    }

    @Test
    fun `other keys pass through for focus search and the player`() {
        for (keyCode in listOf(
            KeyEvent.KEYCODE_DPAD_RIGHT,
            KeyEvent.KEYCODE_DPAD_UP,
            KeyEvent.KEYCODE_DPAD_DOWN,
            KeyEvent.KEYCODE_DPAD_CENTER,
            KeyEvent.KEYCODE_BACK
        )) {
            assertThat(result(keyCode, KeyEvent.ACTION_DOWN)).isEqualTo(OverlaySwitchKeyResult.Pass)
            assertThat(result(keyCode, KeyEvent.ACTION_UP)).isEqualTo(OverlaySwitchKeyResult.Pass)
        }
    }

    @Test
    fun `in every remote layout the lists switch with opposite horizontal arrows, toward and away from their side`() {
        allLayouts().forEach { (layout, isRtl) ->
            val map = resolveLiveKeyMap(layout, isRtl)
            val toward = if (map.categoriesArrow == LiveArrow.LEFT) KeyEvent.KEYCODE_DPAD_LEFT else KeyEvent.KEYCODE_DPAD_RIGHT
            val away = if (toward == KeyEvent.KEYCODE_DPAD_LEFT) KeyEvent.KEYCODE_DPAD_RIGHT else KeyEvent.KEYCODE_DPAD_LEFT
            assertWithMessage("$layout rtl=$isRtl").that(channelListCategoriesKeyCode(map)).isEqualTo(toward)
            assertWithMessage("$layout rtl=$isRtl").that(categoryListChannelsKeyCode(map)).isEqualTo(away)
        }
    }
}
