package com.streamvault.core.ui.components.shell

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Home
import androidx.compose.ui.unit.dp
import com.google.common.truth.Truth.assertThat
import org.junit.Test

class PhoneNavigationPlanTest {
    private fun destination(id: String) = UiDestination(id = id, label = id, icon = Icons.Default.Home)

    private val defaultOrder = listOf(
        "home", "live_tv", "sports", "movies", "series", "downloads", "epg", "plugins", "settings",
    ).map(::destination)

    @Test
    fun `nine destinations show the first four and put the rest behind More`() {
        val plan = phoneNavigationPlan(defaultOrder, searchId = "search", currentDestinationId = "home")

        assertThat(plan.primary.map { it.id }).containsExactly("home", "live_tv", "sports", "movies").inOrder()
        assertThat(plan.overflow.map { it.id })
            .containsExactly("series", "downloads", "epg", "plugins", "settings").inOrder()
        assertThat(plan.showsMore).isTrue()
    }

    @Test
    fun `an upright tablet's bar shows six destinations and More`() {
        assertThat(phoneBottomBarSlots(widthDp = 360)).isEqualTo(5)
        assertThat(phoneBottomBarSlots(widthDp = 599)).isEqualTo(5)
        assertThat(phoneBottomBarSlots(widthDp = 600)).isEqualTo(7)
        assertThat(phoneBottomBarSlots(widthDp = 800)).isEqualTo(7)

        val plan = phoneNavigationPlan(
            defaultOrder, searchId = "search", currentDestinationId = "home", slots = phoneBottomBarSlots(800),
        )

        assertThat(plan.primary.map { it.id })
            .containsExactly("home", "live_tv", "sports", "movies", "series", "downloads").inOrder()
        assertThat(plan.overflow.map { it.id }).containsExactly("epg", "plugins", "settings").inOrder()
        assertThat(plan.showsMore).isTrue()
    }

    @Test
    fun `the user's order decides which four are on the bar`() {
        val reordered = listOf("epg", "settings", "home", "series", "movies", "live_tv").map(::destination)

        val plan = phoneNavigationPlan(reordered, searchId = null, currentDestinationId = "home")

        assertThat(plan.primary.map { it.id }).containsExactly("epg", "settings", "home", "series").inOrder()
    }

    @Test
    fun `five destinations all fit and there is no More`() {
        val five = defaultOrder.take(5)

        val plan = phoneNavigationPlan(five, searchId = "search", currentDestinationId = "series")

        assertThat(plan.primary).isEqualTo(five)
        assertThat(plan.overflow).isEmpty()
        assertThat(plan.showsMore).isFalse()
        assertThat(plan.moreSelected).isFalse()
    }

    @Test
    fun `search never takes a tab, it has its own button`() {
        val withSearch = listOf(destination("search")) + defaultOrder.take(5)

        val plan = phoneNavigationPlan(withSearch, searchId = "search", currentDestinationId = "home")

        assertThat(plan.primary.map { it.id }).doesNotContain("search")
        assertThat(plan.primary).hasSize(5)
        assertThat(plan.showsMore).isFalse()
    }

    @Test
    fun `on the search screen no tab is active`() {
        val plan = phoneNavigationPlan(defaultOrder, searchId = "search", currentDestinationId = "search?query=news")

        assertThat(plan.onSearch).isTrue()
        assertThat(plan.activeId).isNull()
        assertThat(plan.moreSelected).isFalse()
    }

    @Test
    fun `a route with arguments still marks its tab`() {
        val plan = phoneNavigationPlan(defaultOrder, searchId = "search", currentDestinationId = "live_tv?categoryId=7")

        assertThat(plan.activeId).isEqualTo("live_tv")
        assertThat(plan.moreSelected).isFalse()
    }

    @Test
    fun `the longest matching id wins when one id starts with another`() {
        val nested = listOf("live", "live_tv").map(::destination)

        val plan = phoneNavigationPlan(nested, searchId = null, currentDestinationId = "live_tv")

        assertThat(plan.activeId).isEqualTo("live_tv")
    }

    @Test
    fun `More is the active item on a screen that sits behind it`() {
        val plan = phoneNavigationPlan(defaultOrder, searchId = "search", currentDestinationId = "settings")

        assertThat(plan.activeId).isEqualTo("settings")
        assertThat(plan.moreSelected).isTrue()
    }

    @Test
    fun `a screen that is not a destination marks nothing`() {
        val plan = phoneNavigationPlan(defaultOrder, searchId = "search", currentDestinationId = "favorites")

        assertThat(plan.activeId).isNull()
        assertThat(plan.moreSelected).isFalse()
    }

    @Test
    fun `rail items share the height between the touch minimum and the maximum`() {
        // Pixels at 2.625 density: 48dp = 126, 64dp = 168, 4dp gap = 11.
        // Six items in 945px: the gaps take 55, leaving 148.33 each, rounded down.
        assertThat(phoneRailItemHeightPx(availablePx = 945, itemCount = 6, gapPx = 11, minPx = 126, maxPx = 168)).isEqualTo(148)
        // Plenty of room: capped, the rail does not stretch its items.
        assertThat(phoneRailItemHeightPx(availablePx = 1800, itemCount = 5, gapPx = 11, minPx = 126, maxPx = 168)).isEqualTo(168)
        // Too short: stays at the touch minimum and the rail scrolls.
        assertThat(phoneRailItemHeightPx(availablePx = 500, itemCount = 6, gapPx = 11, minPx = 126, maxPx = 168)).isEqualTo(126)
        assertThat(phoneRailItemHeightPx(availablePx = 800, itemCount = 0, gapPx = 11, minPx = 126, maxPx = 168)).isEqualTo(168)
    }

    @Test
    fun `rail items that fit never add up to more than the rail`() {
        for (available in 811..1100) {
            val item = phoneRailItemHeightPx(availablePx = available, itemCount = 6, gapPx = 11, minPx = 126, maxPx = 168)
            assertThat(item * 6 + 11 * 5).isAtMost(available)
        }
    }

    @Test
    fun `the title bar follows the scroll and stops at its two ends`() {
        assertThat(collapsedBarOffset(current = 0f, deltaY = -30f, height = 150f)).isEqualTo(-30f)
        assertThat(collapsedBarOffset(current = -140f, deltaY = -30f, height = 150f)).isEqualTo(-150f)
        assertThat(collapsedBarOffset(current = -150f, deltaY = 40f, height = 150f)).isEqualTo(-110f)
        assertThat(collapsedBarOffset(current = -10f, deltaY = 40f, height = 150f)).isEqualTo(0f)
        // Not measured yet: nothing to hide.
        assertThat(collapsedBarOffset(current = 0f, deltaY = -30f, height = 0f)).isEqualTo(0f)
    }

    @Test
    fun `a half hidden title bar settles to the nearer end`() {
        assertThat(settledBarOffset(current = -40f, height = 150f)).isEqualTo(0f)
        assertThat(settledBarOffset(current = -75f, height = 150f)).isEqualTo(0f)
        assertThat(settledBarOffset(current = -76f, height = 150f)).isEqualTo(-150f)
        assertThat(settledBarOffset(current = -150f, height = 150f)).isEqualTo(-150f)
        assertThat(settledBarOffset(current = 0f, height = 0f)).isEqualTo(0f)
    }
}
