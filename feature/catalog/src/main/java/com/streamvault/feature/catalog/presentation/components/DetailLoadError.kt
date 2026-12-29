package com.streamvault.feature.catalog.presentation.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.streamvault.core.ui.design.AppColors
import com.streamvault.core.ui.design.LocalAppSpacing
import com.streamvault.feature.catalog.R

/** A detail page that could not be loaded on a television: what happened, Retry (focused) and Back. */
@Composable
internal fun DetailLoadError(
    message: String,
    onRetry: () -> Unit,
    onBack: () -> Unit,
    extra: (@Composable () -> Unit)? = null,
) {
    val spacing = LocalAppSpacing.current
    val retryFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        withFrameNanos { }
        runCatching { retryFocus.requestFocus() }
    }
    Box(
        modifier = Modifier.fillMaxSize().background(AppColors.Canvas),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier.padding(horizontal = spacing.xl),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(spacing.md),
        ) {
            Text(
                text = message,
                style = MaterialTheme.typography.bodyLarge,
                color = AppColors.TextPrimary,
                textAlign = TextAlign.Center,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(spacing.sm)) {
                DetailActionButton(
                    label = stringResource(R.string.catalog_retry),
                    onClick = onRetry,
                    modifier = Modifier.focusRequester(retryFocus),
                    primary = true,
                    icon = null,
                )
                DetailActionButton(
                    label = stringResource(R.string.search_hint_key_back),
                    onClick = onBack,
                    icon = null,
                )
            }
            extra?.invoke()
        }
    }
}
