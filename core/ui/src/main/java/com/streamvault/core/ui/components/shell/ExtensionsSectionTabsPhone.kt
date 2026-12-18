package com.streamvault.core.ui.components.shell

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.streamvault.core.ui.design.BrowseColors
import com.streamvault.core.ui.design.BrowseShapes
import com.streamvault.core.ui.design.LocalAppSpacing
import com.streamvault.core.ui.interaction.TvClickableSurface

private val PhoneTabTouchTarget = 48.dp
private val PhoneTabCheckSize = 18.dp

/**
 * The Plugins / Stremio-compatible add-ons switch on a phone: two equal tabs across the width, 48dp tall. The current
 * one is marked by its fill and a check (never by colour alone), and nothing has a stroke at rest. A finger has no
 * focus to land, so this row requests none.
 */
@Composable
internal fun ExtensionsSectionTabsPhone(
    selectedIndex: Int,
    pluginsLabel: String,
    stremioAddonsLabel: String,
    onTabSelected: (Int) -> Unit,
) {
    val spacing = LocalAppSpacing.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(spacing.xs)
    ) {
        listOf(pluginsLabel, stremioAddonsLabel).forEachIndexed { index, label ->
            val active = selectedIndex == index
            val container = if (active) BrowseColors.SelectedContainer else BrowseColors.SurfaceElevated
            val ink = if (active) BrowseColors.OnSelectedContainer else BrowseColors.TextPrimary
            TvClickableSurface(
                onClick = { if (!active) onTabSelected(index) },
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = PhoneTabTouchTarget)
                    .semantics {
                        selected = active
                        role = Role.Tab
                    },
                shape = ClickableSurfaceDefaults.shape(BrowseShapes.Control),
                colors = ClickableSurfaceDefaults.colors(
                    containerColor = container,
                    contentColor = ink,
                    focusedContainerColor = container,
                    focusedContentColor = ink,
                ),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = PhoneTabTouchTarget)
                        .padding(horizontal = spacing.sm),
                    horizontalArrangement = Arrangement.spacedBy(spacing.xxs, Alignment.CenterHorizontally),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (active) {
                        Icon(
                            imageVector = Icons.Filled.Check,
                            contentDescription = null,
                            modifier = Modifier.size(PhoneTabCheckSize),
                            tint = ink
                        )
                    }
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelLarge,
                        color = ink,
                        textAlign = TextAlign.Center,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                }
            }
        }
    }
}
