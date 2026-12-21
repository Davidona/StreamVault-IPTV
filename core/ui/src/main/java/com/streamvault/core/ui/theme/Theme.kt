package com.streamvault.core.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.Color
import androidx.tv.material3.MaterialTheme
import com.streamvault.core.ui.accessibility.LocalReducedEffects
import com.streamvault.core.ui.accessibility.rememberReducedMotionEnabled
import androidx.tv.material3.darkColorScheme
import androidx.tv.material3.lightColorScheme
import androidx.compose.material3.MaterialTheme as StandardMaterialTheme
import androidx.compose.material3.darkColorScheme as standardDarkColorScheme
import androidx.compose.material3.lightColorScheme as standardLightColorScheme
import com.streamvault.core.ui.design.AppColors
import com.streamvault.core.ui.design.AppPalette
import com.streamvault.core.ui.design.AppShapes
import com.streamvault.core.ui.design.LocalAppShapes
import com.streamvault.core.ui.design.LocalAppSpacing
import com.streamvault.core.ui.design.LocalAppTypeTokens
import com.streamvault.core.ui.design.rememberAppLocale
import com.streamvault.core.ui.design.rememberAppTypeTokens
import com.streamvault.core.ui.design.rememberAppTypography
import com.streamvault.core.ui.layout.isPortraitLayout
import com.streamvault.core.ui.design.appSpacingFor
import com.streamvault.core.ui.layout.currentAppLayout
import com.streamvault.core.ui.layout.isRoomyPhoneLayout

@Composable
fun StreamVaultTheme(
    themeId: String = AppPalette.CLASSIC_BLUE_ID,
    content: @Composable () -> Unit
) {
    val palette = AppPalette.forTheme(themeId)
    val locale = rememberAppLocale()
    val typography = rememberAppTypography(locale)
    val typeTokens = rememberAppTypeTokens(locale)
    val tvColorScheme = if (palette.isLight) {
        lightColorScheme(
            primary = palette.brand,
            onPrimary = palette.onPrimary,
            secondary = palette.success,
            onSecondary = Color.White,
            tertiary = palette.info,
            onTertiary = Color.White,
            surface = palette.surface,
            onSurface = palette.textPrimary,
            surfaceVariant = palette.surfaceElevated,
            onSurfaceVariant = palette.textSecondary,
            background = palette.canvasElevated,
            onBackground = palette.textPrimary,
            error = palette.live,
            onError = palette.onPrimary,
            errorContainer = palette.live.copy(alpha = 0.12f),
            onErrorContainer = Color(0xFF601410)
        )
    } else {
        darkColorScheme(
            primary = palette.brand,
            onPrimary = palette.onPrimary,
            secondary = palette.success,
            onSecondary = Color(0xFF003320),
            tertiary = palette.info,
            onTertiary = Color(0xFF00344A),
            surface = palette.surface,
            onSurface = palette.textPrimary,
            surfaceVariant = palette.surfaceElevated,
            onSurfaceVariant = palette.textSecondary,
            background = palette.canvasElevated,
            onBackground = palette.textPrimary,
            error = palette.live,
            onError = palette.onPrimary,
            errorContainer = palette.live.copy(alpha = 0.20f),
            onErrorContainer = Color(0xFFFFDCDE)
        )
    }
    val standardColorScheme = standardMaterialColorScheme(palette)
    SideEffect {
        AppColors.current = palette
    }
    CompositionLocalProvider(
        LocalAppSpacing provides appSpacingFor(
            currentAppLayout(),
            legacyPortrait = isPortraitLayout(),
            roomy = isRoomyPhoneLayout(),
        ),
        LocalAppShapes provides AppShapes(),
        LocalAppTypeTokens provides typeTokens,
        LocalReducedEffects provides rememberReducedMotionEnabled()
    ) {
        MaterialTheme(
            colorScheme = tvColorScheme,
            typography = typography,
        ) {
            StandardMaterialTheme(
                colorScheme = standardColorScheme,
                content = content,
            )
        }
    }
}

internal fun standardMaterialColorScheme(
    palette: AppPalette,
): androidx.compose.material3.ColorScheme = if (palette.isLight) {
    standardLightColorScheme(
        primary = palette.brand,
        onPrimary = palette.onPrimary,
        secondary = palette.success,
        surface = palette.surface,
        onSurface = palette.textPrimary,
        surfaceVariant = palette.surfaceElevated,
        onSurfaceVariant = palette.textSecondary,
        background = palette.canvasElevated,
        onBackground = palette.textPrimary,
        error = palette.live,
        onError = palette.onPrimary,
        outline = palette.outline,
    )
} else {
    standardDarkColorScheme(
        primary = palette.brand,
        onPrimary = palette.onPrimary,
        secondary = palette.success,
        surface = palette.surface,
        onSurface = palette.textPrimary,
        surfaceVariant = palette.surfaceElevated,
        onSurfaceVariant = palette.textSecondary,
        background = palette.canvasElevated,
        onBackground = palette.textPrimary,
        error = palette.live,
        onError = palette.onPrimary,
        outline = palette.outline,
    )
}
