package com.streamvault.core.ui.components.sheets

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.streamvault.core.ui.design.BrowseColors
import com.streamvault.core.ui.design.LocalAppSpacing
import androidx.compose.foundation.layout.PaddingValues
import com.streamvault.core.ui.design.FocusSafeLazyColumn

/** Top corner radius of the phone bottom sheet (phone plan section 3.3). A shape value, not spacing. */
private val SheetCorner = 20.dp

/** Minimum row height: above the 48dp touch target floor. */
private val ActionRowMinHeight = 56.dp
private val ActionIconSize = 24.dp

/**
 * One row of an [AppActionSheet].
 *
 * @property label Already localized by the caller.
 * @property destructive Groups the row after all non-destructive rows; see [actionSheetOrder].
 */
data class AppSheetAction(
    val label: String,
    val icon: ImageVector? = null,
    val supportingText: String? = null,
    val destructive: Boolean = false,
    val enabled: Boolean = true,
    val onClick: () -> Unit,
)

/**
 * Orders sheet rows: non-destructive actions first, destructive ones last, each group keeping its caller order.
 * Destructive rows are marked by position, not by colour (rule 10).
 */
internal fun actionSheetOrder(actions: List<AppSheetAction>): List<AppSheetAction> =
    actions.filterNot { it.destructive } + actions.filter { it.destructive }

/**
 * Phone replacement for a long-press menu: a modal bottom sheet listing [actions] under a [title].
 * Tapping an enabled row dismisses the sheet, then runs the action. The list scrolls so it fits a short landscape
 * screen. All text is supplied by the caller.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppActionSheet(
    title: String,
    actions: List<AppSheetAction>,
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
) {
    val spacing = LocalAppSpacing.current
    val palette = BrowseColors.current
    ModalBottomSheet(
        onDismissRequest = onDismissRequest,
        modifier = modifier,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        shape = RoundedCornerShape(topStart = SheetCorner, topEnd = SheetCorner),
        containerColor = BrowseColors.Surface,
        contentColor = BrowseColors.TextPrimary,
    ) {
        val ordered = actionSheetOrder(actions)
        FocusSafeLazyColumn(
            modifier = Modifier.fillMaxWidth(),
            contentPadding = PaddingValues(bottom = spacing.md),
        ) {
            item {
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = spacing.lg, vertical = spacing.xs),
                verticalArrangement = Arrangement.spacedBy(spacing.xxs),
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleLarge,
                    color = palette.textPrimary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (subtitle != null) {
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodyMedium,
                        color = palette.textSecondary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            }
            items(ordered.size) { index ->
                ActionRow(action = ordered[index], onDismissRequest = onDismissRequest)
            }
        }
    }
}

@Composable
private fun ActionRow(action: AppSheetAction, onDismissRequest: () -> Unit) {
    val spacing = LocalAppSpacing.current
    val palette = BrowseColors.current
    val labelInk = if (action.enabled) palette.textPrimary else palette.textTertiary
    val supportingInk = if (action.enabled) palette.textSecondary else palette.textTertiary
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = ActionRowMinHeight)
            .clickable(enabled = action.enabled, role = Role.Button) {
                onDismissRequest()
                action.onClick()
            }
            .then(if (action.enabled) Modifier else Modifier.semantics { disabled() })
            .padding(horizontal = spacing.lg, vertical = spacing.xs),
        horizontalArrangement = Arrangement.spacedBy(spacing.md),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (action.icon != null) {
            Icon(
                imageVector = action.icon,
                contentDescription = null,
                tint = labelInk,
                modifier = Modifier.size(ActionIconSize),
            )
        }
        Column(Modifier.weight(1f)) {
            Text(
                text = action.label,
                style = MaterialTheme.typography.bodyLarge,
                color = labelInk,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (action.supportingText != null) {
                Text(
                    text = action.supportingText,
                    style = MaterialTheme.typography.bodyMedium,
                    color = supportingInk,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
