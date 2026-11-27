package com.streamvault.player.playback

import android.net.Uri
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class RtpMulticastDataSourceTest {

    @Test
    fun `plain rtp header is stripped`() {
        val packet = rtpHeader(first = 0x80) + tsPayload(188)
        val range = rtpPayloadRange(packet, packet.size)
        assertThat(range).isEqualTo(12 until packet.size)
        assertThat(packet[range.first]).isEqualTo(0x47.toByte())
    }

    @Test
    fun `csrc list extension and padding are skipped`() {
        val csrc = ByteArray(8)
        val extension = byteArrayOf(0x10, 0x00, 0x00, 0x01, 0, 0, 0, 0)
        val padding = byteArrayOf(0, 0, 3)
        val payload = tsPayload(188)
        val packet = rtpHeader(first = 0x80 or 0x20 or 0x10 or 0x02) + csrc + extension + payload + padding
        val range = rtpPayloadRange(packet, packet.size)
        assertThat(range.first).isEqualTo(12 + 8 + 8)
        assertThat(range.last + 1).isEqualTo(packet.size - 3)
    }

    @Test
    fun `raw transport stream labelled rtp passes through unchanged`() {
        val packet = tsPayload(188 * 7)
        assertThat(rtpPayloadRange(packet, packet.size)).isEqualTo(0 until packet.size)
    }

    @Test
    fun `truncated or empty packets yield no payload`() {
        assertThat(rtpPayloadRange(ByteArray(0), 0).isEmpty()).isTrue()
        val truncatedExtension = rtpHeader(first = 0x90)
        assertThat(rtpPayloadRange(truncatedExtension, truncatedExtension.size).isEmpty()).isTrue()
    }

    @Test
    fun `routing sends only rtp uris to the rtp source`() {
        val upstream = RecordingDataSource()
        val rtp = RecordingDataSource()
        val routing = RtpRoutingDataSource(upstream, rtp)

        routing.open(DataSpec(Uri.parse("rtp://@232.1.1.1:5000")))
        routing.close()
        routing.open(DataSpec(Uri.parse("udp://@239.0.0.1:1234")))
        routing.close()

        assertThat(rtp.opened).containsExactly("rtp://@232.1.1.1:5000")
        assertThat(upstream.opened).containsExactly("udp://@239.0.0.1:1234")
    }

    private fun rtpHeader(first: Int): ByteArray =
        byteArrayOf(first.toByte(), 33, 0, 1, 0, 0, 0, 2, 0, 0, 0, 3)

    private fun tsPayload(size: Int): ByteArray = ByteArray(size).also { it[0] = 0x47 }

    private class RecordingDataSource : DataSource {
        val opened = mutableListOf<String>()
        private var uri: Uri? = null
        override fun addTransferListener(transferListener: TransferListener) = Unit
        override fun open(dataSpec: DataSpec): Long {
            uri = dataSpec.uri
            opened += dataSpec.uri.toString()
            return 0
        }
        override fun read(buffer: ByteArray, offset: Int, length: Int): Int = -1
        override fun getUri(): Uri? = uri
        override fun close() {
            uri = null
        }
    }
}
