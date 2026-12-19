package com.streamvault.player.castbridge

import java.io.ByteArrayOutputStream

/**
 * MP4 stores H.264/H.265 NAL units with 4-byte length prefixes, while Media3's extractors hand
 * out Annex-B samples (start codes). Converts [sample] to length-prefixed form, dropping access
 * unit delimiters (H.264 type 9, H.265 type 35), which MP4 does not carry. A sample that does not
 * start with a start code is assumed to be length-prefixed already and is returned as is.
 */
internal fun annexBToLengthPrefixed(sample: ByteArray, isHevc: Boolean): ByteArray {
    val firstStart = findStartCode(sample, 0) ?: return sample
    if (firstStart.offset != 0) return sample
    // A length prefix of 256..511 also begins 00 00 01: if the lengths chain exactly to the end, it
    // is length-prefixed. A 4-byte start code is always Annex-B.
    if (firstStart.length == 3 && chainsAsLengthPrefixed(sample)) return sample
    val out = ByteArrayOutputStream(sample.size + 16)
    var current: StartCode = firstStart
    while (true) {
        val nalStart = current.offset + current.length
        val next = findStartCode(sample, nalStart)
        var nalEnd = next?.offset ?: sample.size
        // Trailing zero bytes belong to the next start code (zero_byte), not to this unit.
        while (nalEnd > nalStart && sample[nalEnd - 1].toInt() == 0) nalEnd--
        val nalSize = nalEnd - nalStart
        if (nalSize > 0 && !isAccessUnitDelimiter(sample[nalStart], isHevc)) {
            out.write(nalSize ushr 24)
            out.write(nalSize ushr 16)
            out.write(nalSize ushr 8)
            out.write(nalSize)
            out.write(sample, nalStart, nalSize)
        }
        current = next ?: break
    }
    return out.toByteArray()
}

/**
 * True when the length-prefixed [sample] holds at least one coded slice. Media3's TS reader can
 * hand out a delimiter-only access unit next to each frame, which is empty once delimiters go.
 */
internal fun containsVideoSlice(sample: ByteArray, isHevc: Boolean): Boolean {
    var offset = 0L
    while (offset + 4 < sample.size) {
        val i = offset.toInt()
        val length = ((sample[i].toLong() and 0xFF) shl 24) or ((sample[i + 1].toLong() and 0xFF) shl 16) or
            ((sample[i + 2].toLong() and 0xFF) shl 8) or (sample[i + 3].toLong() and 0xFF)
        if (length <= 0L) return false
        val header = sample[i + 4].toInt()
        val isSlice = if (isHevc) (header shr 1 and 0x3F) <= 31 else (header and 0x1F) in 1..5
        if (isSlice) return true
        offset += 4 + length
    }
    return false
}

private fun chainsAsLengthPrefixed(sample: ByteArray): Boolean {
    var offset = 0L
    while (offset + 4 <= sample.size) {
        val i = offset.toInt()
        val length = ((sample[i].toLong() and 0xFF) shl 24) or ((sample[i + 1].toLong() and 0xFF) shl 16) or
            ((sample[i + 2].toLong() and 0xFF) shl 8) or (sample[i + 3].toLong() and 0xFF)
        if (length <= 0L) return false
        offset += 4 + length
    }
    return offset == sample.size.toLong()
}

private class StartCode(val offset: Int, val length: Int)

private fun findStartCode(data: ByteArray, from: Int): StartCode? {
    var i = from
    while (i + 2 < data.size) {
        if (data[i].toInt() == 0 && data[i + 1].toInt() == 0) {
            if (data[i + 2].toInt() == 1) return StartCode(i, 3)
            if (data[i + 2].toInt() == 0 && i + 3 < data.size && data[i + 3].toInt() == 1) return StartCode(i, 4)
        }
        i++
    }
    return null
}

private fun isAccessUnitDelimiter(header: Byte, isHevc: Boolean): Boolean =
    if (isHevc) (header.toInt() shr 1 and 0x3F) == 35 else (header.toInt() and 0x1F) == 9
