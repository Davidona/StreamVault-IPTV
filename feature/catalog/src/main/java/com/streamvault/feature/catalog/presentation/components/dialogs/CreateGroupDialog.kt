package com.streamvault.feature.catalog.presentation.components.dialogs

import com.streamvault.core.ui.components.dialogs.dialogFooter
import com.streamvault.core.ui.components.dialogs.dialogPanel
import com.streamvault.core.ui.design.BrowseShapes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.streamvault.core.ui.components.dialogs.AppDialog as Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.SurfaceDefaults
import androidx.tv.material3.Text
import com.streamvault.feature.catalog.R
import com.streamvault.core.ui.device.rememberIsTelevisionDevice
import com.streamvault.core.ui.components.TvOutlinedTextField
import com.streamvault.core.ui.design.AppColors
import com.streamvault.core.ui.interaction.TvPrimaryButton
import com.streamvault.core.ui.interaction.TvSecondaryButton
import com.streamvault.core.ui.design.browse.OnSurface
import com.streamvault.core.ui.design.browse.Primary
import com.streamvault.core.ui.design.browse.SurfaceElevated
import com.streamvault.core.ui.components.tvOutlinedFieldColors

@Composable
fun CreateGroupDialog(
    onDismissRequest: () -> Unit,
    onConfirm: (String) -> Unit
) {
    var value by rememberSaveable { mutableStateOf("") }
    var canInteract by remember { mutableStateOf(false) }
    val keyboardController = LocalSoftwareKeyboardController.current
    val isTelevisionDevice = rememberIsTelevisionDevice()

    LaunchedEffect(Unit) {
        // The field takes input focus and opens the keyboard itself (autoActivate), TV included.
        kotlinx.coroutines.delay(500)
        canInteract = true
    }

    Dialog(
        onDismissRequest = {
            keyboardController?.hide()
            onDismissRequest()
        },
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        val dialogContent: @Composable (Modifier) -> Unit = { resolvedModifier ->
            Surface(
                modifier = resolvedModifier.dialogPanel(),
                shape = BrowseShapes.Panel,
                colors = SurfaceDefaults.colors(containerColor = SurfaceElevated)
            ) {
                Column(
                    modifier = Modifier
                        .background(
                            Brush.verticalGradient(
                                listOf(
                                    Primary.copy(alpha = 0.08f),
                                    Color.Transparent
                                )
                            )
                        )
                        .padding(28.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                Text(
                    text = stringResource(R.string.add_group_create_new_btn),
                    style = MaterialTheme.typography.headlineMedium,
                    color = OnSurface
                )
                Text(
                    text = stringResource(R.string.library_saved_manage_hint),
                    style = MaterialTheme.typography.bodyMedium,
                    color = AppColors.TextSecondary
                )
                TvOutlinedTextField(
                    value = value,
                    onValueChange = { value = it },
                    modifier = Modifier.fillMaxWidth(),
                    autoActivate = true,
                    singleLine = true,
                    label = { Text(stringResource(R.string.add_group_name_hint)) },
                    colors = { containerFocused -> tvOutlinedFieldColors(containerFocused) },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(
                        onDone = {
                            val normalized = value.trim()
                            if (normalized.isNotEmpty()) {
                                keyboardController?.hide()
                                onConfirm(normalized)
                            }
                        }
                    )
                )
                Row(
                    modifier = Modifier.fillMaxWidth().dialogFooter(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    val cancelHandler = {
                        if (canInteract) {
                            keyboardController?.hide()
                            onDismissRequest()
                        }
                    }
                    val createHandler = {
                        val normalized = value.trim()
                        if (canInteract && normalized.isNotEmpty()) {
                            keyboardController?.hide()
                            onConfirm(normalized)
                        }
                    }
                    TvSecondaryButton(onClick = cancelHandler) {
                        Text(stringResource(R.string.add_group_cancel))
                    }
                    TvPrimaryButton(
                        onClick = createHandler,
                        enabled = canInteract && value.trim().isNotEmpty()
                    ) {
                        Text(stringResource(R.string.add_group_create))
                    }
                }
                }
            }
        }

        if (isTelevisionDevice) {
            dialogContent(Modifier.fillMaxWidth(0.42f))
        } else {
            BoxWithConstraints(
                modifier = Modifier.fillMaxWidth(),
                contentAlignment = Alignment.Center
            ) {
                val dialogModifier = when {
                    maxWidth < 700.dp -> Modifier.fillMaxWidth(0.9f)
                    maxWidth < 1280.dp -> Modifier.fillMaxWidth(0.58f)
                    else -> Modifier.fillMaxWidth(0.42f)
                }
                dialogContent(dialogModifier)
            }
        }
    }
}

