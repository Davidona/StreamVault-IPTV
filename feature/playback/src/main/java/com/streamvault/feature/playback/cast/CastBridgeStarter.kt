package com.streamvault.feature.playback.cast

import android.util.Log
import com.streamvault.player.castbridge.CastAudioBridge
import com.streamvault.player.castbridge.CastBridgeRequest
import com.streamvault.player.castbridge.CastBridgeSession
import com.streamvault.player.castbridge.CastBridgeState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Starts and ends the phone's converted stream together with the foreground service that keeps it
 * alive. Call on the main thread.
 */
internal class CastBridgeStarter(
    private val audioBridge: CastAudioBridge,
    private val mediaServer: CastMediaServer,
    private val foreground: CastBridgeForegroundController
) {
    /** A converted stream that is ready for the receiver at [url]. */
    class Started(val session: CastBridgeSession, val url: String, val owner: Any)

    /** The stream the service runs for. A cancelled start must not stop the service of the next one. */
    private var foregroundOwner: Any? = null

    /** Null when the stream cannot be converted; nothing is left running then, also when cancelled. */
    suspend fun start(request: CastBridgeRequest, receiverName: String?): Started? {
        val owner = Any()
        foregroundOwner = owner
        // Before the conversion, which takes seconds: the user can lock the phone meanwhile, and
        // Android refuses to start the service from the background.
        foreground.start(receiverName)
        var session: CastBridgeSession? = null
        var started: Started? = null
        try {
            val opened = audioBridge.start(request).also { session = it }
            val url = withContext(Dispatchers.IO) { mediaServer.publishBridge(opened) } ?: run {
                Log.w(TAG, "No local network address for the Cast audio bridge")
                return null
            }
            val outcome = withTimeoutOrNull(BRIDGE_READY_TIMEOUT_MS) {
                opened.state.first { it !is CastBridgeState.Starting }
            }
            if (outcome != CastBridgeState.Ready) {
                Log.w(TAG, "Cast audio bridge did not start: $outcome")
                return null
            }
            return Started(opened, url, owner).also { started = it }
        } finally {
            if (started == null) {
                session?.let(::end)
                stopForeground(owner)
            }
        }
    }

    fun release(started: Started) {
        end(started.session)
        stopForeground(started.owner)
    }

    private fun end(session: CastBridgeSession) {
        mediaServer.unpublishBridge(session)
        session.stop()
    }

    private fun stopForeground(owner: Any) {
        if (foregroundOwner !== owner) return
        foregroundOwner = null
        foreground.stop()
    }

    private companion object {
        const val TAG = "CastBridgeStarter"

        /** The bridge gives up on its own after 25 s; this only guards against a lost state. */
        const val BRIDGE_READY_TIMEOUT_MS = 35_000L
    }
}
