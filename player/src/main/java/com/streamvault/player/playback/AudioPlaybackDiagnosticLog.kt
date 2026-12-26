package com.streamvault.player.playback

import android.os.SystemClock
import android.util.Log

internal const val AUDIO_DIAGNOSTIC_LOG_TAG = "StreamVaultAudio"
private const val DEFAULT_MAX_DIAGNOSTIC_ENTRIES = 30

internal data class AudioDiagnosticEntry(
    val elapsedMs: Long,
    val event: String,
    val route: String,
    val rawPcmCh: Int,
    val cappedPcmCh: Int,
    val mode: String,
    val mime: String,
    val renderer: String,
    val trackConfig: String,
    val sessionId: Int,
    val audioFocus: Boolean,
    val volume: Float,
    val watchdogVerdict: String,
    val escalationLevel: String
) {
    fun toLogLine(): String =
        "t=${elapsedMs}ms event=$event route=$route pcm=${rawPcmCh}->${cappedPcmCh} " +
            "mode=$mode mime=$mime renderer=$renderer track=$trackConfig " +
            "session=$sessionId focus=$audioFocus vol=$volume " +
            "verdict=$watchdogVerdict level=$escalationLevel"
}

/**
 * Local-only ring buffer of recent audio pipeline transitions for Logcat and support snapshots.
 * Holds no URLs, identifiers, or network telemetry.
 */
internal class AudioPlaybackDiagnosticLog(
    private val maxEntries: Int = DEFAULT_MAX_DIAGNOSTIC_ENTRIES,
    private val nowMs: () -> Long = SystemClock::elapsedRealtime,
    private val logWriter: (String) -> Unit = { line ->
        runCatching { Log.i(AUDIO_DIAGNOSTIC_LOG_TAG, line) }
    }
) {
    private val lock = Any()
    private val entries = ArrayDeque<AudioDiagnosticEntry>(maxEntries.coerceAtLeast(1))

    fun record(
        event: String,
        route: String,
        rawPcmCh: Int,
        cappedPcmCh: Int,
        mode: String,
        mime: String,
        renderer: String,
        trackConfig: String,
        sessionId: Int,
        audioFocus: Boolean,
        volume: Float,
        watchdogVerdict: String,
        escalationLevel: String
    ) {
        val entry = AudioDiagnosticEntry(
            elapsedMs = nowMs(),
            event = event,
            route = route,
            rawPcmCh = rawPcmCh,
            cappedPcmCh = cappedPcmCh,
            mode = mode,
            mime = mime,
            renderer = renderer,
            trackConfig = trackConfig,
            sessionId = sessionId,
            audioFocus = audioFocus,
            volume = volume,
            watchdogVerdict = watchdogVerdict,
            escalationLevel = escalationLevel
        )
        synchronized(lock) {
            if (entries.size >= maxEntries) {
                entries.removeFirst()
            }
            entries.addLast(entry)
        }
        logWriter(entry.toLogLine())
    }

    fun snapshot(): List<AudioDiagnosticEntry> = synchronized(lock) { entries.toList() }

    fun formatForSupportSnapshot(): String = buildString {
        val current = snapshot()
        appendLine("audioDiagnosticEvents=${current.size}")
        for (entry in current) {
            appendLine(entry.toLogLine())
        }
    }

    fun clear() = synchronized(lock) { entries.clear() }
}
