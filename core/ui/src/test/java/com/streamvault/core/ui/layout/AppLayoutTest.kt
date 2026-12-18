package com.streamvault.core.ui.layout

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class AppLayoutTest {

    @Test
    fun `phones held upright are PhonePortrait`() {
        assertThat(resolveAppLayout(isTelevision = false, widthDp = 360, heightDp = 640))
            .isEqualTo(AppLayout.PhonePortrait)
        assertThat(resolveAppLayout(isTelevision = false, widthDp = 412, heightDp = 915))
            .isEqualTo(AppLayout.PhonePortrait)
    }

    @Test
    fun `phones on their side are PhoneLandscape`() {
        assertThat(resolveAppLayout(isTelevision = false, widthDp = 915, heightDp = 412))
            .isEqualTo(AppLayout.PhoneLandscape)
        assertThat(resolveAppLayout(isTelevision = false, widthDp = 640, heightDp = 360))
            .isEqualTo(AppLayout.PhoneLandscape)
    }

    @Test
    fun `a tablet on its side is Wide`() {
        assertThat(resolveAppLayout(isTelevision = false, widthDp = 1280, heightDp = 800))
            .isEqualTo(AppLayout.Wide)
        assertThat(resolveAppLayout(isTelevision = false, widthDp = 960, heightDp = 600))
            .isEqualTo(AppLayout.Wide)
    }

    @Test
    fun `an upright tablet takes the phone portrait layout`() {
        assertThat(resolveAppLayout(isTelevision = false, widthDp = 600, heightDp = 960))
            .isEqualTo(AppLayout.PhonePortrait)
        assertThat(resolveAppLayout(isTelevision = false, widthDp = 800, heightDp = 1280))
            .isEqualTo(AppLayout.PhonePortrait)
    }

    @Test
    fun `a square window is Wide`() {
        assertThat(resolveAppLayout(isTelevision = false, widthDp = 700, heightDp = 700))
            .isEqualTo(AppLayout.Wide)
    }

    @Test
    fun `a television is Tv whatever the window size`() {
        assertThat(resolveAppLayout(isTelevision = true, widthDp = 960, heightDp = 540))
            .isEqualTo(AppLayout.Tv)
        assertThat(resolveAppLayout(isTelevision = true, widthDp = 1920, heightDp = 1080))
            .isEqualTo(AppLayout.Tv)
        // Sizes that would be a phone on any other device.
        assertThat(resolveAppLayout(isTelevision = true, widthDp = 360, heightDp = 640))
            .isEqualTo(AppLayout.Tv)
        assertThat(resolveAppLayout(isTelevision = true, widthDp = 915, heightDp = 412))
            .isEqualTo(AppLayout.Tv)
    }

    @Test
    fun `boundaries sit exactly on the thresholds`() {
        assertThat(resolveAppLayout(isTelevision = false, widthDp = 599, heightDp = 900))
            .isEqualTo(AppLayout.PhonePortrait)
        assertThat(resolveAppLayout(isTelevision = false, widthDp = 600, heightDp = 479))
            .isEqualTo(AppLayout.PhoneLandscape)
        assertThat(resolveAppLayout(isTelevision = false, widthDp = 600, heightDp = 480))
            .isEqualTo(AppLayout.Wide)
    }

    @Test
    fun `only the two phone values report isPhone`() {
        assertThat(AppLayout.entries.filter { it.isPhone })
            .containsExactly(AppLayout.PhonePortrait, AppLayout.PhoneLandscape)
    }

    @Test
    fun `only an upright window of 600dp or more is roomy`() {
        assertThat(isRoomyPhoneWindow(AppLayout.PhonePortrait, widthDp = 800)).isTrue()
        assertThat(isRoomyPhoneWindow(AppLayout.PhonePortrait, widthDp = 600)).isTrue()
        assertThat(isRoomyPhoneWindow(AppLayout.PhonePortrait, widthDp = 599)).isFalse()
        assertThat(isRoomyPhoneWindow(AppLayout.PhonePortrait, widthDp = 411)).isFalse()
    }

    @Test
    fun `a phone on its side, a wide window and a television are never roomy`() {
        assertThat(isRoomyPhoneWindow(AppLayout.PhoneLandscape, widthDp = 915)).isFalse()
        assertThat(isRoomyPhoneWindow(AppLayout.Wide, widthDp = 1280)).isFalse()
        assertThat(isRoomyPhoneWindow(AppLayout.Tv, widthDp = 960)).isFalse()
    }

    @Test
    fun `a phone on its side and an upright tablet are wide, an upright phone is not`() {
        assertThat(isWidePhoneWindow(AppLayout.PhoneLandscape, widthDp = 915)).isTrue()
        assertThat(isWidePhoneWindow(AppLayout.PhonePortrait, widthDp = 800)).isTrue()
        assertThat(isWidePhoneWindow(AppLayout.PhonePortrait, widthDp = 411)).isFalse()
        assertThat(isWidePhoneWindow(AppLayout.Tv, widthDp = 960)).isFalse()
        assertThat(isWidePhoneWindow(AppLayout.Wide, widthDp = 1280)).isFalse()
    }
}
