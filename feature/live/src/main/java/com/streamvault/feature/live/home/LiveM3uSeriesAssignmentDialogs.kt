package com.streamvault.feature.live.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import com.streamvault.core.ui.components.dialogs.dialogPanel
import com.streamvault.core.ui.components.dialogs.maxHeightFraction
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.streamvault.core.ui.components.dialogs.dialogFooter
import com.streamvault.core.ui.components.dialogs.AppDialog as Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.SurfaceDefaults
import androidx.tv.material3.Text
import com.streamvault.core.ui.design.AppColors
import com.streamvault.core.ui.design.FocusSafeLazyColumn
import com.streamvault.core.ui.interaction.TvPrimaryButton
import com.streamvault.core.ui.interaction.TvSecondaryButton
import com.streamvault.core.ui.design.browse.OnSurface
import com.streamvault.core.ui.design.browse.SurfaceElevated
import com.streamvault.core.ui.design.scrollListToTopOnFocus
import com.streamvault.domain.repository.M3uCategoryItem
import com.streamvault.domain.repository.M3uSeriesAssignment
import com.streamvault.core.ui.components.TvOutlinedTextField
import com.streamvault.core.ui.components.tvOutlinedFieldColors

data class LiveM3uSeriesAssignmentLabels(
    val title: String,
    val seriesName: String,
    val seasonNumber: String,
    val episodeNumber: String,
    val classify: String,
    val cancel: String
)

data class LiveM3uCategorySeriesAssignmentLabels(
    val title: String,
    val subtitle: String,
    val seriesName: String,
    val seasonNumber: String,
    val episodeNumber: String,
    val episodeUnresolved: String,
    val classify: String,
    val cancel: String
)

@Composable
fun LiveM3uSeriesAssignmentDialog(
    initialTitle: String,
    labels: LiveM3uSeriesAssignmentLabels,
    onDismiss: () -> Unit,
    onConfirm: (M3uSeriesAssignment) -> Unit
) {
    var seriesName by remember { mutableStateOf(initialTitle.trim()) }
    var season by remember { mutableStateOf("1") }
    var episode by remember { mutableStateOf("1") }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier.fillMaxWidth(0.55f).dialogPanel(),
            colors = SurfaceDefaults.colors(containerColor = SurfaceElevated)
        ) {
            Column(
                modifier = Modifier.padding(28.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Text(
                    text = labels.title,
                    style = MaterialTheme.typography.headlineSmall,
                    color = OnSurface
                )
                Text(text = labels.seriesName, color = OnSurface)
                LiveM3uTextField(seriesName, { seriesName = it }, labels.seriesName)
                LiveM3uTextField(season, { season = it.filter(Char::isDigit) }, labels.seasonNumber)
                LiveM3uTextField(episode, { episode = it.filter(Char::isDigit) }, labels.episodeNumber)
                TvPrimaryButton(
                    onClick = {
                        if (seriesName.isNotBlank()) {
                            onConfirm(
                                M3uSeriesAssignment(
                                    seriesName = seriesName.trim(),
                                    seasonNumber = season.toIntOrNull()?.coerceAtLeast(1) ?: 1,
                                    episodeNumber = episode.toIntOrNull()?.coerceAtLeast(1) ?: 1
                                )
                            )
                        }
                    },
                    enabled = seriesName.isNotBlank(),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(labels.classify)
                }
                TvSecondaryButton(
                    onClick = onDismiss,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(labels.cancel)
                }
            }
        }
    }
}

