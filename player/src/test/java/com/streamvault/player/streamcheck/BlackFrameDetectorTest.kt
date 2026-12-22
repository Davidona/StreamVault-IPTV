package com.streamvault.player.streamcheck

import com.google.common.truth.Truth.assertThat
import java.nio.ByteBuffer
import org.junit.Test

class BlackFrameDetectorTest {
    private fun frame(color: (x: Int, y: Int) -> Int): ByteBuffer {
        val buffer = ByteBuffer.allocateDirect(PIXELS * 4)
        for (y in 0 until HEIGHT) for (x in 0 until WIDTH) {
            val rgb = color(x, y)
            buffer.put((rgb shr 16).toByte()).put((rgb shr 8).toByte()).put(rgb.toByte()).put(-1)
        }
        return buffer
    }

    private fun grey(level: Int) = (level shl 16) or (level shl 8) or level

    @Test
    fun `pure, video level and noisy black are black`() {
        assertThat(isUniformlyBlack(frame { _, _ -> 0 }, PIXELS)).isTrue()
        assertThat(isUniformlyBlack(frame { _, _ -> grey(16) }, PIXELS)).isTrue()
        assertThat(isUniformlyBlack(frame { x, y -> grey((x * 7 + y * 3) % 6) }, PIXELS)).isTrue()
        // A handful of stray bright pixels is noise.
        assertThat(isUniformlyBlack(frame { x, y -> if (y == 0 && x < 8) grey(200) else 0 }, PIXELS)).isTrue()
    }

    @Test
    fun `a small logo or clock on black is a picture`() {
        val logo = frame { x, y -> if (x in 290..305 && y in 8..17) grey(180) else 0 }
        assertThat(isUniformlyBlack(logo, PIXELS)).isFalse()
    }

    @Test
    fun `a dark blue logo on black is a picture`() {
        val logo = frame { x, y -> if (x in 280..310 && y in 5..20) 0x000060 else 0 }
        assertThat(isUniformlyBlack(logo, PIXELS)).isFalse()
    }

    @Test
    fun `a very dark scene with shapes is a picture`() {
        val night = frame { x, _ -> grey(2 + x / 14) }
        assertThat(isUniformlyBlack(night, PIXELS)).isFalse()
    }

    @Test
    fun `an even dark grey is not black`() {
        assertThat(isUniformlyBlack(frame { _, _ -> grey(40) }, PIXELS)).isFalse()
    }

    @Test
    fun `black time runs from the first to the latest black frame`() {
        val detector = BlackFrameDetector()
        detector.onFrame(black = true, atMs = 5_000L)
        detector.onFrame(black = true, atMs = 9_000L)
        assertThat(detector.blackSpanMs).isEqualTo(4_000L)
        assertThat(detector.visibleSamples).isEqualTo(0)
        detector.onFrame(black = false, atMs = 9_250L)
        assertThat(detector.visibleSamples).isEqualTo(1)
    }

    private companion object {
        const val WIDTH = 320
        const val HEIGHT = 180
        const val PIXELS = WIDTH * HEIGHT
    }
}
