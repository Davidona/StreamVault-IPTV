package com.streamvault.feature.provider.setup

import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.runtime.Composable
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Icon
import com.streamvault.core.ui.interaction.TvIconButton
import com.streamvault.feature.provider.R

/** Smallest touch target (phone plan, section 3.3). */
private val PasteButtonSize = 48.dp

/** The kind of credential a [ProviderTextField] holds, so the system password manager can offer to fill it. */
internal enum class ProviderFieldAutofill { Username, Password }

/** Marks the field for the system autofill service. A null [kind] leaves the modifier untouched. */
@OptIn(ExperimentalComposeUiApi::class)
internal fun Modifier.providerAutofill(kind: ProviderFieldAutofill?): Modifier = when (kind) {
    null -> this
    ProviderFieldAutofill.Username -> this.semantics { contentType = ContentType.Username }
    ProviderFieldAutofill.Password -> this.semantics { contentType = ContentType.Password }
}

/**
 * Phone-only trailing action of a URL field: pastes the clipboard text through [onPaste], which is the field's own
 * `onValueChange`, so the input sanitizer runs on it exactly as on typed text. Nothing happens when the clipboard has no
 * text.
 */
@Suppress("DEPRECATION")
@Composable
internal fun ProviderPasteButton(onPaste: (String) -> Unit, modifier: Modifier = Modifier) {
    val clipboard = LocalClipboardManager.current
    val label = stringResource(R.string.setup_paste)
    TvIconButton(
        onClick = {
            val text = clipboard.getText()?.text?.trim().orEmpty()
            if (text.isNotEmpty()) onPaste(text)
        },
        modifier = modifier.size(PasteButtonSize)
    ) {
        Icon(imageVector = Icons.Default.ContentPaste, contentDescription = label)
    }
}
