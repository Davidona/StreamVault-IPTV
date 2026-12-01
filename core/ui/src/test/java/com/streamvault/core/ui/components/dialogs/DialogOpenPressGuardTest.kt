package com.streamvault.core.ui.components.dialogs

import android.view.KeyEvent
import com.google.common.truth.Truth.assertThat
import org.junit.Test

class DialogOpenPressGuardTest {

    private val guard = DialogOpenPressGuard()

    private fun down(repeatCount: Int = 0, keyCode: Int = KeyEvent.KEYCODE_DPAD_CENTER) =
        guard.shouldSwallow(keyCode, KeyEvent.ACTION_DOWN, repeatCount)

    private fun up(keyCode: Int = KeyEvent.KEYCODE_DPAD_CENTER) =
        guard.shouldSwallow(keyCode, KeyEvent.ACTION_UP, 0)

    @Test
    fun releaseOfTheOpeningPressIsSwallowed() {
        assertThat(up()).isTrue()
    }

    @Test
    fun repeatsAndReleaseOfTheOpeningPressAreSwallowed() {
        assertThat(down(repeatCount = 2)).isTrue()
        assertThat(down(repeatCount = 30)).isTrue()
        assertThat(up()).isTrue()
    }

    @Test
    fun nextPressPassesThroughIncludingItsRepeats() {
        up()

        assertThat(down()).isFalse()
        assertThat(down(repeatCount = 1)).isFalse()
        assertThat(up()).isFalse()
    }

    @Test
    fun otherKeysAlwaysPassThrough() {
        assertThat(down(keyCode = KeyEvent.KEYCODE_DPAD_DOWN)).isFalse()
        assertThat(up(keyCode = KeyEvent.KEYCODE_BACK)).isFalse()
    }

    @Test
    fun navigationDoesNotArmTheGuard() {
        down(keyCode = KeyEvent.KEYCODE_DPAD_DOWN)

        assertThat(up()).isTrue()
    }
}
