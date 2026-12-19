package com.streamvault.app.castbridge

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.streamvault.domain.model.StreamInfo
import com.streamvault.feature.playback.cast.CastBridgeForegroundController
import com.streamvault.feature.playback.cast.CastMediaServer
import com.streamvault.player.castbridge.CastAudioBridge
import com.streamvault.player.castbridge.CastBridgeRequest
import com.streamvault.player.castbridge.CastBridgeSession
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent

@EntryPoint
@InstallIn(SingletonComponent::class)
interface DebugCastBridgeEntryPoint {
    fun castAudioBridge(): CastAudioBridge
    fun castMediaServer(): CastMediaServer
    fun castBridgeForeground(): CastBridgeForegroundController
}

/**
 * Debug-only harness for the Cast audio bridge (docs/CAST_AUDIO_TRANSCODING.md): starts the
 * phone-side conversion for a URL and serves it on a fixed port and token, so the converted HLS
 * stream can be checked from the host without a Chromecast.
 *
 * adb shell am broadcast -n com.streamvault.app.debug/com.streamvault.app.castbridge.DebugCastBridgeReceiver \
 *     --es action start --es url http://10.0.2.2:8080/live.ts --ez live true
 * `--es action dump` logs every thread's stack. `--es action probe --ei seconds 130` fetches the
 * stream over loopback like a receiver and logs its progress (no adb traffic during the run).
 * VOD: `--ez live false --el duration_ms 600000 [--el start_ms 120000]`. Stop: `--es action stop`.
 * Then `adb forward tcp:18090 tcp:18090` and open http://127.0.0.1:18090/cast-media/debug/index.m3u8.
 *
 * Guarded by android.permission.DUMP, so only adb (the shell user) can send it.
 */
class DebugCastBridgeReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.getStringExtra(EXTRA_ACTION) == ACTION_PROBE) {
            val seconds = intent.getIntExtra(EXTRA_SECONDS, 130).coerceIn(10, 900)
            Thread({ probe(context, seconds) }, "debug-cast-bridge-probe").start()
            return
        }
        if (intent.getStringExtra(EXTRA_ACTION) == ACTION_DUMP) {
            // Thread stacks, for a stalled conversion on a device without root.
            Thread.getAllStackTraces().forEach { (thread, stack) ->
                Log.i(TAG, "thread ${thread.name} state=${thread.state}\n" + stack.take(25).joinToString("\n") { "    at $it" })
            }
            return
        }
        val graph = EntryPointAccessors.fromApplication(context.applicationContext, DebugCastBridgeEntryPoint::class.java)
        val server = graph.castMediaServer()
        current?.let { session ->
            server.unpublishBridge(session)
            session.stop()
        }
        current = null
        if (intent.getStringExtra(EXTRA_ACTION) != ACTION_START) {
            graph.castBridgeForeground().stop()
            Log.i(TAG, "stopped")
            return
        }
        val url = intent.getStringExtra(EXTRA_URL).orEmpty()
        if (url.isBlank()) {
            Log.w(TAG, "no url")
            return
        }
        val isLive = intent.getBooleanExtra(EXTRA_LIVE, true)
        val session = graph.castAudioBridge().start(
            CastBridgeRequest(
                streamInfo = StreamInfo(url = url),
                isLive = isLive,
                startPositionMs = intent.getLongExtra(EXTRA_START_MS, 0L),
                durationMs = intent.getLongExtra(EXTRA_DURATION_MS, 0L).takeIf { it > 0L }
            )
        )
        current = session
        // As in a real cast: without the foreground service Android freezes the cached process.
        graph.castBridgeForeground().start(null)
        val pending = goAsync()
        Thread({
            try {
                val playlist = server.publishBridge(
                    session,
                    fixedToken = FIXED_TOKEN,
                    fixedPort = FIXED_PORT,
                    listenOnAllInterfaces = true
                )
                Log.i(TAG, "started live=$isLive playlist=$playlist")
            } finally {
                pending.finish()
            }
        }, "debug-cast-bridge").start()
    }

    /**
     * Plays the receiver's part over loopback, without adb in the loop: polls the playlist every
     * 2 s, downloads each new segment once, logs progress, and writes the init segment plus every
     * fetched segment to files/castbridge-capture.mp4 (pull it with run-as to check it on the host).
     */
    private fun probe(context: Context, seconds: Int) {
        val base = "http://127.0.0.1:$FIXED_PORT/cast-media/$FIXED_TOKEN/"
        val out = java.io.File(context.filesDir, "castbridge-capture.mp4")
        out.delete()
        val fetched = HashSet<String>()
        var initName: String? = null
        var bytes = 0L
        var failures = 0
        val end = System.currentTimeMillis() + seconds * 1_000L
        java.io.FileOutputStream(out).use { capture ->
            while (System.currentTimeMillis() < end) {
                val started = System.currentTimeMillis()
                val playlist = fetch(base + "index.m3u8")?.toString(Charsets.UTF_8)
                if (playlist == null) {
                    failures++
                    Log.w(TAG, "probe playlist failed")
                } else {
                    val sequence = Regex("#EXT-X-MEDIA-SEQUENCE:(\\d+)").find(playlist)?.groupValues?.get(1)
                    val discontinuity = Regex("#EXT-X-DISCONTINUITY-SEQUENCE:(\\d+)").find(playlist)?.groupValues?.get(1)
                    val map = Regex("#EXT-X-MAP:URI=\"([^\"]+)\"").findAll(playlist).lastOrNull()?.groupValues?.get(1)
                    if (map != null && map != initName) {
                        fetch(base + map)?.let { capture.write(it); bytes += it.size; initName = map }
                    }
                    var added = 0
                    playlist.lineSequence().filter { it.endsWith(".m4s") && it !in fetched }.forEach { name ->
                        val body = fetch(base + name)
                        if (body == null) failures++ else {
                            capture.write(body)
                            bytes += body.size
                            fetched += name
                            added++
                        }
                    }
                    Log.i(TAG, "probe seq=$sequence disc=$discontinuity new=$added total=${fetched.size} bytes=$bytes failures=$failures took=${System.currentTimeMillis() - started}ms")
                }
                Thread.sleep((2_000L - (System.currentTimeMillis() - started)).coerceAtLeast(0L))
            }
        }
        Log.i(TAG, "probe done segments=${fetched.size} bytes=$bytes failures=$failures file=${out.name}")
    }

    private fun fetch(url: String): ByteArray? = try {
        val connection = java.net.URL(url).openConnection() as java.net.HttpURLConnection
        connection.connectTimeout = 5_000
        connection.readTimeout = 15_000
        try {
            if (connection.responseCode == 200) connection.inputStream.use { it.readBytes() } else null
        } finally {
            connection.disconnect()
        }
    } catch (error: java.io.IOException) {
        null
    }

    private companion object {
        const val TAG = "DebugCastBridge"
        const val EXTRA_ACTION = "action"
        const val ACTION_START = "start"
        const val ACTION_DUMP = "dump"
        const val ACTION_PROBE = "probe"
        const val EXTRA_SECONDS = "seconds"
        const val EXTRA_URL = "url"
        const val EXTRA_LIVE = "live"
        const val EXTRA_START_MS = "start_ms"
        const val EXTRA_DURATION_MS = "duration_ms"
        const val FIXED_TOKEN = "debug"
        const val FIXED_PORT = 18090

        @Volatile
        var current: CastBridgeSession? = null
    }
}
