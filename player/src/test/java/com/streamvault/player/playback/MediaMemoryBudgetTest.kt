package com.streamvault.player.playback

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class MediaMemoryBudgetTest {
    private val mib = 1024L * 1024L

    @Test
    fun `memory timeshift and buffer together never exceed the shared pool on any heap`() {
        listOf(64L, 96L, 128L, 192L, 256L, 384L, 512L, 1024L).forEach { heapMib ->
            val heap = heapMib * mib
            val total = MediaMemoryBudget.memoryTimeshiftBytes(heap) +
                MediaMemoryBudget.loadControlBytes(heap, memoryTimeshiftActive = true)
            assertThat(total).isAtMost(MediaMemoryBudget.sharedPoolBytes(heap))
            assertThat(MediaMemoryBudget.sharedPoolBytes(heap)).isAtMost(heap / 3)
        }
    }

    @Test
    fun `small heaps get no timeshift floor above their share`() {
        val heap = 96L * mib
        assertThat(MediaMemoryBudget.memoryTimeshiftBytes(heap)).isEqualTo(16L * mib)
    }

    @Test
    fun `without memory timeshift the buffer keeps half the heap`() {
        assertThat(MediaMemoryBudget.loadControlBytes(256L * mib, memoryTimeshiftActive = false)).isEqualTo(128L * mib)
    }

    @Test
    fun `the cast converter keeps a quarter of a small heap and never more than 96 MB`() {
        assertThat(MediaMemoryBudget.castBridgeBytes(128L * mib)).isEqualTo(32L * mib)
        assertThat(MediaMemoryBudget.castBridgeBytes(512L * mib)).isEqualTo(96L * mib)
    }
}
