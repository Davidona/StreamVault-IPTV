package com.streamvault.feature.settings.presentation

import android.content.Context
import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.settings.SettingsXtreamIndexJob
import com.streamvault.domain.sync.SyncMessageCode
import com.streamvault.domain.sync.SyncMessages
import com.streamvault.feature.settings.R
import org.junit.Test
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever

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
    fun `removed providers are ignored`() {
        val result = guideLastErrorsByProvider(
            jobs = listOf(epg(1L, "FAILED", "kept"), epg(9L, "FAILED", "gone")),
            providerIds = setOf(1L)
        )
        assertThat(result.keys).containsExactly(1L)
    }

    @Test
    fun `stored codes are shown translated and untokenized text becomes a general message`() {
        val context: Context = mock()
        whenever(context.getString(R.string.settings_guide_error_epg_xmltv_failed, "timeout"))
            .thenReturn("translated: timeout")
        whenever(context.getString(R.string.settings_guide_error_stalker_guide_zero)).thenReturn("no programmes")
        whenever(context.getString(R.string.settings_guide_error_epg_sync_failed)).thenReturn("guide failed")
        val joined = listOf(
            SyncMessages.encode(SyncMessageCode.WARN_EPG_XMLTV_FAILED, "timeout"),
            SyncMessages.encode(SyncMessageCode.WARN_STALKER_GUIDE_ZERO)
        ).joinToString("; ")

        assertThat(formatGuideLastError(context, joined)).isEqualTo("translated: timeout no programmes")
        assertThat(formatGuideLastError(context, "Provider timed out.")).isEqualTo("guide failed")
    }

    @Test
    fun `long reasons are capped after translation`() {
        val context: Context = mock()
        whenever(context.getString(R.string.settings_guide_error_epg_sync_failed)).thenReturn("x".repeat(1_000))

        assertThat(formatGuideLastError(context, "raw")).hasLength(MAX_GUIDE_LAST_ERROR_CHARS)
    }
}
