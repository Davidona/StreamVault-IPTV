package com.streamvault.data.sync

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class StalkerGuideWindowCursorTest {

    @Test
    fun `consecutive runs on the same day visit every window before reporting a full cycle`() {
        val cursor = StalkerGuideWindowCursor()
        val sameDay = 0L

        val windows = (1..4).map { cursor.next(providerId = 7L, windowCount = 4, now = sameDay) }

        assertThat(windows.map { it.index }).containsExactly(0, 1, 2, 3).inOrder()
        assertThat(windows.map { it.completesCycle }).containsExactly(false, false, false, true).inOrder()
        assertThat(cursor.next(providerId = 7L, windowCount = 4, now = sameDay).index).isEqualTo(0)
    }

    @Test
    fun `providers rotate independently and the first window is seeded from the clock hour`() {
        val cursor = StalkerGuideWindowCursor()
        val threeHours = 3L * 60L * 60L * 1000L

        assertThat(cursor.next(providerId = 1L, windowCount = 5, now = threeHours).index).isEqualTo(3)
        assertThat(cursor.next(providerId = 2L, windowCount = 5, now = 0L).index).isEqualTo(0)
        assertThat(cursor.next(providerId = 1L, windowCount = 5, now = threeHours).index).isEqualTo(4)
    }

    @Test
    fun `a shrinking lineup keeps the cursor inside the new window range`() {
        val cursor = StalkerGuideWindowCursor()
        repeat(3) { cursor.next(providerId = 7L, windowCount = 10, now = 0L) }

        assertThat(cursor.next(providerId = 7L, windowCount = 2, now = 0L).index).isEqualTo(1)
    }
}
