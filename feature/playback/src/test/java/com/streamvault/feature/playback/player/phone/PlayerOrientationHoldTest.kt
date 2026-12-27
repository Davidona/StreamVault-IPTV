package com.streamvault.feature.playback.player.phone

import android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
import android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
import android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
import android.content.pm.ActivityInfo.SCREEN_ORIENTATION_USER
import com.google.common.truth.Truth.assertThat
import org.junit.Test

class PlayerOrientationHoldTest {

    @Test
    fun `nothing is restored when the player never rotated`() {
        val hold = PlayerOrientationHold()
        hold.start(SCREEN_ORIENTATION_UNSPECIFIED)

        assertThat(hold.restoreTo(SCREEN_ORIENTATION_UNSPECIFIED, largeScreen = false)).isNull()
        assertThat(hold.restoreTo(SCREEN_ORIENTATION_UNSPECIFIED, largeScreen = true)).isNull()
    }

    @Test
    fun `restores the original orientation on a phone after the rotate button`() {
        val hold = PlayerOrientationHold()
        hold.start(SCREEN_ORIENTATION_UNSPECIFIED)

        assertThat(hold.request(SCREEN_ORIENTATION_SENSOR_LANDSCAPE)).isEqualTo(SCREEN_ORIENTATION_SENSOR_LANDSCAPE)
        assertThat(hold.restoreTo(SCREEN_ORIENTATION_SENSOR_LANDSCAPE, largeScreen = false))
            .isEqualTo(SCREEN_ORIENTATION_UNSPECIFIED)
    }

    @Test
    fun `puts unspecified back as user on a large screen`() {
        // Android 16 drops a request for "unspecified" there, which would leave the landscape request in place.
        val hold = PlayerOrientationHold()
        hold.start(SCREEN_ORIENTATION_UNSPECIFIED)
        hold.request(SCREEN_ORIENTATION_SENSOR_LANDSCAPE)

        assertThat(hold.restoreTo(SCREEN_ORIENTATION_SENSOR_LANDSCAPE, largeScreen = true))
            .isEqualTo(SCREEN_ORIENTATION_USER)
        assertThat(hold.restoreTo(SCREEN_ORIENTATION_UNSPECIFIED, largeScreen = true))
            .isEqualTo(SCREEN_ORIENTATION_USER)
    }

    @Test
    fun `restores another original as it was on a large screen`() {
        val hold = PlayerOrientationHold()
        hold.start(SCREEN_ORIENTATION_USER)
        hold.request(SCREEN_ORIENTATION_SENSOR_LANDSCAPE)

        assertThat(hold.restoreTo(SCREEN_ORIENTATION_SENSOR_LANDSCAPE, largeScreen = true))
            .isEqualTo(SCREEN_ORIENTATION_USER)
    }

    @Test
    fun `restores after turning back upright with the button`() {
        val hold = PlayerOrientationHold()
        hold.start(SCREEN_ORIENTATION_UNSPECIFIED)
        hold.request(SCREEN_ORIENTATION_SENSOR_LANDSCAPE)
        hold.request(SCREEN_ORIENTATION_SENSOR_PORTRAIT)

        assertThat(hold.restoreTo(SCREEN_ORIENTATION_SENSOR_PORTRAIT, largeScreen = false))
            .isEqualTo(SCREEN_ORIENTATION_UNSPECIFIED)
    }

    @Test
    fun `restores a change made by someone else while the player was open`() {
        val hold = PlayerOrientationHold()
        hold.start(SCREEN_ORIENTATION_UNSPECIFIED)

        assertThat(hold.restoreTo(SCREEN_ORIENTATION_SENSOR_PORTRAIT, largeScreen = false))
            .isEqualTo(SCREEN_ORIENTATION_UNSPECIFIED)
    }

    @Test
    fun `a new start forgets the previous player's request`() {
        val hold = PlayerOrientationHold()
        hold.start(SCREEN_ORIENTATION_UNSPECIFIED)
        hold.request(SCREEN_ORIENTATION_SENSOR_LANDSCAPE)
        hold.start(SCREEN_ORIENTATION_UNSPECIFIED)

        assertThat(hold.restoreTo(SCREEN_ORIENTATION_UNSPECIFIED, largeScreen = false)).isNull()
    }

    @Test
    fun `nothing is restored before start`() {
        assertThat(PlayerOrientationHold().restoreTo(SCREEN_ORIENTATION_SENSOR_LANDSCAPE, largeScreen = false))
            .isNull()
    }

    @Test
    fun `releasing the touch lock goes back to the orientation requested before it`() {
        val hold = PlayerOrientationHold()

        assertThat(hold.requestThatRestores(SCREEN_ORIENTATION_SENSOR_LANDSCAPE, largeScreen = false))
            .isEqualTo(SCREEN_ORIENTATION_SENSOR_LANDSCAPE)
        assertThat(hold.requestThatRestores(SCREEN_ORIENTATION_UNSPECIFIED, largeScreen = true))
            .isEqualTo(SCREEN_ORIENTATION_USER)
    }
}
