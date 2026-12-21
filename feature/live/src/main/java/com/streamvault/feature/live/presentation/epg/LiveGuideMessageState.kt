package com.streamvault.feature.live.presentation.epg

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import com.streamvault.core.ui.design.BrowseColors
import com.streamvault.core.ui.design.BrowseVisualStyle
import com.streamvault.core.ui.design.LocalAppSpacing
import com.streamvault.core.ui.design.requestFocusSafely
import com.streamvault.core.ui.interaction.TvPrimaryButton

@Composable
fun LiveGuideMessageState(
    modifier: Modifier = Modifier,
    title: String,
    subtitle: String?,
    actionLabel: String?,
    onAction: (() -> Unit)?
) {
    Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(LocalAppSpacing.current.xs),
            modifier = Modifier.padding(horizontal = LocalAppSpacing.current.xl)
        ) {
            Text(text = title, style = MaterialTheme.typography.titleLarge, color = BrowseColors.TextPrimary)
            if (!subtitle.isNullOrBlank()) {
                Text(text = subtitle, style = MaterialTheme.typography.bodyMedium, color = BrowseColors.TextSecondary)
            }
            if (actionLabel != null && onAction != null) {
                val actionFocusRequester = remember { FocusRequester() }
                LaunchedEffect(Unit) { actionFocusRequester.requestFocusSafely() }
                BrowseVisualStyle {
                    TvPrimaryButton(
                        onClick = onAction,
                        modifier = Modifier.focusRequester(actionFocusRequester)
                    ) {
                        Text(actionLabel)
                    }
                }
            }
        }
    }
}
