package com.streamvault.feature.playback.player

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.streamvault.player.PlayerError
import com.streamvault.player.PlayerErrorReason
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow

/** Only failures to reach the server can be cured by the network coming back. */
internal fun isCuredByNetworkReturn(error: PlayerError?): Boolean =
    error is PlayerError.NetworkError && error.reason in setOf(
        PlayerErrorReason.NETWORK,
        PlayerErrorReason.TIMEOUT,
        PlayerErrorReason.SERVER_NOT_FOUND,
        PlayerErrorReason.CONNECT_FAILED
    )

/** Reports each change from no working network to a working one. */
internal class NetworkReturnDetector(initiallyUsable: Boolean) {
    private var usable = initiallyUsable

    fun returned(nowUsable: Boolean): Boolean {
        val returned = nowUsable && !usable
        usable = nowUsable
        return returned
    }
}

/**
 * Listens while [active], and only while the screen is started: a viewer who left, or stopped
 * playback from the notification, must not get it back.
 */
@Composable
internal fun RetryOnNetworkReturn(active: Boolean, onRetry: () -> Unit) {
    val context = LocalContext.current.applicationContext
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val retry by rememberUpdatedState(onRetry)
    LaunchedEffect(active, lifecycle) {
        if (!active) return@LaunchedEffect
        val manager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            val detector = NetworkReturnDetector(
                initiallyUsable = manager.activeNetwork?.let(manager::getNetworkCapabilities).isUsable()
            )
            manager.usableNetworkChanges().collect { usable ->
                if (detector.returned(usable)) retry()
            }
        }
    }
}

private fun NetworkCapabilities?.isUsable(): Boolean =
    this?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true

private fun ConnectivityManager.usableNetworkChanges(): Flow<Boolean> = callbackFlow {
    val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
            trySend(networkCapabilities.isUsable())
        }

        override fun onLost(network: Network) {
            trySend(false)
        }
    }
    val registered = runCatching { registerDefaultNetworkCallback(callback) }.isSuccess
    awaitClose { if (registered) runCatching { unregisterNetworkCallback(callback) } }
}
