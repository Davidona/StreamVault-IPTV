package com.streamvault.data.remote.stalker

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class StalkerDirectMediaSniffTest {
    private val bom = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte())

    private fun ts(packets: Int) = ByteArray(188 * packets).also { bytes ->
        for (i in 0 until packets) bytes[i * 188] = 0x47
    }

    @Test
    fun bomPrefixedJsonWithOctetStreamIsNotMedia() {
        val body = bom + """{"js":{"cmd":"x"}}""".toByteArray()
        assertThat(isDirectMediaPayload(body, "application/octet-stream")).isFalse()
    }

    @Test
    fun bomAndWhitespacePrefixedJsonIsNotMedia() {
        val body = bom + "  \n[1]".toByteArray()
        assertThat(isDirectMediaPayload(body, "application/octet-stream")).isFalse()
    }

    @Test
    fun shortTextStartingWithGIsNotTransportStream() {
        assertThat(isDirectMediaPayload("Gone".toByteArray(), "text/plain")).isFalse()
        assertThat(isDirectMediaPayload("GeoIP blocked".toByteArray(), "text/plain")).isFalse()
    }

    @Test
    fun transportStreamNeedsTwoSyncBytes() {
        assertThat(isDirectMediaPayload(ts(2), "text/plain")).isTrue()
        val broken = ts(2).also { it[188] = 0 }
        assertThat(isDirectMediaPayload(broken, "text/plain")).isFalse()
        assertThat(isDirectMediaPayload(ts(1), "text/plain")).isFalse()
    }

    @Test
    fun mediaMimeStillAccepted() {
        assertThat(isDirectMediaPayload(byteArrayOf(1, 2, 3), "video/mp2t; charset=x")).isTrue()
    }
}
