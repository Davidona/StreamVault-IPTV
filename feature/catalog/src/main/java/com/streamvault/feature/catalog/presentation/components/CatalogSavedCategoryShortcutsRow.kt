package com.streamvault.feature.catalog.presentation.components

import com.streamvault.core.ui.design.shellHorizontalInset
import com.streamvault.core.ui.design.LocalAppSpacing
import androidx.compose.ui.unit.Dp
import com.streamvault.core.ui.design.BrowseShapes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import com.streamvault.core.ui.design.FocusSafeLazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.SurfaceDefaults
import androidx.tv.material3.Text
import com.streamvault.feature.catalog.R
import com.streamvault.core.ui.design.BrowseFocusSpec as FocusSpec
import com.streamvault.core.ui.design.browse.FocusBorder
import com.streamvault.core.ui.design.browse.OnSurface
import com.streamvault.core.ui.design.browse.OnSurfaceDim
import com.streamvault.core.ui.design.browse.Primary
import com.streamvault.core.ui.design.browse.SurfaceElevated
import com.streamvault.core.ui.interaction.mouseClickable

data class SavedCategoryShortcut(
    val name: String,
    val count: Int
)

@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun SavedCategoryShortcutsRow(
    title: String,
    subtitle: String,
    emptyHint: String,
    shortcuts: List<SavedCategoryShortcut>,
    managementHint: String? = null,
    primaryShortcutLabel: String? = null,
    isPrimaryShortcutSelected: Boolean = false,
    onPrimaryShortcutClick: (() -> Unit)? = null,
    selectedShortcutName: String? = null,
    onShortcutLongClick: ((String) -> Unit)? = null,
    onShortcutClick: (String) -> Unit,
    modifier: Modifier = Modifier,
    // Horizontal padding the shell puts around the screen; the row grows into it so cards slide off the screen edge.
    edgeGutter: Dp = LocalAppSpacing.current.shellHorizontalInset
) {
    val screenWidth = LocalConfiguration.current.screenWidthDp.dp
    val shortcutWidth = if (screenWidth < 700.dp) 156.dp else 192.dp

    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 6.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    color = OnSurface
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = OnSurfaceDim
                )
                if (!managementHint.isNullOrBlank()) {
                    Text(
                        text = managementHint,
                        style = MaterialTheme.typography.labelSmall,
                        color = Primary.copy(alpha = 0.85f)
                    )
                }
            }
        }

        if (shortcuts.isEmpty()) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp),
                shape = BrowseShapes.Control,
                colors = SurfaceDefaults.colors(containerColor = SurfaceElevated)
            ) {
                Text(
                    text = emptyHint,
                    style = MaterialTheme.typography.bodySmall,
                    color = OnSurfaceDim,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)
                )
            }
            return
        }

        FocusSafeLazyRow(
            modifier = Modifier.focusRestorer(),
            contentPadding = PaddingValues(horizontal = 20.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            edgeGutterStart = edgeGutter,
            edgeGutterEnd = edgeGutter
        ) {
            if (primaryShortcutLabel != null && onPrimaryShortcutClick != null) {
                item(key = "primary_shortcut") {
                    Surface(
                        onClick = onPrimaryShortcutClick,
                        modifier = Modifier.width(shortcutWidth).mouseClickable(onClick = onPrimaryShortcutClick),
                        shape = ClickableSurfaceDefaults.shape(BrowseShapes.Control),
                        colors = ClickableSurfaceDefaults.colors(
                            containerColor = if (isPrimaryShortcutSelected) {
                                Primary.copy(alpha = 0.18f)
                            } else {
                                SurfaceElevated
                            },
                            focusedContainerColor = Primary.copy(alpha = 0.22f),
                            contentColor = if (isPrimaryShortcutSelected) Primary else OnSurface,
                            focusedContentColor = OnSurface
                        ),
                        border = ClickableSurfaceDefaults.border(
                            focusedBorder = Border(
                                border = BorderStroke(FocusSpec.BorderWidth, FocusBorder),
                                shape = BrowseShapes.Control
                            )
                        ),
                        scale = ClickableSurfaceDefaults.scale(focusedScale = FocusSpec.FocusedScale)
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(
                                text = primaryShortcutLabel,
                                style = MaterialTheme.typography.titleSmall,
                                color = if (isPrimaryShortcutSelected) Primary else OnSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = stringResource(R.string.library_saved_primary_hint),
                                style = MaterialTheme.typography.bodySmall,
                                color = OnSurfaceDim,
                                maxLines = 1
                            )
                        }
                    }
                }
            }
            items(items = shortcuts, key = { it.name }) { shortcut ->
                val isSelected = shortcut.name == selectedShortcutName
                Surface(
                    onClick = { onShortcutClick(shortcut.name) },
                    onLongClick = onShortcutLongClick?.let { handler ->
                        { handler(shortcut.name) }
                    },
                    modifier = Modifier.width(shortcutWidth).mouseClickable(
                        onClick = { onShortcutClick(shortcut.name) },
                        onLongClick = onShortcutLongClick?.let { handler -> { handler(shortcut.name) } }
                    ),
                    shape = ClickableSurfaceDefaults.shape(BrowseShapes.Control),
                    colors = ClickableSurfaceDefaults.colors(
                        containerColor = if (isSelected) Primary.copy(alpha = 0.18f) else SurfaceElevated,
                        focusedContainerColor = Primary.copy(alpha = 0.22f),
                        contentColor = if (isSelected) Primary else OnSurface,
                        focusedContentColor = OnSurface
                    ),
                    border = ClickableSurfaceDefaults.border(
                        focusedBorder = Border(
                            border = BorderStroke(FocusSpec.BorderWidth, FocusBorder),
                            shape = BrowseShapes.Control
                        )
                    ),
                    scale = ClickableSurfaceDefaults.scale(focusedScale = FocusSpec.FocusedScale)
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = shortcut.name,
                            style = MaterialTheme.typography.titleSmall,
                            color = if (isSelected) Primary else OnSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = savedItemsCountText(shortcut.count),
                            style = MaterialTheme.typography.bodySmall,
                            color = OnSurfaceDim,
                            maxLines = 1
                        )
                    }
                }
            }
        }
    }
}

/** Singular and plural forms differ in ru, ar and others, so a count never goes through a plain `%d items` string. */
@Composable
internal fun savedItemsCountText(count: Int): String =
    pluralStringResource(R.plurals.vod_chip_items_count, count, count)
