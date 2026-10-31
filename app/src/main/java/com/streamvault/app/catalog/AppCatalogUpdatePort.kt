package com.streamvault.app.catalog

import com.streamvault.app.update.AppUpdateActionState
import com.streamvault.domain.model.Result
import com.streamvault.feature.catalog.api.CatalogAppUpdatePort
import com.streamvault.feature.catalog.api.CatalogUpdateAction
import com.streamvault.feature.catalog.api.CatalogUpdateNotice
import kotlinx.coroutines.flow.Flow
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class AppCatalogUpdatePort internal constructor(
    override val notice: Flow<CatalogUpdateNotice?>,
    private val install: suspend (String?) -> Result<Unit>,
) : CatalogAppUpdatePort {
    @Inject
    constructor(@dagger.hilt.android.qualifiers.ApplicationContext context: android.content.Context) : this(
        notice = kotlinx.coroutines.flow.flowOf(null),
        install = { Result.error(context.getString(com.streamvault.feature.settings.R.string.settings_updates_subtitle)) },
    )

    override suspend fun installDownloadedUpdate(expectedSha256: String?): Result<Unit> =
        install(expectedSha256)

    companion object {
        internal fun mapAction(action: AppUpdateActionState): CatalogUpdateAction = when (action) {
            AppUpdateActionState.None -> CatalogUpdateAction.None
            AppUpdateActionState.DownloadLatest -> CatalogUpdateAction.DownloadLatest
            AppUpdateActionState.Downloading -> CatalogUpdateAction.Downloading
            AppUpdateActionState.InstallLatest -> CatalogUpdateAction.InstallLatest
            AppUpdateActionState.InstallPermissionRequired ->
                CatalogUpdateAction.InstallPermissionRequired
        }
    }
}
