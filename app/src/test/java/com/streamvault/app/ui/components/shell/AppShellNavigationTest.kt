package com.streamvault.app.ui.components.shell

import com.google.common.truth.Truth.assertThat
import com.streamvault.app.navigation.AppRouteCodec
import com.streamvault.app.navigation.Routes
import com.streamvault.core.navigation.AppDestination
import com.streamvault.core.ui.components.shell.UiDestination
import com.streamvault.domain.model.AppTopLevelDestination
import com.streamvault.domain.model.CatalogLayout
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Extension
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

// Robolectric: route encoding goes through android.net.Uri.
@RunWith(RobolectricTestRunner::class)
class AppShellNavigationTest {

    @Test
    fun `destination construction is independent of Activity and repository state`() {
        val result = buildDestinationItems(
            configured = AppTopLevelDestination.defaultOrder,
            layout = CatalogLayout.SPLIT
        )

        assertThat(result.map { it.route })
            .containsExactly(
                Routes.HOME,
                Routes.LIVE_TV,
                Routes.SPORTS,
                Routes.MOVIES,
                Routes.SERIES,
                Routes.DOWNLOADS,
                Routes.EPG,
                Routes.SEARCH,
                Routes.PLUGINS,
                Routes.SETTINGS
            )
            .inOrder()
        assertThat(result.single { it.route == Routes.PLUGINS }.labelRes)
            .isEqualTo(com.streamvault.app.R.string.nav_extensions)
    }

    @Test
    fun addonsRouteSelectsTheExtensionsNavigationItem() {
        val destinations = listOf(
            UiDestination(Routes.PLUGINS, "Extensions", Icons.Default.Extension)
        )

        assertThat(selectedNavigationDestinationId(Routes.ADDONS, destinations))
            .isEqualTo(Routes.PLUGINS)
    }

    @Test
    fun everyTopLevelRouteHighlightsATopBarTabInBothCatalogLayouts() {
        val routes = listOf(
            AppDestination.Home,
            AppDestination.LiveTv(7L),
            AppDestination.Sports,
            AppDestination.Movies,
            AppDestination.Series,
            AppDestination.Downloads,
            AppDestination.Guide(categoryId = 3L, anchorTimeMs = 99L, favoritesOnly = true),
            AppDestination.Search("query"),
            AppDestination.Settings()
        )
        mapOf(
            CatalogLayout.SPLIT to routes,
            CatalogLayout.UNIFIED_VOD to routes - AppDestination.Movies - AppDestination.Series + AppDestination.Vod
        ).forEach { (layout, layoutRoutes) ->
            val destinations = buildDestinationItems(AppTopLevelDestination.defaultOrder, layout)
                .map { UiDestination(it.route, it.route, Icons.Default.Extension) }
            layoutRoutes.forEach { destination ->
                val selected = selectedNavigationDestinationId(AppRouteCodec.encode(destination), destinations)
                assertThat(destinations.any { selected.startsWith(it.id) }).isTrue()
            }
        }
    }

    @Test
    fun splitCatalogPreservesConfiguredMovieAndSeriesDestinations() {
        val result = buildDestinationItems(
            configured = listOf(AppTopLevelDestination.MOVIES, AppTopLevelDestination.SERIES),
            layout = CatalogLayout.SPLIT
        )

        assertThat(result.map { it.route })
            .containsExactly(Routes.MOVIES, Routes.SERIES)
            .inOrder()
    }

    @Test
    fun unifiedCatalogReplacesMovieAndSeriesWithOneVodDestination() {
        val result = buildDestinationItems(
            configured = listOf(
                AppTopLevelDestination.HOME,
                AppTopLevelDestination.MOVIES,
                AppTopLevelDestination.SERIES
            ),
            layout = CatalogLayout.UNIFIED_VOD
        )

        assertThat(result.map { it.route })
            .containsExactly(Routes.HOME, Routes.VOD)
            .inOrder()
    }
}
