package com.streamvault.player.castbridge

import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import java.nio.ByteBuffer

/** Real 320x240 H.264 baseline parameter sets (x264), with start codes as Media3's TS reader gives them. */
internal val TEST_SPS = hex("000000016742c00dd90141fb011000000300100000030320f142a480")
internal val TEST_PPS = hex("0000000168cb83cb20")

internal fun hex(value: String): ByteArray = ByteArray(value.length / 2) { value.substring(it * 2, it * 2 + 2).toInt(16).toByte() }

internal fun testVideoFormat(): Format = Format.Builder()
    .setSampleMimeType(MimeTypes.VIDEO_H264)
    .setWidth(320)
    .setHeight(240)
    .setInitializationData(listOf(TEST_SPS, TEST_PPS))
    .build()

/** AAC-LC, 48 kHz, stereo AudioSpecificConfig. */
internal fun testAudioFormat(): Format = aacFormat(48_000, 2, hex("1190"))

/** An Annex-B "IDR" or "non-IDR" access unit (content is not decoded by the tests). */
internal fun annexBFrame(isKey: Boolean, size: Int = 40): ByteArray =
    byteArrayOf(0, 0, 0, 1, if (isKey) 0x65 else 0x41) + ByteArray(size) { (it % 7 + 1).toByte() }

internal class ParsedTrun(val sampleCount: Int, val dataOffset: Int, val durations: List<Long>, val sizes: List<Int>, val flags: List<Int>, val ctos: List<Int>)

internal class ParsedTraf(val trackId: Int, val baseDecodeTime: Long, val trun: ParsedTrun)

internal class ParsedFragment(val sequence: Int, val trafs: List<ParsedTraf>, val moofSize: Int, val mdatPayloadStart: Int, val mdatPayloadSize: Int)

internal fun parseFragment(bytes: ByteArray): ParsedFragment {
    val top = childBoxes(bytes, 0, bytes.size)
    val moof = top.single { it.type == "moof" }
    val mdat = top.single { it.type == "mdat" }
    val buffer = ByteBuffer.wrap(bytes)
    val moofChildren = childBoxes(bytes, moof.contentStart, moof.end)
    val mfhd = moofChildren.single { it.type == "mfhd" }
    val sequence = buffer.getInt(mfhd.contentStart + 4)
    val trafs = moofChildren.filter { it.type == "traf" }.map { traf ->
        val children = childBoxes(bytes, traf.contentStart, traf.end)
        val tfhd = children.single { it.type == "tfhd" }
        val tfdt = children.single { it.type == "tfdt" }
        val trun = children.single { it.type == "trun" }
        var p = trun.contentStart + 4
        val count = buffer.getInt(p); p += 4
        val offset = buffer.getInt(p); p += 4
        val durations = ArrayList<Long>(); val sizes = ArrayList<Int>(); val flags = ArrayList<Int>(); val ctos = ArrayList<Int>()
        repeat(count) {
            durations += buffer.getInt(p).toLong() and 0xFFFFFFFFL
            sizes += buffer.getInt(p + 4)
            flags += buffer.getInt(p + 8)
            ctos += buffer.getInt(p + 12)
            p += 16
        }
        ParsedTraf(
            trackId = buffer.getInt(tfhd.contentStart + 4),
            baseDecodeTime = buffer.getLong(tfdt.contentStart + 4),
            trun = ParsedTrun(count, offset, durations, sizes, flags, ctos)
        )
    }
    return ParsedFragment(sequence, trafs, moof.end - moof.start, mdat.contentStart, mdat.end - mdat.contentStart)
}
