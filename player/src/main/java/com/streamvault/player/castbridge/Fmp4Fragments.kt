package com.streamvault.player.castbridge

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream

/*
 * Fragmented MP4 pieces for the Cast audio bridge. The init segment (ftyp + moov, with the codec
 * boxes) comes from Media3's FragmentedMp4Muxer; fragments (moof + mdat) are written here so the
 * bridge decides exactly where each HLS segment starts.
 */

internal enum class Fmp4Handler { VIDEO, AUDIO, OTHER }

/** A track as the init segment declares it. */
internal data class Fmp4TrackInfo(val trackId: Int, val timescale: Long, val handler: Fmp4Handler)

internal class Fmp4ParseException(message: String) : Exception(message)

/** Reads track ids, timescales and handler types from an init segment's moov box. */
internal fun parseFmp4InitTracks(init: ByteArray): List<Fmp4TrackInfo> {
    val moov = childBoxes(init, 0, init.size).firstOrNull { it.type == "moov" }
        ?: throw Fmp4ParseException("init segment has no moov")
    return childBoxes(init, moov.contentStart, moov.end).filter { it.type == "trak" }.map { trak ->
        val children = childBoxes(init, trak.contentStart, trak.end)
        val tkhd = children.firstOrNull { it.type == "tkhd" } ?: throw Fmp4ParseException("trak has no tkhd")
        val trackIdOffset = tkhd.contentStart + if (init[tkhd.contentStart].toInt() == 1) 20 else 12
        val trackId = readUInt32(init, trackIdOffset).toInt()
        val mdia = children.firstOrNull { it.type == "mdia" } ?: throw Fmp4ParseException("trak has no mdia")
        val mdiaChildren = childBoxes(init, mdia.contentStart, mdia.end)
        val mdhd = mdiaChildren.firstOrNull { it.type == "mdhd" } ?: throw Fmp4ParseException("mdia has no mdhd")
        val timescaleOffset = mdhd.contentStart + if (init[mdhd.contentStart].toInt() == 1) 20 else 12
        val timescale = readUInt32(init, timescaleOffset)
        val hdlr = mdiaChildren.firstOrNull { it.type == "hdlr" } ?: throw Fmp4ParseException("mdia has no hdlr")
        val handler = when (String(init, hdlr.contentStart + 8, 4, Charsets.ISO_8859_1)) {
            "vide" -> Fmp4Handler.VIDEO
            "soun" -> Fmp4Handler.AUDIO
            else -> Fmp4Handler.OTHER
        }
        if (timescale <= 0L) throw Fmp4ParseException("track $trackId has no timescale")
        Fmp4TrackInfo(trackId, timescale, handler)
    }
}

internal data class Fmp4Box(val type: String, val start: Int, val contentStart: Int, val end: Int)

/** Top-level boxes of [data] between [from] and [to]. */
internal fun childBoxes(data: ByteArray, from: Int, to: Int): List<Fmp4Box> {
    val boxes = mutableListOf<Fmp4Box>()
    var offset = from
    while (offset + 8 <= to) {
        var size = readUInt32(data, offset)
        val type = String(data, offset + 4, 4, Charsets.ISO_8859_1)
        var headerSize = 8
        if (size == 1L) {
            if (offset + 16 > to) throw Fmp4ParseException("truncated large box")
            size = readUInt64(data, offset + 8)
            headerSize = 16
        } else if (size == 0L) {
            size = (to - offset).toLong()
        }
        if (size < headerSize || offset + size > to) throw Fmp4ParseException("box $type overruns its parent")
        boxes += Fmp4Box(type, offset, offset + headerSize, (offset + size).toInt())
        offset += size.toInt()
    }
    return boxes
}

private fun readUInt32(data: ByteArray, offset: Int): Long =
    ((data[offset].toLong() and 0xFF) shl 24) or
        ((data[offset + 1].toLong() and 0xFF) shl 16) or
        ((data[offset + 2].toLong() and 0xFF) shl 8) or
        (data[offset + 3].toLong() and 0xFF)

