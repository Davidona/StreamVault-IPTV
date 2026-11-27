package com.streamvault.player.timeshift

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.datasource.DataSpec
import com.google.common.truth.Truth.assertThat
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Review 05#14: an MPEG-TS snapshot reads the live chunk files in place, as one continuous stream. */
@RunWith(RobolectricTestRunner::class)
class TimeshiftConcatDataSourceTest {

    private val dir: File = Files.createTempDirectory("timeshift-concat").toFile()

    @After
    fun tearDown() {
        dir.deleteRecursively()
    }

    private fun manifestOf(vararg chunks: ByteArray): Uri {
        val parts = chunks.mapIndexed { index, bytes ->
            TimeshiftConcatPart(File(dir, "chunk-$index.ts").apply { writeBytes(bytes) }, bytes.size.toLong())
        }
        val manifest = File(dir, "buffer$TIMESHIFT_CONCAT_SUFFIX").apply { writeText(buildTimeshiftConcatManifest(parts)) }
        return Uri.fromFile(manifest)
    }

    private fun readAll(uri: Uri, position: Long = 0L, length: Long = C.LENGTH_UNSET.toLong()): Pair<Long, ByteArray> {
        val source = TimeshiftConcatRoutingDataSource(TimeshiftConcatDataSource())
        val opened = source.open(DataSpec.Builder().setUri(uri).setPosition(position).setLength(length).build())
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(3)
        while (true) {
            val read = source.read(buffer, 0, buffer.size)
            if (read == C.RESULT_END_OF_INPUT) break
            out.write(buffer, 0, read)
        }
        source.close()
        return opened to out.toByteArray()
    }

    @Test
    fun `reads all chunks back to back and reports the total length`() {
        val uri = manifestOf(byteArrayOf(1, 2, 3, 4), byteArrayOf(5, 6), byteArrayOf(7, 8, 9))

        val (length, bytes) = readAll(uri)

        assertThat(length).isEqualTo(9L)
        assertThat(bytes).isEqualTo(byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8, 9))
    }

    @Test
    fun `seeks into the middle of a later chunk`() {
        val uri = manifestOf(byteArrayOf(1, 2, 3, 4), byteArrayOf(5, 6), byteArrayOf(7, 8, 9))

        val (length, bytes) = readAll(uri, position = 5L, length = 3L)

        assertThat(length).isEqualTo(3L)
        assertThat(bytes).isEqualTo(byteArrayOf(6, 7, 8))
    }

    @Test
    fun `manifest only names the chunk files, it does not hold their bytes`() {
        val big = ByteArray(64 * 1024) { 7 }
        val uri = manifestOf(big, big)

        assertThat(File(uri.path!!).length()).isLessThan(1_024L)
        assertThat(isTimeshiftConcatUri(uri)).isTrue()
        assertThat(isTimeshiftConcatUri(Uri.parse("file:///cache/timeshift/buffer.ts"))).isFalse()
        assertThat(isTimeshiftConcatUri(Uri.parse("http://host/x$TIMESHIFT_CONCAT_SUFFIX"))).isFalse()
    }
}
