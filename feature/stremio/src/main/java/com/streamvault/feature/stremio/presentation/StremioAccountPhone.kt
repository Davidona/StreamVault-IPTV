package com.streamvault.feature.stremio.presentation

import com.streamvault.core.ui.components.phone.PhoneScrollColumn
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Sync
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.streamvault.core.ui.design.BrowseColors
import com.streamvault.core.ui.design.BrowseShapes
import com.streamvault.core.ui.design.LocalAppSpacing
import com.streamvault.core.ui.design.browsePanel
import com.streamvault.domain.model.stremio.StremioAccountError
import com.streamvault.domain.model.stremio.StremioAccountState
import com.streamvault.feature.stremio.R

/**
 * Stremio account on a phone: a single scrolling column of full-width 48dp buttons.
 *
 * There is no QR code here. The link is the public sign-in address Stremio issued for this account, so the phone
 * offers it as an "Open in browser" button and shows the code beside it; nothing starts a local pairing server.
 */
@Composable
internal fun StremioAccountPhone(
    state: StremioAccountState,
    viewModel: StremioAccountViewModel,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val spacing = LocalAppSpacing.current
    val uriHandler = LocalUriHandler.current
    val linkUrl = state.linkUrl
    PhoneScrollColumn(
        modifier = modifier.fillMaxSize().padding(horizontal = stremioPhoneInnerGutter()),
        verticalArrangement = Arrangement.spacedBy(spacing.sm),
    ) {
        StremioPhoneBackBar(
            backDescription = stringResource(R.string.stremio_manage_addons),
            onBack = onBack,
            title = stringResource(R.string.stremio_account),
        )
        if (state.connected) {
            Text(
                text = state.displayName.orEmpty(),
                style = MaterialTheme.typography.titleMedium,
                color = BrowseColors.TextPrimary,
            )
            StremioPhonePrimaryButton(
                label = stringResource(R.string.stremio_sync_now),
                onClick = viewModel::sync,
                enabled = !state.busy,
                leadingIcon = Icons.Filled.Sync,
                modifier = Modifier.fillMaxWidth(),
            )
            StremioPhoneSecondaryButton(
                label = stringResource(R.string.stremio_disconnect),
                onClick = viewModel::disconnect,
                enabled = !state.busy,
                modifier = Modifier.fillMaxWidth(),
            )
        } else if (linkUrl != null) {
            Text(
                text = stringResource(R.string.stremio_account_link),
                style = MaterialTheme.typography.bodyLarge,
                color = BrowseColors.TextPrimary,
            )
            state.linkCode?.let { code ->
                Text(
                    text = code,
                    modifier = Modifier.fillMaxWidth().browsePanel(BrowseShapes.Control).padding(spacing.md),
                    style = MaterialTheme.typography.titleLarge,
                    color = BrowseColors.TextPrimary,
                )
            }
            StremioPhonePrimaryButton(
                label = stringResource(R.string.stremio_open_link),
                onClick = { runCatching { uriHandler.openUri(linkUrl) } },
                modifier = Modifier.fillMaxWidth(),
            )
            StremioPhoneSecondaryButton(
                label = stringResource(R.string.stremio_cancel),
                onClick = viewModel::cancel,
                modifier = Modifier.fillMaxWidth(),
            )
        } else {
            Text(
                text = stringResource(R.string.stremio_account_sync_description),
                style = MaterialTheme.typography.bodyLarge,
                color = BrowseColors.TextSecondary,
            )
            StremioPhonePrimaryButton(
                label = stringResource(R.string.stremio_connect),
                onClick = viewModel::connect,
                enabled = state.ready && !state.busy,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        if (state.busy) {
            Text(
                text = stringResource(R.string.stremio_syncing),
                style = MaterialTheme.typography.bodyMedium,
                color = BrowseColors.TextSecondary,
            )
        }
        if (state.failedAddons.isNotEmpty()) {
            StremioPhoneMessage(
                message = stringResource(R.string.stremio_sync_addons_failed, state.failedAddons.joinToString()),
                error = true,
            )
        }
        state.error?.let { error ->
            StremioPhoneMessage(
                message = stringResource(
                    when (error) {
                        StremioAccountError.EXPIRED -> R.string.stremio_link_expired
                        StremioAccountError.INCOGNITO -> R.string.stremio_sync_incognito
                        else -> R.string.stremio_error_generic
                    }
                ),
                error = true,
            )
        }
        if (state.error == StremioAccountError.STORAGE) {
            StremioPhoneSecondaryButton(
                label = stringResource(R.string.stremio_cancel),
                onClick = viewModel::cancel,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        StremioStreamingServiceContent()
    }
}
