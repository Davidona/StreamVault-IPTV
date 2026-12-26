package com.streamvault.player.castbridge

import com.streamvault.player.playback.MediaMemoryBudget

/**
 * VOD: whether production must restart to make [index], which the store does not hold. Production
 * only moves forwards from [producingIndex], so an earlier segment (never made, or evicted) will not
 * come by itself; one up to [waitAhead] further on will. Retries and neighbours of the segment a
 * restart began at are at or after [producingIndex], so they wait instead of restarting again.
 */
internal fun needsVodProductionRestart(index: Int, producingIndex: Int, waitAhead: Int): Boolean =
    index < producingIndex || index > producingIndex + waitAhead

/**
 * Holds the bridge's init and media segments for the receiver. The pipeline writes on the
 * playback thread; the LAN server reads on its own threads, waiting briefly for a segment that is
 * about to be made.
 */
internal class CastBridgeSegmentStore(
    private val mode: Mode,
    private val nowMs: () -> Long = System::currentTimeMillis
) {
    sealed interface Mode {
        data class Live(
            // Long enough to pause on the TV for a while; [maxBytes] shortens it for heavy streams.
            val windowSegments: Int = 90,
            val maxBytes: Long = MediaMemoryBudget.castBridgeBytes(Runtime.getRuntime().maxMemory()),
            val waitMs: Long = 6_000L
        ) : Mode

        data class Vod(
            val totalDurationUs: Long,
            val segmentDurationUs: Long = 6_000_000L,
            val maxBytes: Long = MediaMemoryBudget.castBridgeBytes(Runtime.getRuntime().maxMemory()),
            val waitMs: Long = 12_000L
        ) : Mode
    }

    private class LiveSegment(val entry: LivePlaylistEntry, val bytes: ByteArray)

    private val lock = Object()
    private val inits = HashMap<Int, ByteArray>()
    private val live = ArrayDeque<LiveSegment>()
    private var nextSequence = 0L
    private var discontinuitySequence = 0L
    private var targetDurationSeconds = 1
    private val vod = HashMap<Int, ByteArray>()
    private var vodInit: ByteArray? = null
    private var closed = false

    /** VOD: the segment the receiver asked for last, or -1. */
    @Volatile
    var lastRequestedVodIndex: Int = -1
        private set

    /** VOD: where the receiver will start, before it has asked for anything. */
    fun anchorVod(index: Int) {
        if (lastRequestedVodIndex < 0) lastRequestedVodIndex = index
    }

    /** VOD: called (on a server thread) for each segment request, before waiting for it. */
    @Volatile
    var onVodSegmentRequested: ((Int) -> Unit)? = null

    /** VOD: the segment being made now: the one after the last stored since the last (re)start. */
    @Volatile
    var vodProducingIndex: Int = 0
        private set

    /** VOD: production (re)starts at segment [index]. */
    fun startVodProductionAt(index: Int) = synchronized(lock) { vodProducingIndex = index }

    val liveSegmentCount: Int get() = synchronized(lock) { live.size }

    fun putInit(initId: Int, bytes: ByteArray) = synchronized(lock) {
        when (mode) {
            is Mode.Live -> inits[initId] = bytes
            is Mode.Vod -> vodInit = bytes
        }
        lock.notifyAll()
    }

    /** Adds the next live segment and returns its media sequence number. */
    fun addLiveSegment(initId: Int, durationUs: Long, discontinuity: Boolean, bytes: ByteArray): Long =
        synchronized(lock) {
            val liveMode = mode as? Mode.Live ?: error("not a live store")
            val sequence = nextSequence++
            live.addLast(LiveSegment(LivePlaylistEntry(sequence, initId, durationUs, discontinuity), bytes))
            targetDurationSeconds = maxOf(targetDurationSeconds, hlsTargetDurationSeconds(durationUs))
            while (live.size > liveMode.windowSegments ||
                (live.size > 2 && live.sumOf { it.bytes.size.toLong() } > liveMode.maxBytes)
            ) {
                val evicted = live.removeFirst()
                if (evicted.entry.discontinuity) discontinuitySequence++
            }
            val usedInits = live.map { it.entry.initId }.toSet()
            inits.keys.retainAll { it in usedInits || it == initId }
            lock.notifyAll()
            sequence
        }

    fun putVodSegment(index: Int, bytes: ByteArray) = synchronized(lock) {
        val vodMode = mode as? Mode.Vod ?: error("not a VOD store")
        vod[index] = bytes
        vodProducingIndex = index + 1
        evictVod(vodMode, keepIndex = index)
        lock.notifyAll()
    }

    fun hasVodSegment(index: Int): Boolean = synchronized(lock) { index in vod }

    /** VOD: how many segments from the last requested one onwards are already made, in a row. */
    fun vodSegmentsReadyAhead(): Int = synchronized(lock) {
        val from = lastRequestedVodIndex.coerceAtLeast(0)
        var count = 0
        while (from + count in vod) count++
        count
    }

    fun playlist(): String? = synchronized(lock) {
        when (mode) {
            is Mode.Live -> if (live.isEmpty()) null else buildLivePlaylist(
                entries = live.map { it.entry },
                discontinuitySequence = discontinuitySequence,
                targetDurationSeconds = targetDurationSeconds
            )
            is Mode.Vod -> buildVodPlaylist(mode.totalDurationUs, mode.segmentDurationUs)
        }
    }

    fun read(name: String): CastBridgeResource? {
        if (name == BRIDGE_PLAYLIST_NAME) {
            return playlist()?.let { CastBridgeResource(it.toByteArray(Charsets.UTF_8), CONTENT_TYPE_PLAYLIST) }
        }
        return when (mode) {
            is Mode.Live -> readLive(name, mode)
            is Mode.Vod -> readVod(name, mode)
        }
    }

    fun close() = synchronized(lock) {
        closed = true
        inits.clear()
        live.clear()
        vod.clear()
        vodInit = null
        lock.notifyAll()
    }

    private fun readLive(name: String, liveMode: Mode.Live): CastBridgeResource? {
        LIVE_INIT.matchEntire(name)?.let { match ->
            val id = match.groupValues[1].toIntOrNull() ?: return null
            return synchronized(lock) { inits[id] }?.let { CastBridgeResource(it, CONTENT_TYPE_INIT) }
        }
        val sequence = LIVE_SEGMENT.matchEntire(name)?.groupValues?.get(1)?.toLongOrNull() ?: return null
        val bytes = waitFor(liveMode.waitMs) {
            when {
                sequence >= nextSequence + 1 -> WaitResult.Missing // more than one ahead: never asked for
                sequence == nextSequence -> WaitResult.Pending
                else -> live.firstOrNull { it.entry.sequence == sequence }?.bytes
                    ?.let { WaitResult.Found(it) } ?: WaitResult.Missing
            }
        }
        return bytes?.let { CastBridgeResource(it, CONTENT_TYPE_SEGMENT) }
    }

    private fun readVod(name: String, vodMode: Mode.Vod): CastBridgeResource? {
        if (name == BRIDGE_VOD_INIT_NAME) {
            return waitFor(vodMode.waitMs) { vodInit?.let { WaitResult.Found(it) } ?: WaitResult.Pending }
                ?.let { CastBridgeResource(it, CONTENT_TYPE_INIT) }
        }
        val index = VOD_SEGMENT.matchEntire(name)?.groupValues?.get(1)?.toIntOrNull() ?: return null
        if (index < 0 || index >= vodSegmentCount(vodMode.totalDurationUs, vodMode.segmentDurationUs)) return null
        lastRequestedVodIndex = index
        onVodSegmentRequested?.invoke(index)
        val bytes = waitFor(vodMode.waitMs) {
            vod[index]?.let { WaitResult.Found(it) } ?: WaitResult.Pending
        }
        synchronized(lock) { evictVod(vodMode, keepIndex = index) }
        return bytes?.let { CastBridgeResource(it, CONTENT_TYPE_SEGMENT) }
    }

    private sealed interface WaitResult {
        class Found(val bytes: ByteArray) : WaitResult
        data object Pending : WaitResult
        data object Missing : WaitResult
    }

    private fun waitFor(timeoutMs: Long, check: () -> WaitResult): ByteArray? = synchronized(lock) {
        val deadline = nowMs() + timeoutMs
        while (!closed) {
            when (val result = check()) {
                is WaitResult.Found -> return result.bytes
                WaitResult.Missing -> return null
                WaitResult.Pending -> {
                    val remaining = deadline - nowMs()
                    if (remaining <= 0) return null
                    lock.wait(remaining)
                }
            }
        }
        null
    }

    /** Keeps segments near what the receiver plays, within the byte budget. */
    private fun evictVod(vodMode: Mode.Vod, keepIndex: Int) {
        val anchor = lastRequestedVodIndex.takeIf { it >= 0 } ?: keepIndex
        vod.keys.removeAll { it < anchor - VOD_KEEP_BEHIND }
        var total = vod.values.sumOf { it.size.toLong() }
        while (total > vodMode.maxBytes && vod.size > 1) {
            val farthest = vod.keys.filter { it != keepIndex }.maxByOrNull { kotlin.math.abs(it - anchor) } ?: break
            total -= vod.remove(farthest)?.size ?: 0
        }
    }

    companion object {
        const val CONTENT_TYPE_PLAYLIST = "application/vnd.apple.mpegurl"
        const val CONTENT_TYPE_INIT = "video/mp4"
        const val CONTENT_TYPE_SEGMENT = "video/iso.segment"
        private const val VOD_KEEP_BEHIND = 2
        private val LIVE_INIT = Regex("init-(\\d{1,9})\\.mp4")
        private val LIVE_SEGMENT = Regex("live-(\\d{1,18})\\.m4s")
        private val VOD_SEGMENT = Regex("vod-(\\d{1,9})\\.m4s")
    }
}
