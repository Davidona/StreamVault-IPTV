package com.streamvault.feature.playback.player.phone

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.streamvault.core.ui.components.sheets.AppActionSheet
import com.streamvault.core.ui.components.sheets.AppSheetAction
import com.streamvault.core.ui.design.BrowseColors
import com.streamvault.core.ui.design.BrowseShapes
import com.streamvault.core.ui.design.BrowseVisualStyle
import com.streamvault.core.ui.design.LocalAppSpacing
import com.streamvault.core.ui.design.selectableFocusBorder
import com.streamvault.core.ui.image.ChannelLogoBadge
import com.streamvault.core.ui.interaction.TvClickableSurface
import com.streamvault.domain.model.Channel
import com.streamvault.domain.model.Program
import com.streamvault.feature.playback.R
import com.streamvault.feature.playback.player.PlayerViewModel
import com.streamvault.feature.playback.player.selectCategoryFromOverlay
import com.streamvault.feature.playback.ui.localizedName
import java.text.DateFormat
import java.util.Date

private val InfoLogoSize = 44.dp
private val ProgressBarHeight = 4.dp
private val ContentMaxWidth = 640.dp
private val TabIconSize = 20.dp
private const val TabChannels = 0
private const val TabGuide = 1

/**
 * The page under the video of the upright live player: what is on, then the channel list and the guide as two tabs.
 * It stays on the page while the video plays, so a channel is one tap away and nothing here opens an overlay on top
 * of the picture.
 */
@Composable
internal fun PlayerPhoneLiveLowerArea(
    viewModel: PlayerViewModel,
    currentChannel: Channel?,
    internalChannelId: Long,
    displayChannelNumber: Int,
    onOpenArchive: () -> Unit,
    modifier: Modifier = Modifier,
) {
    BrowseVisualStyle {
        val spacing = LocalAppSpacing.current
        var tab by rememberSaveable { mutableIntStateOf(TabChannels) }
        var showCategoryPicker by remember { mutableStateOf(false) }
        Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            Column(
                modifier = Modifier
                    .widthIn(max = ContentMaxWidth)
                    .fillMaxWidth()
                    .fillMaxHeight()
                    .padding(horizontal = spacing.screenGutter),
                verticalArrangement = Arrangement.spacedBy(spacing.xs),
            ) {
                PhoneLiveInfoBlock(
                    viewModel = viewModel,
                    currentChannel = currentChannel,
                    displayChannelNumber = displayChannelNumber,
                )
                PhoneLiveTabs(
                    viewModel = viewModel,
                    selectedTab = tab,
                    onSelectTab = { tab = it },
                )
                when (tab) {
                    TabGuide -> PlayerPhoneGuidePane(
                        viewModel = viewModel,
                        currentChannel = currentChannel,
                        onOpenArchive = onOpenArchive,
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                    )
                    else -> PlayerPhoneChannelsPane(
                        viewModel = viewModel,
                        currentChannel = currentChannel,
                        internalChannelId = internalChannelId,
                        onOpenCategories = { showCategoryPicker = true },
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                    )
                }
            }
        }
        if (showCategoryPicker) {
            PhoneCategoryPicker(viewModel = viewModel, onDismiss = { showCategoryPicker = false })
        }
    }
}

