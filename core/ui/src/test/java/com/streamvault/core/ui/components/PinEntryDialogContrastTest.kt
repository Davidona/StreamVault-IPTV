package com.streamvault.core.ui.components

import com.google.common.truth.Truth.assertWithMessage
import com.streamvault.core.ui.design.AppPalette
import org.junit.Test

/**
 * Checks the pairs PinEntryDialog draws from the app palette on every theme: keys and Cancel on the dialog surface,
 * the focus ring, and the PIN dots.
 */
class PinEntryDialogContrastTest {

    @Test
    fun `labels are readable on their fills`() = checkEveryTheme { p ->
        expect("title on dialog surface", p.textPrimary, p.surfaceElevated, TEXT_CONTRAST)
        expect("key label on key fill", p.textPrimary, p.controlContainer, TEXT_CONTRAST)
        expect("rest Cancel label on dialog surface", p.textSecondary, p.surfaceElevated, TEXT_CONTRAST)
        expect("focused Cancel label on its fill", p.textPrimary, p.controlContainer, TEXT_CONTRAST)
    }

    @Test
    fun `focus ring stands out from the dialog surface and the key fill`() = checkEveryTheme { p ->
        expect("focus ring against dialog surface", p.focus, p.surfaceElevated, NON_TEXT_CONTRAST)
        expect("focus ring against key fill", p.focus, p.controlContainer, NON_TEXT_CONTRAST)
    }

    @Test
    fun `pin dots read as empty or filled`() = checkEveryTheme { p ->
        expect("filled dot against dialog surface", p.brand, p.surfaceElevated, NON_TEXT_CONTRAST)
        expect("empty dot outline against dialog surface", p.textSecondary, p.surfaceElevated, NON_TEXT_CONTRAST)
    }

    private fun checkEveryTheme(checks: ContrastChecks.(AppPalette) -> Unit) {
        val failures = ALL_THEME_IDS.flatMap { themeId ->
            ContrastChecks(themeId).apply { checks(AppPalette.forTheme(themeId)) }.failures
        }
        assertWithMessage(failures.joinToString("\n")).that(failures).isEmpty()
    }
}
