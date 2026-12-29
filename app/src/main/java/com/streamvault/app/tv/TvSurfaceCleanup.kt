package com.streamvault.app.tv

import android.content.Context
import androidx.core.content.edit
import com.streamvault.app.device.isTelevisionDevice
import com.streamvault.app.tvinput.TvInputCatalogRefreshWorker
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject

/**
 * Cards already on the TV's home screen stay there until the app rewrites them, so what an older version published
 * would outlive a stricter filter. The first process start after such an update, which the update itself causes,
 * empties the rows and fills them again without waiting for the app to be opened.
 */
class TvSurfaceCleanup internal constructor(
    private val context: Context,
    private val launcherRows: LauncherRecommendationsManager,
    private val watchNext: WatchNextManager,
    private val refreshTvInput: (Context) -> Unit
) {
    @Inject
    constructor(
        @ApplicationContext context: Context,
        launcherRows: LauncherRecommendationsManager,
        watchNext: WatchNextManager
    ) : this(context, launcherRows, watchNext, TvInputCatalogRefreshWorker::enqueue)

    suspend fun runIfFilterChanged() {
        if (!context.isTelevisionDevice()) return
        val preferences = context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
        if (preferences.getInt(KEY_FILTER_VERSION, 0) >= FILTER_VERSION) return
        launcherRows.clearPublishedPrograms()
        launcherRows.refreshRecommendations(force = true)
        watchNext.refreshWatchNext()
        refreshTvInput(context)
        // Last, so a failed run is repeated at the next start.
        preferences.edit { putInt(KEY_FILTER_VERSION, FILTER_VERSION) }
    }

    internal companion object {
        const val PREFERENCES = "tv_surface_cleanup"
        const val KEY_FILTER_VERSION = "filter_version"

        /** Raise this whenever the rules for what may appear on the home screen get stricter. */
        const val FILTER_VERSION = 1
    }
}
