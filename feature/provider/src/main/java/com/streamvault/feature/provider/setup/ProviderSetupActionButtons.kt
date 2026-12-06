package com.streamvault.feature.provider.setup

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.streamvault.core.ui.design.BrowseColors
import com.streamvault.core.ui.design.LocalAppSpacing
import com.streamvault.core.ui.interaction.TvPrimaryButton
import com.streamvault.core.ui.interaction.TvSecondaryButton

/**
 * The one primary action of a setup form (Login, Add, Save, Connect): filled brand container.
 * Every other action on the screen uses [SmallActionButton] (secondary).
 */
@Composable
internal fun ActionButton(
    text: String,
    isLoading: Boolean = false,
    onClick: () -> Unit
) {
    TvPrimaryButton(
        onClick = onClick,
        enabled = !isLoading,
        modifier = Modifier.fillMaxWidth(),
    ) {
        ActionButtonLabel(text = text, isLoading = isLoading)
    }
}

/** Secondary action: filled surfaceElevated container, textPrimary label, no stroke at rest. */
@Composable
internal fun SmallActionButton(
    text: String,
    isLoading: Boolean = false,
    onClick: () -> Unit
) {
    TvSecondaryButton(
        onClick = onClick,
        enabled = !isLoading,
        modifier = Modifier.fillMaxWidth(),
    ) {
        ActionButtonLabel(text = text, isLoading = isLoading)
    }
}

@Composable
private fun ActionButtonLabel(text: String, isLoading: Boolean) {
    if (isLoading) {
        val spacing = LocalAppSpacing.current
        CircularProgressIndicator(
            modifier = Modifier.size(spacing.md),
            strokeWidth = spacing.xs / 4,
            color = BrowseColors.TextPrimary
        )
    } else {
        Text(text = text, style = MaterialTheme.typography.bodySmall)
    }
}
