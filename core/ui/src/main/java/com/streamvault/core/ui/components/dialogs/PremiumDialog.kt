package com.streamvault.core.ui.components.dialogs

import android.view.KeyEvent as AndroidKeyEvent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.border
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Icon
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import com.streamvault.core.ui.design.fadeToBackdropVertically
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.tv.material3.Button
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.SurfaceDefaults
import androidx.tv.material3.Text
import com.streamvault.core.ui.components.dialogs.AppDialog as Dialog
import com.streamvault.core.ui.design.AppColors
import com.streamvault.core.ui.design.AppPalette
import com.streamvault.core.ui.design.BrowseColors
import com.streamvault.core.ui.design.BrowseFocusSpec
import com.streamvault.core.ui.design.BrowseShapes
import com.streamvault.core.ui.design.FocusSpec
import com.streamvault.core.ui.design.LocalBrowseVisuals
import com.streamvault.core.ui.design.ProvideClearOfFadeBringIntoView
import com.streamvault.core.ui.design.contentOnColor
import com.streamvault.core.ui.design.requestFocusSafely
import com.streamvault.core.ui.device.rememberIsTelevisionDevice
import com.streamvault.core.ui.interaction.mouseClickable
import com.streamvault.core.ui.interaction.phoneCenteredButtonContent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import com.streamvault.core.ui.layout.AppLayout
import com.streamvault.core.ui.layout.currentAppLayout

internal val LocalDialogCanInteract = compositionLocalOf { true }

private val ScrollFadeHeight = 16.dp

/** The tallest a dialog may grow. Below it the panel is always as tall as its content. */
private const val PremiumDialogMaxHeightFraction = 0.95f

/**
 * Caps the height at [fraction] of the space available and otherwise leaves it to the content. Use it for popup panels
 * instead of `fillMaxHeight(fraction)`, which makes a short popup as tall as a long one.
 */
fun Modifier.maxHeightFraction(fraction: Float): Modifier = layout { measurable, constraints ->
    val maxHeight = if (constraints.hasBoundedHeight) {
        (constraints.maxHeight * fraction).toInt()
    } else {
        constraints.maxHeight
    }
    val placeable = measurable.measure(constraints.copy(minHeight = 0, maxHeight = maxHeight))
    layout(placeable.width, placeable.height) { placeable.place(0, 0) }
}

/**
 * Room a focused full-width dialog button needs around the body: half the scale growth of a ~800 px button at the
 * 1.06 focus scale (about 24 px) plus the 3dp ring, which the shared FocusOverflowPadding of 8dp does not cover.
 */
private val DialogBodyFocusBleed = 16.dp

/**
 * Grows the clip bounds by [inset] on every side without changing the space the node takes in its parent, so
 * the dialog layout stays as designed while rings at the viewport edge keep their full stroke. Unlike the shared
 * `bleed` in FocusHelpers it also widens the height budget, so the viewport keeps its full [maxHeight].
 */
private fun Modifier.clipBleed(inset: Dp): Modifier = layout { measurable, constraints ->
    val bleed = inset.roundToPx()
    val width = constraints.maxWidth
    val placeable = measurable.measure(
        constraints.copy(
            minWidth = width + 2 * bleed,
            maxWidth = width + 2 * bleed,
            minHeight = 0,
            maxHeight = if (constraints.hasBoundedHeight) constraints.maxHeight + 2 * bleed else constraints.maxHeight
        )
    )
    layout(width, (placeable.height - 2 * bleed).coerceAtLeast(0)) {
        placeable.place(-bleed, -bleed)
    }
}

internal val dialogPalette: AppPalette
    @Composable get() = if (LocalBrowseVisuals.current) BrowseColors.current else AppColors.current

/**
 * Backdrops under a text field at the top of a [PremiumDialog] body: the plain elevated surface and the brand-tinted
 * gradient start, halfway faded where a field below the title sits. A field in the dialog passes these to
 * `inputFieldColors` so its fill holds 3:1 on them.
 */
