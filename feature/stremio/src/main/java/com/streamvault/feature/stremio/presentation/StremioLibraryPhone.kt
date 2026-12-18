package com.streamvault.feature.stremio.presentation

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.NotificationsOff
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.streamvault.core.ui.components.shell.LocalPhoneContentGutter
import com.streamvault.core.ui.design.BrowseColors
import com.streamvault.core.ui.design.BrowseShapes
import com.streamvault.core.ui.design.FocusSafeLazyColumn
import com.streamvault.core.ui.design.FocusSafeLazyRow
import com.streamvault.core.ui.design.LocalAppSpacing
import com.streamvault.core.ui.interaction.TvClickableSurface
import com.streamvault.domain.model.stremio.StremioMediaType
import com.streamvault.domain.model.stremio.StremioMetaPreview
import com.streamvault.feature.stremio.R

/**
 * Library on a phone: back bar, optional notification-permission button, sort chips and full-width rows. Series rows
 * carry a 48dp notification toggle (bell or crossed bell) beside the row.
 */
@Composable
internal fun StremioLibraryPhone(
    rows: List<StremioLibraryRow>,
    loading: Boolean,
    isEmpty: Boolean,
    sort: Int,
    onSortChange: (Int) -> Unit,
    notificationsGranted: Boolean,
    onRequestNotifications: () -> Unit,
    onBack: () -> Unit,
    onOpenItem: (Long, StremioMetaPreview) -> Unit,
    onToggleNotifications: (StremioLibraryRow) -> Unit,
    modifier: Modifier = Modifier,
) {
    val spacing = LocalAppSpacing.current
    val shellGutter = LocalPhoneContentGutter.current
    val sorts = listOf(R.string.stremio_last_watched, R.string.stremio_sort_title, R.string.stremio_status_watched, R.string.stremio_status_unwatched)
    Column(modifier.fillMaxSize().padding(horizontal = stremioPhoneInnerGutter()), verticalArrangement = Arrangement.spacedBy(spacing.xs)) {
        StremioPhoneBackBar(
            backDescription = stringResource(R.string.stremio_browse),
            onBack = onBack,
            title = stringResource(R.string.stremio_library),
        )
        if (!notificationsGranted) {
            StremioPhoneSecondaryButton(
                label = stringResource(R.string.stremio_notifications),
                onClick = onRequestNotifications,
                leadingIcon = Icons.Filled.Notifications,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        FocusSafeLazyRow(
            horizontalArrangement = Arrangement.spacedBy(spacing.xs),
            verticalAlignment = Alignment.CenterVertically,
            edgeGutterStart = shellGutter,
            edgeGutterEnd = shellGutter,
            fadeWidth = 0.dp,
        ) {
            items(sorts.withIndex().toList()) { (index, label) ->
                StremioPhoneChip(
                    label = stringResource(label),
                    selected = index == sort,
                    onClick = { onSortChange(index) },
                )
            }
        }
        when {
            loading && rows.isEmpty() -> StremioPhoneCenteredState(Modifier.weight(1f)) {
                CircularProgressIndicator(color = BrowseColors.Brand)
            }
            isEmpty -> StremioPhoneCenteredState(Modifier.weight(1f)) {
                StremioPhoneStateText(stringResource(R.string.stremio_empty_catalog))
            }
            else -> FocusSafeLazyColumn(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(spacing.xs),
            ) {
                items(rows, key = { "${it.addonId}:${it.preview.type.typeName}:${it.preview.id}" }) { row ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(spacing.xs),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TvClickableSurface(
                            onClick = { onOpenItem(row.addonId, row.preview) },
                            modifier = Modifier.weight(1f).heightIn(min = StremioPhoneRowMinHeight),
                            shape = ClickableSurfaceDefaults.shape(BrowseShapes.Control),
                            colors = ClickableSurfaceDefaults.colors(
                                containerColor = BrowseColors.SurfaceElevated,
                                contentColor = BrowseColors.TextPrimary,
                                focusedContainerColor = BrowseColors.SurfaceElevated,
                                focusedContentColor = BrowseColors.TextPrimary,
                            ),
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = StremioPhoneRowMinHeight)
                                    .padding(horizontal = spacing.md, vertical = spacing.xs),
                                verticalArrangement = Arrangement.Center,
                            ) {
                                Text(
                                    row.preview.name,
                                    style = MaterialTheme.typography.titleSmall,
                                    color = BrowseColors.TextPrimary,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (row.watched) {
                                    Row(
                                        horizontalArrangement = Arrangement.spacedBy(spacing.xxs),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Icon(Icons.Filled.Check, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Text(
                                            stringResource(R.string.stremio_status_watched),
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = BrowseColors.TextSecondary,
                                            maxLines = 1,
                                        )
                                    }
                                }
                            }
                        }
                        if (row.preview.type == StremioMediaType.SERIES) {
                            StremioPhoneIconButton(
                                icon = if (row.notifications) Icons.Filled.Notifications else Icons.Filled.NotificationsOff,
                                contentDescription = stringResource(R.string.stremio_notifications),
                                onClick = { onToggleNotifications(row) },
                            )
                        }
                    }
                }
            }
        }
    }
}
