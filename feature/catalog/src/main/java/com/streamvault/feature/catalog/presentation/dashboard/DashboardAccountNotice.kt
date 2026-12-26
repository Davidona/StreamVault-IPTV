package com.streamvault.feature.catalog.presentation.dashboard

import android.content.Context
import com.streamvault.domain.model.ProviderStatus
import com.streamvault.domain.model.ProviderType
import com.streamvault.feature.catalog.R
import java.text.DateFormat
import java.util.Date
import java.util.concurrent.TimeUnit

internal sealed interface DashboardAccountNotice {
    data object Expired : DashboardAccountNotice
    data object Disabled : DashboardAccountNotice
    data class ExpiresSoon(val expirationDate: Long) : DashboardAccountNotice
}

private val EXPIRY_NOTICE_WINDOW_MILLIS = TimeUnit.DAYS.toMillis(7)

/**
 * What Home should say about the subscription. Only Xtream refreshes its account details on every
 * sync, so an older expiry date of another source type is never announced.
 */
internal fun dashboardAccountNotice(
    type: ProviderType,
    status: ProviderStatus,
    expirationDate: Long?,
    now: Long
): DashboardAccountNotice? = when {
    type != ProviderType.XTREAM_CODES -> null
    status == ProviderStatus.DISABLED -> DashboardAccountNotice.Disabled
    status == ProviderStatus.EXPIRED -> DashboardAccountNotice.Expired
    expirationDate == null -> null
    expirationDate <= now -> DashboardAccountNotice.Expired
    expirationDate - now <= EXPIRY_NOTICE_WINDOW_MILLIS -> DashboardAccountNotice.ExpiresSoon(expirationDate)
    else -> null
}

internal fun DashboardAccountNotice.message(context: Context): String = when (this) {
    DashboardAccountNotice.Expired -> context.getString(R.string.dashboard_account_expired)
    DashboardAccountNotice.Disabled -> context.getString(R.string.dashboard_account_disabled)
    is DashboardAccountNotice.ExpiresSoon -> context.getString(
        R.string.dashboard_account_expires_soon,
        DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(expirationDate))
    )
}
