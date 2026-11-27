package com.streamvault.player.timeshift

import java.io.File

/**
 * One captured unit of the live rewind buffer (a TS chunk, an HLS or DASH media segment).
 *
 * [referencedFiles] are the files the item needs on disk to play: its own media file (once it
 * has one) plus shared side files such as an HLS/DASH init segment or a localized AES key.
 */
internal interface TimeshiftWindowItem {
    val durationMs: Long
    val sizeBytes: Long
    val referencedFiles: List<File>
}

/**
 * Reference counts for timeshift files. The rolling window holds one reference per retained item
 * and each snapshot lease holds one per item it plays; a file is deleted only when the last
 * reference goes away, so pruning never deletes media an active snapshot still reads.
 */
internal class TimeshiftFileReferences(
    private val deleteFile: (File) -> Unit = { it.delete() }
) {
    private val counts = HashMap<String, Int>()

    @Synchronized
    fun retain(files: Collection<File>) {
        files.forEach { file -> counts.merge(file.absolutePath, 1, Int::plus) }
    }

    @Synchronized
    fun release(files: Collection<File>) {
        files.forEach { file ->
            val key = file.absolutePath
            val remaining = (counts[key] ?: return@forEach) - 1
            if (remaining <= 0) {
                counts.remove(key)
                deleteFile(file)
            } else {
                counts[key] = remaining
            }
        }
    }

    @Synchronized
    fun referenceCount(file: File): Int = counts[file.absolutePath] ?: 0
}

/**
 * A captured media unit backed by a file (disk backend) or an in-memory payload (memory backend,
 * spilled to a file once when a snapshot first needs it). [sharedFiles] are side files such as an
 * init segment or a localized key that several items use.
 */
internal open class TimeshiftMediaItem(
    val id: Long,
    override val durationMs: Long,
    override val sizeBytes: Long,
    file: File?,
    payload: ByteArray?,
    val sharedFiles: List<File> = emptyList()
) : TimeshiftWindowItem {
    @Volatile var file: File? = file
        private set
    @Volatile var payload: ByteArray? = payload
        private set

    override val referencedFiles: List<File> get() = listOfNotNull(file) + sharedFiles

    /** Swaps the in-memory payload for its spilled file (see [TimeshiftRollingWindow.pinSpilledFile]). */
    fun attachSpilledFile(spilled: File) {
        file = spilled
        payload = null
    }
}

/** The items a snapshot plays, pinned until [TimeshiftRollingWindow.release]. */
internal class TimeshiftWindowLease<T : TimeshiftWindowItem>(
    val items: List<T>,
    /** Session-wide captured total at the last item (monotonic, includes pruned media). */
    val capturedEndMs: Long,
    pinnedFiles: List<File>
) {
    private val pinned = pinnedFiles.toMutableList()
    internal val pinnedFiles: List<File> @Synchronized get() = pinned.toList()

    @Synchronized
    internal fun pin(file: File) {
        pinned += file
    }

    val durationMs: Long = items.sumOf { it.durationMs }
    private var released = false

    /** True once; later calls return false so a lease is never released twice. */
    @Synchronized
    internal fun markReleased(): Boolean {
        if (released) return false
        released = true
        return true
    }
}

/**
 * Rolling live rewind window. Appending never fails for budget reasons: when the retained media
 * exceeds [maxDurationMs] or [maxBytes], the oldest items are dropped (the newest one is always
 * kept). Dropped items release their files through [references], which defers the deletion while
 * a snapshot lease still pins them.
 *
 * [capturedTotalMs] is monotonic and includes pruned media, so a snapshot's
 * [LiveTimeshiftSnapshot.capturedStartMs] (`capturedEndMs - durationMs`) stays correct after the
 * buffer start moves.
 */
