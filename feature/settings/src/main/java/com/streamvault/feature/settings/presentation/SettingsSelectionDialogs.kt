package com.streamvault.feature.settings.presentation

import com.streamvault.feature.settings.presentation.*

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.streamvault.feature.settings.R
import com.streamvault.core.ui.components.dialogs.PremiumDialog
import com.streamvault.core.ui.components.dialogs.PremiumDialogFooterButton
import com.streamvault.core.ui.interaction.TvClickableSurface
import com.streamvault.core.ui.theme.OnBackground
import com.streamvault.core.ui.theme.TextSecondary
import com.streamvault.core.ui.theme.Primary
import com.streamvault.core.ui.theme.SurfaceElevated
import com.streamvault.domain.model.CategorySortMode
import com.streamvault.domain.model.ContentType

@Composable
public fun QualityCapSelectionDialog(
    title: String,
    currentValue: Int?,
    onDismiss: () -> Unit,
    onSelect: (Int?) -> Unit
) {
    val autoLabel = stringResource(R.string.settings_quality_cap_auto)
    val options = remember {
        listOf<Int?>(null, 2160, 1080, 720, 480)
    }
    PremiumSelectionDialog(
        title = title,
        onDismiss = onDismiss
    ) {
        options.forEachIndexed { index, option ->
            LevelOption(
                level = index,
                text = formatQualityCapLabel(option, autoLabel),
                currentLevel = if (option == currentValue) index else -1,
                onSelect = { onSelect(option) }
            )
        }
    }
}

@Composable
public fun CategorySortModeDialog(
    type: ContentType,
    currentMode: CategorySortMode,
    onDismiss: () -> Unit,
    onModeSelected: (CategorySortMode) -> Unit
) {
    val context = LocalContext.current
    SettingsSingleChoiceDialog(
        title = categoryTypeLabel(type, context),
        subtitle = categoryTypeDescription(type, context),
        onDismiss = onDismiss,
    ) {
        CategorySortMode.entries.filter { it != CategorySortMode.MANUAL || type == ContentType.LIVE }.forEach { mode ->
            SettingsChoiceOption(
                label = formatCategorySortModeLabel(mode, context),
                description = sortModeLabel(mode, context),
                selected = mode == currentMode,
                onSelect = { onModeSelected(mode) },
            )
        }
    }
}
