package com.streamvault.data.manager.recording

import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.settings.PlaybackQualityLimit
import org.junit.Test

class RecordingVariantSelectionTest {
    private val uhd = HlsVariant(16_000_000, 2160, "uhd")
    private val fhd = HlsVariant(8_000_000, 1080, "fhd")
    private val hd = HlsVariant(4_000_000, 720, "hd")
    private val variants = listOf(uhd, hd, fhd)

    @Test
    fun `without a limit the best variant is recorded`() {
        assertThat(selectRecordingVariant(variants, PlaybackQualityLimit.NONE)).isEqualTo(uhd)
    }

    @Test
    fun `height and bitrate limits both apply`() {
        assertThat(selectRecordingVariant(variants, PlaybackQualityLimit(1080))).isEqualTo(fhd)
        assertThat(selectRecordingVariant(variants, PlaybackQualityLimit(1080, 5_000_000L))).isEqualTo(hd)
    }

    @Test
    fun `the lowest variant is recorded when every one is above the limit`() {
        assertThat(selectRecordingVariant(variants, PlaybackQualityLimit(480))).isEqualTo(hd)
    }

    @Test
    fun `a variant without a height counts as allowed`() {
        val unknown = HlsVariant(6_000_000, null, "unknown")
        assertThat(selectRecordingVariant(listOf(uhd, unknown), PlaybackQualityLimit(720))).isEqualTo(unknown)
    }

    @Test
    fun `no variants gives nothing`() {
        assertThat(selectRecordingVariant(emptyList(), PlaybackQualityLimit(720))).isNull()
    }
}
