package com.streamvault.core.ui.design

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class ActiveRowTargetTest {
    @Test
    fun `active item on screen is routable`() {
        assertThat(isActiveItemComposed(2, listOf(0, 1, 2, 3))).isTrue()
    }

    @Test
    fun `active item scrolled out of composition is not routable`() {
        assertThat(isActiveItemComposed(9, listOf(0, 1, 2, 3))).isFalse()
    }

    @Test
    fun `no active item is not routable`() {
        assertThat(isActiveItemComposed(-1, listOf(0, 1, 2))).isFalse()
    }

    @Test
    fun `empty row is not routable`() {
        assertThat(isActiveItemComposed(0, emptyList())).isFalse()
    }
}
