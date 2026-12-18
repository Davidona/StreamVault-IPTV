@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.streamvault.feature.playback.player.phone

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.streamvault.core.ui.design.BrowseColors
import com.streamvault.core.ui.design.BrowseVisualStyle
import com.streamvault.core.ui.design.LocalAppSpacing
import com.streamvault.core.ui.interaction.TvIconButton
import com.streamvault.domain.model.Channel
import com.streamvault.feature.playback.R
import com.streamvault.feature.playback.player.PlayerViewModel
import com.streamvault.feature.playback.player.closeOverlays
import com.streamvault.feature.playback.player.onLiveOverlayInteraction
import com.streamvault.feature.playback.player.openCategoryListOverlay
import com.streamvault.feature.playback.player.openChannelListOverlay

/** Width of the side sheet; on a narrow window it takes at most half the width. */
private val SheetWidth = 360.dp

/**
 * The channel list, the category list and the guide as sheets at the end side of the phone on its side. They replace
 * the television overlays there. On the upright page the lists are always on the page, so nothing is drawn here and
 * a television overlay flag the view model raises is brought back down at once.
 *
 * Taps outside a sheet reach the gesture layer under it, which closes the sheet.
 */
@Composable
internal fun BoxScope.PlayerPhoneLiveSideSheets(
    viewModel: PlayerViewModel,
    showChannelListOverlay: Boolean,
    showCategoryListOverlay: Boolean,
    showEpgOverlay: Boolean,
    currentChannel: Channel?,
    internalChannelId: Long,
    displayChannelNumber: Int,
    onOpenArchive: () -> Unit,
) {
    val state = LocalPlayerPhoneState.current ?: return
    if (!state.interactive) return

    if (state.portraitPage) {
        // selectCategoryFromOverlay and openLastVisitedCategory end by raising the channel-list flag. closeOverlays
        // only lowers the flags: the browsed category's list stays in currentChannelList.
        val anyFlag = showChannelListOverlay || showCategoryListOverlay || showEpgOverlay
        LaunchedEffect(anyFlag) {
            if (anyFlag) viewModel.closeOverlays()
        }
        return
    }

    val layoutDirection = LocalLayoutDirection.current
    val rtl = layoutDirection == LayoutDirection.Rtl
    val sheetWidth = minOf(SheetWidth, (LocalConfiguration.current.screenWidthDp / 2).dp)
    val enter = slideInHorizontally(initialOffsetX = { if (rtl) -it else it })
    val exit = slideOutHorizontally(targetOffsetX = { if (rtl) -it else it })

    // The sheet keeps showing the list it was on while it slides out, instead of flipping to the channels.
    var inCategories by remember { mutableStateOf(false) }
    LaunchedEffect(showCategoryListOverlay, showChannelListOverlay) {
        if (showCategoryListOverlay) inCategories = true else if (showChannelListOverlay) inCategories = false
    }
    val categoriesNow = showCategoryListOverlay || (inCategories && !showChannelListOverlay)

    AnimatedVisibility(
        visible = showChannelListOverlay || showCategoryListOverlay,
        enter = enter,
        exit = exit,
        modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight().width(sheetWidth),
    ) {
        BackHandler(onBack = viewModel::closeOverlays)
        BrowseVisualStyle {
            if (categoriesNow) {
                PhoneSheetFrame(viewModel) {
                    PhoneSheetHeader(
                        title = stringResource(R.string.label_categories),
                        icon = Icons.AutoMirrored.Filled.ArrowBack,
                        iconLabel = stringResource(R.string.player_close),
                        // Back to the channels of the browsed category, as the television back arrow does.
                        onIconClick = { viewModel.openChannelListOverlay(preserveCategoryBrowse = true) },
                        iconFirst = true,
                    )
                    PlayerPhoneCategoryList(
                        viewModel = viewModel,
                        onInteraction = viewModel::onLiveOverlayInteraction,
                        modifier = Modifier.weight(1f).fillMaxWidth().sheetBodyPadding(),
                    )
                }
            } else {
                val channels by viewModel.currentChannelList.collectAsStateWithLifecycle()
                PhoneSheetFrame(viewModel) {
                    PhoneSheetHeader(
                        title = stringResource(R.string.player_channel_list_title, channels.size),
                        icon = Icons.Default.Close,
                        iconLabel = stringResource(R.string.player_close),
                        onIconClick = viewModel::closeOverlays,
                        iconFirst = false,
                    )
                    PlayerPhoneChannelsPane(
                        viewModel = viewModel,
                        currentChannel = currentChannel,
                        internalChannelId = internalChannelId,
                        onOpenCategories = viewModel::openCategoryListOverlay,
                        onChannelSelected = viewModel::closeOverlays,
                        onInteraction = viewModel::onLiveOverlayInteraction,
                        modifier = Modifier.weight(1f).fillMaxWidth().sheetBodyPadding(),
                    )
                }
            }
        }
    }

    AnimatedVisibility(
        visible = showEpgOverlay,
        enter = enter,
        exit = exit,
        modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight().width(sheetWidth),
    ) {
        BackHandler(onBack = viewModel::closeOverlays)
        BrowseVisualStyle {
            PhoneSheetFrame(viewModel) {
                PhoneSheetHeader(
                    title = stringResource(R.string.epg_title),
                    icon = Icons.Default.Close,
                    iconLabel = stringResource(R.string.player_close),
                    onIconClick = viewModel::closeOverlays,
                    iconFirst = false,
                )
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
                        modifier = Modifier.fillMaxWidth().sheetBodyPadding(),
                    )
                }
                PlayerPhoneGuidePane(
                    viewModel = viewModel,
                    currentChannel = currentChannel,
                    // The television overlay opens the archive and closes itself.
                    onOpenArchive = {
                        onOpenArchive()
                        viewModel.closeOverlays()
                    },
                    onInteraction = viewModel::onLiveOverlayInteraction,
                    modifier = Modifier.weight(1f).fillMaxWidth().sheetBodyPadding(),
                )
            }
        }
    }
}