internal class TimeshiftRollingWindow<T : TimeshiftWindowItem>(
    private val maxDurationMs: Long,
    private val maxBytes: Long,
    private val references: TimeshiftFileReferences
) {
    private val items = ArrayDeque<T>()

    var retainedDurationMs: Long = 0L
        private set
    var retainedBytes: Long = 0L
        private set
    var capturedTotalMs: Long = 0L
        private set
    var prunedCount: Long = 0L
        private set

    /** Session-wide captured position of the oldest retained item. */
    val bufferStartCapturedMs: Long
        @Synchronized get() = capturedTotalMs - retainedDurationMs

    val size: Int @Synchronized get() = items.size

    /** Appends [item] and prunes from the front until both budgets hold again. */
    @Synchronized
    fun append(item: T): List<T> {
        references.retain(item.referencedFiles)
        items.addLast(item)
        retainedDurationMs += item.durationMs
        retainedBytes += item.sizeBytes
        capturedTotalMs += item.durationMs
        val evicted = mutableListOf<T>()
        while (items.size > 1 && (retainedDurationMs > maxDurationMs || retainedBytes > maxBytes)) {
            evicted += evictOldestLocked() ?: break
        }
        return evicted
    }

    /** Drops the oldest item regardless of budget (low free disk); keeps the newest one. */
    @Synchronized
    fun evictOldest(): T? = if (items.size > 1) evictOldestLocked() else null

    private fun evictOldestLocked(): T? {
        val removed = items.removeFirstOrNull() ?: return null
        retainedDurationMs -= removed.durationMs
        retainedBytes -= removed.sizeBytes
        prunedCount++
        references.release(removed.referencedFiles)
        return removed
    }

    @Synchronized
    fun items(): List<T> = items.toList()

    /**
     * Memory backend: a leased item that only has an in-memory payload gets [spilled] as its media
     * file. The file is written once and then shared by the window and every later snapshot. When a
     * concurrent snapshot already attached a file, [spilled] is deleted and the existing one pinned.
     * Returns the file the lease now pins for [item].
     */
    @Synchronized
    fun pinSpilledFile(
        lease: TimeshiftWindowLease<T>,
        item: T,
        spilled: File,
        currentFile: (T) -> File?,
        attach: (T, File) -> Unit
    ): File {
        val existing = currentFile(item)
        if (existing != null) {
            if (existing != spilled) spilled.delete()
            references.retain(listOf(existing))
            lease.pin(existing)
            return existing
        }
        attach(item, spilled)
        // The window references the file only while it still retains the item; eviction then releases it.
        if (items.any { it === item }) references.retain(listOf(spilled))
        references.retain(listOf(spilled))
        lease.pin(spilled)
        return spilled
    }

    /** Pins the current window for a snapshot. No bytes are copied. */
    @Synchronized
    fun lease(): TimeshiftWindowLease<T>? {
        if (items.isEmpty()) return null
        val snapshotItems = items.toList()
        val pinned = snapshotItems.flatMap { it.referencedFiles }
        references.retain(pinned)
        return TimeshiftWindowLease(snapshotItems, capturedTotalMs, pinned)
    }

    fun release(lease: TimeshiftWindowLease<T>) {
        if (lease.markReleased()) references.release(lease.pinnedFiles)
    }

    /** Drops everything (session stop); files are deleted with the session directory. */
    @Synchronized
    fun clear() {
        items.clear()
        retainedDurationMs = 0L
        retainedBytes = 0L
    }
}

/**
 * Byte budget for one session's rolling window. A snapshot can pin up to one extra window while
 * new media keeps arriving, so the window may use at most half of the space above the free-disk
 * floor, capped by the global [globalBudgetBytes].
 */
internal fun timeshiftWindowByteBudget(
    globalBudgetBytes: Long,
    usableSpaceBytes: Long,
    minFreeBytes: Long,
    minWindowBytes: Long = MIN_TIMESHIFT_WINDOW_BYTES
): Long = minOf(globalBudgetBytes, (usableSpaceBytes - minFreeBytes) / 2).coerceAtLeast(minWindowBytes)

internal const val MIN_TIMESHIFT_WINDOW_BYTES = 32L * 1024 * 1024
