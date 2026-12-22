package com.streamvault.feature.playback.multiview

import com.google.common.truth.Truth.assertThat
import com.streamvault.player.PlayerError
import org.junit.Test

class MultiViewLoadPolicyTest {
    private val mb = 1024L * 1024L

    @Test
    fun loadScore_keepsThermalPenaltyWhenMemoryIsLow() {
        val score = multiViewLoadScore(
            bufferingSlots = 0,
            errorSlots = 0,
            droppedFramesDelta = 0,
            memoryPressure = MultiViewMemoryPressure.LOW,
            thermalPenalty = 4
        )
        assertThat(score).isEqualTo(6)
    }

    @Test
    fun deadStreams_doNotCountAsDeviceLoad() {
        assertThat(isDeviceLoadError(PlayerError.SourceError("403"))).isFalse()
        assertThat(isDeviceLoadError(PlayerError.NetworkError("timeout"))).isFalse()
        assertThat(isDeviceLoadError(PlayerError.DecoderError("decoder"))).isTrue()
        assertThat(isDeviceLoadError(null)).isTrue()
    }

    @Test
    fun loadScore_sumsAllComponents() {
        val score = multiViewLoadScore(
            bufferingSlots = 1,
            errorSlots = 1,
            droppedFramesDelta = 12,
            memoryPressure = MultiViewMemoryPressure.MILD,
            thermalPenalty = 2
        )
        assertThat(score).isEqualTo(3 + 4 + 2 + 1 + 2)
    }

    @Test
    fun memoryPressure_systemFlagIsLow() {
        assertThat(classifyMultiViewMemoryPressure(true, 900 * mb, 2048 * mb, 100 * mb))
            .isEqualTo(MultiViewMemoryPressure.LOW)
    }

    @Test
    fun memoryPressure_underSystemThresholdIsLow() {
        assertThat(classifyMultiViewMemoryPressure(false, 80 * mb, 2048 * mb, 100 * mb))
            .isEqualTo(MultiViewMemoryPressure.LOW)
    }

    @Test
    fun memoryPressure_smallTvBoxWithOrdinaryFreeMemoryIsNotLow() {
        // 1 GB box with 200 MB free used to read as low memory (fixed 220 MB cutoff).
        assertThat(classifyMultiViewMemoryPressure(false, 200 * mb, 1024 * mb, 96 * mb))
            .isEqualTo(MultiViewMemoryPressure.NONE)
    }

    @Test
    fun memoryPressure_underTenPercentOfTotalIsMildOnly() {
        assertThat(classifyMultiViewMemoryPressure(false, 100 * mb, 1536 * mb, 96 * mb))
            .isEqualTo(MultiViewMemoryPressure.MILD)
    }

    @Test
    fun memoryPressure_handlesUnknownTotalsAndThreshold() {
        assertThat(classifyMultiViewMemoryPressure(false, 10 * mb, 0L, 0L))
            .isEqualTo(MultiViewMemoryPressure.NONE)
    }

    @Test
    fun mildMemoryPressureStillAllowsStableRecovery() {
        val score = multiViewLoadScore(0, 0, 0, MultiViewMemoryPressure.MILD, 0)
        assertThat(score).isAtMost(2)
    }
}
