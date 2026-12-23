package com.streamvault.player.playback

/**
 * One Java-heap budget for media buffering, shared by the player load control and the in-memory
 * timeshift backend so the two cannot together claim most of the heap (PLAYER-09).
 *
 * The shared pool is a third of the heap. The remainder is left for Compose, image bitmaps,
 * thumbnails, EPG data, the preload window and decoder bookkeeping.
 *
 * - Without memory timeshift the load control may use [loadControlBytes] (half the heap, as before,
 *   capped by the caller), because nothing else is drawing on the pool.
 * - With memory timeshift active the pool is split evenly: [memoryTimeshiftBytes] for the rolling
 *   window and [loadControlBytes] for the buffer. There is deliberately no minimum floor on the
 *   window: a floor above its share is what let the two exceed the pool on small heaps.
 */
internal object MediaMemoryBudget {
    fun sharedPoolBytes(heapBytes: Long): Long = heapBytes / 3

    fun memoryTimeshiftBytes(heapBytes: Long): Long = sharedPoolBytes(heapBytes) / 2

    fun loadControlBytes(heapBytes: Long, memoryTimeshiftActive: Boolean): Long =
        if (memoryTimeshiftActive) sharedPoolBytes(heapBytes) - memoryTimeshiftBytes(heapBytes)
        else heapBytes / 2

    /** Segments the Cast converter keeps for the TV; the app does not ask for a large heap. */
    fun castBridgeBytes(heapBytes: Long): Long = minOf(96L * 1024 * 1024, heapBytes / 4)
}
