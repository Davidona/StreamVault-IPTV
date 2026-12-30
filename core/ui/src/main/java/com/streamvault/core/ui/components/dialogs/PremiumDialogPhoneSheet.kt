package com.streamvault.core.ui.components.dialogs

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.SurfaceDefaults
import androidx.tv.material3.Text
import com.streamvault.core.ui.design.AppPalette
import com.streamvault.core.ui.design.LocalAppSpacing
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** Corner of a phone sheet: the top corners of a bottom sheet, the start corners of a side sheet. */
internal val PhoneSheetCorner = 20.dp

private val PhoneSideSheetMaxWidth = 400.dp

/** A bottom sheet on a tablet stays this wide and sits in the middle, as Material's own sheets do. */
internal val PhoneBottomSheetMaxWidth = 640.dp
private const val PhoneSideSheetWidthFraction = 0.55f
private const val PhoneSheetMaxHeightFraction = 0.9f
private val SheetHandleWidth = 32.dp
private val SheetHandleHeight = 4.dp
private const val SheetDismissDragFraction = 0.25f
private val SheetDismissFlingVelocity = 1200.dp

/** A landscape phone shows the sheet at the end edge: 55% of the screen, never wider than 400dp. */
internal fun phoneSideSheetWidth(screenWidth: Dp): Dp =
    minOf(PhoneSideSheetMaxWidth, screenWidth * PhoneSideSheetWidthFraction)

/** A bottom sheet leaves at least a tenth of the screen showing what is behind it. */
internal fun phoneBottomSheetMaxHeight(screenHeight: Dp): Dp = screenHeight * PhoneSheetMaxHeightFraction

/** Ink of the drag handle. textTertiary is too faint against the tinted sheet top in several themes. */
internal fun phoneSheetHandleInk(palette: AppPalette): Color = palette.textSecondary

/** The colours a phone sheet's header sits on: the brand-tinted top of the panel gradient and the plain surface. */
internal fun phoneSheetHeaderBackdrops(palette: AppPalette): List<Color> =
    listOf(palette.brandMuted.copy(alpha = 0.18f).compositeOver(palette.surfaceElevated), palette.surfaceElevated)

/** A drag on the sheet header dismisses it after a quarter of the sheet's height, or on a downward fling. */
internal fun shouldDismissSheet(dragPx: Float, sheetHeightPx: Float, velocityPx: Float, flingThresholdPx: Float): Boolean =
    dragPx > 0f && (velocityPx >= flingThresholdPx || (sheetHeightPx > 0f && dragPx >= sheetHeightPx * SheetDismissDragFraction))

/**
 * The phone presentation of [PremiumDialog]: a bottom sheet in portrait and an end side sheet in landscape, so a
 * picker or a form never has to fit a centred box sized for a television. The body, the footer and the buttons are
 * the ones the television dialog uses.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PremiumDialogPhoneSheet(
    title: String,
    subtitle: String?,
    landscape: Boolean,
    onDismissRequest: () -> Unit,
    modifier: Modifier,
    bodyScrollHint: String?,
    initialBodyFocusRequester: FocusRequester?,
    panelBackdrop: DialogPanelBackdrop,
    blockOpenGesture: (KeyEvent) -> Boolean,
    content: @Composable ColumnScope.() -> Unit,
    footer: @Composable RowScope.() -> Unit,
) {
    val spacing = LocalAppSpacing.current
    val palette = dialogPalette
    val scope = rememberCoroutineScope()
    val dragOffset = remember { Animatable(0f) }
    var sheetHeightPx by remember { mutableFloatStateOf(0f) }
    val flingThresholdPx = with(LocalDensity.current) { SheetDismissFlingVelocity.toPx() }
    val dragToDismiss = if (landscape) {
        Modifier
    } else {
        Modifier.draggable(
            orientation = Orientation.Vertical,
            state = rememberDraggableState { delta ->
                scope.launch { dragOffset.snapTo((dragOffset.value + delta).coerceAtLeast(0f)) }
            },
            onDragStopped = { velocity ->
                if (shouldDismissSheet(dragOffset.value, sheetHeightPx, velocity, flingThresholdPx)) {
                    onDismissRequest()
                } else {
                    dragOffset.animateTo(0f)
                }
            },
        )
    }
    BoxWithConstraints(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = if (landscape) Alignment.CenterEnd else Alignment.BottomCenter,
    ) {
        val sheetSize = if (landscape) {
            Modifier.width(phoneSideSheetWidth(maxWidth)).fillMaxHeight()
        } else {
            Modifier.widthIn(max = PhoneBottomSheetMaxWidth).fillMaxWidth().heightIn(max = phoneBottomSheetMaxHeight(maxHeight))
        }
        val shape = if (landscape) {
            RoundedCornerShape(topStart = PhoneSheetCorner, bottomStart = PhoneSheetCorner)
        } else {
            RoundedCornerShape(topStart = PhoneSheetCorner, topEnd = PhoneSheetCorner)
        }
        Surface(
            modifier = modifier
                .then(sheetSize)
                .offset { IntOffset(0, dragOffset.value.roundToInt()) }
                .onSizeChanged { sheetHeightPx = it.height.toFloat() }
                .onPreviewKeyEvent(blockOpenGesture)
                .dialogPanel(),
            shape = shape,
            colors = SurfaceDefaults.colors(containerColor = palette.surfaceElevated),
        ) {
            Column(
                modifier = Modifier
                    .dialogPanelGradient(palette, panelBackdrop)
                    .windowInsetsPadding(
                        WindowInsets.safeDrawing.only(
                            if (landscape) WindowInsetsSides.End + WindowInsetsSides.Vertical else WindowInsetsSides.Bottom
                        )
                    )
                    .padding(horizontal = spacing.md)
                    .padding(bottom = spacing.md),
                verticalArrangement = Arrangement.spacedBy(spacing.sm),
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth().then(dragToDismiss).padding(top = spacing.sm),
                    verticalArrangement = Arrangement.spacedBy(spacing.xs),
                ) {
                    if (!landscape) {
                        // The handle shows the sheet can be dragged down; Back and a tap outside close it too.
                        Box(
                            modifier = Modifier
                                .align(Alignment.CenterHorizontally)
                                .size(SheetHandleWidth, SheetHandleHeight)
                                .background(phoneSheetHandleInk(palette), CircleShape)
                        )
                    }
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleLarge,
                        color = palette.textPrimary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.semantics { heading() },
                    )
                    if (!subtitle.isNullOrBlank()) {
                        Text(
                            text = subtitle,
                            style = MaterialTheme.typography.bodyMedium,
                            color = palette.textSecondary,
                        )
                    }
                }

                PremiumDialogScrollableBody(
                    panelBackdrop = panelBackdrop,
                    maxHeight = Dp.Infinity,
                    // The hint tells a remote which keys scroll. A finger scrolls the body directly, so the text is
                    // dropped; a blank hint still keeps arrow-key scrolling for a hardware keyboard.
                    scrollHint = bodyScrollHint?.let { "" },
                    initialFocusRequester = initialBodyFocusRequester,
                    content = content,
                )

                // Wraps when the labels of a long translation do not fit on one line of a 360dp screen.
                FlowRow(
                    modifier = Modifier.fillMaxWidth().dialogFooter(),
                    horizontalArrangement = Arrangement.spacedBy(spacing.xs, Alignment.End),
                    verticalArrangement = Arrangement.spacedBy(spacing.xs),
                ) { footer() }
            }
        }
    }
}
