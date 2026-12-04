package com.streamvault.feature.settings.presentation

import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.settings.SettingsXtreamIndexJob
import org.junit.Test

class GuideLastErrorTest {

    private fun epg(providerId: Long, state: String, lastError: String?) =
        SettingsXtreamIndexJob(providerId, "EPG", state, 0, lastError)

    @Test
    fun `failed and partial guide jobs expose their reason`() {
        val result = guideLastErrorsByProvider(
            jobs = listOf(
                epg(1L, "FAILED_RETRYABLE", "EPG XMLTV sync failed: unexpected end of stream (EOFException)"),
                epg(2L, "PARTIAL", "  Portal XMLTV sync failed (timeout)  ")
            ),
            providerIds = setOf(1L, 2L)
        )
        assertThat(result).containsExactly(
            1L, "EPG XMLTV sync failed: unexpected end of stream (EOFException)",
            2L, "Portal XMLTV sync failed (timeout)"
        )
    }

    @Test
    fun `running or successful guide jobs and other sections show nothing`() {
        val result = guideLastErrorsByProvider(
            jobs = listOf(
                epg(1L, "RUNNING", "stale reason"),
                epg(2L, "SUCCESS", "stale reason"),
                SettingsXtreamIndexJob(3L, "MOVIE", "FAILED", 0, "movie failure"),
                epg(4L, "FAILED", "  "),
                epg(5L, "FAILED", null)
            ),
            providerIds = setOf(1L, 2L, 3L, 4L, 5L)
        )
        assertThat(result).isEmpty()
    }

    @Test
    fun `removed providers are ignored and long reasons are capped`() {
        val result = guideLastErrorsByProvider(
            jobs = listOf(epg(1L, "FAILED", "x".repeat(1_000)), epg(9L, "FAILED", "gone")),
            providerIds = setOf(1L)
        )
        assertThat(result.keys).containsExactly(1L)
        assertThat(result.getValue(1L)).hasLength(MAX_GUIDE_LAST_ERROR_CHARS)
    }
}
