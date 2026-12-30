package com.streamvault.app.ui

import com.google.common.truth.Truth.assertThat
import java.io.File
import org.junit.Test

/**
 * Scrollers of focusable content use the FocusSafe helpers (rule 27): a raw LazyColumn, LazyVerticalGrid,
 * verticalScroll or horizontalScroll has no edge fade and does not scroll a focused item clear of it. The scrollers
 * left raw are listed in [rawScrollerAllowlist] with the reason; the test compares exact counts, so a new raw call
 * fails it and a converted one forces its entry out.
 *
 * Rows of focusable items use FocusSafeLazyRow so the first and last item keep their focus ring. A raw LazyRow
 * brings back the clipped ring. Rows drawn over video pass `fadeWidth = 0.dp` to skip the edge fade, which is an
 * offscreen layer. A row never pins its own height: the wrapper adds overflow padding inside the row, so a fixed
 * height squeezes the items.
 */
class FocusSafeLazyRowGuardTest {
    private val rawLazyRowCall = Regex("(?<![A-Za-z])LazyRow\\(")

    private val rawScrollerCall = Regex("(?<![A-Za-z])(LazyColumn|LazyVerticalGrid|LazyHorizontalGrid|verticalScroll|horizontalScroll)\\(")

    private val fixedHeightRowCall = Regex("FocusSafeLazyRow\\(\\s*modifier\\s*=\\s*[^,\\n]*\\.height\\(")

    // The wrapper itself is the one place that calls LazyRow.
    private val permanentAllowlist = setOf("FocusHelpers.kt")

    @Test
    fun noRawLazyRowCallsOutsideTheWrapper() {
        val sourceRoots = listOf("src", "../core/ui/src", "../feature").map(::File)
        val counts = sourceRoots
            .flatMap { root -> root.walkTopDown().toList() }
            .filter { it.extension == "kt" && "/src/main/" in it.invariantSeparatorsPath }
            .filter { it.name !in permanentAllowlist }
            .associate { it.name to rawLazyRowCall.findAll(it.readText()).count() }
            .filterValues { it > 0 }

        assertThat(counts).isEmpty()
    }

    @Test
    fun rawScrollersMatchTheAllowlist() {
        val sourceRoots = listOf("src", "../core/ui/src", "../feature").map(::File)
        val counts = sourceRoots
            .flatMap { root -> root.walkTopDown().toList() }
            .filter { it.extension == "kt" && "/src/main/" in it.invariantSeparatorsPath }
            .filter { it.name !in permanentAllowlist }
            .associate { it.name to rawScrollerCall.findAll(it.readText()).count() }
            .filterValues { it > 0 }

        assertThat(counts).isEqualTo(rawScrollerAllowlist)
    }

    @Test
    fun noFocusSafeLazyRowPinsItsHeight() {
        val sourceRoots = listOf("src", "../core/ui/src", "../feature").map(::File)
        val offenders = sourceRoots
            .flatMap { root -> root.walkTopDown().toList() }
            .filter { it.extension == "kt" && "/src/main/" in it.invariantSeparatorsPath }
            .filter { fixedHeightRowCall.containsMatchIn(it.readText()) }
            .map { it.name }

        assertThat(offenders).isEmpty()
    }

    private companion object {
        // File name to the number of raw scroller calls it may keep. Reasons are grouped:
        //  - PHONE: only composed in portrait or compact layouts, which are not a TV target.
        //  - FITS: a fixed handful of chips or buttons that never scrolls at 1920x1080.
        //  - NOT FOCUSABLE: text or a custom timeline, nothing to fade a focus ring against.
        //  - FADED: mixed content that keeps its own scroll and applies fadeWhenMoreContentVertically plus
        //    ProvideClearOfFadeBringIntoView (or the detail pages' comfort zone) itself.
        val rawScrollerAllowlist = mapOf(
            "AppShellVisuals.kt" to 2, // top nav tabs (FADED), portrait action row (PHONE)
            "LiveGuideGrid.kt" to 1, // TV Guide channel list inside the custom timeline (NOT FOCUSABLE grid chrome)
            "LiveGuideGridRows.kt" to 1, // Guide timeline rows
            "LiveGuideTimelineHeader.kt" to 1, // Guide time header
            "LiveCompactGuideProgramDialog.kt" to 1, // programme description text, D-pad scrolled (NOT FOCUSABLE)
            "LiveGuideToolbar.kt" to 1, // portrait only (PHONE)
            "LiveReorderTopBar.kt" to 1, // three buttons (FITS)
            "MovieDetailScreen.kt" to 1, // FADED, keeps the comfort-zone bring-into-view spec
            "ParentalControlGroupScreen.kt" to 4, // chip rows: three FITS, one narrow-window PHONE
            "PlayerAuxiliaryOverlays.kt" to 2, // over video, key-driven EPG list and diagnostics text (NOT FOCUSABLE)
            "PlayerConnectionPromptDialog.kt" to 1, // two-answer dialog on a short window (FITS on a TV)
            "PluginsScreen.kt" to 1, // capability pills (NOT FOCUSABLE)
            "PortraitNavigation.kt" to 1, // portrait sheet (PHONE)
            "PremiumDialog.kt" to 1, // FADED
            "ProviderCategoryOrderEditor.kt" to 1, // three tabs (FITS)
            "ProviderSetupProviderForms.kt" to 1, // mixed form (FADED)
            "SearchRefinementUi.kt" to 1, // sheet scroll area (FADED)
            "SeriesDetailScreen.kt" to 1, // FADED, keeps the comfort-zone bring-into-view spec
            "SettingsNavigationRail.kt" to 1, // compact layout (PHONE)
            "SettingsScreenDialogs.kt" to 1, // crash report text (FADED)
            "SportsHubScreen.kt" to 4, // two FITS chip rows, details dialog body (FADED), standings table (NOT FOCUSABLE)
            "StremioAccountContent.kt" to 1, // mixed form (FADED)
            "TvChannelInfoOverlay.kt" to 1, // tray of labelled buttons, scrolls only on a narrow tablet, over video
            "VodPlayerControlsOverlay.kt" to 1, // scrolls only when the controls do not fit (PHONE width), over video
            "DashboardScreen.kt" to 1 // empty-state column (FADED)
        )
    }
}
