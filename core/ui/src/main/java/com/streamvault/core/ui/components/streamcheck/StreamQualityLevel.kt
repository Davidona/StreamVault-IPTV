package com.streamvault.core.ui.components.streamcheck

/** How good one measured value is. [BEST] is only for 4K and up, so it stands out from 1080p. */
enum class StreamQualityLevel { WEAK, OK, GOOD, BEST }

/**
 * What a picture size is called and counts as, and the H.264 bitrates that suit it: weak below [okFromBps], good
 * above [goodAboveBps]. The limits are judgement, not a standard. Tune them here.
 * The labels are the ones the player and movie pages use, the same in every language.
 */
private enum class PictureSize(
    val label: String,
    val level: StreamQualityLevel,
    val okFromBps: Long,
    val goodAboveBps: Long
) {
    UHD_8K("8K", StreamQualityLevel.BEST, 50_000_000L, 85_000_000L),
    UHD_4K("4K", StreamQualityLevel.BEST, 25_000_000L, 42_000_000L),
    QHD("2K", StreamQualityLevel.GOOD, 8_000_000L, 14_000_000L),
    FULL_HD("FHD", StreamQualityLevel.GOOD, 4_000_000L, 8_000_000L),
    HD("HD", StreamQualityLevel.OK, 2_500_000L, 5_000_000L),
    SD("SD", StreamQualityLevel.WEAK, 1_000_000L, 2_000_000L)
}

/** Either side is enough, because wide films have fewer lines and some 1080-line channels are only 1440 wide. */
private fun pictureSize(width: Int, height: Int): PictureSize? = when {
    width <= 0 || height <= 0 -> null
    width >= 6_400 || height >= 3_600 -> PictureSize.UHD_8K
    width >= 3_200 || height >= 1_800 -> PictureSize.UHD_4K
    width >= 2_400 || height >= 1_400 -> PictureSize.QHD
    width >= 1_800 || height >= 1_000 -> PictureSize.FULL_HD
    width >= 1_200 || height >= 700 -> PictureSize.HD
    else -> PictureSize.SD
}

/** "4K", "2K", "FHD", "HD" or "SD" for the measured picture, or null when its size is unknown. */
internal fun resolutionLabel(width: Int, height: Int): String? = pictureSize(width, height)?.label

internal fun resolutionLevel(width: Int, height: Int): StreamQualityLevel? = pictureSize(width, height)?.level

internal fun frameRateLevel(framesPerSecond: Int): StreamQualityLevel = when {
    framesPerSecond >= 50 -> StreamQualityLevel.GOOD
    framesPerSecond >= 24 -> StreamQualityLevel.OK
    else -> StreamQualityLevel.WEAK
}

/** Rated for the picture it has to fill, so null when the size is unknown. [efficientCodec] is HEVC and newer. */
internal fun bitrateLevel(bitrateBps: Long, width: Int, height: Int, efficientCodec: Boolean): StreamQualityLevel? {
    val size = pictureSize(width, height) ?: return null
    val comparableBps = if (efficientCodec) bitrateBps * 100 / EFFICIENT_CODEC_PERCENT else bitrateBps
    return when {
        comparableBps < size.okFromBps -> StreamQualityLevel.WEAK
        comparableBps <= size.goodAboveBps -> StreamQualityLevel.OK
        else -> StreamQualityLevel.GOOD
    }
}

/** Bitrate an efficient codec needs for the picture H.264 gives at 100. */
private const val EFFICIENT_CODEC_PERCENT = 60