fun premiumDialogFieldBackdrops(palette: AppPalette): List<Color> {
    val tintedTop = palette.brandMuted.copy(alpha = 0.18f).compositeOver(palette.surfaceElevated)
    return listOf(palette.surfaceElevated, lerp(tintedTop, palette.surfaceElevated, 0.5f))
}

/**
 * Where the dialog panel's gradient sits on screen, so a scroll-edge fade can paint the colour that is really behind
 * it instead of masking the content in an offscreen layer (see [fadeToBackdropVertically]).
 */
internal class DialogPanelBackdrop {
    var top by mutableFloatStateOf(0f)
    var height by mutableFloatStateOf(1f)

    /** The panel gradient (brand tint over the elevated surface, then elevated, then surface) at [rootY]. */
    fun colorAt(palette: AppPalette, rootY: Float): Color {
        val fraction = ((rootY - top) / height).coerceIn(0f, 1f)
        val first = palette.brandMuted.copy(alpha = 0.18f).compositeOver(palette.surfaceElevated)
        return if (fraction <= 0.5f) {
            lerp(first, palette.surfaceElevated, fraction * 2f)
        } else {
            lerp(palette.surfaceElevated, palette.surface, (fraction - 0.5f) * 2f)
        }
    }
}

internal fun Modifier.dialogPanelGradient(palette: AppPalette, backdrop: DialogPanelBackdrop): Modifier = this
    .onGloballyPositioned {
        backdrop.top = it.positionInRoot().y
        backdrop.height = it.size.height.toFloat().coerceAtLeast(1f)
    }
    .background(
        Brush.verticalGradient(
            colors = listOf(palette.brandMuted.copy(alpha = 0.18f), palette.surfaceElevated, palette.surface)
        )
    )

/**
 * The shared popup. Its height always follows its content: the body scrolls once it passes [bodyHeightFraction] of the
 * screen, and there is deliberately no way to ask for a fixed height.
 */
