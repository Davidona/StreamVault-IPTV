package com.streamvault.app.navigation

import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import com.streamvault.app.R
import com.streamvault.data.sync.SyncProgressAggregate
import com.streamvault.data.sync.SyncProgressBus
import com.streamvault.domain.sync.Section
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/** What the shell's "Refreshing" notice needs: which section is being refreshed, and by how many providers. */
data class CatalogRefreshStatus(val section: Section, val activeProviderCount: Int)

/**
 * Exposes the in-memory sync progress as a notice for the shell. It reads [SyncProgressBus] only, never the
 * database, so it keeps working while a refresh holds the write lock.
 */
@HiltViewModel
class CatalogRefreshStatusViewModel @Inject constructor(
    syncProgressBus: SyncProgressBus
) : ViewModel() {
    val status: Flow<CatalogRefreshStatus?> = syncProgressBus.aggregate.map { it.toCatalogRefreshStatus() }
}

internal fun SyncProgressAggregate?.toCatalogRefreshStatus(): CatalogRefreshStatus? =
    this?.let { CatalogRefreshStatus(it.representative.progress.section, it.activeProviderCount) }

/** The pill label for the section being refreshed. The sync bus reports no guide section, so there is no guide label. */
@StringRes
internal fun catalogRefreshLabelRes(section: Section): Int = when (section) {
    Section.LIVE -> R.string.refresh_status_channels
    Section.VOD -> R.string.refresh_status_movies
    Section.SERIES -> R.string.refresh_status_series
}
