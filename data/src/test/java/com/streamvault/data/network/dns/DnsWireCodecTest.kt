package com.streamvault.data.network.dns

import com.google.common.truth.Truth.assertThat
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.net.Inet4Address
import java.net.Inet6Address
import org.junit.Test

class DnsWireCodecTest {

    @Test
    fun `encodeQuery writes standard RD=1 header and DNS labels`() {
        val query = DnsWireCodec.encodeQuery("api.example.com", DnsWireCodec.TYPE_A, 0x1234)

        assertThat(query[0]).isEqualTo(0x12.toByte())
        assertThat(query[1]).isEqualTo(0x34.toByte())
        assertThat(query[2]).isEqualTo(0x01.toByte()) // RD = 1
        assertThat(query[5]).isEqualTo(1.toByte())    // QDCOUNT = 1
        // First label length 3 ("api")
        assertThat(query[12]).isEqualTo(3.toByte())
    }

    @Test
    fun `decodeResponse parses compressed A and AAAA records and clamps TTL`() {
        val packet = buildResponsePacket(
            hostname = "cdn.example.com",
            type = DnsWireCodec.TYPE_A,
            ttlSeconds = 5, // Below minimum clamp (30s)
            rdata = byteArrayOf(93, 184.toByte(), 216.toByte(), 34)
        )
        val decodedA = DnsWireCodec.decodeResponse(packet)
        assertThat(decodedA.rcode).isEqualTo(0)
        assertThat(decodedA.minTtlSeconds).isEqualTo(30L)
        assertThat(decodedA.addresses).hasSize(1)
        assertThat(decodedA.addresses[0]).isInstanceOf(Inet4Address::class.java)
        assertThat(decodedA.addresses[0].hostAddress).isEqualTo("93.184.216.34")

        val ipv6Bytes = byteArrayOf(
            0x26, 0x06, 0x28, 0x00, 0x02, 0x20, 0x00, 0x01,
            0x02, 0x48, 0x18, 0x93.toByte(), 0x25, 0xc8.toByte(), 0x19, 0x46
        )
        val packetV6 = buildResponsePacket(
            hostname = "cdn.example.com",
            type = DnsWireCodec.TYPE_AAAA,
            ttlSeconds = 9999, // Above max clamp (3600s)
            rdata = ipv6Bytes
        )
        val decodedAAAA = DnsWireCodec.decodeResponse(packetV6)
        assertThat(decodedAAAA.minTtlSeconds).isEqualTo(3600L)
        assertThat(decodedAAAA.addresses).hasSize(1)
        assertThat(decodedAAAA.addresses[0]).isInstanceOf(Inet6Address::class.java)
    }

    companion object {
        fun buildResponsePacket(
            hostname: String,
            type: Int,
            ttlSeconds: Int,
            rdata: ByteArray,
            transactionId: Int = 0x0001
        ): ByteArray {
            val outBuffer = ByteArrayOutputStream()
            val out = DataOutputStream(outBuffer)
            out.writeShort(transactionId)
            out.writeShort(0x8180) // Response, NOERROR
            out.writeShort(1)      // QDCOUNT
            out.writeShort(1)      // ANCOUNT
            out.writeShort(0)
            out.writeShort(0)

            for (label in hostname.split('.')) {
                val bytes = label.toByteArray(Charsets.US_ASCII)
                out.writeByte(bytes.size)
                out.write(bytes)
            }
            out.writeByte(0)
            out.writeShort(type)
            out.writeShort(1) // IN

            // Compressed pointer to offset 12 (question QNAME)
            out.writeShort(0xC00C)
            out.writeShort(type)
            out.writeShort(1) // IN
            out.writeInt(ttlSeconds)
            out.writeShort(rdata.size)
            out.write(rdata)
            out.flush()
            return outBuffer.toByteArray()
        }
    }
}
