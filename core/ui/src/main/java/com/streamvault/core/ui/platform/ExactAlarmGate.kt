package com.streamvault.core.ui.platform

import android.app.AlarmManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Text
import com.streamvault.core.ui.R
import com.streamvault.core.ui.components.dialogs.AppAlertDialog
import com.streamvault.core.ui.design.requestFocusSafely
import com.streamvault.core.ui.interaction.TvPrimaryButton
import com.streamvault.core.ui.interaction.TvSecondaryButton
import com.streamvault.core.ui.interaction.TvTertiaryButton
import com.streamvault.core.ui.theme.OnSurface
import com.streamvault.core.ui.theme.SurfaceElevated
import com.streamvault.core.ui.theme.TextSecondary

/**
 * Holds back a scheduling action while Android denies exact alarms: without them a recording only
 * starts if the app is open, which the user has to know before relying on it.
 */
class ExactAlarmGate(private val canScheduleExactAlarms: () -> Boolean) {
    var pendingAction by mutableStateOf<(() -> Unit)?>(null)
        private set

    fun runScheduleAction(action: () -> Unit) {
        if (canScheduleExactAlarms()) action() else pendingAction = action
    }

    fun scheduleAnyway() {
        val action = pendingAction
        pendingAction = null
        action?.invoke()
    }

    fun cancel() {
        pendingAction = null
    }

    /** Carries on by itself when access was granted; otherwise the question stays open. */
    fun onReturnFromSettings() {
        if (canScheduleExactAlarms()) scheduleAnyway()
    }
}

/** A gate for this screen. Put [ExactAlarmPromptDialog] in the same screen. */
@Composable
fun rememberExactAlarmGate(): ExactAlarmGate {
    val context = LocalContext.current
    return remember(context) { ExactAlarmGate { canScheduleExactAlarms(context) } }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ExactAlarmPromptDialog(gate: ExactAlarmGate) {
    val context = LocalContext.current
    val settingsLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        gate.onReturnFromSettings()
    }
    if (gate.pendingAction == null) return

    val openSettingsFocusRequester = remember { FocusRequester() }
    LaunchedEffect(Unit) { openSettingsFocusRequester.requestFocusSafely() }
    AppAlertDialog(
        onDismissRequest = gate::cancel,
        title = { androidx.compose.material3.Text(stringResource(R.string.exact_alarm_prompt_title), color = OnSurface) },
        text = { androidx.compose.material3.Text(stringResource(R.string.exact_alarm_prompt_body), color = TextSecondary) },
        confirmButton = {
            // All three in one wrapping row: long translations do not fit side by side.
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                TvTertiaryButton(onClick = gate::cancel) {
                    Text(stringResource(R.string.exact_alarm_prompt_cancel))
                }
                TvSecondaryButton(onClick = gate::scheduleAnyway) {
                    Text(stringResource(R.string.exact_alarm_prompt_schedule_anyway))
                }
                TvPrimaryButton(
                    onClick = {
                        // Some TV builds lack the exact-alarm page, or any settings page at all.
                        exactAlarmSettingsIntents(context).firstOrNull { intent ->
                            runCatching { settingsLauncher.launch(intent) }.isSuccess
                        }
                    },
                    modifier = Modifier.focusRequester(openSettingsFocusRequester)
                ) {
                    Text(stringResource(R.string.exact_alarm_prompt_open_settings))
                }
            }
        },
        containerColor = SurfaceElevated,
        titleContentColor = OnSurface,
        textContentColor = TextSecondary
    )
}

private fun canScheduleExactAlarms(context: Context): Boolean =
    Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
        context.getSystemService(AlarmManager::class.java)?.canScheduleExactAlarms() == true

private fun exactAlarmSettingsIntents(context: Context): List<Intent> {
    val packageUri = Uri.fromParts("package", context.packageName, null)
    return buildList {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            add(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, packageUri))
        }
        add(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, packageUri))
    }
}
