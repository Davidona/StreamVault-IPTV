package com.streamvault.player.timeshift

import com.google.common.truth.Truth.assertThat
import java.io.ByteArrayOutputStream
import org.junit.Test

/** Review 05#16: connection joins in a progressive rewind buffer keep continuous timestamps. */
class TsTimestampContinuityTest {

    private fun pesPacket(pts: Long, dts: Long? = null, pcr: Long? = null, counter: Int = 0): ByteArray {
        val packet = ByteArray(TsTimestampContinuity.TS_PACKET_SIZE) { 0xFF.toByte() }
        packet[0] = 0x47
        packet[1] = 0x41 // payload_unit_start, PID 0x100
        packet[2] = 0x00
        var at: Int
        if (pcr != null) {
            packet[3] = (0x30 or (counter and 0x0F)).toByte() // adaptation + payload
            packet[4] = 7
            packet[5] = 0x10 // PCR flag
            TsTimestampContinuity.writePcrBase(packet, 6, pcr)
            packet[10] = (packet[10].toInt() and 0x80 or 0x7E).toByte()
            packet[11] = 0
            at = 12
        } else {
            packet[3] = (0x10 or (counter and 0x0F)).toByte()
            at = 4
        }
        packet[at] = 0; packet[at + 1] = 0; packet[at + 2] = 1; packet[at + 3] = 0xE0.toByte()
        packet[at + 4] = 0; packet[at + 5] = 0
        packet[at + 6] = 0x80.toByte()
        packet[at + 7] = if (dts != null) 0xC0.toByte() else 0x80.toByte()
        packet[at + 8] = if (dts != null) 10 else 5
        packet[at + 9] = if (dts != null) 0x31 else 0x21
        TsTimestampContinuity.writePesTimestamp(packet, at + 9, pts)
        if (dts != null) {
            packet[at + 14] = 0x11
            TsTimestampContinuity.writePesTimestamp(packet, at + 14, dts)
        }
        return packet
    }

    private fun ptsOf(packet: ByteArray, offset: Int = 0): Long {
        val hasAdaptation = packet[offset + 3].toInt() and 0x20 != 0
        val payload = offset + if (hasAdaptation) 5 + (packet[offset + 4].toInt() and 0xFF) else 4
        return TsTimestampContinuity.readPesTimestamp(packet, payload + 9)
    }

    private fun dtsOf(packet: ByteArray, offset: Int = 0): Long {
        val hasAdaptation = packet[offset + 3].toInt() and 0x20 != 0
        val payload = offset + if (hasAdaptation) 5 + (packet[offset + 4].toInt() and 0xFF) else 4
        return TsTimestampContinuity.readPesTimestamp(packet, payload + 14)
    }

    @Test
    fun `timestamp codecs round trip`() {
        val packet = ByteArray(TsTimestampContinuity.TS_PACKET_SIZE)
        val value = (1L shl 33) - 12_345L
        packet[0] = 0x21
        TsTimestampContinuity.writePesTimestamp(packet, 0, value)
        assertThat(TsTimestampContinuity.readPesTimestamp(packet, 0)).isEqualTo(value)
        assertThat(packet[0].toInt() and 0xF0).isEqualTo(0x20)
        TsTimestampContinuity.writePcrBase(packet, 10, value)
        assertThat(TsTimestampContinuity.readPcrBase(packet, 10)).isEqualTo(value)
    }

    @Test
    fun `first connection passes through unchanged`() {
        val continuity = TsTimestampContinuity()
        val input = pesPacket(pts = 900_000L, dts = 897_000L, pcr = 880_000L) + pesPacket(pts = 903_600L)
        assertThat(continuity.process(input)).isEqualTo(input)
        assertThat(continuity.rebasedJoins).isEqualTo(0)
    }

    @Test
    fun `join rebases the new connection to follow the previous timestamps`() {
        val continuity = TsTimestampContinuity()
        continuity.process(pesPacket(pts = 1_000_000L, dts = 996_400L, pcr = 990_000L))
        continuity.process(pesPacket(pts = 1_003_600L, counter = 1))

        continuity.markJoin()
        // The reconnect starts at an unrelated server clock (here far behind).
        val first = continuity.process(pesPacket(pts = 50_000L, dts = 46_400L, pcr = 40_000L, counter = 7))
        val second = continuity.process(pesPacket(pts = 53_600L, counter = 8))

        val pcr = TsTimestampContinuity.readPcrBase(first, 6)
        // Re-based PCR follows the last PCR before the join by the join gap.
        assertThat(pcr).isEqualTo(990_000L + TsTimestampContinuity.DEFAULT_JOIN_GAP_90K)
        // PTS/DTS share the same offset, so their spacing within the new connection is kept.
        val offset = pcr - 40_000L
        assertThat(ptsOf(first)).isEqualTo(50_000L + offset)
        assertThat(dtsOf(first)).isEqualTo(46_400L + offset)
        assertThat(ptsOf(second)).isEqualTo(53_600L + offset)
        assertThat(ptsOf(second)).isGreaterThan(1_003_600L)
        assertThat(continuity.rebasedJoins).isEqualTo(1)
    }

    @Test
    fun `join without pcr uses the last pes timestamp`() {
        val continuity = TsTimestampContinuity()
        continuity.process(pesPacket(pts = 2_000_000L))
        continuity.markJoin()
        val out = continuity.process(pesPacket(pts = 7_000_000L))
        assertThat(ptsOf(out)).isEqualTo(2_000_000L + TsTimestampContinuity.DEFAULT_JOIN_GAP_90K)
    }

    @Test
    fun `rebasing wraps at 33 bits`() {
        val max = (1L shl 33) - 1
        val continuity = TsTimestampContinuity()
        continuity.process(pesPacket(pts = max - 100L))
        continuity.markJoin()
        val out = continuity.process(pesPacket(pts = 10L))
        assertThat(ptsOf(out)).isEqualTo((max - 100L + TsTimestampContinuity.DEFAULT_JOIN_GAP_90K) and max)
    }

    @Test
    fun `packets split across reads are reassembled and a partial packet is dropped at a join`() {
        val continuity = TsTimestampContinuity()
        val packet = pesPacket(pts = 500_000L)
        val output = ByteArrayOutputStream()
        output.write(continuity.process(packet.copyOfRange(0, 100)))
        assertThat(output.size()).isEqualTo(0)
        output.write(continuity.process(packet.copyOfRange(100, 188) + pesPacket(pts = 503_600L).copyOfRange(0, 50)))
        assertThat(output.toByteArray()).isEqualTo(packet)

        // The 50 pending bytes belong to the old connection and cannot be completed by the new one.
        continuity.markJoin()
        val next = continuity.process(pesPacket(pts = 10_000L))
        assertThat(next.size).isEqualTo(TsTimestampContinuity.TS_PACKET_SIZE)
        assertThat(ptsOf(next)).isEqualTo(500_000L + TsTimestampContinuity.DEFAULT_JOIN_GAP_90K)
    }

    @Test
    fun `bytes out of sync pass through`() {
        val continuity = TsTimestampContinuity()
        val junk = byteArrayOf(1, 2, 3)
        val packet = pesPacket(pts = 1_000L)
        assertThat(continuity.process(junk + packet)).isEqualTo(junk + packet)
    }

    @Test
    fun `join before any timestamp keeps the original clock`() {
        val continuity = TsTimestampContinuity()
        continuity.markJoin()
        val packet = pesPacket(pts = 123_456L)
        assertThat(continuity.process(packet)).isEqualTo(packet)
    }
}
