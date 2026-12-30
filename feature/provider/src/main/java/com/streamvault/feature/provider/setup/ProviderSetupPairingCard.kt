package com.streamvault.feature.provider.setup

import com.streamvault.core.ui.design.BrowseShapes
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import android.text.format.DateUtils
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.streamvault.feature.provider.pairing.pairingSecondsLeft
import kotlinx.coroutines.delay
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.SurfaceDefaults
import androidx.tv.material3.Text
import com.streamvault.feature.provider.R
import com.streamvault.feature.provider.pairing.ProviderQrPairingState
import com.streamvault.feature.provider.pairing.ProviderQrPairingStatus
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Warning
import androidx.tv.material3.Icon
import com.streamvault.core.ui.design.BrowseColors
import com.streamvault.core.ui.design.LocalAppSpacing
import com.streamvault.core.ui.design.browse.*

@Composable
internal fun PhonePairingCard(
    pairingState: ProviderQrPairingState,
    onStart: () -> Unit,
    onStop: () -> Unit
) {
    val isActive = pairingState.status == ProviderQrPairingStatus.READY ||
        pairingState.status == ProviderQrPairingStatus.RECEIVING
    val message = pairingState.message ?: stringResource(R.string.setup_phone_pairing_body)
    val sameWifiNotice = stringResource(R.string.setup_phone_pairing_same_wifi)

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = BrowseShapes.Control,
        // Filled card, no stroke: the active state is carried by the status chip label. The card uses
        // canvas so the surfaceElevated secondary button inside it stays visible at rest. Light themes
        // keep canvas next to surfaceElevated, so there the card takes the panel surface instead.
        colors = SurfaceDefaults.colors(
            containerColor = if (BrowseColors.current.isLight) BrowseColors.Surface else BrowseColors.Canvas
        )
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = stringResource(R.string.setup_phone_pairing_title),
                        style = MaterialTheme.typography.titleMedium,
                        color = BrowseColors.TextPrimary
                    )
                    Text(
                        text = message,
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary
                    )
                }
                PairingStatusChip(
                    isError = pairingState.status == ProviderQrPairingStatus.ERROR,
                    label = when (pairingState.status) {
                        ProviderQrPairingStatus.IDLE -> stringResource(R.string.setup_phone_pairing_idle)
                        ProviderQrPairingStatus.READY -> stringResource(R.string.setup_phone_pairing_ready)
                        ProviderQrPairingStatus.RECEIVING -> stringResource(R.string.setup_phone_pairing_receiving)
                        ProviderQrPairingStatus.COMPLETE -> stringResource(R.string.setup_phone_pairing_complete)
                        ProviderQrPairingStatus.ERROR -> stringResource(R.string.setup_phone_pairing_error)
                    }
                )
            }

            pairingState.qrBitmap?.let { bitmap ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Image(
                        bitmap = bitmap.asImageBitmap(),
                        contentDescription = stringResource(R.string.setup_phone_pairing_qr_description),
                        modifier = Modifier
                            .size(156.dp)
                            .background(Color.White, BrowseShapes.Artwork)
                            .padding(8.dp)
                    )
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        // The manager reports this notice as the header message while a session is ready.
                        if (pairingState.status == ProviderQrPairingStatus.READY && pairingState.expiresAtMs > 0L) {
                            PairingTimeLeft(pairingState.expiresAtMs)
                        }
                        if (message != sameWifiNotice) {
                            Text(
                                text = sameWifiNotice,
                                style = MaterialTheme.typography.bodyMedium,
                                color = OnBackground
                            )
                        }
                        Text(
                            text = stringResource(R.string.setup_phone_pairing_security_warning),
                            style = MaterialTheme.typography.bodySmall,
                            color = BrowseColors.Live
                        )
                        pairingState.url?.let { url ->
                            Text(
                                text = url,
                                style = MaterialTheme.typography.bodySmall,
                                color = BrowseColors.TextPrimary,
                                maxLines = 3
                            )
                        }
                    }
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(modifier = Modifier.weight(1f)) {
                    SmallActionButton(
                        text = if (isActive) {
                            stringResource(R.string.setup_phone_pairing_restart)
                        } else {
                            stringResource(R.string.setup_phone_pairing_start)
                        },
                        onClick = onStart
                    )
                }
                if (isActive) {
                    Box(modifier = Modifier.weight(1f)) {
                        SmallActionButton(
                            text = stringResource(R.string.setup_phone_pairing_stop),
                            onClick = onStop
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PairingTimeLeft(expiresAtMs: Long) {
    var secondsLeft by remember(expiresAtMs) {
        mutableLongStateOf(pairingSecondsLeft(expiresAtMs, System.currentTimeMillis()))
    }
    LaunchedEffect(expiresAtMs) {
        while (secondsLeft > 0L) {
            delay(1_000L)
            secondsLeft = pairingSecondsLeft(expiresAtMs, System.currentTimeMillis())
        }
    }
    Text(
        text = stringResource(R.string.setup_phone_pairing_time_left, DateUtils.formatElapsedTime(secondsLeft)),
        style = MaterialTheme.typography.bodyMedium,
        color = BrowseColors.TextPrimary
    )
}

/** Status chip: tonal fill, no stroke at rest; the label (plus a warning icon on error) carries the state. */
@Composable
private fun PairingStatusChip(label: String, isError: Boolean) {
    val spacing = LocalAppSpacing.current
    Row(
        modifier = Modifier
            .background(BrowseColors.SurfaceAccent, RoundedCornerShape(spacing.xs))
            .padding(horizontal = spacing.sm, vertical = spacing.xs / 2),
        horizontalArrangement = Arrangement.spacedBy(spacing.xs / 2),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (isError) {
            Icon(
                imageVector = Icons.Default.Warning,
                contentDescription = null,
                modifier = Modifier.size(spacing.md),
                tint = BrowseColors.TextPrimary
            )
        }
        Text(text = label, style = MaterialTheme.typography.labelMedium, color = BrowseColors.TextPrimary)
    }
}
