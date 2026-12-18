package com.streamvault.app.tvinput

import androidx.media3.common.C
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TvInputTimeShiftTest {
    private val now = 1_000_000_000L

    @Test
    fun unavailableWithoutSeekableDynamicWindow() {
        assertNull(tvTimeShiftWindow(false, true, now, 60_000, 0, now))
        assertNull(tvTimeShiftWindow(true, false, now, 60_000, 0, now))
        assertNull(tvTimeShiftWindow(true, true, now, C.TIME_UNSET, 0, now))
        assertNull(tvTimeShiftWindow(true, true, now, MIN_TV_TIME_SHIFT_WINDOW_MS - 1, 0, now))
    }

    @Test
    fun mapsWindowUsingWallClockStartWhenKnown() {
        val window = tvTimeShiftWindow(true, true, now - 120_000, 120_000, 90_000, now)!!
        assertEquals(now - 120_000, window.startUtcMs)
        assertEquals(now - 30_000, window.currentUtcMs)
    }

    @Test
    fun assumesWindowEndsNowWhenStartUnknown() {
        val window = tvTimeShiftWindow(true, true, C.TIME_UNSET, 60_000, 60_000, now)!!
        assertEquals(now - 60_000, window.startUtcMs)
        assertEquals(now, window.currentUtcMs)
    }

    @Test
    fun seekTargetIsClampedIntoTheWindow() {
        val window = tvTimeShiftWindow(true, true, now - 60_000, 60_000, 60_000, now)!!
        assertEquals(30_000, window.positionForUtc(now - 30_000))
        assertEquals(0, window.positionForUtc(now - 500_000))
        assertEquals(60_000, window.positionForUtc(now + 500_000))
    }

    @Test
    fun positionIsClampedIntoTheWindow() {
        assertEquals(60_000, tvTimeShiftWindow(true, true, now - 60_000, 60_000, 99_000, now)!!.positionMs)
        assertEquals(0, tvTimeShiftWindow(true, true, now - 60_000, 60_000, -5, now)!!.positionMs)
    }

    @Test
    fun playbackSpeedOnlyForwardAndBounded() {
        assertEquals(1f, tvPlaybackSpeed(1f))
        assertEquals(2f, tvPlaybackSpeed(2f))
        assertEquals(4f, tvPlaybackSpeed(16f))
        assertNull(tvPlaybackSpeed(0f))
        assertNull(tvPlaybackSpeed(-2f))
        assertNull(tvPlaybackSpeed(Float.NaN))
    }
}
