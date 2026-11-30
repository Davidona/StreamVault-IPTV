@file:androidx.media3.common.util.UnstableApi

package com.streamvault.player.timeshift

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSourceException
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import com.google.common.truth.Truth.assertThat
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.nio.file.Files
import org.junit.After
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Manifest parsing and read-boundary cases of the timeshift concat data source. */
@RunWith(RobolectricTestRunner::class)
class TimeshiftConcatDataSourceEdgeCasesTest {

    private val dir: File = Files.createTempDirectory("timeshift-concat-edge").toFile()

    @After
    fun tearDown() {
        dir.deleteRecursively()
    }

    private fun part(name: String, bytes: ByteArray, declaredLength: Long = bytes.size.toLong()): TimeshiftConcatPart =
        TimeshiftConcatPart(File(dir, name).apply { writeBytes(bytes) }, declaredLength)

    private fun manifest(vararg parts: TimeshiftConcatPart): Uri {
        val file = File(dir, "buffer$TIMESHIFT_CONCAT_SUFFIX").apply { writeText(buildTimeshiftConcatManifest(parts.toList())) }
        return Uri.fromFile(file)
    }

    private fun open(uri: Uri, position: Long = 0L, length: Long = C.LENGTH_UNSET.toLong()): Pair<TimeshiftConcatDataSource, Long> {
        val source = TimeshiftConcatDataSource()
        val opened = source.open(DataSpec.Builder().setUri(uri).setPosition(position).setLength(length).build())
        return source to opened
    }

    private fun readRest(source: DataSource, chunk: Int = 4): ByteArray {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(chunk)
        while (true) {
            val read = source.read(buffer, 0, buffer.size)
            if (read == C.RESULT_END_OF_INPUT) break
            out.write(buffer, 0, read)
        }
        return out.toByteArray()
    }

    // ---- manifest text ----

    @Test
    fun `manifest round trips order, lengths and paths with spaces`() {
        val parts = listOf(
            TimeshiftConcatPart(File(dir, "a b.ts"), 10L),
            TimeshiftConcatPart(File(dir, "c.ts"), 0L),
            TimeshiftConcatPart(File(dir, "d.ts"), 123_456_789_012L)
        )

        val parsed = parseTimeshiftConcatManifest(buildTimeshiftConcatManifest(parts))

        assertThat(parsed).isEqualTo(parts)
    }

    @Test
    fun `a manifest with only a header has no parts`() {
        assertThat(parseTimeshiftConcatManifest(buildTimeshiftConcatManifest(emptyList()))).isEmpty()
    }

    @Test
    fun `blank lines and windows line endings are tolerated`() {
        val text = buildTimeshiftConcatManifest(listOf(TimeshiftConcatPart(File(dir, "a.ts"), 5L)))
            .replace("\n", "\r\n\r\n")

        assertThat(parseTimeshiftConcatManifest(text)).containsExactly(TimeshiftConcatPart(File(dir, "a.ts"), 5L))
    }

    @Test
    fun `text without the header is rejected`() {
        assertThrows(IOException::class.java) { parseTimeshiftConcatManifest("") }
        assertThrows(IOException::class.java) { parseTimeshiftConcatManifest("5\t/x/a.ts\n") }
        assertThrows(IOException::class.java) { parseTimeshiftConcatManifest("#EXTM3U\n") }
    }

    @Test
    fun `a non numeric length is rejected as malformed`() {
        val header = buildTimeshiftConcatManifest(emptyList())

        assertThrows(IOException::class.java) { parseTimeshiftConcatManifest(header + "abc\t/x/a.ts\n") }
        assertThrows(IOException::class.java) { parseTimeshiftConcatManifest(header + "\t/x/a.ts\n") }
    }

    // ---- reading ----

