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
 * Singleton record of the live provider connections the app's players hold: the one foreground live
 * playback ([current]) and the side players (live preview, split-screen tiles), one entry per player.
 *
 * The player registers when it prepares a live channel and clears when it stops, switches or is released.
 *
 * Recording capture engines use it to (a) build their request from the player's exact stream and
 * (b) hand over: a recording of channel X that is reading from its own connection registers a
 * [registerDirectConnection] release callback; when the player registers a session for X the callback
 * is invoked synchronously inside [register], before the player opens its upstream, so only one
 * connection to the provider exists. The recording then attaches to the player's [LivePlaybackByteTap].
 *
 * Side players only count ([playerConnections]); recordings never read through [current] for them. A
 * side player that can be stopped for something the user asked for (the preview) says so through its
 * yield callback, see [yieldPreviews].
 */
@Singleton
class LivePlaybackSessionRegistry @Inject constructor() {
    private class DirectEntry(
        val identity: LivePlaybackIdentity,
        val kind: LivePlaybackStreamKind,
        val release: (LivePlaybackSession) -> Unit
    )

    private class SideEntry(
        val identity: LivePlaybackIdentity,
        val isOpen: () -> Boolean,
        val onYield: () -> (() -> Unit)?
    )

    private val lock = Any()
    private val sideConnections = LinkedHashMap<Any, SideEntry>()
    private var owner: Any? = null
    private var pausedCheck: () -> Boolean = { false }
    private var nextEntryId = 1L
    private val directConnections = LinkedHashMap<Long, DirectEntry>()
    private val state = MutableStateFlow<LivePlaybackSession?>(null)

    /** The foreground live session, or null when no live channel is playing. */
    val current: StateFlow<LivePlaybackSession?> = state.asStateFlow()

    fun currentFor(identity: LivePlaybackIdentity): LivePlaybackSession? =
        state.value?.takeIf { it.identity == identity }

    /**
     * True while the foreground player has [identity] open but is paused. Once its buffer is full it
     * reads nothing more, so a recording that reads along gets nothing either.
     */
    fun isPaused(identity: LivePlaybackIdentity): Boolean {
        val check = synchronized(lock) { pausedCheck.takeIf { state.value?.identity == identity } }
        return check?.invoke() == true
    }

    /** True while a recording of [identity] is running, on its own connection or on the player's bytes. */
    fun isRecording(identity: LivePlaybackIdentity): Boolean =
        synchronized(lock) { directConnections.values.any { it.identity == identity } }

    /**
     * Publishes [session] as the foreground live playback, owned by [owner] (the player engine).
     * Call before the player opens its upstream. Release callbacks of matching recordings run on the
     * calling thread and must not block.
     *
     * @param alreadyOpen the player has its connection already, so a recording keeps its own: moving
     * it over in the middle of the stream could only cost it data
     * @param isPaused whether the player is paused now; called from any thread, see [isPaused]
     */
    fun register(
        owner: Any,
        session: LivePlaybackSession,
        alreadyOpen: Boolean = false,
        isPaused: () -> Boolean = { false }
    ) {
        val toRelease = synchronized(lock) {
            // A side player that becomes the foreground one stays one connection, never none.
            sideConnections.remove(owner)
            this.owner = owner
            pausedCheck = isPaused
            state.value = session
            if (alreadyOpen) {
                emptyList()
            } else {
                directConnections.values.filter { it.identity == session.identity && it.kind == session.streamKind }
            }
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
            pausedCheck = { false }
            state.value = session
        }
    }

    /**
     * Records that the side player [owner] holds a connection to [identity], replacing what it held
     * before (also the foreground session, if it was [owner]'s). Release it with [clear].
     *
     * @param isOpen false while the player has given its connection up without saying so (a failure)
     * @param onYield the callback that stops this player for a recording, or null when it must not be stopped
     */
    fun holdSide(
        owner: Any,
        identity: LivePlaybackIdentity,
        isOpen: () -> Boolean = { true },
        onYield: () -> (() -> Unit)? = { null }
    ) {
        synchronized(lock) {
            sideConnections[owner] = SideEntry(identity, isOpen, onYield)
            if (this.owner === owner) {
                this.owner = null
                state.value = null
            }
        }
    }

    /**
     * Connections of [providerId] that players hold now, the foreground one included, not counting
     * [except]'s. Recordings are not players and are counted by the recording manager.
     */
    fun playerConnections(providerId: Long, except: Any? = null): Int = synchronized(lock) {
        val foreground = state.value?.identity?.providerId == providerId && owner !== except
        sideConnections.count { (key, entry) ->
            key !== except && entry.identity.providerId == providerId && entry.isOpen()
        } + if (foreground) 1 else 0
    }

    /** How many of [playerConnections] belong to players that [yieldPreviews] would stop. */
    fun previewConnections(providerId: Long): Int = synchronized(lock) {
        sideConnections.values.count {
            it.identity.providerId == providerId && it.isOpen() && it.onYield() != null
        }
    }

    /**
     * Stops the previews of [providerId] to free their connections. They stop counting at once; the
     * callbacks run on the calling thread and must not block.
     */
    fun yieldPreviews(providerId: Long) {
        val callbacks = synchronized(lock) {
            val yielding = sideConnections.entries.mapNotNull { (key, entry) ->
                entry.onYield()?.takeIf { entry.identity.providerId == providerId }?.let { key to it }
            }
            yielding.forEach { (key, _) -> sideConnections.remove(key) }
            yielding.map { it.second }
        }
        callbacks.forEach { runCatching { it() } }
    }

    /**
     * Releases what [owner] holds. A different owner's (newer) session is untouched.
     */
    fun clear(owner: Any) {
        synchronized(lock) {
            sideConnections.remove(owner)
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
