package com.streamvault.player.timeshift

import com.google.common.truth.Truth.assertThat
import java.io.File
import java.nio.file.Files
import org.junit.After
import org.junit.Test

/** Review 05#14: the rewind buffer is a rolling window; snapshots pin chunks instead of copying them. */
class TimeshiftRollingWindowTest {

    private val dir: File = Files.createTempDirectory("timeshift-window").toFile()

    @After
    fun tearDown() {
        dir.deleteRecursively()
    }

    private var nextId = 0L

    private fun chunk(durationMs: Long = 1_000L, bytes: Int = 100): TimeshiftMediaItem {
        val id = nextId++
        val file = File(dir, "chunk-$id.ts").apply { writeBytes(ByteArray(bytes) { id.toByte() }) }
        return TimeshiftMediaItem(id, durationMs, bytes.toLong(), file, null)
    }

    @Test
    fun `duration budget prunes the oldest chunks and keeps the buffer start mapping`() {
        val window = TimeshiftRollingWindow<TimeshiftMediaItem>(5_000L, Long.MAX_VALUE, TimeshiftFileReferences())
        val chunks = (0 until 12).map { chunk() }

        chunks.forEach(window::append)

        assertThat(window.retainedDurationMs).isEqualTo(5_000L)
        assertThat(window.capturedTotalMs).isEqualTo(12_000L)
        assertThat(window.bufferStartCapturedMs).isEqualTo(7_000L)
        assertThat(window.prunedCount).isEqualTo(7L)
        assertThat(chunks.take(7).none { it.file!!.exists() }).isTrue()
        assertThat(chunks.drop(7).all { it.file!!.exists() }).isTrue()

        val lease = window.lease()!!
        val snapshot = LiveTimeshiftSnapshot("file:/s", lease.durationMs, LiveTimeshiftBackend.DISK, lease.capturedEndMs)
        assertThat(snapshot.capturedStartMs).isEqualTo(7_000L)
        assertThat(snapshot.snapshotPositionFor(9_500L)).isEqualTo(2_500L)
    }

    @Test
    fun `byte budget prunes instead of failing and capture keeps appending`() {
        val window = TimeshiftRollingWindow<TimeshiftMediaItem>(Long.MAX_VALUE, 350L, TimeshiftFileReferences())

        repeat(50) { window.append(chunk(bytes = 100)) }

        assertThat(window.size).isEqualTo(3)
        assertThat(window.retainedBytes).isEqualTo(300L)
        assertThat(window.capturedTotalMs).isEqualTo(50_000L)
        assertThat(window.bufferStartCapturedMs).isEqualTo(47_000L)
    }

    @Test
    fun `newest chunk is kept even when it alone exceeds the budget`() {
        val window = TimeshiftRollingWindow<TimeshiftMediaItem>(500L, 10L, TimeshiftFileReferences())

        window.append(chunk(bytes = 100))
        window.append(chunk(bytes = 100))

        assertThat(window.size).isEqualTo(1)
        assertThat(window.items().single().file!!.exists()).isTrue()
    }

    @Test
    fun `a chunk referenced by a snapshot is not deleted until the snapshot retires`() {
        val window = TimeshiftRollingWindow<TimeshiftMediaItem>(3_000L, Long.MAX_VALUE, TimeshiftFileReferences())
        val first = (0 until 3).map { chunk() }
        first.forEach(window::append)
        val lease = window.lease()!!

        // Live keeps arriving while the snapshot plays: every leased chunk leaves the window.
        repeat(5) { window.append(chunk()) }
        assertThat(window.items().none { it in first }).isTrue()
        assertThat(first.all { it.file!!.exists() }).isTrue()

        window.release(lease)
        assertThat(first.none { it.file!!.exists() }).isTrue()
        assertThat(window.items().all { it.file!!.exists() }).isTrue()

        // Releasing twice must not drop the window's own references.
        window.release(lease)
        assertThat(window.items().all { it.file!!.exists() }).isTrue()
    }

    @Test
    fun `snapshot lease references the live chunk files without copying bytes`() {
        val window = TimeshiftRollingWindow<TimeshiftMediaItem>(60_000L, Long.MAX_VALUE, TimeshiftFileReferences())
        val chunks = (0 until 4).map { chunk(bytes = 1_000) }
        chunks.forEach(window::append)
        val before = dir.listFiles()!!.toSet()

        val lease = window.lease()!!

        assertThat(lease.items.map { it.file }).containsExactlyElementsIn(chunks.map { it.file }).inOrder()
        assertThat(dir.listFiles()!!.toSet()).isEqualTo(before)
        assertThat(lease.durationMs).isEqualTo(4_000L)
        assertThat(lease.capturedEndMs).isEqualTo(4_000L)
    }

    @Test
    fun `memory payload is spilled once and shared by the window and later snapshots`() {
        val references = TimeshiftFileReferences()
        val window = TimeshiftRollingWindow<TimeshiftMediaItem>(2_000L, Long.MAX_VALUE, references)
        val item = TimeshiftMediaItem(1L, 1_000L, 3L, null, byteArrayOf(1, 2, 3))
        window.append(item)
        val lease = window.lease()!!
        val spilled = File(dir, "spill-1.ts").apply { writeBytes(item.payload!!) }

        window.pinSpilledFile(lease, item, spilled, { it.file }, { target, file -> target.attachSpilledFile(file) })

        assertThat(item.file).isEqualTo(spilled)
        assertThat(item.payload).isNull()
        assertThat(references.referenceCount(spilled)).isEqualTo(2)
        window.append(TimeshiftMediaItem(2L, 1_000L, 3L, null, byteArrayOf(4)))
        window.append(TimeshiftMediaItem(3L, 1_000L, 3L, null, byteArrayOf(5)))
        assertThat(spilled.exists()).isTrue()
        window.release(lease)
        assertThat(spilled.exists()).isFalse()
    }

    @Test
    fun `shared init file lives while any retained or leased segment needs it`() {
        val references = TimeshiftFileReferences()
        val window = TimeshiftRollingWindow<TimeshiftMediaItem>(2_000L, Long.MAX_VALUE, references)
        val init = File(dir, "init.mp4").apply { writeBytes(byteArrayOf(9)) }
        fun segment(id: Long) = TimeshiftMediaItem(
            id, 1_000L, 1L, File(dir, "seg-$id.mp4").apply { writeBytes(byteArrayOf(1)) }, null, listOf(init)
        )
        window.append(segment(1))
        window.append(segment(2))
        val lease = window.lease()!!
        window.append(TimeshiftMediaItem(3L, 1_000L, 1L, File(dir, "c3").apply { writeBytes(byteArrayOf(1)) }, null))
        window.append(TimeshiftMediaItem(4L, 1_000L, 1L, File(dir, "c4").apply { writeBytes(byteArrayOf(1)) }, null))

        assertThat(init.exists()).isTrue()
        window.release(lease)
        assertThat(init.exists()).isFalse()
    }

    @Test
    fun `window byte budget leaves room for one pinned snapshot window`() {
        val gb = 1024L * 1024 * 1024
        assertThat(timeshiftWindowByteBudget(2 * gb, 10 * gb, 200L * 1024 * 1024)).isEqualTo(2 * gb)
        assertThat(timeshiftWindowByteBudget(2 * gb, 1 * gb + 200L * 1024 * 1024, 200L * 1024 * 1024)).isEqualTo(gb / 2)
        assertThat(timeshiftWindowByteBudget(2 * gb, 100L, 200L)).isEqualTo(MIN_TIMESHIFT_WINDOW_BYTES)
    }
}