    @Test
    fun `opening at the exact end yields an empty stream`() {
        val uri = manifest(part("a.ts", byteArrayOf(1, 2, 3)), part("b.ts", byteArrayOf(4, 5)))

        val (source, length) = open(uri, position = 5L)

        assertThat(length).isEqualTo(0L)
        assertThat(source.read(ByteArray(4), 0, 4)).isEqualTo(C.RESULT_END_OF_INPUT)
        source.close()
    }

    @Test
    fun `opening beyond the end reports a position out of range`() {
        val uri = manifest(part("a.ts", byteArrayOf(1, 2, 3)))

        val error = assertThrows(DataSourceException::class.java) { open(uri, position = 4L) }

        assertThat(error.reason).isEqualTo(PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE)
    }

    @Test
    fun `a requested length past the end is clamped to what remains`() {
        val uri = manifest(part("a.ts", byteArrayOf(1, 2, 3)), part("b.ts", byteArrayOf(4, 5)))

        val (source, length) = open(uri, position = 2L, length = 100L)

        assertThat(length).isEqualTo(3L)
        assertThat(readRest(source)).isEqualTo(byteArrayOf(3, 4, 5))
        source.close()
    }

    @Test
    fun `a position on a chunk boundary starts at the next chunk`() {
        val uri = manifest(part("a.ts", byteArrayOf(1, 2, 3)), part("b.ts", byteArrayOf(4, 5)))

        val (source, length) = open(uri, position = 3L)

        assertThat(length).isEqualTo(2L)
        assertThat(readRest(source)).isEqualTo(byteArrayOf(4, 5))
        source.close()
    }

    @Test
    fun `a range spanning three chunks is read contiguously`() {
        val uri = manifest(
            part("a.ts", byteArrayOf(1, 2)),
            part("b.ts", byteArrayOf(3, 4, 5)),
            part("c.ts", byteArrayOf(6, 7))
        )

        val (source, length) = open(uri, position = 1L, length = 5L)

        assertThat(length).isEqualTo(5L)
        assertThat(readRest(source, chunk = 2)).isEqualTo(byteArrayOf(2, 3, 4, 5, 6))
        source.close()
    }

    @Test
    fun `zero length chunks are skipped`() {
        val uri = manifest(
            part("a.ts", byteArrayOf(1, 2)),
            part("empty.ts", byteArrayOf()),
            part("b.ts", byteArrayOf(3))
        )

        val (source, length) = open(uri)

        assertThat(length).isEqualTo(3L)
        assertThat(readRest(source)).isEqualTo(byteArrayOf(1, 2, 3))
        source.close()
    }

    @Test
    fun `a zero length read returns zero without consuming data`() {
        val uri = manifest(part("a.ts", byteArrayOf(1, 2)))
        val (source, _) = open(uri)

        assertThat(source.read(ByteArray(2), 0, 0)).isEqualTo(0)
        assertThat(readRest(source)).isEqualTo(byteArrayOf(1, 2))
        source.close()
    }

    @Test
    fun `a chunk shorter than the manifest says fails loudly instead of returning short data`() {
        val uri = manifest(part("a.ts", byteArrayOf(1, 2), declaredLength = 4L))
        val (source, _) = open(uri)

        assertThrows(IOException::class.java) { readRest(source) }
        source.close()
    }

    @Test
    fun `a missing chunk file surfaces as an io error on read`() {
        val parts = part("a.ts", byteArrayOf(1, 2))
        val uri = manifest(parts)
        parts.file.delete()
        val (source, _) = open(uri)

        assertThrows(IOException::class.java) { readRest(source) }
        source.close()
    }

    @Test
    fun `an unreadable manifest fails the open`() {
        val bogus = File(dir, "bogus$TIMESHIFT_CONCAT_SUFFIX").apply { writeText("not a manifest") }

        assertThrows(IOException::class.java) { open(Uri.fromFile(bogus)) }
    }

