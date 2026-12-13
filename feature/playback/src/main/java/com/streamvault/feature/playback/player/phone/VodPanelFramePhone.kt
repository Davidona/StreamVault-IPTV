package com.streamvault.feature.playback.player.phone

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.IconButtonDefaults
import androidx.tv.material3.LocalContentColor
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.streamvault.core.ui.components.dialogs.AppDialog
import com.streamvault.core.ui.design.AppColors
import com.streamvault.core.ui.design.LocalAppSpacing
import com.streamvault.core.ui.interaction.TvClickableSurface
import com.streamvault.core.ui.interaction.TvIconButton
import com.streamvault.core.ui.layout.AppLayout
import com.streamvault.core.ui.layout.currentAppLayout
import com.streamvault.feature.playback.R

private val SheetCorner = 20.dp
private val SheetHeaderButtonSize = 48.dp
private val SheetIconSize = 24.dp
private val SheetCheckSize = 18.dp

/** A bottom sheet across a tablet stays this wide and sits in the middle. */
private val BottomSheetMaxWidth = 640.dp
private const val BottomSheetMaxHeightFraction = 0.7f

/** The end-side sheet of a phone on its side. */
private val SideSheetWidth = 360.dp
private const val SideSheetMaxWidthFraction = 0.5f

/**
 * Phone presentation of [com.streamvault.feature.playback.player.VodPanelFrame]: a bottom sheet (at most 70% of the
 * window high, up to 640dp wide) when the phone is upright, an end-side sheet (360dp, at most half the window) when
 * it is on its side. Opaque, no dim (the video behind stays as readable as with the television frame), tap outside
 * or Back closes it. The panel content scrolls inside through its own lists.
 */
@Composable
internal fun VodPanelFramePhone(
    title: String,
    icon: ImageVector,
    onDismiss: () -> Unit,
    onBack: (() -> Unit)?,
    content: @Composable ColumnScope.() -> Unit,
) {
    val spacing = LocalAppSpacing.current
    val landscape = currentAppLayout() == AppLayout.PhoneLandscape
    AppDialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
        dimAmount = 0f,
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                // Tap outside the sheet dismisses it. pointerInput (unlike clickable) keeps the scrim out of focus.
                .pointerInput(onDismiss) { detectTapGestures { onDismiss() } },
            contentAlignment = if (landscape) Alignment.CenterEnd else Alignment.BottomCenter,
        ) {
            val sheetSize = if (landscape) {
                Modifier
                    .width(minOf(SideSheetWidth, maxWidth * SideSheetMaxWidthFraction))
                    .fillMaxHeight()
            } else {
                Modifier
                    .widthIn(max = BottomSheetMaxWidth)
                    .fillMaxWidth()
                    .heightIn(max = maxHeight * BottomSheetMaxHeightFraction)
            }
            val shape = if (landscape) {
                RoundedCornerShape(topStart = SheetCorner, bottomStart = SheetCorner)
            } else {
                RoundedCornerShape(topStart = SheetCorner, topEnd = SheetCorner)
            }
            CompositionLocalProvider(LocalContentColor provides AppColors.TextPrimary) {
                Column(
                    modifier = sheetSize
                        // Swallow taps on the sheet body so they do not reach the scrim behind it.
                        .pointerInput(Unit) { detectTapGestures { } }
                        .clip(shape)
                        .background(AppColors.Surface)
                        // The surface runs under the system bars; the content keeps clear of the gesture bar and
                        // of the cutout on the side the sheet sits against.
                        .windowInsetsPadding(
                            WindowInsets.safeDrawing.only(
                                if (landscape) {
                                    WindowInsetsSides.End + WindowInsetsSides.Vertical
                                } else {
                                    WindowInsetsSides.Bottom
                                }
                            )
                        )
                        .padding(horizontal = spacing.md)
                        .padding(top = spacing.xs, bottom = spacing.md),
                    verticalArrangement = Arrangement.spacedBy(spacing.xs),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(spacing.xs),
                    ) {
                        if (onBack != null) {
                            SheetHeaderButton(
                                icon = Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = stringResource(R.string.player_back_to_menu),
                                onClick = onBack,
                            )
                        } else {
                            Icon(icon, contentDescription = null, modifier = Modifier.size(SheetIconSize))
                        }
                        Text(
                            text = title,
                            modifier = Modifier.weight(1f),
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        SheetHeaderButton(
                            icon = Icons.Default.Close,
                            contentDescription = stringResource(R.string.player_close),
                            onClick = onDismiss,
                        )
                    }
                    content()
                }
            }
        }
    }
}

/** 48dp round header button (back, close), tonal at rest like the panel's own steppers. */
@Composable
private fun SheetHeaderButton(icon: ImageVector, contentDescription: String, onClick: () -> Unit) {
    TvIconButton(
        onClick = onClick,
        modifier = Modifier.size(SheetHeaderButtonSize),
        colors = IconButtonDefaults.colors(
            containerColor = AppColors.current.controlContainer,
            contentColor = AppColors.TextPrimary,
            focusedContainerColor = AppColors.Focus,
            focusedContentColor = AppColors.Canvas,
        ),
        scale = IconButtonDefaults.scale(focusedScale = 1f),
    ) {
        Icon(icon, contentDescription = contentDescription, modifier = Modifier.size(SheetIconSize))
    }
}

/**
 * Phone version of the panel chip (the seasons row): the same look, 48dp tall so a thumb can hit it.
 */
@Composable
internal fun VodPanelChipPhone(
    label: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val spacing = LocalAppSpacing.current
    TvClickableSurface(
        onClick = onClick,
        modifier = modifier,
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(50)),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = if (selected) AppColors.SelectedContainer else AppColors.current.controlContainer,
            contentColor = if (selected) AppColors.OnSelectedContainer else AppColors.TextPrimary,
            focusedContainerColor = AppColors.Focus,
            focusedContentColor = AppColors.Canvas,
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
    ) {
        Row(
            modifier = Modifier
                .heightIn(min = PlayerPhoneTouchTarget)
                .padding(horizontal = spacing.md, vertical = spacing.xs),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(spacing.xs),
        ) {
            if (selected) Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(SheetCheckSize))
            Text(
                text = label,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