@Composable
fun LiveM3uCategorySeriesAssignmentDialog(
    items: List<M3uCategoryItem>,
    labels: LiveM3uCategorySeriesAssignmentLabels,
    onDismiss: () -> Unit,
    onConfirm: (Map<Long, M3uSeriesAssignment>) -> Unit
) {
    var drafts by remember(items) {
        mutableStateOf(
            items.associate { item ->
                item.channelId to LiveM3uAssignmentDraft(
                    seriesName = item.suggestedAssignment.seriesName,
                    seasonNumber = item.suggestedAssignment.seasonNumber.toString(),
                    episodeNumber = (item.suggestedAssignment.episodeNumber ?: 0).toString()
                )
            }
        )
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth(0.84f)
                .maxHeightFraction(0.86f)
                .dialogPanel(),
            colors = SurfaceDefaults.colors(containerColor = SurfaceElevated)
        ) {
            Column(
                modifier = Modifier.padding(28.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = labels.title,
                    style = MaterialTheme.typography.headlineSmall,
                    color = OnSurface
                )
                Text(text = labels.subtitle, color = OnSurface.copy(alpha = 0.75f))
                val listState = rememberLazyListState()
                FocusSafeLazyColumn(
                    state = listState,
                    modifier = Modifier.weight(1f, fill = false),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    items(
                        items = items,
                        key = { it.channelId },
                        contentType = { "series_assignment" }
                    ) { item ->
                        val draft = drafts[item.channelId] ?: return@items
                        // The title above the first row's fields must come back into view when focus returns to them.
                        Column(
                            modifier = if (item.channelId == items.first().channelId) {
                                Modifier.scrollListToTopOnFocus(listState)
                            } else Modifier,
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(item.title, color = OnSurface)
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                LiveM3uAssignmentField(
                                    value = draft.seriesName,
                                    label = labels.seriesName,
                                    onValueChange = { value ->
                                        drafts = drafts + (item.channelId to draft.copy(seriesName = value))
                                    },
                                    modifier = Modifier.weight(1.8f)
                                )
                                LiveM3uAssignmentField(
                                    value = draft.seasonNumber,
                                    label = labels.seasonNumber,
                                    onValueChange = { value ->
                                        drafts = drafts + (item.channelId to draft.copy(seasonNumber = value.filter(Char::isDigit)))
                                    },
                                    modifier = Modifier.weight(0.7f)
                                )
                                LiveM3uAssignmentField(
                                    value = draft.episodeNumber,
                                    label = labels.episodeNumber,
                                    onValueChange = { value ->
                                        drafts = drafts + (item.channelId to draft.copy(episodeNumber = value.filter(Char::isDigit)))
                                    },
                                    modifier = Modifier.weight(0.7f)
                                )
                            }
                            if (draft.episodeNumber.toIntOrNull() == 0) {
                                Text(text = labels.episodeUnresolved, color = MaterialTheme.colorScheme.error)
                            }
                        }
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth().dialogFooter(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    TvPrimaryButton(
                        onClick = {
                            onConfirm(
                                items.associate { item ->
                                    val draft = drafts.getValue(item.channelId)
                                    item.channelId to M3uSeriesAssignment(
                                        seriesName = draft.seriesName.trim(),
                                        seasonNumber = draft.seasonNumber.toIntOrNull()?.coerceAtLeast(1) ?: 1,
                                        episodeNumber = draft.episodeNumber.toIntOrNull()?.coerceAtLeast(0) ?: 0,
                                        episodeTitle = item.title
                                    )
                                }
                            )
                        },
                        enabled = items.isNotEmpty() && drafts.values.all { it.seriesName.isNotBlank() },
                        modifier = Modifier.weight(1f)
                    ) { Text(labels.classify) }
                    TvSecondaryButton(
                        onClick = onDismiss,
                        modifier = Modifier.weight(1f)
                    ) { Text(labels.cancel) }
                }
            }
        }
    }
}

private data class LiveM3uAssignmentDraft(
    val seriesName: String,
    val seasonNumber: String,
    val episodeNumber: String
)

@Composable
private fun LiveM3uTextField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String
) {
    LiveM3uAssignmentField(value, label, onValueChange, Modifier.fillMaxWidth())
}

@Composable
private fun LiveM3uAssignmentField(
    value: String,
    label: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier
) {
    TvOutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label) },
        singleLine = true,
        modifier = modifier,
        colors = { containerFocused -> tvOutlinedFieldColors(containerFocused) }
    )
}