private fun readUInt64(data: ByteArray, offset: Int): Long =
    (readUInt32(data, offset) shl 32) or readUInt32(data, offset + 4)

/** One sample of a fragment, in its track's timescale. */
internal data class Fmp4Sample(
    val size: Int,
    val duration: Long,
    val isSync: Boolean,
    val compositionOffset: Long
)

/** One track's run in a fragment: its samples, their bytes in order, and the first decode time. */
internal class Fmp4TrackRun(
    val trackId: Int,
    val baseDecodeTime: Long,
    val samples: List<Fmp4Sample>,
    val data: ByteArray
)

/** Writes moof + mdat for [runs]; empty runs are left out. */
internal fun writeFmp4Fragment(sequenceNumber: Int, runs: List<Fmp4TrackRun>): ByteArray {
    val present = runs.filter { it.samples.isNotEmpty() }
    require(present.isNotEmpty()) { "a fragment needs at least one sample" }
    val moofSize = 8 + MFHD_SIZE + present.sumOf { trafSize(it) }
    val mdatPayload = present.sumOf { it.data.size }
    val out = ByteArrayOutputStream(moofSize + 8 + mdatPayload)
    val data = DataOutputStream(out)
    data.writeInt(moofSize)
    data.writeBytes("moof")
    data.writeInt(MFHD_SIZE)
    data.writeBytes("mfhd")
    data.writeInt(0)
    data.writeInt(sequenceNumber)
    var dataOffset = moofSize + 8
    for (run in present) {
        data.writeInt(trafSize(run))
        data.writeBytes("traf")
        data.writeInt(TFHD_SIZE)
        data.writeBytes("tfhd")
        data.writeInt(TFHD_DEFAULT_BASE_IS_MOOF)
        data.writeInt(run.trackId)
        data.writeInt(TFDT_SIZE)
        data.writeBytes("tfdt")
        data.writeInt(0x01000000)
        data.writeLong(run.baseDecodeTime)
        data.writeInt(trunSize(run))
        data.writeBytes("trun")
        // Version 1: signed composition offsets, so B-frames may sit before their decode time.
        data.writeInt(0x01000000 or TRUN_FLAGS)
        data.writeInt(run.samples.size)
        data.writeInt(dataOffset)
        for (sample in run.samples) {
            data.writeInt(sample.duration.coerceIn(0L, 0xFFFFFFFFL).toInt())
            data.writeInt(sample.size)
            data.writeInt(if (sample.isSync) SYNC_SAMPLE_FLAGS else NON_SYNC_SAMPLE_FLAGS)
            data.writeInt(sample.compositionOffset.coerceIn(Int.MIN_VALUE.toLong(), Int.MAX_VALUE.toLong()).toInt())
        }
        dataOffset += run.data.size
    }
    data.writeInt(8 + mdatPayload)
    data.writeBytes("mdat")
    for (run in present) data.write(run.data)
    data.flush()
    return out.toByteArray()
}

private fun trunSize(run: Fmp4TrackRun): Int = 8 + 4 + 4 + 4 + run.samples.size * 16

private fun trafSize(run: Fmp4TrackRun): Int = 8 + TFHD_SIZE + TFDT_SIZE + trunSize(run)

private const val MFHD_SIZE = 16
private const val TFHD_SIZE = 16
private const val TFDT_SIZE = 20
private const val TFHD_DEFAULT_BASE_IS_MOOF = 0x020000
/** data-offset, sample-duration, sample-size, sample-flags, sample-composition-time-offset. */
private const val TRUN_FLAGS = 0x000001 or 0x000100 or 0x000200 or 0x000400 or 0x000800
/** sample_depends_on = 2 (does not depend on others). */
private const val SYNC_SAMPLE_FLAGS = 0x02000000
/** sample_depends_on = 1, sample_is_non_sync_sample = 1. */
private const val NON_SYNC_SAMPLE_FLAGS = 0x01010000
