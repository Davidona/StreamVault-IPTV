package com.streamvault.app

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.streamvault.core.ui.components.dialogs.PremiumDialog
import com.streamvault.core.ui.components.dialogs.PremiumDialogFooterButton
import com.streamvault.core.ui.design.requestFocusSafely
import com.streamvault.data.local.DamagedDatabaseStore

/** Tells the user once that a damaged database was set aside and the app started empty. */
@Composable
internal fun DamagedDatabaseNotice() {
    val context = LocalContext.current
    val store = remember { DamagedDatabaseStore(context) }
    var visible by remember { mutableStateOf(store.isNoticePending) }
    if (!visible) return

    val dismiss = {
        store.dismissNotice()
        visible = false
    }
    val focusRequester = remember { FocusRequester() }
    PremiumDialog(
        title = stringResource(R.string.db_damaged_title),
        subtitle = stringResource(R.string.db_damaged_message),
        onDismissRequest = dismiss,
        content = {},
        footer = {
            PremiumDialogFooterButton(
                label = stringResource(R.string.action_done),
                onClick = dismiss,
                modifier = Modifier.focusRequester(focusRequester),
                emphasized = true
            )
            LaunchedEffect(Unit) { focusRequester.requestFocusSafely(target = "Damaged database notice") }
        }
    )
}
