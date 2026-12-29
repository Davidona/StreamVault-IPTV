package com.streamvault.core.ui.interaction

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.IntrinsicMeasurable
import androidx.compose.ui.layout.IntrinsicMeasureScope
import androidx.compose.ui.layout.LayoutModifier
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Button
import androidx.tv.material3.ButtonBorder
import androidx.tv.material3.ButtonColors
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.ButtonGlow
import androidx.tv.material3.ButtonScale
import androidx.tv.material3.ButtonShape
import com.streamvault.core.ui.layout.currentAppLayout

/** Smallest height of a button under a finger. */
private val PhoneButtonMinHeight = 48.dp

/** Height every [TvButton] has at least: a touch target on a phone or upright tablet, the caller's own size elsewhere. */
@Composable
internal fun touchButtonMinHeight(): Dp = if (currentAppLayout().isPhone) PhoneButtonMinHeight else 0.dp

/**
 * TV Material's [Button] with its content vertically centred at any height, on every device.
 *
 * The library lays its content row out at the top of the button when a caller makes the button taller than that row
 * (`heightIn(min = 48.dp)`, a fixed height, a stretched row): the minimum height reaches the button's surface but is
 * dropped before the row. Here the surface's minimum height is read where it is known and handed to the row, so no
 * caller has to repeat its height and a button follows its real size through rotation, resizing and font scale.
 *
 * Only the vertical position changes. The button's size, and a label's place across a full-width button, stay the
 * library's. [minHeight] makes the button itself at least that tall.
 */
@Composable
internal fun CenteredButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    scale: ButtonScale = ButtonDefaults.scale(),
    glow: ButtonGlow = ButtonDefaults.glow(),
    shape: ButtonShape = ButtonDefaults.shape(),
    colors: ButtonColors = ButtonDefaults.colors(),
    border: ButtonBorder = ButtonDefaults.border(),
    contentPadding: PaddingValues = ButtonDefaults.ContentPadding,
    interactionSource: MutableInteractionSource? = null,
    minHeight: Dp = 0.dp,
    content: @Composable RowScope.() -> Unit,
) {
    val buttonHeight = remember { ButtonHeight() }
    Button(
        onClick = onClick,
        // Last, so it sees the height left by every modifier of the caller.
        modifier = modifier.then(ReadButtonHeight(buttonHeight)),
        enabled = enabled,
        scale = scale,
        glow = glow,
        shape = shape,
        colors = colors,
        border = border,
        contentPadding = contentPadding,
        interactionSource = interactionSource,
    ) {
        Row(
            modifier = Modifier.then(FillButtonHeight(buttonHeight, contentPadding, minHeight)),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
            content = content,
        )
    }
}

/** Minimum height, in pixels, the button's surface was last measured with. Written and read during layout only. */
@Stable
private class ButtonHeight {
    var minPx by mutableIntStateOf(0)
}

/**
 * Intrinsic queries pass straight through: they carry no minimum height, and running the measure block for them would
 * overwrite the real one.
 */
private data class ReadButtonHeight(private val height: ButtonHeight) : LayoutModifier {
    override fun MeasureScope.measure(measurable: Measurable, constraints: Constraints): MeasureResult {
        height.minPx = constraints.minHeight
        val placeable = measurable.measure(constraints)
        return layout(placeable.width, placeable.height) { placeable.place(0, 0) }
    }

    override fun IntrinsicMeasureScope.minIntrinsicWidth(measurable: IntrinsicMeasurable, height: Int) =
        measurable.minIntrinsicWidth(height)

    override fun IntrinsicMeasureScope.maxIntrinsicWidth(measurable: IntrinsicMeasurable, height: Int) =
        measurable.maxIntrinsicWidth(height)

    override fun IntrinsicMeasureScope.minIntrinsicHeight(measurable: IntrinsicMeasurable, width: Int) =
        measurable.minIntrinsicHeight(width)

    override fun IntrinsicMeasureScope.maxIntrinsicHeight(measurable: IntrinsicMeasurable, width: Int) =
        measurable.maxIntrinsicHeight(width)
}

/**
 * Makes the content row as tall as the space inside the button's padding. Intrinsic heights count only the content and
 * [minHeight], so a button once stretched by its row can shrink again.
 */
private data class FillButtonHeight(
    private val height: ButtonHeight,
    private val contentPadding: PaddingValues,
    private val minHeight: Dp,
) : LayoutModifier {
    override fun MeasureScope.measure(measurable: Measurable, constraints: Constraints): MeasureResult {
        val rowHeight = maxOf(height.minPx - verticalPaddingPx(), ownMinHeightPx(), constraints.minHeight)
            .coerceAtMost(constraints.maxHeight)
        val placeable = measurable.measure(constraints.copy(minHeight = rowHeight))
        return layout(placeable.width, placeable.height) { placeable.place(0, 0) }
    }

    override fun IntrinsicMeasureScope.minIntrinsicWidth(measurable: IntrinsicMeasurable, height: Int) =
        measurable.minIntrinsicWidth(height)

    override fun IntrinsicMeasureScope.maxIntrinsicWidth(measurable: IntrinsicMeasurable, height: Int) =
        measurable.maxIntrinsicWidth(height)

    override fun IntrinsicMeasureScope.minIntrinsicHeight(measurable: IntrinsicMeasurable, width: Int) =
        maxOf(measurable.minIntrinsicHeight(width), ownMinHeightPx())

    override fun IntrinsicMeasureScope.maxIntrinsicHeight(measurable: IntrinsicMeasurable, width: Int) =
        maxOf(measurable.maxIntrinsicHeight(width), ownMinHeightPx())

    private fun IntrinsicMeasureScope.verticalPaddingPx() =
        contentPadding.calculateTopPadding().roundToPx() + contentPadding.calculateBottomPadding().roundToPx()

    private fun IntrinsicMeasureScope.ownMinHeightPx() = (minHeight.roundToPx() - verticalPaddingPx()).coerceAtLeast(0)
}
