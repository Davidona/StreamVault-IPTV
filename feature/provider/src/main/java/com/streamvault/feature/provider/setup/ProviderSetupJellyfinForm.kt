@file:Suppress("UseKtx")

package com.streamvault.feature.provider.setup

import com.streamvault.core.ui.design.BrowseShapes
import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import com.streamvault.core.ui.layout.currentAppLayout
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import com.streamvault.feature.provider.R
import com.streamvault.core.ui.interaction.TvSecondaryButton
import com.streamvault.core.ui.design.browse.TextPrimary
import com.streamvault.core.ui.design.browse.TextSecondary

@Composable
internal fun JellyfinProviderForm(
    serverUrl: String,
    onServerUrlChange: (String) -> Unit,
    username: String,
    onUsernameChange: (String) -> Unit,
    password: String,
    onPasswordChange: (String) -> Unit,
    quickConnectCode: String,
    onQuickConnectRequest: () -> Unit,
    isEditing: Boolean
) {
    // Phone only: keyboards that match the field (Next between fields, Done on the last), and autofill kinds.
    val isPhoneLayout = currentAppLayout().isPhone
    val phoneUrlKeyboard = if (isPhoneLayout) {
        KeyboardOptions(
            capitalization = KeyboardCapitalization.None,
            autoCorrectEnabled = false,
            keyboardType = KeyboardType.Uri,
            imeAction = ImeAction.Next
        )
    } else {
        KeyboardOptions.Default
    }
    val phoneUsernameKeyboard = if (isPhoneLayout) {
        KeyboardOptions(
            capitalization = KeyboardCapitalization.None,
            autoCorrectEnabled = false,
            keyboardType = KeyboardType.Ascii,
            imeAction = ImeAction.Next
        )
    } else {
        KeyboardOptions.Default
    }
    val phonePasswordKeyboard = if (isPhoneLayout) {
        KeyboardOptions(
            capitalization = KeyboardCapitalization.None,
            autoCorrectEnabled = false,
            keyboardType = KeyboardType.Password,
            imeAction = ImeAction.Done
        )
    } else {
        KeyboardOptions.Default
    }
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text(
            text = stringResource(R.string.setup_tab_jellyfin),
            style = MaterialTheme.typography.titleLarge,
            color = TextPrimary
        )

        // Step 1: Server URL
        ProviderTextField(
            value = serverUrl,
            onValueChange = onServerUrlChange,
            placeholder = stringResource(R.string.setup_server_url),
            keyboardOptions = phoneUrlKeyboard,
            isUrlField = true
        )

        // Quick Connect button + QR code display. Full width: Compose's Down search weighs the distance between
        // centers, so a narrow left-aligned button lost to the full-width field below it and D-pad skipped it.
        // Secondary style (the default) keeps "Playlist hinzufuegen" the only filled-brand action (rule 12).
        if (!isEditing) {
            // Secondary: the single primary CTA on this form is the submit button.
            TvSecondaryButton(
                onClick = onQuickConnectRequest,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(stringResource(R.string.setup_jellyfin_quick_connect))
            }
        }

        // QR code and code text (shown after quick connect is initiated)
        if (quickConnectCode.isNotBlank()) {
            Spacer(modifier = Modifier.height(8.dp))
            val qrCodeBitmap = remember(quickConnectCode, serverUrl) {
                generateJellyfinQuickConnectQrCode(serverUrl, quickConnectCode)
            }
            if (qrCodeBitmap != null) {
                Box(
                    modifier = Modifier
                        .size(240.dp)
                        .background(Color.White, BrowseShapes.Artwork)
                        .padding(8.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Image(
                        bitmap = qrCodeBitmap.asImageBitmap(),
                        contentDescription = stringResource(
                            R.string.setup_jellyfin_quick_connect_code_instructions
                        ),
                        modifier = Modifier.fillMaxSize()
                    )
                }
                Spacer(modifier = Modifier.height(8.dp))
            }
            Text(
                text = stringResource(R.string.setup_jellyfin_quick_connect_code, quickConnectCode),
                style = MaterialTheme.typography.bodyMedium,
                color = TextSecondary
            )
            Text(
                text = stringResource(R.string.setup_jellyfin_quick_connect_code_instructions),
                style = MaterialTheme.typography.bodySmall,
                color = TextSecondary
            )
            Spacer(modifier = Modifier.height(14.dp))
        }

        // Step 2: Manual credentials (for password auth or existing provider edit)
        ProviderTextField(
            value = username,
            onValueChange = onUsernameChange,
            placeholder = stringResource(R.string.setup_username),
            keyboardOptions = phoneUsernameKeyboard,
            autofill = ProviderFieldAutofill.Username
        )
        ProviderTextField(
            value = password,
            onValueChange = onPasswordChange,
            placeholder = stringResource(R.string.setup_password),
            isPassword = true,
            keyboardOptions = phonePasswordKeyboard,
            autofill = ProviderFieldAutofill.Password
        )
    }
}

internal fun generateJellyfinQuickConnectQrCode(serverUrl: String, code: String): Bitmap? {
    return try {
        val qrUrl = buildJellyfinQuickConnectUrl(serverUrl, code)
        val writer = QRCodeWriter()
        val bitMatrix = writer.encode(qrUrl, BarcodeFormat.QR_CODE, 512, 512)
        val bitmap = Bitmap.createBitmap(512, 512, Bitmap.Config.RGB_565)
        for (x in 0 until 512) {
            for (y in 0 until 512) {
                bitmap.setPixel(x, y, if (bitMatrix[x, y]) android.graphics.Color.BLACK else android.graphics.Color.WHITE)
            }
        }
        bitmap
    } catch (e: Exception) {
        null
    }
}

internal fun buildJellyfinQuickConnectUrl(serverUrl: String, code: String): String {
    val normalizedServerUrl = serverUrl.trim().trimEnd('/')
    val encodedCode = URLEncoder.encode(code, StandardCharsets.UTF_8.name())
    return "$normalizedServerUrl/web/#/quickconnect?code=$encodedCode"
}
