package com.streamvault.domain.util

import com.streamvault.domain.model.LivePlaybackIdentity
import com.streamvault.domain.model.PlaybackTransportPolicy
import java.io.Closeable
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Stream container of the live request the foreground player pulls from the provider. */
enum class LivePlaybackStreamKind { MPEG_TS, HLS, OTHER }

/**
 * The exact upstream request of the foreground live playback. A recording of the same channel built
 * from these fields produces the same [LivePlaybackByteTap] fingerprint as the player, so it reads the
 * player's bytes instead of opening a second provider connection.
 */
data class LivePlaybackSession(
    val identity: LivePlaybackIdentity,
    val url: String,
    val headers: Map<String, String> = emptyMap(),
    val userAgent: String? = null,
    val playbackTransportPolicy: PlaybackTransportPolicy? = null,
    val allowInvalidSsl: Boolean = false,
    val proxyHost: String = "",
    val proxyPort: Int? = null,
    val streamKind: LivePlaybackStreamKind = LivePlaybackStreamKind.OTHER,
    val expirationTime: Long? = null,
    /** False when a recording of the same channel cannot read these bytes and needs its own connection. */
    val shareable: Boolean = true
) {
    /** Request headers as sent upstream (User-Agent folded in), identical to what the player sends. */
    val requestHeaders: Map<String, String>
        get() = effectiveHttpRequestProperties(headers, userAgent)

    /** Tap key for this request; equals the fingerprint the player publishes under. */
    fun requestFingerprint(): String = livePlaybackRequestFingerprint(url, requestHeaders)

    // URL and headers can carry provider credentials.
    override fun toString(): String = "LivePlaybackSession(identity=$identity, kind=$streamKind)"
}

/**
 * Singleton record of the one foreground live playback (preload and multiview players never register).
 * The player registers when it prepares a live channel and clears when it stops, switches or is released.
 *
 * Recording capture engines use it to (a) build their request from the player's exact stream and
 * (b) hand over: a recording of channel X that is reading from its own connection registers a
 * [registerDirectConnection] release callback; when the player registers a session for X the callback
 * is invoked synchronously inside [register], before the player opens its upstream, so only one
 * connection to the provider exists. The recording then attaches to the player's [LivePlaybackByteTap].
 */
@Singleton
class LivePlaybackSessionRegistry @Inject constructor() {
    private class DirectEntry(
        val identity: LivePlaybackIdentity,
        val kind: LivePlaybackStreamKind,
        val release: (LivePlaybackSession) -> Unit
    )

    private val lock = Any()
    private var owner: Any? = null
    private var nextEntryId = 1L
    private val directConnections = LinkedHashMap<Long, DirectEntry>()
    private val state = MutableStateFlow<LivePlaybackSession?>(null)

    /** The foreground live session, or null when no live channel is playing. */
    val current: StateFlow<LivePlaybackSession?> = state.asStateFlow()

    fun currentFor(identity: LivePlaybackIdentity): LivePlaybackSession? =
        state.value?.takeIf { it.identity == identity }

    /** True while a recording of [identity] is running, on its own connection or on the player's bytes. */
    fun isRecording(identity: LivePlaybackIdentity): Boolean =
        synchronized(lock) { directConnections.values.any { it.identity == identity } }

    /**
     * Publishes [session] as the foreground live playback, owned by [owner] (the player engine).
     * Call before the player opens its upstream. Release callbacks of matching recordings run on the
     * calling thread and must not block.
     */
    fun register(owner: Any, session: LivePlaybackSession) {
        val toRelease = synchronized(lock) {
            this.owner = owner
            state.value = session
            directConnections.values.filter { it.identity == session.identity && it.kind == session.streamKind }
        }
        toRelease.forEach { entry -> runCatching { entry.release(session) } }
    }

    /**
     * Publishes a provider connection to the live channel that is open besides a player's, only while
     * nothing else is registered. It releases no recording's connection. End it with [clear].
     */
    fun registerIfIdle(owner: Any, session: LivePlaybackSession) {
        synchronized(lock) {
            if (state.value != null && this.owner !== owner) return
            this.owner = owner
            state.value = session
        }
    }

    /** Clears the session if [owner] registered it; a different owner's (newer) session is untouched. */
    fun clear(owner: Any) {
        synchronized(lock) {
            if (this.owner === owner) {
                this.owner = null
                state.value = null
            }
        }
    }

    /**
     * Declares that a recording of [identity] is reading [kind] bytes over its own connection.
     * [release] is invoked (once per matching [register]) when the player starts the same channel and
     * must close that connection without blocking. If a matching session is already registered,
     * [release] runs immediately. Close the returned handle when the direct connection ends.
     */
    fun registerDirectConnection(
        identity: LivePlaybackIdentity,
        kind: LivePlaybackStreamKind,
        release: (LivePlaybackSession) -> Unit
    ): Closeable {
        val entry = DirectEntry(identity, kind, release)
        val id: Long
        val existing: LivePlaybackSession?
        synchronized(lock) {
            id = nextEntryId++
            directConnections[id] = entry
            existing = state.value?.takeIf { it.identity == identity && it.streamKind == kind }
        }
        existing?.let { runCatching { release(it) } }
        return Closeable { synchronized(lock) { directConnections.remove(id) } }
    }
}
