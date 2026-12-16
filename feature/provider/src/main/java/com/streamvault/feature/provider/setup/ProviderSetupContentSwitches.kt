package com.streamvault.feature.provider.setup

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.ui.graphics.Color
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.streamvault.core.ui.design.BrowseColors
import com.streamvault.core.ui.design.BrowseShapes
import com.streamvault.core.ui.design.LocalAppSpacing
import com.streamvault.core.ui.design.TvInitialFocus
import com.streamvault.core.ui.components.dialogs.PremiumDialog
import com.streamvault.core.ui.components.dialogs.PremiumDialogFooterButton
import com.streamvault.core.ui.design.browse.ErrorColor
import com.streamvault.core.ui.design.browse.FocusBorder
import com.streamvault.core.ui.design.browse.Primary
import com.streamvault.core.ui.design.browse.Surface
import com.streamvault.core.ui.design.browse.TextSecondary
import com.streamvault.core.ui.interaction.TvClickableSurface
import com.streamvault.feature.provider.R

/**
 * A full-width on/off row: title, optional helper line, the state as text ("On"/"Off") and a switch,
 * so the state never depends on colour alone (AGENTS rule 10). No stroke at rest; focus adds the ring
 * and a container change (rules 14 and 15). A row that cannot be turned on stays focusable and runs
 * [onToggle], so the caller can explain why.
 */
@Composable
internal fun ProviderSwitchRow(
    title: String,
    checked: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
    description: String? = null,
    switchEnabled: Boolean = true
) {
    val spacing = LocalAppSpacing.current
    val stateLabel = stringResource(if (checked) R.string.setup_content_on else R.string.setup_content_off)
    TvClickableSurface(
        onClick = onToggle,
        modifier = modifier
            .fillMaxWidth()
            .semantics(mergeDescendants = true) {
                role = Role.Switch
                stateDescription = stateLabel
            },
        shape = ClickableSurfaceDefaults.shape(BrowseShapes.Artwork),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = if (checked) Primary.copy(alpha = 0.1f) else Surface,
            focusedContainerColor = Primary.copy(alpha = 0.22f)
        ),
        border = ClickableSurfaceDefaults.border(
            border = Border.None,
            focusedBorder = Border(BorderStroke(3.dp, FocusBorder))
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = spacing.md, vertical = spacing.sm),
            horizontalArrangement = Arrangement.spacedBy(spacing.sm),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(spacing.xxs)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    color = BrowseColors.TextPrimary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                if (description != null) {
                    Text(
                        text = description,
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary
                    )
                }
            }
            Text(
                text = stateLabel,
                style = MaterialTheme.typography.labelMedium,
                color = BrowseColors.TextPrimary,
                maxLines = 1
            )
            // Palette colours, as in Settings: Material's default off track is under 3:1 on the panel.
            Switch(
                checked = checked,
                onCheckedChange = { onToggle() },
                enabled = switchEnabled,
                colors = SwitchDefaults.colors(
                    checkedTrackColor = BrowseColors.BrandStrong,
                    checkedThumbColor = BrowseColors.Canvas,
                    checkedBorderColor = Color.Transparent,
                    uncheckedTrackColor = BrowseColors.TextSecondary,
                    uncheckedThumbColor = BrowseColors.Canvas,
                    uncheckedBorderColor = Color.Transparent,
                    disabledUncheckedBorderColor = Color.Transparent
                )
            )
        }
    }
}

/** The "Content" block of the Xtream and Stalker forms: one switch per section, plus the guide. */
@Composable
internal fun ProviderContentSwitchesSection(options: ProviderAdvancedOptions) {
    if (!options.sourceType.showsContentSwitches()) return
    val spacing = LocalAppSpacing.current
    val state = options.uiState
    val policy = state.contentPolicy(options.sourceType.contentProviderType())
    Column(verticalArrangement = Arrangement.spacedBy(spacing.xs)) {
        Text(
            text = stringResource(R.string.setup_content_title),
            style = MaterialTheme.typography.titleSmall,
            color = BrowseColors.TextPrimary
        )
        Text(
            text = stringResource(R.string.setup_content_helper),
            style = MaterialTheme.typography.bodySmall,
            color = TextSecondary
        )
        contentSwitches(state.catalogLayout).forEach { switch ->
            val checked = policy.isOn(switch)
            val guideBlocked = switch == ContentSwitch.GUIDE && !policy.liveEnabled
            ProviderSwitchRow(
                title = stringResource(switch.titleRes()),
                checked = checked,
                description = if (guideBlocked) stringResource(R.string.setup_content_guide_needs_live) else null,
                switchEnabled = !guideBlocked,
                onToggle = { options.onSetContentSwitch(switch, !checked) }
            )
        }
        if (state.contentSwitchNotice == ContentSwitchNotice.LAST_SECTION) {
            Text(
                text = stringResource(R.string.setup_input_no_content_section),
                style = MaterialTheme.typography.bodySmall,
                color = ErrorColor
            )
        }
    }
}

internal fun ContentSwitch.titleRes(): Int = when (this) {
    ContentSwitch.LIVE -> R.string.setup_sync_section_live
    ContentSwitch.MOVIES -> R.string.setup_sync_section_movies
    ContentSwitch.SERIES -> R.string.setup_sync_section_series
    ContentSwitch.MOVIES_AND_SERIES -> R.string.setup_content_vod_combined
    ContentSwitch.GUIDE -> R.string.setup_content_guide
}

/**
 * Asked on Save when an edit turns off a section that has data (D6). Cancel ("Keep editing") takes
 * the first focus because the other action deletes data; "Turn off and save" is the one primary CTA.
 */
@Composable
internal fun ContentSectionsOffDialog(
    switches: List<ContentSwitch>,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    val spacing = LocalAppSpacing.current
    val cancelFocus = remember { FocusRequester() }
    PremiumDialog(
        title = stringResource(R.string.setup_content_disable_confirm_title),
        subtitle = stringResource(R.string.setup_content_disable_confirm_body),
        onDismissRequest = onDismiss,
        smallScreenWidthFraction = 0.84f,
        heightFraction = null,
        content = {
            Column(verticalArrangement = Arrangement.spacedBy(spacing.xxs)) {
                switches.forEach { switch ->
                    Text(
                        text = stringResource(switch.titleRes()),
                        style = MaterialTheme.typography.bodyMedium,
                        color = BrowseColors.TextPrimary
                    )
                }
            }
        },
        footer = {
            PremiumDialogFooterButton(
                label = stringResource(R.string.setup_discard_draft_cancel),
                onClick = onDismiss,
                modifier = Modifier.focusRequester(cancelFocus)
            )
            PremiumDialogFooterButton(
                label = stringResource(R.string.setup_content_disable_confirm_cta),
                onClick = onConfirm,
                emphasized = true
            )
        }
    )
    TvInitialFocus(cancelFocus)
}