/** Gutter beside a sheet's body, from the shared spacing. */
@Composable
private fun Modifier.sheetBodyPadding(): Modifier = padding(horizontal = LocalAppSpacing.current.sm)

/**
 * Opaque end-side panel: surface colour behind the system bars, content kept clear of the cutout and bars on the outer
 * edge, every touch restarting the overlay auto-hide, and taps on empty parts kept from reaching the gesture layer.
 */
@Composable
private fun PhoneSheetFrame(
    viewModel: PlayerViewModel,
    content: @Composable ColumnScope.() -> Unit,
) {
    val insets = WindowInsets.displayCutout.union(WindowInsets.systemBars)
        .only(WindowInsetsSides.End + WindowInsetsSides.Vertical)
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(BrowseColors.Surface)
            .windowInsetsPadding(insets)
            .restartAutoHideOnTouch(viewModel::onLiveOverlayInteraction)
            .pointerInput(Unit) { detectTapGestures { } },
        content = content,
    )
}

/** Title with a 48dp icon button: close at the end, or back at the start. */
@Composable
private fun PhoneSheetHeader(
    title: String,
    icon: ImageVector,
    iconLabel: String,
    onIconClick: () -> Unit,
    iconFirst: Boolean,
) {
    val spacing = LocalAppSpacing.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = PlayerPhoneTouchTarget)
            .padding(horizontal = spacing.xs),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(spacing.xs),
    ) {
        if (iconFirst) PhoneSheetIconButton(icon, iconLabel, onIconClick)
        Text(
            text = title,
            style = MaterialTheme.typography.titleLarge,
            color = BrowseColors.TextPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).padding(start = if (iconFirst) 0.dp else spacing.xs),
        )
        if (!iconFirst) PhoneSheetIconButton(icon, iconLabel, onIconClick)
    }
}

@Composable
private fun PhoneSheetIconButton(icon: ImageVector, label: String, onClick: () -> Unit) {
    TvIconButton(onClick = onClick, modifier = Modifier.size(PlayerPhoneTouchTarget)) {
        Icon(imageVector = icon, contentDescription = label, modifier = Modifier.size(PlayerPhoneIconSize))
    }
}
