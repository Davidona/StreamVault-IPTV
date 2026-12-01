package com.streamvault.player.timeshift

import java.io.ByteArrayOutputStream

/**
 * Keeps MPEG-TS timestamps continuous across the connection joins of a progressive live rewind
 * buffer.
 *
 * A progressive snapshot is one byte stream ([TimeshiftConcatDataSource]) built from chunks that
 * can come from separate connections (player reconnects, URL renewal, the player leaving and
 * re-joining live). Each connection starts at the server's current clock, so PCR/PTS/DTS jump at
 * the join. Media3's progressive TsExtractor has a single timestamp adjuster and ignores the TS
 * discontinuity_indicator, so a jump shows up as a gap (frozen picture) or as samples going back in
 * time. MPEG-TS has no in-band "reset" Media3 honours, so the join is marked by re-basing: after
 * [markJoin], every PCR/PTS/DTS of the new connection is shifted so its first timestamp follows the
 * last one written before the join. The continuity counter break at the join still makes the
 * extractor drop the partial PES that the cut left behind.
 *
 * Input may arrive in any slice size. Only whole 188-byte packets are emitted; a trailing partial
 * packet waits for the next [process] call, and is dropped at a join (it cannot be completed by a
 * different connection). Bytes that are not in packet sync are passed through untouched.
 */
