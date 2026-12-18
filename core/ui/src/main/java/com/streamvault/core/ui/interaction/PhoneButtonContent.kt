package com.streamvault.core.ui.interaction

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.heightIn
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.streamvault.core.ui.layout.currentAppLayout

/** Smallest height of a button under a finger. */
internal val PhoneButtonMinHeight = 48.dp

/**
 * The content of an app button, adjusted for a phone.
 *
 * TV Material places a button's label row at the top of the button when the button is taller than the row, so a
 * 48dp touch target showed its label a few dp too high. On a phone the label row itself is made as tall as the
 * button, which centres the label and makes every such button at least [PhoneButtonMinHeight] tall. The television
 * gets [content] back untouched, so nothing there moves.
 *
 * A caller that asks for a button shorter than the standard one ([minHeight] below 44dp) keeps its own size.
 */
@Composable
internal fun phoneCenteredButtonContent(
    contentPadding: PaddingValues,
    minHeight: Dp,
    content: @Composable RowScope.() -> Unit,
): @Composable RowScope.() -> Unit {
    if (!currentAppLayout().isPhone || minHeight < 44.dp) return content
    val target = if (minHeight > PhoneButtonMinHeight) minHeight else PhoneButtonMinHeight
    val rowHeight = (target - contentPadding.calculateTopPadding() - contentPadding.calculateBottomPadding())
        .coerceAtLeast(0.dp)
    return {
        Row(
            modifier = Modifier.heightIn(min = rowHeight),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
            content = content,
        )
    }
}
