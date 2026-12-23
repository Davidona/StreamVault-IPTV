package com.streamvault.app.navigation

import com.google.common.truth.Truth.assertThat
import com.streamvault.core.navigation.AppDestination
import com.streamvault.domain.model.AppTopLevelDestination
import com.streamvault.domain.model.CatalogLayout
import org.junit.Test

class CatalogRedirectTest {
    private val state = AppNavigationState(
        catalogLayout = CatalogLayout.SPLIT,
        hiddenTopLevelDestinations = setOf(AppTopLevelDestination.LIVE_TV, AppTopLevelDestination.GUIDE)
    )

    @Test
    fun `a hidden live or guide screen with arguments goes home`() {
        // The routes as concreteRoute() rebuilds them from a back stack entry.
        val live = fillRoutePattern(AppRoutePatterns.LIVE_TV_DESTINATION, mapOf("categoryId" to -1L))
        val guide = fillRoutePattern(
            AppRoutePatterns.EPG_DESTINATION,
            mapOf("categoryId" to -1L, "anchorTime" to -1L, "favoritesOnly" to false)
        )

        assertThat(catalogRedirect(state, live)).isEqualTo(AppDestination.Home)
        assertThat(catalogRedirect(state, guide)).isEqualTo(AppDestination.Home)
    }

    @Test
    fun `a screen that is not hidden stays`() {
        assertThat(catalogRedirect(state, AppRoutePatterns.MOVIES)).isNull()
        assertThat(catalogRedirect(state.copy(hiddenTopLevelDestinations = emptySet()), "live_tv")).isNull()
    }
}
