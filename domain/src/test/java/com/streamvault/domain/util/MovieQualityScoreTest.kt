package com.streamvault.domain.util

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class MovieQualityScoreTest {
    @Test
    fun `substrings inside words or numbers are not quality tags`() {
        assertThat(movieVariantQualityScore("Wednesday")).isEqualTo(0)
        assertThat(movieVariantQualityScore("Shdw")).isEqualTo(0)
        assertThat(movieVariantQualityScore("Flight 7500")).isEqualTo(0)
        assertThat(movieVariantQualityScore("Apollo 14800")).isEqualTo(0)
    }

    @Test
    fun `real quality tags are detected`() {
        assertThat(movieVariantQualityScore("Movie 1080p")).isEqualTo(3)
        assertThat(movieVariantQualityScore("Movie [HD]")).isEqualTo(2)
        assertThat(movieVariantQualityScore("Movie 4K")).isEqualTo(4)
        assertThat(movieVariantQualityScore("Movie UHD")).isEqualTo(4)
        assertThat(movieVariantQualityScore("Movie SD")).isEqualTo(1)
        assertThat(movieVariantQualityScore("Movie (FHD)")).isEqualTo(3)
        assertThat(movieVariantQualityScore("Movie 720p")).isEqualTo(2)
        assertThat(movieVariantQualityScore("Movie.480p.x264")).isEqualTo(1)
        assertThat(movieVariantQualityScore("Plain Movie")).isEqualTo(0)
    }
}
