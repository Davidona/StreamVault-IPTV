package com.streamvault.feature.stremio.presentation

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.streamvault.core.ui.components.shell.LocalPhoneContentGutter
import com.streamvault.core.ui.design.BrowseColors
import com.streamvault.core.ui.design.BrowseShapes
import com.streamvault.core.ui.design.FocusSafeLazyColumn
import com.streamvault.core.ui.design.FocusSafeLazyRow
import com.streamvault.core.ui.design.LocalAppSpacing
import com.streamvault.core.ui.interaction.TvClickableSurface
import com.streamvault.domain.model.stremio.StremioMetaDetail
import com.streamvault.domain.model.stremio.StremioMetaPreview
import com.streamvault.domain.model.stremio.toPreview
import com.streamvault.feature.stremio.R
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * The programme guide on a phone: one column. Chips pick the day and the catalog; each channel is a full-width row
 * followed by its programmes as rows of their own, so there is no side column and no horizontal time grid.
 */
@Composable
internal fun StremioGuidePhone(
    state: StremioGuideState,
    viewModel: StremioGuideViewModel,
    timeFormat: DateTimeFormatter,
    zone: ZoneId,
    onBack: () -> Unit,
    onSelectCatalog: (StremioGuideCatalog) -> Unit,
    onOpenItem: (Long, StremioMetaPreview) -> Unit,
    modifier: Modifier = Modifier,
) {
    val spacing = LocalAppSpacing.current
    val shellGutter = LocalPhoneContentGutter.current
    val addonId = state.catalogs.firstOrNull { it.key == state.selectedKey }?.addonId
    Column(modifier.fillMaxSize().padding(horizontal = stremioPhoneInnerGutter()), verticalArrangement = Arrangement.spacedBy(spacing.xs)) {
        StremioPhoneBackBar(
            backDescription = stringResource(R.string.stremio_browse),
            onBack = onBack,
            title = stringResource(R.string.stremio_guide),
        ) {
            StremioPhoneIconButton(
                icon = Icons.Filled.Refresh,
                contentDescription = stringResource(R.string.stremio_refresh),
                onClick = viewModel::load,
            )
        }
        FocusSafeLazyRow(
            horizontalArrangement = Arrangement.spacedBy(spacing.xs),
            verticalAlignment = Alignment.CenterVertically,
            edgeGutterStart = shellGutter,
            edgeGutterEnd = shellGutter,
            fadeWidth = 0.dp,
        ) {
            item(key = "previous-day") {
                StremioPhoneChip(
                    label = state.date.minusDays(1).toString(),
                    selected = false,
                    onClick = { viewModel.setDate(state.date.minusDays(1)) },
                )
            }
            item(key = "current-day") {
                StremioPhoneChip(label = state.date.toString(), selected = true, onClick = {})
            }
            item(key = "next-day") {
                StremioPhoneChip(
                    label = state.date.plusDays(1).toString(),
                    selected = false,
                    onClick = { viewModel.setDate(state.date.plusDays(1)) },
                )
            }
            item(key = "today") {
                StremioPhoneChip(
                    label = stringResource(R.string.stremio_today),
                    selected = false,
                    onClick = { viewModel.setDate(LocalDate.now()) },
                )
            }
        }
        FocusSafeLazyRow(
            horizontalArrangement = Arrangement.spacedBy(spacing.xs),
            verticalAlignment = Alignment.CenterVertically,
            edgeGutterStart = shellGutter,
            edgeGutterEnd = shellGutter,
            fadeWidth = 0.dp,
        ) {
            items(state.catalogs, key = { it.key }) { catalog ->
                StremioPhoneChip(
                    label = listOfNotNull(catalog.catalog.name ?: catalog.catalog.id, catalog.addonName).joinToString(" · "),
                    selected = catalog.key == state.selectedKey,
                    locked = catalog.locked,
                    onClick = { onSelectCatalog(catalog) },
                )
            }
        }
        if (state.failed) StremioPhoneMessage(stringResource(R.string.stremio_error_catalog_load), error = true)
        when {
            state.loading && state.channels.isEmpty() -> StremioPhoneCenteredState(Modifier.weight(1f)) {
                CircularProgressIndicator(color = BrowseColors.Brand)
            }
            state.failed && state.channels.isEmpty() -> StremioPhoneCenteredState(Modifier.weight(1f)) {
                StremioPhoneSecondaryButton(label = stringResource(R.string.stremio_retry), onClick = viewModel::load)
            }
            state.channels.isEmpty() -> StremioPhoneCenteredState(Modifier.weight(1f)) {
                StremioPhoneStateText(stringResource(R.string.stremio_empty_catalog))
            }
            else -> FocusSafeLazyColumn(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(spacing.xs),
            ) {
                state.channels.forEach { channel ->
                    item(key = "channel:${channel.type.typeName}:${channel.id}") {
                        ChannelHeader(channel) { addonId?.let { onOpenItem(it, channel.toPreview()) } }
                    }
                    items(channel.videos, key = { "programme:${channel.id}:${it.id}:${it.startTime}" }) { programme ->
                        val start = runCatching { Instant.parse(programme.startTime).atZone(zone) }.getOrNull()
                        val end = runCatching { Instant.parse(programme.endTime).atZone(zone) }.getOrNull()
                        TvClickableSurface(
                            onClick = { addonId?.let { onOpenItem(it, channel.toPreview()) } },
                            modifier = Modifier.fillMaxWidth().heightIn(min = StremioPhoneRowMinHeight),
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
                                if (start != null && end != null) {
                                    Text(
                                        "${timeFormat.format(start)} – ${timeFormat.format(end)}",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = BrowseColors.TextSecondary,
                                        maxLines = 1,
                                    )
                                }
                                Text(
                                    programme.title ?: programme.id,
                                    style = MaterialTheme.typography.titleSmall,
                                    color = BrowseColors.TextPrimary,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                programme.overview?.let {
                                    Text(
                                        it,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = BrowseColors.TextTertiary,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ChannelHeader(channel: StremioMetaDetail, onClick: () -> Unit) {
    val spacing = LocalAppSpacing.current
    TvClickableSurface(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth().heightIn(min = StremioPhoneRowMinHeight),
        shape = ClickableSurfaceDefaults.shape(BrowseShapes.Control),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = BrowseColors.SelectedContainer,
            contentColor = BrowseColors.OnSelectedContainer,
            focusedContainerColor = BrowseColors.SelectedContainer,
            focusedContentColor = BrowseColors.OnSelectedContainer,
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
                channel.name,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
