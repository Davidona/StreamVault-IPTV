package com.streamvault.core.ui.design

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Colour pairs of the phone player, checked in every theme (UI rules 7, 8, 9 and 11). Controls drawn on the video
 * sit on their own dark fill, so each pair is measured against the worst frame behind it: pure white video.
 */
class PhonePlayerContrastTest {
    private val allThemeIds = listOf(
        AppPalette.CLASSIC_BLUE_ID, AppPalette.M3_PURPLE_ID, AppPalette.LIGHT_ID,
        AppPalette.FOREST_ID, AppPalette.SUNSET_ID, AppPalette.OCEAN_ID,
        AppPalette.ROSE_ID, AppPalette.AMOLED_BLACK_ID, AppPalette.VINTAGE_ID,
    )

    /** Alpha of the text chips and edge scrims in the phone controls, and of the level-bar track in the gesture pill. */
    private val textScrimAlpha = 0.72f
    private val hudTrackAlpha = 0.35f

    private fun contrast(a: Color, b: Color): Float {
        val la = a.luminance()
        val lb = b.luminance()
        return (maxOf(la, lb) + 0.05f) / (minOf(la, lb) + 0.05f)
    }

    private fun check(id: String, pair: String, ink: Color, fill: Color, minimum: Float) {
        val ratio = contrast(ink, fill)
        println("PHONE-PLAYER $id $pair=$ratio")
        assertTrue("$id $pair $ratio < $minimum", ratio >= minimum)
    }

    /** Buttons, pills, the channel banner and the gesture pill: ink on the over-video fill, over a white frame. */
    @Test
    fun inkOnOverVideoFillsAgainstWhiteVideo() {
        allThemeIds.forEach { id ->
            val palette = AppPalette.forTheme(id)
            val glass = palette.glassOverVideo.compositeOver(Color.White)
            check(id, "White/GlassOverVideo", Color.White, glass, 4.5f)
            check(id, "OnGlassOverVideo/GlassOverVideo", palette.onGlassOverVideo, glass, 4.5f)
            check(id, "OnFocusOverVideo/FocusOverVideo", palette.onFocusOverVideo, palette.focusOverVideo, 4.5f)
            // The play button and the primary prompt buttons take their ink from contentOnColor(brand).
            check(id, "ContentOn/Brand", contentOnColor(palette.brand), palette.brand, 4.5f)
            val chip = Color.Black.copy(alpha = textScrimAlpha).compositeOver(Color.White)
            check(id, "White/TextScrim", Color.White, chip, 4.5f)
            // The "live" dot is ringed in white because the theme's live red alone can fall under 3:1 here
            // (2.3:1 in the light theme); the ring is the White/GlassOverVideo pair above.
        }
    }

    /** The timeline, the level bar and the selection ring are non-text marks: 3:1 against what they are drawn on. */
    @Test
    fun marksAgainstTheirTracks() {
        allThemeIds.forEach { id ->
            val palette = AppPalette.forTheme(id)
            val glass = palette.glassOverVideo.compositeOver(Color.White)
            check(id, "TimelinePlayed/Track", Color.White, glass, 3f)
            val hudTrack = Color.White.copy(alpha = hudTrackAlpha).compositeOver(glass)
            check(id, "LevelFill/LevelTrack", Color.White, hudTrack, 3f)
            check(id, "FocusOverVideo/BlackTile", palette.focusOverVideo, Color.Black, 3f)
            check(id, "ActivePill/GlassOverVideo", palette.focusOverVideo, glass, 3f)
        }
    }

    /** The page under the video and the sheets: text on every fill, in the plain and the browsing palette. */
    @Test
    fun textOnPageAndSheetFills() {
        allThemeIds.forEach { id ->
            listOf("plain" to AppPalette.forTheme(id), "browse" to AppPalette.forTheme(id).forBrowsing()).forEach { (kind, palette) ->
                val fills = mapOf(
                    "Canvas" to palette.canvas,
                    "CanvasElevated" to palette.canvasElevated,
                    "Surface" to palette.surface,
                    "SurfaceElevated" to palette.surfaceElevated,
                    "SurfaceEmphasis" to palette.surfaceEmphasis,
                    "SurfaceAccent" to palette.surfaceAccent,
                    "ControlContainer" to palette.controlContainer,
                )
                fills.forEach { (name, fill) ->
                    check(id, "$kind TextPrimary/$name", palette.textPrimary, fill, 4.5f)
                    check(id, "$kind TextSecondary/$name", palette.textSecondary, fill, 4.5f)
                }
                check(id, "$kind OnSelectedContainer/SelectedContainer", palette.onSelectedContainer, palette.selectedContainer, 4.5f)
                check(id, "$kind ContentOn/Brand", contentOnColor(palette.brand), palette.brand, 4.5f)
            }
        }
    }
}
