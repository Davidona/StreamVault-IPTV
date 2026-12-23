package com.streamvault.feature.settings.presentation

import android.content.Context
import android.content.res.Resources
import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.settings.SettingsSyncSection
import com.streamvault.domain.sync.SyncMessageCode
import com.streamvault.domain.sync.SyncMessages
import com.streamvault.feature.settings.R
import org.junit.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever

class SettingsSyncNoticesTest {
    private val resources = mock<Resources>()
    private val context = mock<Context>().also { whenever(it.resources).thenReturn(resources) }

    init {
        whenever(resources.getQuantityString(any(), any(), any())).thenAnswer { invocation ->
            val id = invocation.getArgument<Int>(0)
            val count = invocation.getArgument<Int>(1)
            when (id) {
                R.plurals.settings_sync_notice_m3u_insecure_streams -> "insecure $count"
                R.plurals.settings_sync_notice_m3u_skipped_series_episodes -> "skipped $count"
                else -> error("unexpected plural $id")
            }
        }
    }

    @Test
    fun `both notice codes render their plural text`() {
        val insecure = SyncMessages.encode(SyncMessageCode.WARN_M3U_INSECURE_STREAMS, 3)
        val skipped = SyncMessages.encode(SyncMessageCode.WARN_M3U_SKIPPED_SERIES_EPISODES, 2)
        assertThat(SettingsSyncNotices.format(context, insecure)).isEqualTo("insecure 3")
        assertThat(SettingsSyncNotices.format(context, skipped)).isEqualTo("skipped 2")
        assertThat(SettingsSyncNotices.noticeCodes).containsExactly(
            SyncMessageCode.WARN_M3U_INSECURE_STREAMS, SyncMessageCode.WARN_M3U_SKIPPED_SERIES_EPISODES
        )
    }

    @Test
    fun `unknown codes and plain text are not notices`() {
        val other = SyncMessages.encode(SyncMessageCode.WARN_EPG_SYNC_FAILED)
        assertThat(SettingsSyncNotices.format(context, other)).isNull()
        assertThat(SettingsSyncNotices.format(context, "plain text")).isNull()
        assertThat(SettingsSyncNotices.isNotice(other)).isFalse()
    }

    @Test
    fun `complete receipt with only notices yields NOTICE and never INCOMPLETE`() {
        val skipped = SyncMessages.encode(SyncMessageCode.WARN_M3U_SKIPPED_SERIES_EPISODES, 2)
        val result = SettingsSyncNotices.warningsFor(SettingsSyncSection.LIVE, partial = false, receiptWarnings = listOf(skipped))
        assertThat(result).containsExactly(SettingsSyncWarning(SettingsSyncSection.LIVE, SettingsSyncWarningKind.NOTICE, skipped))
    }

    @Test
    fun `complete receipt loaded category by category shows nothing`() {
        val recovered = SyncMessages.encode(SyncMessageCode.WARN_LIVE_BULK_RECOVERED_PER_CATEGORY)
        assertThat(SettingsSyncNotices.warningsFor(SettingsSyncSection.LIVE, partial = false, receiptWarnings = listOf(recovered)))
            .isEmpty()
    }

    @Test
    fun `partial receipt stays INCOMPLETE and unknown warnings fall back to the generic message`() {
        val skipped = SyncMessages.encode(SyncMessageCode.WARN_M3U_SKIPPED_SERIES_EPISODES, 2)
        assertThat(SettingsSyncNotices.warningsFor(SettingsSyncSection.LIVE, partial = true, receiptWarnings = listOf(skipped)))
            .containsExactly(SettingsSyncWarning(SettingsSyncSection.LIVE, SettingsSyncWarningKind.INCOMPLETE))
        assertThat(SettingsSyncNotices.warningsFor(SettingsSyncSection.LIVE, partial = false, receiptWarnings = listOf("Sports unavailable")))
            .containsExactly(SettingsSyncWarning(SettingsSyncSection.LIVE, SettingsSyncWarningKind.INCOMPLETE))
        assertThat(SettingsSyncNotices.warningsFor(SettingsSyncSection.LIVE, partial = false, receiptWarnings = emptyList())).isEmpty()
    }
}
