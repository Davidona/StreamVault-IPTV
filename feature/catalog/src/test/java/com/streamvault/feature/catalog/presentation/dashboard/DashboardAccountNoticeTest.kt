package com.streamvault.feature.catalog.presentation.dashboard

import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.ProviderStatus
import com.streamvault.domain.model.ProviderType
import org.junit.Test

class DashboardAccountNoticeTest {
    private val now = 1_000_000_000_000L
    private val day = 24 * 60 * 60 * 1000L

    private fun notice(status: ProviderStatus = ProviderStatus.ACTIVE, expires: Long? = null) =
        dashboardAccountNotice(ProviderType.XTREAM_CODES, status, expires, now)

    @Test fun `blocked and expired accounts are announced`() {
        assertThat(notice(ProviderStatus.DISABLED)).isEqualTo(DashboardAccountNotice.Disabled)
        assertThat(notice(ProviderStatus.EXPIRED)).isEqualTo(DashboardAccountNotice.Expired)
        assertThat(notice(expires = now - day)).isEqualTo(DashboardAccountNotice.Expired)
    }

    @Test fun `an end date within a week is announced`() {
        assertThat(notice(expires = now + 3 * day)).isEqualTo(DashboardAccountNotice.ExpiresSoon(now + 3 * day))
        assertThat(notice(expires = now + 30 * day)).isNull()
        assertThat(notice(expires = Long.MAX_VALUE)).isNull()
        assertThat(notice()).isNull()
    }
}
