package com.streamvault.feature.live.presentation.model

import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.Channel
import org.junit.Test

class GuideLookupKeyTest {
    @Test
    fun usesPositiveStreamIdBeforeTrimmedEpgId() {
        assertThat(Channel(1L, "One", epgChannelId = "  epg.one  ", streamId = 42L).guideLookupKey())
            .isEqualTo("42")
    }

    @Test
    fun fallsBackToPositiveStreamId() {
        assertThat(Channel(1L, "One", streamId = 42L).guideLookupKey()).isEqualTo("42")
    }

    @Test
    fun fallsBackToTrimmedEpgIdWhenStreamIdIsMissing() {
        assertThat(Channel(1L, "One", epgChannelId = "  epg.one  ").guideLookupKey())
            .isEqualTo("epg.one")
    }

    @Test
    fun returnsNullWhenBothIdentifiersAreMissing() {
        assertThat(Channel(1L, "One").guideLookupKey()).isNull()
    }

    @Test
    fun `providers that reuse a stream id get different row keys`() {
        val first = Channel(1L, "One", streamId = 101L, providerId = 1L)
        val second = Channel(2L, "Two", streamId = 101L, providerId = 2L)

        assertThat(first.guideRowKey()).isNotEqualTo(second.guideRowKey())
        assertThat(Channel(3L, "None", providerId = 1L).guideRowKey()).isNull()
    }
}
