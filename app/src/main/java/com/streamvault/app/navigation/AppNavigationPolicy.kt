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
 * Tabs the content switches leave empty (Xtream and Stalker only). Live TV, Sports and the Guide follow the
 * active provider, and stay while a combined M3U profile is the Live TV source. Movies and Series follow the
 * providers their screens browse, [movieSources] and [seriesSources]: the members of a combined source, else
 * the active provider.
 */
internal fun hiddenTopLevelDestinations(
    policy: ProviderContentPolicy?,
    combinedLiveSource: Boolean,
    movieSources: List<ProviderContentPolicy> = listOfNotNull(policy),
    seriesSources: List<ProviderContentPolicy> = listOfNotNull(policy)
): Set<AppTopLevelDestination> = buildSet {
    if (!combinedLiveSource && policy != null && policy.sectionsSwitchable) {
        if (!policy.liveEnabled) {
            add(AppTopLevelDestination.LIVE_TV)
            add(AppTopLevelDestination.SPORTS)
        }
        if (!policy.guideEnabled) add(AppTopLevelDestination.GUIDE)
    }
    fun isOffEverywhere(sources: List<ProviderContentPolicy>, section: ProviderContentSection) =
        sources.isNotEmpty() && sources.all { it.sectionsSwitchable && !it.isEnabled(section) }
    if (isOffEverywhere(movieSources, ProviderContentSection.MOVIES)) add(AppTopLevelDestination.MOVIES)
    // For a unified catalogue this follows the one VOD switch, so the VOD tab goes only when both are hidden.
    if (isOffEverywhere(seriesSources, ProviderContentSection.SERIES)) add(AppTopLevelDestination.SERIES)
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
