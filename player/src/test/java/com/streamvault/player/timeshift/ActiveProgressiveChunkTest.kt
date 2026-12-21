package com.streamvault.player.timeshift

import com.google.common.truth.Truth.assertThat
import java.io.File
import java.io.IOException
import java.io.OutputStream
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ActiveProgressiveChunkTest {
    @get:Rule val folder = TemporaryFolder()

    private class FailingStream : OutputStream() {
        var closed = false
        override fun write(b: Int) = throw IOException("ENOSPC")
        override fun write(b: ByteArray, off: Int, len: Int) = throw IOException("ENOSPC")
        override fun close() {
            closed = true
        }
    }

    @Test
    fun `write failure closes the stream and discards the partial chunk`() {
        val file = File(folder.root, "chunk-1.ts").also { it.writeBytes(byteArrayOf(1)) }
        val stream = FailingStream()
        val chunk = ActiveProgressiveChunk(id = 1, startedAtMs = 0, file = file, output = stream)

        val failure = runCatching { chunk.write(ByteArray(8), 8) }.exceptionOrNull()

        assertThat(failure).isInstanceOf(IOException::class.java)
        assertThat(stream.closed).isTrue()
        assertThat(chunk.output).isNull()
        assertThat(chunk.bytesWritten).isEqualTo(0L)
        assertThat(file.exists()).isFalse()
    }

    @Test
    fun `normal writes accumulate and keep the stream open`() {
        val file = File(folder.root, "chunk-2.ts")
        val chunk = ActiveProgressiveChunk(id = 2, startedAtMs = 0, file = file)

        chunk.write(ByteArray(5), 5)
        chunk.write(ByteArray(3), 3)

        assertThat(chunk.bytesWritten).isEqualTo(8L)
        assertThat(chunk.output).isNotNull()
        chunk.output!!.close()
        assertThat(file.length()).isEqualTo(8L)
    }
}
