package com.streamvault.feature.live.presentation.components

import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.streamvault.core.ui.design.AppColors

/**
 * The provider of a channel in a combined list, at the end of the row's schedule line. Plain capped text, not a pill
 * beside the channel name: a long provider name must never take the channel name's room.
 */
@Composable
internal fun LiveChannelProviderName(name: String?) {
    if (name.isNullOrBlank()) return
    Text(
        text = name,
        style = MaterialTheme.typography.bodyMedium.copy(textDirection = TextDirection.Content),
        color = AppColors.TextSecondary,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.widthIn(max = 120.dp)
    )
}
