package com.streamvault.core.ui.interaction

import android.view.KeyEvent
import com.google.common.truth.Truth.assertThat
import org.junit.Test

class HorizontalRemoteKeysTest {
    @Test
    fun `left and right swap sides in right to left languages`() {
        assertThat(horizontalKeySide(KeyEvent.KEYCODE_DPAD_LEFT, isRtl = false)).isEqualTo(HorizontalKeySide.START)
        assertThat(horizontalKeySide(KeyEvent.KEYCODE_DPAD_RIGHT, isRtl = false)).isEqualTo(HorizontalKeySide.END)
        assertThat(horizontalKeySide(KeyEvent.KEYCODE_DPAD_LEFT, isRtl = true)).isEqualTo(HorizontalKeySide.END)
        assertThat(horizontalKeySide(KeyEvent.KEYCODE_DPAD_RIGHT, isRtl = true)).isEqualTo(HorizontalKeySide.START)
        assertThat(horizontalKeySide(KeyEvent.KEYCODE_DPAD_UP, isRtl = true)).isNull()
    }

    @Test
    fun `the cursor follows the arrow as the text is drawn`() {
        fun left(text: String, isRtl: Boolean) = textCursorStep(KeyEvent.KEYCODE_DPAD_LEFT, text, isRtl)
        assertThat(left("news", isRtl = false)).isEqualTo(-1)
        assertThat(left("http://host:8080", isRtl = true)).isEqualTo(-1)
        assertThat(left("192.168.1.10", isRtl = true)).isEqualTo(-1)
        assertThat(left("\u062e\u0628\u0631", isRtl = true)).isEqualTo(1)
        assertThat(left("\u05d7\u05d3\u05e9", isRtl = false)).isEqualTo(1)
        // A masked password is passed as empty text: its dots follow the layout.
        assertThat(left("", isRtl = true)).isEqualTo(1)
        assertThat(left("", isRtl = false)).isEqualTo(-1)
        assertThat(textCursorStep(KeyEvent.KEYCODE_DPAD_RIGHT, "news", isRtl = true)).isEqualTo(1)
        assertThat(textCursorStep(KeyEvent.KEYCODE_DPAD_DOWN, "news", isRtl = true)).isNull()
    }
}
