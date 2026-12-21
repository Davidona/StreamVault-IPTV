package com.streamvault.core.ui.components.shell

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Text
import com.streamvault.core.ui.design.LocalAppSpacing

/**
 * A short, non-interactive status shown at the end of the top bar, such as "Refreshing channels" while a catalog
 * refresh runs. [label] is already localized. Provided through [LocalTopBarStatus]; null means nothing to show.
 */
@Immutable
data class TopBarStatus(val label: String)

val LocalTopBarStatus = staticCompositionLocalOf<TopBarStatus?> { null }

/**
 * Spinner and label. It is status, not an action: not focusable, not clickable, announced politely when it appears
 * or changes. The caller supplies the container (glass on the television bar, a filled surface on a phone) through
 * [modifier], and an ink that meets 4.5:1 on it; the spinner uses the same ink.
 */
@Composable
internal fun TopBarStatusPill(
    status: TopBarStatus,
    contentColor: Color,
    textStyle: TextStyle,
    modifier: Modifier = Modifier
) {
    val spacing = LocalAppSpacing.current
    Row(
        modifier = modifier
            .padding(horizontal = spacing.sm, vertical = spacing.xs)
            .semantics(mergeDescendants = true) {
                contentDescription = status.label
                liveRegion = LiveRegionMode.Polite
            },
        horizontalArrangement = Arrangement.spacedBy(spacing.xs),
        verticalAlignment = Alignment.CenterVertically
    ) {
        CircularProgressIndicator(
            color = contentColor,
            strokeWidth = 2.dp,
            modifier = Modifier.size(StatusSpinnerSize)
        )
        Text(
            text = status.label,
            style = textStyle,
            color = contentColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

private val StatusSpinnerSize = 16.dp
