package com.streamvault.player.timeshift

import com.google.common.truth.Truth.assertThat
import java.io.File
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicLong
import org.junit.After
import org.junit.Test

/** Boundary, ownership and concurrency cases for the rolling live rewind window and its file references. */
class TimeshiftRollingWindowEdgeCasesTest {

    private val dir: File = Files.createTempDirectory("timeshift-window-edge").toFile()
    private val ids = AtomicLong()

    @After
    fun tearDown() {
        dir.deleteRecursively()
    }

    private fun chunk(durationMs: Long = 1_000L, bytes: Int = 100, shared: List<File> = emptyList()): TimeshiftMediaItem {
        val id = ids.incrementAndGet()
        val file = File(dir, "chunk-$id.ts").apply { writeBytes(ByteArray(bytes)) }
        return TimeshiftMediaItem(id, durationMs, bytes.toLong(), file, null, shared)
    }

    private fun memoryItem(durationMs: Long = 1_000L): TimeshiftMediaItem {
        val id = ids.incrementAndGet()
        return TimeshiftMediaItem(id, durationMs, 3L, null, byteArrayOf(1, 2, 3))
    }

    private fun newWindow(maxDurationMs: Long = Long.MAX_VALUE, maxBytes: Long = Long.MAX_VALUE, refs: TimeshiftFileReferences = TimeshiftFileReferences()) =
        TimeshiftRollingWindow<TimeshiftMediaItem>(maxDurationMs, maxBytes, refs)

    // ---- budgets ----

    @Test
    fun `a window exactly at its duration budget does not prune`() {
        val window = newWindow(maxDurationMs = 3_000L)

        val evicted = (0 until 3).flatMap { window.append(chunk()) }

        assertThat(evicted).isEmpty()
        assertThat(window.size).isEqualTo(3)
        assertThat(window.prunedCount).isEqualTo(0L)
    }

    @Test
    fun `a window exactly at its byte budget does not prune`() {
        val window = newWindow(maxBytes = 300L)

        val evicted = (0 until 3).flatMap { window.append(chunk(bytes = 100)) }

        assertThat(evicted).isEmpty()
        assertThat(window.retainedBytes).isEqualTo(300L)
    }

    @Test
    fun `append reports exactly the items it pruned oldest first`() {
        val window = newWindow(maxDurationMs = 2_000L)
        val first = chunk()
        val second = chunk()
        val third = chunk()
        window.append(first)
        window.append(second)

        val evicted = window.append(third)

        assertThat(evicted).containsExactly(first)
        assertThat(window.items()).containsExactly(second, third).inOrder()
    }

    @Test
    fun `one large chunk can evict several small ones`() {
        val window = newWindow(maxDurationMs = 5_000L)
        repeat(5) { window.append(chunk(durationMs = 1_000L)) }

        val evicted = window.append(chunk(durationMs = 4_500L))

        assertThat(evicted).hasSize(5)
        assertThat(window.size).isEqualTo(1)
        assertThat(window.retainedDurationMs).isEqualTo(4_500L)
        assertThat(window.capturedTotalMs).isEqualTo(9_500L)
    }

    @Test
    fun `captured total is monotonic and independent of what is retained`() {
        val window = newWindow(maxDurationMs = 1_000L)
        var previous = 0L
        repeat(20) {
            window.append(chunk())
            assertThat(window.capturedTotalMs).isGreaterThan(previous)
            previous = window.capturedTotalMs
            assertThat(window.bufferStartCapturedMs).isEqualTo(window.capturedTotalMs - window.retainedDurationMs)
        }
    }

    // ---- explicit eviction, empty window, clear ----

    @Test
    fun `explicit eviction drops the oldest item but never the last one`() {
        val window = newWindow()
        val first = chunk()
        val second = chunk()
        window.append(first)
        assertThat(window.evictOldest()).isNull()
        window.append(second)

        assertThat(window.evictOldest()).isSameInstanceAs(first)
        assertThat(window.evictOldest()).isNull()
        assertThat(window.size).isEqualTo(1)
        assertThat(window.retainedDurationMs).isEqualTo(1_000L)
        assertThat(window.retainedBytes).isEqualTo(100L)
        assertThat(window.prunedCount).isEqualTo(1L)
        assertThat(first.file!!.exists()).isFalse()
        assertThat(second.file!!.exists()).isTrue()
    }

