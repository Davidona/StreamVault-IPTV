package com.streamvault.core.ui.components.shell

import androidx.compose.ui.graphics.Color
import com.google.common.truth.Truth.assertThat
import org.junit.Test

class PillShadowTest {

    @Test
    fun `light fill gets a stronger shadow than a dark fill`() {
        val light = pillShadowFor(Color(0xFFDDE7F3))
        val dark = pillShadowFor(Color(0xFF1D2E46))
        assertThat(light.nearAlpha).isGreaterThan(dark.nearAlpha)
        assertThat(light.farAlpha).isGreaterThan(dark.farAlpha)
        assertThat(light.farOffset.value).isGreaterThan(dark.farOffset.value)
    }

    @Test
    fun `black and white fills stay on the documented ends of the ramp`() {
        assertThat(pillShadowFor(Color.Black).nearAlpha).isWithin(0.001f).of(0.20f)
        assertThat(pillShadowFor(Color.White).nearAlpha).isWithin(0.001f).of(0.25f)
        assertThat(pillShadowFor(Color.White).farOffset.value).isWithin(0.001f).of(4f)
    }
}