internal class TsTimestampContinuity(
    /** Gap placed between the last timestamp before a join and the first one after it (90 kHz). */
    private val joinGap90k: Long = DEFAULT_JOIN_GAP_90K
) {
    private val pending = ByteArray(TS_PACKET_SIZE)
    private var pendingSize = 0
    private var offset90k = 0L
    private var joinPending = false
    private var lastPes90k: Long? = null
    private var lastPcr90k: Long? = null

    /** Number of joins that re-based timestamps (for logging and tests). */
    var rebasedJoins: Int = 0
        private set

    /** The bytes that follow come from a new connection. */
    fun markJoin() {
        pendingSize = 0
        // Nothing written yet: the first connection keeps its own timestamps.
        if (lastPes90k != null || lastPcr90k != null) joinPending = true
    }

    /** Returns the bytes to store for [input] (whole packets, timestamps re-based after a join). */
    fun process(input: ByteArray, length: Int = input.size): ByteArray {
        if (length <= 0) return EMPTY
        val out = ByteArrayOutputStream(length + TS_PACKET_SIZE)
        var index = 0
        if (pendingSize > 0) {
            val needed = TS_PACKET_SIZE - pendingSize
            val take = minOf(needed, length)
            System.arraycopy(input, 0, pending, pendingSize, take)
            pendingSize += take
            index = take
            if (pendingSize < TS_PACKET_SIZE) return EMPTY
            rewritePacket(pending, 0)
            out.write(pending, 0, TS_PACKET_SIZE)
            pendingSize = 0
        }
        while (index < length) {
            if (input[index] != SYNC_BYTE) {
                // Out of sync: pass bytes through up to the next sync byte; the extractor resyncs too.
                var next = index + 1
                while (next < length && input[next] != SYNC_BYTE) next++
                out.write(input, index, next - index)
                index = next
                continue
            }
            if (length - index < TS_PACKET_SIZE) {
                System.arraycopy(input, index, pending, 0, length - index)
                pendingSize = length - index
                break
            }
            val packet = input.copyOfRange(index, index + TS_PACKET_SIZE)
            rewritePacket(packet, 0)
            out.write(packet, 0, TS_PACKET_SIZE)
            index += TS_PACKET_SIZE
        }
        return out.toByteArray()
    }

    private fun rewritePacket(packet: ByteArray, start: Int) {
        val flags = packet[start + 3].toInt() and 0xFF
        val hasAdaptation = flags and 0x20 != 0
        val hasPayload = flags and 0x10 != 0
        var payloadStart = start + 4
        if (hasAdaptation) {
            val adaptationLength = packet[start + 4].toInt() and 0xFF
            payloadStart = start + 5 + adaptationLength
            if (adaptationLength >= 7 && (packet[start + 5].toInt() and 0x10) != 0) {
                rewritePcr(packet, start + 6)
            }
        }
        val unitStart = (packet[start + 1].toInt() and 0x40) != 0
        if (!hasPayload || !unitStart || payloadStart + 14 > start + TS_PACKET_SIZE) return
        if (packet[payloadStart] != 0.toByte() || packet[payloadStart + 1] != 0.toByte() ||
            packet[payloadStart + 2] != 1.toByte()
        ) return
        val streamId = packet[payloadStart + 3].toInt() and 0xFF
        if (streamId in STREAM_IDS_WITHOUT_PES_HEADER) return
        val ptsDtsFlags = (packet[payloadStart + 7].toInt() and 0xC0) ushr 6
        if (ptsDtsFlags == 2 || ptsDtsFlags == 3) {
            rewritePesTimestamp(packet, payloadStart + 9)
        }
        if (ptsDtsFlags == 3 && payloadStart + 19 <= start + TS_PACKET_SIZE) {
            rewritePesTimestamp(packet, payloadStart + 14)
        }
    }

    private fun rewritePcr(packet: ByteArray, at: Int) {
        val base = readPcrBase(packet, at)
        if (joinPending) resolveJoin(reference = lastPcr90k, first = base)
        val rewritten = wrap(base + offset90k)
        writePcrBase(packet, at, rewritten)
        lastPcr90k = laterOf(lastPcr90k, rewritten)
    }

    private fun rewritePesTimestamp(packet: ByteArray, at: Int) {
        val value = readPesTimestamp(packet, at)
        if (joinPending) resolveJoin(reference = lastPes90k, first = value)
        val rewritten = wrap(value + offset90k)
        writePesTimestamp(packet, at, rewritten)
        lastPes90k = laterOf(lastPes90k, rewritten)
    }

    /** First timestamp after a join: shift the new connection so it follows [reference]. */
    private fun resolveJoin(reference: Long?, first: Long) {
        joinPending = false
        val anchor = reference ?: lastPes90k ?: lastPcr90k ?: return
        offset90k = wrap(anchor + joinGap90k - first)
        rebasedJoins++
    }

    internal companion object {
        const val TS_PACKET_SIZE = 188
        private const val SYNC_BYTE: Byte = 0x47
        private const val TIMESTAMP_MASK = (1L shl 33) - 1
        const val DEFAULT_JOIN_GAP_90K = 3_600L // 40 ms, about one frame
        private val EMPTY = ByteArray(0)
        private val STREAM_IDS_WITHOUT_PES_HEADER = setOf(0xBC, 0xBE, 0xBF, 0xF0, 0xF1, 0xF2, 0xF8, 0xFF)

        fun wrap(value: Long): Long = value and TIMESTAMP_MASK

        /** The later of two 33-bit timestamps, allowing for wrap-around. */
        fun laterOf(current: Long?, candidate: Long): Long {
            if (current == null) return candidate
            val delta = wrap(candidate - current)
            return if (delta < (1L shl 32)) candidate else current
        }

        fun readPesTimestamp(data: ByteArray, at: Int): Long {
            val b0 = data[at].toLong() and 0xFF
            val b1 = data[at + 1].toLong() and 0xFF
            val b2 = data[at + 2].toLong() and 0xFF
            val b3 = data[at + 3].toLong() and 0xFF
            val b4 = data[at + 4].toLong() and 0xFF
            return ((b0 shr 1) and 0x07) shl 30 or (b1 shl 22) or ((b2 shr 1) shl 15) or (b3 shl 7) or (b4 shr 1)
        }

        fun writePesTimestamp(data: ByteArray, at: Int, value: Long) {
            val prefix = data[at].toInt() and 0xF0
            data[at] = (prefix or (((value shr 30) and 0x07).toInt() shl 1) or 0x01).toByte()
            data[at + 1] = ((value shr 22) and 0xFF).toByte()
            data[at + 2] = ((((value shr 15) and 0x7F).toInt() shl 1) or 0x01).toByte()
            data[at + 3] = ((value shr 7) and 0xFF).toByte()
            data[at + 4] = (((value and 0x7F).toInt() shl 1) or 0x01).toByte()
        }

        fun readPcrBase(data: ByteArray, at: Int): Long {
            val b0 = data[at].toLong() and 0xFF
            val b1 = data[at + 1].toLong() and 0xFF
            val b2 = data[at + 2].toLong() and 0xFF
            val b3 = data[at + 3].toLong() and 0xFF
            val b4 = data[at + 4].toLong() and 0xFF
            return (b0 shl 25) or (b1 shl 17) or (b2 shl 9) or (b3 shl 1) or (b4 shr 7)
        }

        fun writePcrBase(data: ByteArray, at: Int, value: Long) {
            data[at] = ((value shr 25) and 0xFF).toByte()
            data[at + 1] = ((value shr 17) and 0xFF).toByte()
            data[at + 2] = ((value shr 9) and 0xFF).toByte()
            data[at + 3] = ((value shr 1) and 0xFF).toByte()
            // Keep the 6 reserved bits and the extension's top bit.
            data[at + 4] = (((value and 0x01).toInt() shl 7) or (data[at + 4].toInt() and 0x7F)).toByte()
        }
    }
}
