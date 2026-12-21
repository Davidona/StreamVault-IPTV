package com.streamvault.core.ui.components.shell

import com.google.common.truth.Truth.assertWithMessage
import com.streamvault.core.ui.components.ALL_THEME_IDS
import com.streamvault.core.ui.components.ContrastChecks
import com.streamvault.core.ui.components.TEXT_CONTRAST
import com.streamvault.core.ui.design.AppPalette
import com.streamvault.core.ui.design.contentOnColor
import com.streamvault.core.ui.design.forBrowsing
import org.junit.Test

/**
 * Pill labels are 11 to 12sp, so every pair needs 4.5:1. Checked on both the app palette and its browsing variant,
 * because a pill can be drawn under either.
 */
class StatusPillContrastTest {

    @Test
    fun `kind pill label is readable on its opaque container in every theme`() = checkEveryPalette { palette ->
        expect("kind pill text on container", palette.textPrimary, kindPillContainer(palette), TEXT_CONTRAST)
    }

    @Test
    fun `solid status pills carry readable ink in every theme`() = checkEveryPalette { palette ->
        mapOf(
            "live" to palette.live,
            "brand" to palette.brand,
            "warning" to palette.warning,
            "success" to palette.success,
            "info" to palette.info
        ).forEach { (name, fill) ->
            expect("$name pill ink on fill", contentOnColor(fill), fill, TEXT_CONTRAST)
        }
    }

    private fun checkEveryPalette(checks: ContrastChecks.(AppPalette) -> Unit) {
        val failures = ALL_THEME_IDS.flatMap { themeId ->
            val base = AppPalette.forTheme(themeId)
            listOf(base, base.forBrowsing()).flatMap { palette ->
                ContrastChecks(themeId).apply { checks(palette) }.failures
            }
        }
        assertWithMessage(failures.joinToString("\n")).that(failures).isEmpty()
    }
}
