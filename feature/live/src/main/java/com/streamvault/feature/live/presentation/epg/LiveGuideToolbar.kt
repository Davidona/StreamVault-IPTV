package com.streamvault.feature.live.presentation.epg

import com.streamvault.core.ui.layout.isPortraitLayout

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.text.style.TextOverflow
import androidx.tv.material3.Text
import com.streamvault.core.ui.design.LocalAppSpacing
import com.streamvault.core.ui.interaction.TvSecondaryButton

data class LiveGuideToolbarLabels(
    val jumpNow: String,
    val search: String,
    val options: String
)

@Composable
fun LiveGuideToolbarRow(
    selectedCategoryName: String,
    labels: LiveGuideToolbarLabels,
    onOpenCategoryPicker: () -> Unit,
    onJumpToNow: () -> Unit,
    onOpenSearch: () -> Unit,
    onOpenOptions: () -> Unit,
    onGuideInteract: () -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = if (isPortraitLayout()) modifier.horizontalScroll(rememberScrollState()) else modifier,
        horizontalArrangement = Arrangement.spacedBy(LocalAppSpacing.current.xs),
        verticalAlignment = Alignment.CenterVertically
    ) {
        LiveGuideToolbarButton(
            label = selectedCategoryName,
            modifier = Modifier.widthIn(min = if (isPortraitLayout()) 120.dp else 200.dp, max = 280.dp),
            onClick = onOpenCategoryPicker,
            onFocused = onGuideInteract
        )
        LiveGuideToolbarButton(label = labels.jumpNow, onClick = onJumpToNow, onFocused = onGuideInteract)
        LiveGuideToolbarButton(label = labels.search, onClick = onOpenSearch, onFocused = onGuideInteract)
        LiveGuideToolbarButton(label = labels.options, onClick = onOpenOptions, onFocused = onGuideInteract)
    }
}

@Composable
fun LiveGuideToolbarButton(
    label: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
    onFocused: () -> Unit
) {
    var focused by remember { mutableStateOf(false) }
    val spacing = LocalAppSpacing.current
    TvSecondaryButton(
        onClick = onClick,
        modifier = modifier.onFocusChanged {
            if (it.isFocused && !focused) onFocused()
            focused = it.isFocused
        },
        contentPadding = PaddingValues(horizontal = spacing.sm, vertical = spacing.xs)
    ) {
        Text(text = label, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
