package com.streamvault.feature.settings.presentation

import com.streamvault.core.ui.design.FocusSafeLazyColumn
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Search
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.streamvault.core.ui.design.AppColors
import com.streamvault.core.ui.design.LocalAppSpacing
import com.streamvault.core.ui.interaction.TvIconButton
import com.streamvault.feature.settings.R

// Width of the category list beside the content on a phone on its side and on an upright tablet.
private val PhoneRailWidth = 200.dp

/**
 * The category list of the two-pane phone layout: a 200dp column with a Back and Search header and the category
 * entries (48dp tall, scrolling). [entry] is the same entry the television rail draws, so selection, focus and
 * touch behave identically.
 */
@Composable
internal fun SettingsNavigationRailPhone(
    state: LazyListState,
    onBack: () -> Unit,
    onSearch: () -> Unit,
    searchModifier: Modifier,
    entry: @Composable (SettingsCategory) -> Unit,
) {
    val colors = SettingsDesignTokens.colors(AppColors.current)
    val spacing = LocalAppSpacing.current
    Column(
        modifier = Modifier
            .width(PhoneRailWidth)
            .fillMaxHeight()
            .background(colors.canvas),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = spacing.xs),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(spacing.xxs),
        ) {
            TvIconButton(onClick = onBack, modifier = Modifier.size(SettingsPhoneTouchTarget)) {
                Icon(
                    Icons.AutoMirrored.Rounded.ArrowBack,
                    contentDescription = stringResource(R.string.parental_group_back),
                    tint = colors.primaryText,
                )
            }
            Text(
                text = stringResource(R.string.settings_title),
                style = MaterialTheme.typography.titleMedium,
                color = colors.primaryText,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .weight(1f)
                    .semantics { heading() },
            )
            TvIconButton(onClick = onSearch, modifier = searchModifier.size(SettingsPhoneTouchTarget)) {
                Icon(
                    Icons.Rounded.Search,
                    contentDescription = stringResource(R.string.settings_search_action),
                    tint = colors.primaryText,
                )
            }
        }
        FocusSafeLazyColumn(
            state = state,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = spacing.xs, vertical = spacing.xs),
            verticalArrangement = Arrangement.spacedBy(spacing.xxs),
        ) {
            items(SettingsCategory.entries, key = { it.legacyId }) { entry(it) }
        }
    }
}
