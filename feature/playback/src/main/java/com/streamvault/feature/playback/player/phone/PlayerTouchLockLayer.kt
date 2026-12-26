package com.streamvault.feature.playback.player.phone

import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import com.streamvault.core.ui.design.LocalAppSpacing
import com.streamvault.feature.playback.R
import kotlinx.coroutines.delay

/** How long the unlock button stays after a tap on a locked player. */
private const val UnlockButtonVisibleMs = 3_000L

/**
 * The touch lock. Place it above every overlay drawn on the video: it takes all touches, so nothing under it reacts,
 * and shows the unlock button after a tap or a Back press (see [PlayerPhoneState.showUnlockButton]).
 */
@Composable
internal fun PlayerTouchLockLayer(state: PlayerPhoneState, onUnlock: () -> Unit, modifier: Modifier = Modifier) {
    val requestsBefore = remember { state.unlockRequests }
    val requests = state.unlockRequests
    var buttonVisible by remember { mutableStateOf(false) }
    LaunchedEffect(requests) {
        if (requests > requestsBefore) {
            buttonVisible = true
            delay(UnlockButtonVisibleMs)
            buttonVisible = false
        }
    }
    Box(
        modifier = modifier
            .fillMaxSize()
            .pointerInput(state) { detectTapGestures { state.showUnlockButton() } },
    ) {
        if (buttonVisible) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .playerPhoneSafeArea()
                    .padding(bottom = LocalAppSpacing.current.md),
            ) {
                PlayerPhoneIconButton(
                    icon = Icons.Filled.LockOpen,
                    contentDescription = stringResource(R.string.player_phone_unlock),
                    onClick = {
                        state.locked = false
                        onUnlock()
                    },
                )
            }
        }
    }
}
