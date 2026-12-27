package com.streamvault.app

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import com.streamvault.core.ui.components.dialogs.PremiumDialog
import com.streamvault.core.ui.components.dialogs.PremiumDialogFooterButton
import com.streamvault.core.ui.design.requestFocusSafely
import com.streamvault.data.preferences.PreferencesCorruptionRecovery

/** Tells the user once that a damaged settings file was replaced by the defaults. */
@Composable
internal fun SettingsResetNotice(recovery: PreferencesCorruptionRecovery) {
    // Collected, because the file is first read after the screen is already up.
    val pending by recovery.noticePending.collectAsState()
    if (!pending) return

    val focusRequester = remember { FocusRequester() }
    PremiumDialog(
        title = stringResource(R.string.settings_reset_title),
        subtitle = stringResource(R.string.settings_reset_message),
        onDismissRequest = recovery::dismissNotice,
        content = {},
        footer = {
            PremiumDialogFooterButton(
                label = stringResource(R.string.action_done),
                onClick = recovery::dismissNotice,
                modifier = Modifier.focusRequester(focusRequester),
                emphasized = true
            )
            LaunchedEffect(Unit) { focusRequester.requestFocusSafely(target = "Settings reset notice") }
        }
    )
}
