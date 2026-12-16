package com.streamvault.app.navigation

import com.streamvault.core.navigation.AppDestination
import com.streamvault.domain.model.AppTopLevelDestination
import com.streamvault.domain.model.ProviderContentPolicy
import com.streamvault.domain.model.ProviderContentSection
import com.streamvault.domain.model.CatalogLayout
import com.streamvault.domain.model.ContentType

internal fun resolveCatalogDestination(
    layout: CatalogLayout?,
    requested: AppDestination,
    lastSplitCatalogType: ContentType,
    splitPreferenceReady: Boolean
): AppDestination = when {
    layout != CatalogLayout.SPLIT && requested in setOf(AppDestination.Movies, AppDestination.Series) ->
        AppDestination.Vod
    layout == CatalogLayout.SPLIT && requested == AppDestination.Vod && splitPreferenceReady ->
        if (lastSplitCatalogType == ContentType.SERIES) AppDestination.Series else AppDestination.Movies
    else -> requested
}

/**
 * Tabs the active provider's content switches leave empty (Xtream and Stalker only). Live TV, Sports and the
 * Guide stay while a combined M3U profile is the Live TV source, since that source is not the active provider.
 */
internal fun hiddenTopLevelDestinations(
    policy: ProviderContentPolicy?,
    combinedLiveSource: Boolean
): Set<AppTopLevelDestination> {
    if (policy == null || !policy.sectionsSwitchable) return emptySet()
    return buildSet {
        if (!combinedLiveSource && !policy.liveEnabled) {
            add(AppTopLevelDestination.LIVE_TV)
            add(AppTopLevelDestination.SPORTS)
        }
        if (!combinedLiveSource && !policy.guideEnabled) add(AppTopLevelDestination.GUIDE)
        if (!policy.moviesEnabled) add(AppTopLevelDestination.MOVIES)
        // For a unified catalogue this follows the one VOD switch, so the VOD tab goes only when both are hidden.
        if (!policy.isEnabled(ProviderContentSection.SERIES)) add(AppTopLevelDestination.SERIES)
    }
}

/** True when this screen belongs to a tab in [hidden]; the app then returns to Home. */
internal fun AppDestination.isHiddenBy(hidden: Set<AppTopLevelDestination>): Boolean = when (this) {
    is AppDestination.LiveTv -> AppTopLevelDestination.LIVE_TV in hidden
    AppDestination.Sports -> AppTopLevelDestination.SPORTS in hidden
    AppDestination.Movies -> AppTopLevelDestination.MOVIES in hidden
    AppDestination.Series -> AppTopLevelDestination.SERIES in hidden
    AppDestination.Vod -> AppTopLevelDestination.MOVIES in hidden && AppTopLevelDestination.SERIES in hidden
    is AppDestination.Guide -> AppTopLevelDestination.GUIDE in hidden
    else -> false
}
