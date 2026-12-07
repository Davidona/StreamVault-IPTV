package com.streamvault.core.ui.design

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class ScrollToTopDecisionTest {

    @Test
    fun `sizes the tween from the scroll offset while the first item is still the first visible one`() {
        assertThat(isFirstItemOffscreen(firstVisibleItemIndex = 0)).isFalse()
    }

    @Test
    fun `estimates the distance as soon as the first item has scrolled out of view`() {
        assertThat(isFirstItemOffscreen(firstVisibleItemIndex = 1)).isTrue()
        assertThat(isFirstItemOffscreen(firstVisibleItemIndex = 40)).isTrue()
    }
}