@Composable
fun PremiumDialog(
    title: String,
    subtitle: String? = null,
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    widthFraction: Float = 0.42f,
    smallScreenWidthFraction: Float = 0.9f,
    bodyHeightFraction: Float = 0.5f,
    bodyScrollHint: String? = null,
    initialBodyFocusRequester: androidx.compose.ui.focus.FocusRequester? = null,
    content: @Composable ColumnScope.() -> Unit,
    footer: @Composable RowScope.() -> Unit = {}
) {
    val isTelevisionDevice = rememberIsTelevisionDevice()
    // The delay keeps a held OK key from acting on the dialog it opened. A finger has left the screen by then.
    var canInteract by remember { mutableStateOf(!isTelevisionDevice) }
    val appLayout = currentAppLayout()
    val blockOpenGesture = rememberDialogOpenGestureBlocker()
    val panelBackdrop = remember { DialogPanelBackdrop() }
    LaunchedEffect(Unit) { delay(500); canInteract = true }
    BackHandler(enabled = canInteract, onBack = onDismissRequest)
    Dialog(
        onDismissRequest = onDismissRequest,
        properties = DialogProperties(
            dismissOnBackPress = canInteract,
            dismissOnClickOutside = canInteract,
            usePlatformDefaultWidth = false
        )
    ) {
        androidx.compose.runtime.CompositionLocalProvider(LocalDialogCanInteract provides canInteract) {
            if (isTelevisionDevice) {
                BoxWithConstraints(
                    modifier = Modifier.fillMaxWidth(),
                    contentAlignment = Alignment.Center
                ) {
                    val maxDialogBodyHeight = maxHeight * bodyHeightFraction
                    val dialogModifier = modifier
                        .fillMaxWidth(widthFraction)
                        .maxHeightFraction(PremiumDialogMaxHeightFraction)
                        .onPreviewKeyEvent(blockOpenGesture)
                    Surface(
                        modifier = dialogModifier,
                        shape = if (LocalBrowseVisuals.current) BrowseShapes.Hero else RoundedCornerShape(28.dp),
                        colors = SurfaceDefaults.colors(containerColor = dialogPalette.surfaceElevated)
                    ) {
                        Column(
                            modifier = Modifier
                                .dialogPanelGradient(dialogPalette, panelBackdrop)
                                .padding(28.dp),
                            verticalArrangement = Arrangement.spacedBy(18.dp)
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(
                                    text = title,
                                    style = MaterialTheme.typography.headlineMedium,
                                    color = dialogPalette.textPrimary
                                )
                                if (!subtitle.isNullOrBlank()) {
                                    Text(
                                        text = subtitle,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = dialogPalette.textSecondary
                                    )
                                }
                            }

                            PremiumDialogScrollableBody(
                                panelBackdrop = panelBackdrop,
                                maxHeight = maxDialogBodyHeight,
                                scrollHint = bodyScrollHint,
                                initialFocusRequester = initialBodyFocusRequester,
                                content = content,
                            )

                            Row(
                                modifier = Modifier.fillMaxWidth().dialogFooter(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp, androidx.compose.ui.Alignment.End),
                                content = footer
                            )
                        }
                    }
                }
            } else if (appLayout.isPhone) {
                PremiumDialogPhoneSheet(
                    title = title,
                    subtitle = subtitle,
                    landscape = appLayout == AppLayout.PhoneLandscape,
                    onDismissRequest = onDismissRequest,
                    modifier = modifier,
                    bodyScrollHint = bodyScrollHint,
                    initialBodyFocusRequester = initialBodyFocusRequester,
                    panelBackdrop = panelBackdrop,
                    blockOpenGesture = blockOpenGesture,
                    content = content,
                    footer = footer,
                )
            } else {
                BoxWithConstraints(
                    modifier = Modifier.fillMaxWidth(),
                    contentAlignment = Alignment.Center
                ) {
                    val resolvedWidthFraction = when {
                        maxWidth < 700.dp -> smallScreenWidthFraction
                        maxWidth < 1000.dp -> maxOf(widthFraction, 0.62f)
                        else -> widthFraction
                    }
                    val maxDialogBodyHeight = maxHeight * bodyHeightFraction
                    val dialogModifier = modifier
                        .fillMaxWidth(resolvedWidthFraction)
                        .maxHeightFraction(PremiumDialogMaxHeightFraction)
                        .onPreviewKeyEvent(blockOpenGesture)

                    Surface(
                        modifier = dialogModifier,
                        shape = if (LocalBrowseVisuals.current) BrowseShapes.Hero else RoundedCornerShape(28.dp),
                        colors = SurfaceDefaults.colors(containerColor = dialogPalette.surfaceElevated)
                    ) {
                        Column(
                            modifier = Modifier
                                .dialogPanelGradient(dialogPalette, panelBackdrop)
                                .padding(28.dp),
                            verticalArrangement = Arrangement.spacedBy(18.dp)
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(
                                    text = title,
                                    style = MaterialTheme.typography.headlineMedium,
                                    color = dialogPalette.textPrimary
                                )
                                if (!subtitle.isNullOrBlank()) {
                                    Text(
                                        text = subtitle,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = dialogPalette.textSecondary
                                    )
                                }
                            }

                            PremiumDialogScrollableBody(
                                panelBackdrop = panelBackdrop,
                                maxHeight = maxDialogBodyHeight,
                                scrollHint = bodyScrollHint,
                                initialFocusRequester = initialBodyFocusRequester,
                                content = content,
                            )

                            Row(
                                modifier = Modifier.fillMaxWidth().dialogFooter(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp, androidx.compose.ui.Alignment.End),
                                content = footer
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun Modifier.stepScrollOnDpad(
    scrollState: ScrollState,
    coroutineScope: CoroutineScope,
): Modifier = onPreviewKeyEvent { event ->
    if (event.nativeKeyEvent.action != AndroidKeyEvent.ACTION_DOWN) {
        return@onPreviewKeyEvent false
    }
    val delta = when (event.nativeKeyEvent.keyCode) {
        AndroidKeyEvent.KEYCODE_DPAD_UP -> -DpadScrollStepPx
        AndroidKeyEvent.KEYCODE_DPAD_DOWN -> DpadScrollStepPx
        else -> 0
    }
    if (delta == 0 || scrollState.maxValue == 0) {
        return@onPreviewKeyEvent false
    }
    val target = (scrollState.value + delta).coerceIn(0, scrollState.maxValue)
    if (target != scrollState.value) {
        coroutineScope.launch { scrollState.animateScrollTo(target) }
    }
    // Keep the event available to focus navigation so the focused control still advances.
    false
}

private const val DpadScrollStepPx = 240

@Composable
internal fun ColumnScope.PremiumDialogScrollableBody(
    panelBackdrop: DialogPanelBackdrop,
    maxHeight: androidx.compose.ui.unit.Dp,
    scrollHint: String?,
    initialFocusRequester: androidx.compose.ui.focus.FocusRequester?,
    content: @Composable ColumnScope.() -> Unit,
) {
    val scrollState = rememberScrollState()
    val coroutineScope = rememberCoroutineScope()
    val palette = dialogPalette
    var viewportTop by remember { mutableFloatStateOf(0f) }
    val canScrollUp by remember { derivedStateOf { scrollState.value > 0 } }
    val canScrollDown by remember { derivedStateOf { scrollState.value < scrollState.maxValue } }
    LaunchedEffect(initialFocusRequester) {
        initialFocusRequester?.requestFocusSafely(
            tag = "PremiumDialogScrollableBody",
            target = "Initial body focus"
        )
    }
    Box(
        modifier = Modifier
            .weight(1f, fill = false)
            .heightIn(max = maxHeight)
            .fillMaxWidth()
            .clipBleed(DialogBodyFocusBleed)
            .focusGroup()
            .then(
                // Bodies with a hint hold text that cannot take focus, so the D-pad has to scroll them. Elsewhere
                // the focused item scrolls itself into view; a fixed step would fight that and hide the focus.
                if (scrollHint != null) Modifier.stepScrollOnDpad(scrollState, coroutineScope) else Modifier
            )
    ) {
        // Scroll a focused control clear of the fade, so the fade never covers the control being acted on.
        ProvideClearOfFadeBringIntoView(ScrollFadeHeight) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .onGloballyPositioned { viewportTop = it.positionInRoot().y }
                    .fadeToBackdropVertically(scrollState, ScrollFadeHeight, backdropAt = { edgeY ->
                        panelBackdrop.colorAt(palette, viewportTop + edgeY)
                    })
                    .verticalScroll(scrollState)
            ) {
                Column(
                    modifier = Modifier.padding(DialogBodyFocusBleed),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    content = content
                )
            }
        }

        if (!scrollHint.isNullOrBlank() && (canScrollUp || canScrollDown)) {
            val arrow = when {
                canScrollUp && canScrollDown -> "↕"
                canScrollDown -> "↓"
                else -> "↑"
            }
            Text(
                text = "$arrow  $scrollHint",
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .background(dialogPalette.surface.copy(alpha = 0.94f), RoundedCornerShape(10.dp))
                    .padding(horizontal = 12.dp, vertical = 7.dp),
                style = MaterialTheme.typography.labelSmall,
                color = dialogPalette.textSecondary,
            )
        }
    }
}

// The full-width action rows sit on a larger tinted area than the footer buttons, so their rest tint is stronger.
private const val ActionButtonDestructiveAlpha = 0.22f
private const val FooterButtonDestructiveAlpha = 0.18f

internal data class PremiumDialogButtonColors(
    val container: Color,
    val content: Color,
    val focusedContainer: Color,
    val focusedContent: Color,
    val disabledContainer: Color,
    val disabledContent: Color
)

/**
 * Resolves the button colors for one dialog button from [palette], so the rules live in one place and can be
 * checked against every theme without a composition. [browseVisuals] selects the browse inks.
 */
internal fun premiumDialogButtonColors(
    palette: AppPalette,
    browseVisuals: Boolean,
    destructive: Boolean,
    emphasized: Boolean,
    destructiveRestAlpha: Float
): PremiumDialogButtonColors {
    val content = when {
        destructive -> palette.textPrimary
        // Picked from the fill, so it holds 4.5:1 on every brand (fixed black fell to 3.3:1 on light).
        emphasized -> contentOnColor(palette.brand)
        else -> palette.textPrimary
    }
    return PremiumDialogButtonColors(
        container = when {
            destructive -> palette.live.copy(alpha = destructiveRestAlpha)
            emphasized -> palette.brand
            else -> palette.controlContainer
        },
        content = content,
        // A focused primary stays filled brand; the ring carries the focus state.
        focusedContainer = when {
            destructive -> palette.live
            emphasized -> palette.brand
            else -> palette.surfaceAccent
        },
        focusedContent = when {
            emphasized -> content
            // The focus color on the solid live fill was 2.5:1 to 2.8:1 in app mode.
            destructive -> contentOnColor(palette.live)
            browseVisuals -> palette.textPrimary
            else -> palette.focus
        },
        // Disabled uses surfaceAccent, not the resting controlContainer, so the button stays visible instead of vanishing into the dialog.
        disabledContainer = palette.surfaceAccent,
        // The browse palette already lifts textTertiary toward textSecondary; the raw app palette's is too dim.
        disabledContent = if (browseVisuals) palette.textTertiary else palette.textSecondary
    )
}

@Composable
private fun PremiumDialogButtonColors.toButtonColors() = ButtonDefaults.colors(
    containerColor = container,
    contentColor = content,
    focusedContainerColor = focusedContainer,
    focusedContentColor = focusedContent,
    disabledContainerColor = disabledContainer,
    disabledContentColor = disabledContent
)

// Any standard-height button qualifies for phone label centring; see phoneCenteredButtonContent.
private val PhoneCenteredFrom = 44.dp

/** Phone layouts need 48dp touch targets. The television keeps the button's own height: the modifier is untouched there. */
@Composable
private fun Modifier.phoneMinTouchHeight(): Modifier =
    if (currentAppLayout().isPhone) this.heightIn(min = 48.dp) else this

@Composable
fun PremiumDialogActionButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    destructive: Boolean = false,
    emphasized: Boolean = false
) {
    val canInteract = LocalDialogCanInteract.current
    val buttonColors = premiumDialogButtonColors(
        palette = dialogPalette,
        browseVisuals = LocalBrowseVisuals.current,
        destructive = destructive,
        emphasized = emphasized,
        destructiveRestAlpha = ActionButtonDestructiveAlpha
    )

    Button(
        onClick = { if (canInteract) onClick() },
        enabled = enabled,
        modifier = modifier.fillMaxWidth().phoneMinTouchHeight().mouseClickable(enabled = enabled, onClick = { if (canInteract) onClick() }),
        shape = if (LocalBrowseVisuals.current) ButtonDefaults.shape(BrowseShapes.Control) else ButtonDefaults.shape(),
        colors = buttonColors.toButtonColors(),
        border = ButtonDefaults.border(
            focusedBorder = androidx.tv.material3.Border(
                border = BorderStroke(if (LocalBrowseVisuals.current) BrowseFocusSpec.SelectableRingWidth else FocusSpec.BorderWidth, dialogPalette.focus)
            )
        ),
        scale = ButtonDefaults.scale(focusedScale = if (LocalBrowseVisuals.current) BrowseFocusSpec.FocusedScale else FocusSpec.FocusedScale),
        // Phone only: keeps the label centred in the 48dp touch target. The television gets the lambda as is.
        content = phoneCenteredButtonContent(ButtonDefaults.ContentPadding, PhoneCenteredFrom) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge
            )
        }
    )
}

/**
 * A full-width secondary row that toggles [checked]. The box shows state by shape (brand fill with a check versus an
 * empty box), and focus is the same ring and tonal change as [PremiumDialogActionButton].
 */
@Composable
fun PremiumDialogCheckRow(
    label: String,
    checked: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier
) {
    val canInteract = LocalDialogCanInteract.current
    val palette = dialogPalette
    val buttonColors = premiumDialogButtonColors(
        palette = palette,
        browseVisuals = LocalBrowseVisuals.current,
        destructive = false,
        emphasized = false,
        destructiveRestAlpha = ActionButtonDestructiveAlpha
    )

    Button(
        onClick = { if (canInteract) onToggle() },
        modifier = modifier
            .fillMaxWidth()
            .phoneMinTouchHeight()
            .mouseClickable(onClick = { if (canInteract) onToggle() })
            .semantics {
                role = Role.Checkbox
                // The platform announces On and Off itself, so no new string is needed.
                toggleableState = if (checked) ToggleableState.On else ToggleableState.Off
            },
        shape = if (LocalBrowseVisuals.current) ButtonDefaults.shape(BrowseShapes.Control) else ButtonDefaults.shape(),
        colors = buttonColors.toButtonColors(),
        border = ButtonDefaults.border(
            focusedBorder = androidx.tv.material3.Border(
                border = BorderStroke(if (LocalBrowseVisuals.current) BrowseFocusSpec.SelectableRingWidth else FocusSpec.BorderWidth, palette.focus)
            )
        ),
        scale = ButtonDefaults.scale(focusedScale = if (LocalBrowseVisuals.current) BrowseFocusSpec.FocusedScale else FocusSpec.FocusedScale)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            val boxShape = RoundedCornerShape(6.dp)
            Box(
                modifier = Modifier
                    .size(24.dp)
                    .clip(boxShape)
                    // The outline holds 3:1 on the row fill in every theme; the brand fill alone fell to 2.8:1 on vintage.
                    .then(if (checked) Modifier.background(palette.brand) else Modifier)
                    .border(2.dp, palette.textSecondary, boxShape),
                contentAlignment = Alignment.Center
            ) {
                if (checked) {
                    Icon(
                        imageVector = Icons.Default.Check,
                        contentDescription = null,
                        tint = contentOnColor(palette.brand),
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
        }
    }
}

@Composable
fun PremiumDialogFooterButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    destructive: Boolean = false,
    emphasized: Boolean = false
) {
    val canInteract = LocalDialogCanInteract.current
    val buttonColors = premiumDialogButtonColors(
        palette = dialogPalette,
        browseVisuals = LocalBrowseVisuals.current,
        destructive = destructive,
        emphasized = emphasized,
        destructiveRestAlpha = FooterButtonDestructiveAlpha
    )

    Button(
        onClick = { if (canInteract) onClick() },
        enabled = enabled,
        modifier = modifier.phoneMinTouchHeight().mouseClickable(enabled = enabled, onClick = { if (canInteract) onClick() }),
        shape = if (LocalBrowseVisuals.current) ButtonDefaults.shape(BrowseShapes.Control) else ButtonDefaults.shape(),
        colors = buttonColors.toButtonColors(),
        border = ButtonDefaults.border(
            focusedBorder = androidx.tv.material3.Border(
                border = BorderStroke(if (LocalBrowseVisuals.current) BrowseFocusSpec.SelectableRingWidth else FocusSpec.BorderWidth, dialogPalette.focus)
            )
        ),
        scale = ButtonDefaults.scale(focusedScale = if (LocalBrowseVisuals.current) BrowseFocusSpec.FocusedScale else FocusSpec.FocusedScale),
        content = phoneCenteredButtonContent(ButtonDefaults.ContentPadding, PhoneCenteredFrom) {
            Text(text = label, style = MaterialTheme.typography.labelLarge)
        }
    )
}