    @Test
    fun `an empty window cannot be leased`() {
        assertThat(newWindow().lease()).isNull()
    }

    @Test
    fun `clear empties the window without deleting files or rewinding the captured total`() {
        val window = newWindow()
        val items = (0 until 3).map { chunk() }
        items.forEach(window::append)

        window.clear()

        assertThat(window.size).isEqualTo(0)
        assertThat(window.retainedDurationMs).isEqualTo(0L)
        assertThat(window.retainedBytes).isEqualTo(0L)
        assertThat(window.capturedTotalMs).isEqualTo(3_000L)
        assertThat(window.bufferStartCapturedMs).isEqualTo(3_000L)
        assertThat(window.lease()).isNull()
        assertThat(items.all { it.file!!.exists() }).isTrue()
    }

    // ---- file references ----

    @Test
    fun `a file is deleted only when its last reference is released`() {
        val deleted = mutableListOf<File>()
        val references = TimeshiftFileReferences { deleted += it }
        val file = File(dir, "shared.bin")

        references.retain(listOf(file))
        references.retain(listOf(file))
        assertThat(references.referenceCount(file)).isEqualTo(2)
        references.release(listOf(file))
        assertThat(deleted).isEmpty()
        references.release(listOf(file))

        assertThat(deleted).containsExactly(file)
        assertThat(references.referenceCount(file)).isEqualTo(0)
    }

    @Test
    fun `releasing an unknown or already deleted file never deletes it again`() {
        val deleted = mutableListOf<File>()
        val references = TimeshiftFileReferences { deleted += it }
        val known = File(dir, "known.bin")
        val unknown = File(dir, "unknown.bin")

        references.release(listOf(unknown))
        references.retain(listOf(known))
        references.release(listOf(known))
        references.release(listOf(known))

        assertThat(deleted).containsExactly(known)
    }

    @Test
    fun `the same file listed twice in one call counts twice`() {
        val deleted = mutableListOf<File>()
        val references = TimeshiftFileReferences { deleted += it }
        val file = File(dir, "dup.bin")

        references.retain(listOf(file, file))
        assertThat(references.referenceCount(file)).isEqualTo(2)
        references.release(listOf(file))

        assertThat(deleted).isEmpty()
    }

    @Test
    fun `memory only items reference just their shared files`() {
        val init = File(dir, "init.mp4").apply { writeBytes(byteArrayOf(1)) }
        val item = TimeshiftMediaItem(1L, 1_000L, 3L, null, byteArrayOf(1), listOf(init))

        assertThat(item.referencedFiles).containsExactly(init)
        assertThat(memoryItem().referencedFiles).isEmpty()
    }

    @Test
    fun `a shared file holds one reference per retained item and per leased item`() {
        val references = TimeshiftFileReferences()
        val window = newWindow(refs = references)
        val init = File(dir, "init.mp4").apply { writeBytes(byteArrayOf(9)) }
        repeat(3) { window.append(chunk(shared = listOf(init))) }

        assertThat(references.referenceCount(init)).isEqualTo(3)
        val lease = window.lease()!!
        assertThat(references.referenceCount(init)).isEqualTo(6)
        assertThat(lease.pinnedFiles.count { it == init }).isEqualTo(3)
        window.release(lease)
        assertThat(references.referenceCount(init)).isEqualTo(3)
    }

    // ---- spill ownership ----

    @Test
    fun `spilling onto an item that already has a file deletes the new file and pins the existing one`() {
        val references = TimeshiftFileReferences()
        val window = newWindow(refs = references)
        val item = chunk()
        window.append(item)
        val lease = window.lease()!!
        val existing = item.file!!
        val spilled = File(dir, "spill.ts").apply { writeBytes(byteArrayOf(1)) }

        val pinned = window.pinSpilledFile(lease, item, spilled, { it.file }, { target, file -> target.attachSpilledFile(file) })

        assertThat(pinned).isEqualTo(existing)
        assertThat(spilled.exists()).isFalse()
        assertThat(item.file).isEqualTo(existing)
        assertThat(references.referenceCount(existing)).isEqualTo(3)
        window.release(lease)
        assertThat(references.referenceCount(existing)).isEqualTo(1)
        assertThat(existing.exists()).isTrue()
    }

