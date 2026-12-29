package com.streamvault.data.manager.recording

import com.google.common.truth.Truth.assertThat
import java.io.IOException
import org.junit.Test

class SeekableRecordingReaderTest {

    /** Hands out at most three bytes per call, like a network read can. */
    private class FakeFile(private val content: ByteArray, var failing: Boolean = false) : RecordingRandomAccess {
        var closed = false
        private var position = 0

        override fun length(): Long = content.size.toLong()

        override fun seek(position: Long) {
            this.position = position.toInt()
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            if (failing) throw IOException("connection lost")
            if (position >= content.size) return -1
            val count = minOf(3, length, content.size - position)
            content.copyInto(buffer, offset, position, position + count)
            position += count
            return count
        }

        override fun close() {
            closed = true
        }
    }

    @Test
    fun `reads from any position and fills the request up to the end of the file`() {
        val reader = SeekableRecordingReader { FakeFile("0123456789".toByteArray()) }
        val data = ByteArray(8)

        assertThat(reader.size()).isEqualTo(10L)
        assertThat(reader.read(6L, 8, data)).isEqualTo(4)
        assertThat(String(data, 0, 4)).isEqualTo("6789")
        assertThat(reader.read(1L, 8, data)).isEqualTo(8)
        assertThat(String(data)).isEqualTo("12345678")
        assertThat(reader.read(10L, 8, data)).isEqualTo(0)
    }

    @Test
    fun `opens the file again after a failed read and closes it at the end`() {
        val files = mutableListOf<FakeFile>()
        val reader = SeekableRecordingReader {
            FakeFile("abc".toByteArray(), failing = files.isEmpty()).also(files::add)
        }
        val data = ByteArray(3)

        assertThat(runCatching { reader.read(0L, 3, data) }.exceptionOrNull()).isInstanceOf(IOException::class.java)
        assertThat(files.single().closed).isTrue()
        assertThat(reader.read(0L, 3, data)).isEqualTo(3)
        reader.close()

        assertThat(files).hasSize(2)
        assertThat(files.last().closed).isTrue()
    }
}