/** Channel, what is on now with its progress, and what is next. Compact: about 110dp. */
@Composable
private fun PhoneLiveInfoBlock(
    viewModel: PlayerViewModel,
    currentChannel: Channel?,
    displayChannelNumber: Int,
) {
    val spacing = LocalAppSpacing.current
    val currentProgram by viewModel.currentProgram.collectAsStateWithLifecycle()
    val nextProgram by viewModel.nextProgram.collectAsStateWithLifecycle()
    val timeFormat = rememberPhoneTimeFormat()
    val now = rememberPhoneNowMillis()
    val program = currentProgram
    val next = nextProgram

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = spacing.sm),
        verticalArrangement = Arrangement.spacedBy(spacing.xs),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(spacing.sm),
        ) {
            ChannelLogoBadge(
                channelName = currentChannel?.name.orEmpty(),
                logoUrl = currentChannel?.logoUrl,
                modifier = Modifier.size(InfoLogoSize),
                shape = BrowseShapes.Artwork,
                backgroundColor = BrowseColors.SurfaceEmphasis,
                contentPadding = androidx.compose.foundation.layout.PaddingValues(spacing.xxs),
                textStyle = MaterialTheme.typography.titleMedium,
                textColor = BrowseColors.TextSecondary,
            )
            Column(modifier = Modifier.weight(1f)) {
                if (currentChannel != null) {
                    Text(
                        text = stringResource(
                            R.string.channel_number_name_format,
                            displayChannelNumber,
                            currentChannel.name,
                        ),
                        style = MaterialTheme.typography.titleMedium.copy(textDirection = TextDirection.Content),
                        color = BrowseColors.TextPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (program != null) {
                    Text(
                        text = program.title,
                        style = MaterialTheme.typography.bodyLarge.copy(textDirection = TextDirection.Content),
                        color = BrowseColors.TextPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = stringResource(
                            R.string.time_range_format,
                            timeFormat.format(Date(program.startTime)),
                            timeFormat.format(Date(program.endTime)),
                        ),
                        style = MaterialTheme.typography.labelMedium,
                        color = BrowseColors.TextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                } else {
                    Text(
                        text = stringResource(R.string.epg_no_info),
                        style = MaterialTheme.typography.bodyMedium,
                        color = BrowseColors.TextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        if (program != null && program.endTime > program.startTime) {
            LinearProgressIndicator(
                progress = { program.progressPercent(now) },
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = ProgressBarHeight, max = ProgressBarHeight)
                    .clip(BrowseShapes.Control),
                color = BrowseColors.Brand,
                trackColor = BrowseColors.SurfaceEmphasis,
            )
        }
        if (next != null) {
            PhoneNextLine(next = next, timeFormat = timeFormat)
        }
    }
}

@Composable
private fun PhoneNextLine(next: Program, timeFormat: DateFormat) {
    val spacing = LocalAppSpacing.current
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(spacing.xs),
    ) {
        Text(
            text = stringResource(R.string.epg_up_next),
            style = MaterialTheme.typography.labelMedium,
            color = BrowseColors.TextSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = timeFormat.format(Date(next.startTime)),
            style = MaterialTheme.typography.labelMedium,
            color = BrowseColors.TextSecondary,
            maxLines = 1,
        )
        Text(
            text = next.title,
            style = MaterialTheme.typography.bodyMedium.copy(textDirection = TextDirection.Content),
            color = BrowseColors.TextSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
    }
}

/** Two-segment selector, 48dp tall. The chosen segment has the selected container and a check in place of its icon. */
@Composable
private fun PhoneLiveTabs(
    viewModel: PlayerViewModel,
    selectedTab: Int,
    onSelectTab: (Int) -> Unit,
) {
    val channels by viewModel.currentChannelList.collectAsStateWithLifecycle()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(BrowseShapes.Control)
            .background(BrowseColors.ControlContainer),
    ) {
        PhoneTabSegment(
            label = stringResource(R.string.player_channel_list_title, channels.size),
            icon = Icons.AutoMirrored.Filled.List,
            selected = selectedTab == TabChannels,
            onClick = { onSelectTab(TabChannels) },
            modifier = Modifier.weight(1f),
        )
        PhoneTabSegment(
            label = stringResource(R.string.player_action_guide),
            icon = Icons.Default.Schedule,
            selected = selectedTab == TabGuide,
            onClick = { onSelectTab(TabGuide) },
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun PhoneTabSegment(
    label: String,
    icon: ImageVector,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val spacing = LocalAppSpacing.current
    val content = if (selected) BrowseColors.OnSelectedContainer else BrowseColors.TextPrimary
    TvClickableSurface(
        onClick = onClick,
        modifier = modifier
            .heightIn(min = PlayerPhoneTouchTarget)
            .semantics {
                role = Role.Tab
                this.selected = selected
            },
        shape = ClickableSurfaceDefaults.shape(BrowseShapes.Control),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = if (selected) BrowseColors.SelectedContainer else Color.Transparent,
            contentColor = content,
            focusedContainerColor = if (selected) BrowseColors.SelectedContainer else BrowseColors.SurfaceAccent,
            focusedContentColor = if (selected) BrowseColors.OnSelectedContainer else BrowseColors.TextPrimary,
            pressedContainerColor = if (selected) BrowseColors.SelectedContainer else BrowseColors.SurfaceAccent,
            pressedContentColor = if (selected) BrowseColors.OnSelectedContainer else BrowseColors.TextPrimary,
        ),
        border = selectableFocusBorder(BrowseShapes.Control),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = PlayerPhoneTouchTarget)
                .padding(horizontal = spacing.sm, vertical = spacing.xs),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(spacing.xs, Alignment.CenterHorizontally),
        ) {
            Icon(
                imageVector = if (selected) Icons.Default.Check else icon,
                contentDescription = null,
                modifier = Modifier.size(TabIconSize),
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
        }
    }
}

/**
 * Categories as a bottom sheet. Choosing one calls the same function as the television category list, so a locked
 * category still asks for the parental PIN and the lock is never bypassed.
 */
@Composable
private fun PhoneCategoryPicker(
    viewModel: PlayerViewModel,
    onDismiss: () -> Unit,
) {
    val categories by viewModel.availableCategories.collectAsStateWithLifecycle()
    val activeCategoryId by viewModel.activeCategoryId.collectAsStateWithLifecycle()
    val parentalControlLevel by viewModel.parentalControlLevel.collectAsStateWithLifecycle()
    val lockedLabel = stringResource(R.string.home_locked_short)
    val actions = categories.map { category ->
        val locked = parentalControlLevel in 1..2 && (category.isAdult || category.isUserProtected)
        val countLabel = stringResource(R.string.player_channel_list_title, category.count)
        AppSheetAction(
            label = category.localizedName(),
            // The icon says the state: a lock for a locked category, a check for the browsed one.
            icon = when {
                locked -> Icons.Default.Lock
                category.id == activeCategoryId -> Icons.Default.Check
                else -> Icons.Default.Folder
            },
            // Combined source: the provider leads, so same-named categories differ.
            supportingText = listOfNotNull(category.providerLabel, countLabel, lockedLabel.takeIf { locked })
                .joinToString(" · "),
            onClick = { viewModel.selectCategoryFromOverlay(category) },
        )
    }
    AppActionSheet(
        title = stringResource(R.string.label_categories),
        actions = actions,
        onDismissRequest = onDismiss,
    )
}
