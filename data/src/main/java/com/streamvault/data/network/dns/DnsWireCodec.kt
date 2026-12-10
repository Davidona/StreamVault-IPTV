package com.streamvault.data.network.dns

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.net.InetAddress

/**
 * Pure-Kotlin RFC 1035 DNS wire codec supporting TYPE_A (IPv4) and TYPE_AAAA (IPv6) queries
 * and compressed DNS response name parsing without external dependencies or native JNI libraries.
 */
internal object DnsWireCodec {
    const val TYPE_A = 1
    const val TYPE_AAAA = 28
    private const val CLASS_IN = 1
    private const val HEADER_BYTES = 12
    private const val MIN_TTL_SECONDS = 30L
    private const val MAX_TTL_SECONDS = 3600L

    data class DnsWireResponse(
        val rcode: Int,
        val addresses: List<InetAddress>,
        val minTtlSeconds: Long
    )

    fun encodeQuery(hostname: String, recordType: Int, transactionId: Int): ByteArray {
        val cleanHost = hostname.trim().trimEnd('.')
        require(cleanHost.isNotEmpty()) { "Hostname cannot be blank" }

        val buffer = ByteArrayOutputStream(64)
        val out = DataOutputStream(buffer)
        out.writeShort(transactionId and 0xFFFF)
        out.writeShort(0x0100) // Standard query, Recursion Desired (RD=1)
        out.writeShort(1)      // QDCOUNT = 1
        out.writeShort(0)      // ANCOUNT = 0
        out.writeShort(0)      // NSCOUNT = 0
        out.writeShort(0)      // ARCOUNT = 0

        for (label in cleanHost.split('.')) {
            val labelBytes = label.toByteArray(Charsets.US_ASCII)
            require(labelBytes.size in 1..63) { "Invalid DNS label length for $hostname" }
            out.writeByte(labelBytes.size)
            out.write(labelBytes)
        }
        out.writeByte(0) // Root terminator
        out.writeShort(recordType)
        out.writeShort(CLASS_IN)
        out.flush()
        return buffer.toByteArray()
    }

    fun decodeResponse(packet: ByteArray): DnsWireResponse {
        require(packet.size >= HEADER_BYTES) { "DNS packet truncated (${packet.size} bytes)" }
        val flags = readUInt16(packet, 2)
        val rcode = flags and 0x0F
        val qdCount = readUInt16(packet, 4)
        val anCount = readUInt16(packet, 6)

        var offset = HEADER_BYTES
        repeat(qdCount) {
            offset = skipName(packet, offset)
            if (offset + 4 > packet.size) error("Truncated DNS question section")
            offset += 4
        }

        val addresses = ArrayList<InetAddress>(anCount)
        var minTtl: Long? = null

        repeat(anCount) {
            offset = skipName(packet, offset)
            if (offset + 10 > packet.size) return@repeat
            val rrType = readUInt16(packet, offset)
            val rrClass = readUInt16(packet, offset + 2)
            val ttl = readUInt32(packet, offset + 4)
            val rdLength = readUInt16(packet, offset + 8)
            offset += 10
            if (offset + rdLength > packet.size) error("Truncated DNS RDATA section")

            if (rrClass == CLASS_IN) {
                if ((rrType == TYPE_A && rdLength == 4) || (rrType == TYPE_AAAA && rdLength == 16)) {
                    val raw = packet.copyOfRange(offset, offset + rdLength)
                    addresses.add(InetAddress.getByAddress(raw))
                    if (ttl > 0) {
                        minTtl = minOf(minTtl ?: ttl, ttl)
                    }
                }
            }
            offset += rdLength
        }

        val boundedTtl = (minTtl ?: MIN_TTL_SECONDS).coerceIn(MIN_TTL_SECONDS, MAX_TTL_SECONDS)
        return DnsWireResponse(
            rcode = rcode,
            addresses = addresses,
            minTtlSeconds = boundedTtl
        )
    }

    private fun skipName(packet: ByteArray, startOffset: Int): Int {
        var offset = startOffset
        var jumps = 0
        while (offset < packet.size) {
            val length = packet[offset].toInt() and 0xFF
            if (length == 0) return offset + 1
            if ((length and 0xC0) == 0xC0) {
                if (offset + 1 >= packet.size) error("Truncated DNS compression pointer")
                return offset + 2
            }
            if ((length and 0xC0) != 0) error("Invalid DNS label prefix bits")
            offset += 1 + length
            if (++jumps > 128) error("Excessive DNS label hops")
        }
        error("Unterminated DNS name")
    }

    private fun readUInt16(packet: ByteArray, offset: Int): Int =
        ((packet[offset].toInt() and 0xFF) shl 8) or (packet[offset + 1].toInt() and 0xFF)

    private fun readUInt32(packet: ByteArray, offset: Int): Long =
        ((packet[offset].toLong() and 0xFF) shl 24) or
            ((packet[offset + 1].toLong() and 0xFF) shl 16) or
            ((packet[offset + 2].toLong() and 0xFF) shl 8) or
            (packet[offset + 3].toLong() and 0xFF)
}
