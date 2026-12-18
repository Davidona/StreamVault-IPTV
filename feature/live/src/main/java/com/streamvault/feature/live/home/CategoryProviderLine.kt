package com.streamvault.feature.live.home

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.streamvault.core.ui.design.BrowseColors
import com.streamvault.core.ui.design.browse.OnSurfaceDim
import com.streamvault.core.ui.design.browse.TextSecondary

/**
 * The provider a combined-source category comes from, under the category name. The ink follows the row fill, as the
 * Live source switcher's type line does (`LiveSourceRowContrastTest`): tertiary on the resting panel, secondary on the
 * focused accent fill, the selected pair on the selected fill. 14sp by default, the TV minimum.
 */
@Composable
internal fun CategoryProviderLine(
    provider: String,
    isSelected: Boolean,
    isFocused: Boolean,
    modifier: Modifier = Modifier,
    style: TextStyle = MaterialTheme.typography.bodyMedium
) {
    Text(
        text = provider,
        style = style,
        color = when {
            isSelected -> BrowseColors.OnSelectedContainer
            isFocused -> TextSecondary
            else -> OnSurfaceDim
        },
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier
    )
}
