package com.streamvault.player.castbridge

import com.google.common.truth.Truth.assertThat
import org.junit.Assert.assertThrows
import org.junit.Test

class Fmp4FragmentsTest {

    @Test
    fun `fragment data offsets point at each track's bytes in mdat`() {
        val video = Fmp4TrackRun(
            trackId = 1,
            baseDecodeTime = 900_000L,
            samples = listOf(Fmp4Sample(3, 3600, isSync = true, compositionOffset = 0), Fmp4Sample(2, 3600, false, -3600)),
            data = byteArrayOf(1, 2, 3, 4, 5)
        )
        val audio = Fmp4TrackRun(2, 480_000L, listOf(Fmp4Sample(4, 1024, true, 0)), byteArrayOf(9, 9, 9, 9))

        val bytes = writeFmp4Fragment(7, listOf(video, audio))
        val parsed = parseFragment(bytes)

        assertThat(parsed.sequence).isEqualTo(7)
        assertThat(parsed.trafs.map { it.trackId }).containsExactly(1, 2).inOrder()
        assertThat(parsed.trafs[0].baseDecodeTime).isEqualTo(900_000L)
        assertThat(parsed.trafs[0].trun.ctos).containsExactly(0, -3600).inOrder()
        assertThat(parsed.trafs[0].trun.flags).containsExactly(0x02000000, 0x01010000).inOrder()
        // default-base-is-moof: offsets count from the start of moof.
        assertThat(bytes.copyOfRange(parsed.trafs[0].trun.dataOffset, parsed.trafs[0].trun.dataOffset + 5))
            .isEqualTo(byteArrayOf(1, 2, 3, 4, 5))
        assertThat(bytes.copyOfRange(parsed.trafs[1].trun.dataOffset, parsed.trafs[1].trun.dataOffset + 4))
            .isEqualTo(byteArrayOf(9, 9, 9, 9))
        assertThat(parsed.mdatPayloadSize).isEqualTo(9)
        assertThat(bytes.size).isEqualTo(parsed.moofSize + 8 + 9)
    }

    @Test
    fun `empty runs are left out of the fragment`() {
        val video = Fmp4TrackRun(1, 0L, listOf(Fmp4Sample(1, 1, true, 0)), byteArrayOf(1))
        val audio = Fmp4TrackRun(2, 0L, emptyList(), ByteArray(0))

        val parsed = parseFragment(writeFmp4Fragment(1, listOf(video, audio)))

        assertThat(parsed.trafs.map { it.trackId }).containsExactly(1)
    }

    @Test
    fun `a fragment with no samples is refused`() {
        assertThrows(IllegalArgumentException::class.java) {
            writeFmp4Fragment(1, listOf(Fmp4TrackRun(1, 0L, emptyList(), ByteArray(0))))
        }
    }

    @Test
    fun `box parsing rejects a box that overruns its parent`() {
        val broken = byteArrayOf(0, 0, 0, 64, 'm'.code.toByte(), 'o'.code.toByte(), 'o'.code.toByte(), 'v'.code.toByte())

        assertThrows(Fmp4ParseException::class.java) { childBoxes(broken, 0, broken.size) }
    }

    @Test
    fun `annex-b samples become length-prefixed without delimiters`() {
        val aud = byteArrayOf(0, 0, 0, 1, 0x09, 0xF0.toByte())
        val idr = byteArrayOf(0, 0, 1, 0x65, 1, 2, 3, 0)
        val sei = byteArrayOf(0, 0, 0, 1, 0x06, 7)

        val converted = annexBToLengthPrefixed(aud + idr + sei, isHevc = false)

        assertThat(converted).isEqualTo(byteArrayOf(0, 0, 0, 4, 0x65, 1, 2, 3, 0, 0, 0, 2, 0x06, 7))
    }

    @Test
    fun `hevc access unit delimiters are dropped`() {
        val aud = byteArrayOf(0, 0, 0, 1, (35 shl 1).toByte(), 1, 0x50)
        val idr = byteArrayOf(0, 0, 0, 1, (19 shl 1).toByte(), 1, 9)

        assertThat(annexBToLengthPrefixed(aud + idr, isHevc = true)).isEqualTo(byteArrayOf(0, 0, 0, 3, 38, 1, 9))
    }

    @Test
    fun `a length prefix that looks like a 3-byte start code is kept`() {
        val sample = byteArrayOf(0, 0, 1, 0x2C, 0x65) + ByteArray(299) { 7 }

        assertThat(annexBToLengthPrefixed(sample, isHevc = false)).isSameInstanceAs(sample)
    }

    @Test
    fun `length-prefixed samples pass through unchanged`() {
        val sample = byteArrayOf(0, 0, 0, 3, 0x65, 1, 2)

        assertThat(annexBToLengthPrefixed(sample, isHevc = false)).isSameInstanceAs(sample)
    }
}