    @Test
    fun `spilling an item that already left the window is owned by the lease alone`() {
        val references = TimeshiftFileReferences()
        val window = newWindow(maxDurationMs = 1_000L, refs = references)
        val memory = memoryItem()
        window.append(memory)
        val lease = window.lease()!!
        window.append(chunk())
        assertThat(window.items()).doesNotContain(memory)
        val spilled = File(dir, "spill.ts").apply { writeBytes(byteArrayOf(1, 2, 3)) }

        window.pinSpilledFile(lease, memory, spilled, { it.file }, { target, file -> target.attachSpilledFile(file) })

        assertThat(references.referenceCount(spilled)).isEqualTo(1)
        assertThat(spilled.exists()).isTrue()
        window.release(lease)
        assertThat(spilled.exists()).isFalse()
    }

    @Test
    fun `attaching a spilled file clears the in memory payload`() {
        val item = memoryItem()
        val spilled = File(dir, "spill.ts").apply { writeBytes(byteArrayOf(1, 2, 3)) }

        item.attachSpilledFile(spilled)

        assertThat(item.payload).isNull()
        assertThat(item.file).isEqualTo(spilled)
        assertThat(item.referencedFiles).containsExactly(spilled)
    }

    // ---- lease lifecycle ----

    @Test
    fun `a lease can be released only once`() {
        val window = newWindow()
        window.append(chunk())
        val lease = window.lease()!!

        assertThat(lease.markReleased()).isTrue()
        assertThat(lease.markReleased()).isFalse()
    }

    @Test
    fun `two overlapping leases keep a pruned chunk until both are released`() {
        val window = newWindow(maxDurationMs = 1_000L)
        val old = chunk()
        window.append(old)
        val first = window.lease()!!
        val second = window.lease()!!
        window.append(chunk())
        assertThat(old.file!!.exists()).isTrue()

        window.release(first)
        assertThat(old.file!!.exists()).isTrue()
        window.release(second)
        assertThat(old.file!!.exists()).isFalse()
    }

    // ---- concurrency ----

    @Test
    fun `concurrent capture and snapshot churn leaves exactly the retained files on disk`() {
        val window = newWindow(maxDurationMs = 3_000L)
        val failures = java.util.concurrent.CopyOnWriteArrayList<Throwable>()
        val writers = (0 until 4).map {
            Thread {
                try {
                    repeat(50) { window.append(chunk()) }
                } catch (t: Throwable) {
                    failures += t
                }
            }
        }
        val snapshotter = Thread {
            try {
                repeat(200) { window.lease()?.let(window::release) }
            } catch (t: Throwable) {
                failures += t
            }
        }

        (writers + snapshotter).forEach(Thread::start)
        (writers + snapshotter).forEach { it.join(30_000L) }

        assertThat(failures).isEmpty()
        assertThat(window.capturedTotalMs).isEqualTo(200_000L)
        val retained = window.items().mapNotNull { it.file }.toSet()
        assertThat(window.retainedDurationMs).isEqualTo(3_000L)
        assertThat(dir.listFiles()!!.toSet()).isEqualTo(retained)
    }

    // ---- window byte budget ----

    @Test
    fun `byte budget is the smaller of the global budget and half the usable space above the floor`() {
        assertThat(timeshiftWindowByteBudget(1_000L, 10_000_000_000L, 200L, minWindowBytes = 5L)).isEqualTo(1_000L)
        assertThat(timeshiftWindowByteBudget(1_000L, 1_200L, 200L, minWindowBytes = 5L)).isEqualTo(500L)
    }

    @Test
    fun `byte budget never drops below the minimum window even with no usable space`() {
        assertThat(timeshiftWindowByteBudget(1_000L, 100L, 200L, minWindowBytes = 5L)).isEqualTo(5L)
        assertThat(timeshiftWindowByteBudget(1_000L, 0L, 0L, minWindowBytes = 5L)).isEqualTo(5L)
    }

    @Test
    fun `a global budget below the minimum is raised to the minimum window`() {
        assertThat(timeshiftWindowByteBudget(1_000L, 10_000_000_000L, 200L, minWindowBytes = 2_000L)).isEqualTo(2_000L)
    }
}