    @Test
    fun `closing twice is safe and clears the uri`() {
        val uri = manifest(part("a.ts", byteArrayOf(1)))
        val (source, _) = open(uri)
        assertThat(source.uri).isEqualTo(uri)

        source.close()
        source.close()

        assertThat(source.uri).isNull()
    }

    @Test
    fun `a source can be reopened after it was read to the end`() {
        val uri = manifest(part("a.ts", byteArrayOf(1, 2, 3)))
        val source = TimeshiftConcatDataSource()

        source.open(DataSpec(uri))
        assertThat(readRest(source)).isEqualTo(byteArrayOf(1, 2, 3))
        source.close()
        source.open(DataSpec.Builder().setUri(uri).setPosition(1L).build())

        assertThat(readRest(source)).isEqualTo(byteArrayOf(2, 3))
        source.close()
    }

    // ---- routing ----

    private class FakeUpstream : DataSource {
        var opened = 0
        var closed = 0
        var listenerCount = 0
        private var uri: Uri? = null
        override fun addTransferListener(transferListener: TransferListener) {
            listenerCount++
        }
        override fun open(dataSpec: DataSpec): Long {
            opened++
            uri = dataSpec.uri
            return 0L
        }
        override fun read(buffer: ByteArray, offset: Int, length: Int): Int = C.RESULT_END_OF_INPUT
        override fun getUri(): Uri? = uri
        override fun close() {
            closed++
            uri = null
        }
    }

    @Test
    fun `routing sends other uris to the upstream source`() {
        val upstream = FakeUpstream()
        val routing = TimeshiftConcatRoutingDataSource(upstream)
        val remote = Uri.parse("https://example.test/seg.ts")

        routing.open(DataSpec(remote))

        assertThat(upstream.opened).isEqualTo(1)
        assertThat(routing.uri).isEqualTo(remote)
        assertThat(routing.read(ByteArray(2), 0, 2)).isEqualTo(C.RESULT_END_OF_INPUT)
        routing.close()
        assertThat(upstream.closed).isEqualTo(1)
        assertThat(routing.uri).isNull()
    }

    @Test
    fun `routing opens concat manifests locally and never touches the upstream`() {
        val upstream = FakeUpstream()
        val routing = TimeshiftConcatRoutingDataSource(upstream)
        val uri = manifest(part("a.ts", byteArrayOf(1, 2, 3)))

        val length = routing.open(DataSpec(uri))

        assertThat(length).isEqualTo(3L)
        assertThat(upstream.opened).isEqualTo(0)
        assertThat(readRest(routing)).isEqualTo(byteArrayOf(1, 2, 3))
        routing.close()
        assertThat(upstream.closed).isEqualTo(0)
    }

    @Test
    fun `reading a routing source that was never opened fails`() {
        val routing = TimeshiftConcatRoutingDataSource(FakeUpstream())

        assertThrows(IOException::class.java) { routing.read(ByteArray(1), 0, 1) }
    }

    @Test
    fun `routing forwards transfer listeners to the upstream and counts concat bytes`() {
        val upstream = FakeUpstream()
        val routing = TimeshiftConcatRoutingDataSource(upstream)
        var bytes = 0
        var ends = 0
        routing.addTransferListener(object : TransferListener {
            override fun onTransferInitializing(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean) = Unit
            override fun onTransferStart(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean) = Unit
            override fun onBytesTransferred(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean, bytesTransferred: Int) {
                assertThat(isNetwork).isFalse()
                bytes += bytesTransferred
            }
            override fun onTransferEnd(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean) {
                ends++
            }
        })
        val uri = manifest(part("a.ts", byteArrayOf(1, 2, 3)), part("b.ts", byteArrayOf(4, 5)))

        routing.open(DataSpec(uri))
        readRest(routing)
        routing.close()

        assertThat(upstream.listenerCount).isEqualTo(1)
        assertThat(bytes).isEqualTo(5)
        assertThat(ends).isEqualTo(1)
    }
}
