package com.streamvault.feature.provider.setup

import com.streamvault.core.ui.design.BrowseShapes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Switch
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface as TvSurface
import androidx.tv.material3.Text
import com.streamvault.feature.provider.R
import com.streamvault.core.ui.interaction.mouseClickable
import com.streamvault.core.ui.layout.currentAppLayout
import androidx.compose.ui.text.style.TextOverflow
import com.streamvault.core.ui.design.BrowseColors
import com.streamvault.core.ui.design.selectableFocusBorder
import com.streamvault.core.ui.interaction.TvSecondaryButton
import kotlinx.coroutines.delay
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.tv.material3.Border
import com.streamvault.core.ui.design.browse.*

@Composable
internal fun StalkerLinkOptionButton(
    text: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    TvSurface(
        onClick = onClick,
        modifier = Modifier.mouseClickable(onClick = onClick),
        shape = ClickableSurfaceDefaults.shape(BrowseShapes.Control),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = if (selected) Primary.copy(alpha = 0.18f) else com.streamvault.core.ui.design.BrowseColors.ControlContainer,
            focusedContainerColor = Primary.copy(alpha = 0.28f)
        ),
        border = ClickableSurfaceDefaults.border(
            border = Border.None,
            focusedBorder = Border(BorderStroke(3.dp, FocusBorder))
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f)
    ) {
        Text(
            text = if (selected) "\u2713 $text" else text,
            // Phone: taller padding makes this a 48dp touch target.
            modifier = Modifier.padding(horizontal = 14.dp, vertical = if (currentAppLayout().isPhone) 14.dp else 8.dp),
            style = MaterialTheme.typography.bodySmall,
            color = TextPrimary
        )
    }
}

@Composable
internal fun StalkerRequestRulesEditor(
    rules: List<StalkerRequestRuleUiState>,
    onAddRule: () -> Unit,
    onUpdateRule: (Int, StalkerRequestRuleUiState) -> Unit,
    onRemoveRule: (Int) -> Unit
) {
    val newestRuleBringIntoViewRequester = remember { BringIntoViewRequester() }
    var previousRuleCount by remember { mutableIntStateOf(rules.size) }

    LaunchedEffect(rules.size) {
        if (rules.size > previousRuleCount) {
            delay(120)
            runCatching { newestRuleBringIntoViewRequester.bringIntoView() }
        }
        previousRuleCount = rules.size
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(stringResource(R.string.setup_stalker_rules_title), style = MaterialTheme.typography.titleSmall, color = BrowseColors.TextPrimary)
                Text(
                    stringResource(R.string.setup_stalker_rules_helper),
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondary
                )
            }
            RequestRuleActionButton(text = stringResource(R.string.setup_stalker_rule_add), onClick = onAddRule)
        }
        rules.forEachIndexed { index, rule ->
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .then(
                        if (index == rules.lastIndex) {
                            Modifier.bringIntoViewRequester(newestRuleBringIntoViewRequester)
                        } else {
                            Modifier
                        }
                    )
                    .padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(stringResource(R.string.setup_stalker_rule_number, index + 1), style = MaterialTheme.typography.bodyMedium, color = BrowseColors.TextPrimary)
                    RequestRuleActionButton(
                        text = stringResource(R.string.setup_stalker_rule_delete),
                        onClick = { onRemoveRule(index) },
                        compact = true
                    )
                }
                ProviderTextField(
                    value = rule.action,
                    onValueChange = { onUpdateRule(index, rule.copy(action = it.trim())) },
                    placeholder = stringResource(R.string.setup_stalker_rule_action_hint)
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(stringResource(R.string.setup_stalker_rule_block), style = MaterialTheme.typography.bodySmall, color = BrowseColors.TextPrimary)
                    Switch(
                        checked = rule.blockRequest,
                        onCheckedChange = { onUpdateRule(index, rule.copy(blockRequest = it)) }
                    )
                }
                if (rule.blockRequest && rule.action.trim() in setOf("handshake", "get_profile")) {
                    Text(
                        text = stringResource(R.string.setup_stalker_rule_block_warning, rule.action.trim()),
                        style = MaterialTheme.typography.bodySmall,
                        color = BrowseColors.Warning
                    )
                }
                ProviderTextField(
                    value = rule.paramsText,
                    onValueChange = { onUpdateRule(index, rule.copy(paramsText = it)) },
                    placeholder = stringResource(R.string.setup_stalker_rule_params_hint)
                )
            }
        }
    }
}

@Composable
internal fun RequestRuleActionButton(
    text: String,
    onClick: () -> Unit,
    compact: Boolean = false
) {
    // Secondary action (add / delete rule): filled container, textPrimary label, no stroke.
    TvSecondaryButton(
        onClick = onClick,
        modifier = Modifier.semantics { contentDescription = text },
        minHeight = if (currentAppLayout().isPhone) 48.dp else 44.dp,
    ) {
        Text(
            text = text,
            style = if (compact) MaterialTheme.typography.labelSmall else MaterialTheme.typography.bodySmall,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center
        )
    }
}
