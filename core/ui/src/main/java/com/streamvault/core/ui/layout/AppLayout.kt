package com.streamvault.core.ui.layout

import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.platform.LocalConfiguration
import com.streamvault.core.ui.device.rememberIsTelevisionDevice

/**
 * The device class a window is laid out for. Resolved once per window in [rememberAppLayout] and read through
 * [LocalAppLayout], so a screen makes one decision instead of comparing widths in several places.
 *
 * [Tv] wins over any window size: a television can never resolve to a phone value. [PhonePortrait] also covers an
 * upright tablet or unfolded foldable: the same shell and screens, stretched to more columns. [Wide] is a tablet on
 * its side, a square window or a desktop window, and keeps the television layout it had before the phone layouts
 * existed.
 */
enum class AppLayout {
    Tv,
    PhonePortrait,
    PhoneLandscape,
    Wide;

    val isPhone: Boolean get() = this == PhonePortrait || this == PhoneLandscape
}

/** Narrower than this is a phone held upright, whatever its height. */
const val PHONE_MAX_WIDTH_DP = 600

/** A window at least [PHONE_MAX_WIDTH_DP] wide but shorter than this is a phone on its side. */
const val PHONE_LANDSCAPE_MAX_HEIGHT_DP = 480

fun resolveAppLayout(isTelevision: Boolean, widthDp: Int, heightDp: Int): AppLayout = when {
    isTelevision -> AppLayout.Tv
    widthDp < PHONE_MAX_WIDTH_DP -> AppLayout.PhonePortrait
    heightDp < PHONE_LANDSCAPE_MAX_HEIGHT_DP -> AppLayout.PhoneLandscape
    // Taller than wide and not a phone: an upright tablet. It takes the phone portrait layout at its own width.
    widthDp < heightDp -> AppLayout.PhonePortrait
    else -> AppLayout.Wide
}

/**
 * Null when nothing provided a layout (previews, component tests). [currentAppLayout] then resolves it from the
 * window, so a component behaves the same with or without the provider.
 */
/**
 * A phone layout with tablet room: an upright window 600dp wide or more. Screens keep the phone structure there and
 * use larger cards, wider gutters and sheets of a readable width. A phone on its side is never roomy: its height is
 * the scarce dimension.
 */
fun isRoomyPhoneWindow(layout: AppLayout, widthDp: Int): Boolean =
    layout == AppLayout.PhonePortrait && widthDp >= PHONE_MAX_WIDTH_DP

/**
 * Whether a phone-layout screen has width for its side-by-side arrangement: a phone on its side, or an upright
 * tablet. Screens with two arrangements (a list beside a list, a time grid) use the wide one here.
 */
fun isWidePhoneWindow(layout: AppLayout, widthDp: Int): Boolean =
    layout == AppLayout.PhoneLandscape || isRoomyPhoneWindow(layout, widthDp)

val LocalAppLayout = compositionLocalOf<AppLayout?> { null }

/** Resolves the layout for the current window. Re-evaluates on rotation and resizing. */
@Composable
fun rememberAppLayout(): AppLayout {
    val isTelevision = rememberIsTelevisionDevice()
    val configuration = LocalConfiguration.current
    return resolveAppLayout(
        isTelevision = isTelevision,
        widthDp = configuration.screenWidthDp,
        heightDp = configuration.screenHeightDp,
    )
}

/** The provided layout, or the one resolved from the window when no provider is above. */
@Composable
fun currentAppLayout(): AppLayout = LocalAppLayout.current ?: rememberAppLayout()

/** [isRoomyPhoneWindow] for the window this composition is in. */
@Composable
fun isRoomyPhoneLayout(): Boolean = isRoomyPhoneWindow(currentAppLayout(), LocalConfiguration.current.screenWidthDp)

/** [isWidePhoneWindow] for the window this composition is in. */
@Composable
fun isWidePhoneLayout(): Boolean = isWidePhoneWindow(currentAppLayout(), LocalConfiguration.current.screenWidthDp)
