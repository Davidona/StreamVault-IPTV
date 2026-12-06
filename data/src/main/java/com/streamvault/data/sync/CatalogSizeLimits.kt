package com.streamvault.data.sync

data class CatalogSizeLimits(
    val maxChannelsPerProvider: Int = 400_000,
    val maxMoviesPerProvider: Int = 400_000,
    val maxSeriesPerProvider: Int = 100_000,
    // Streaming import: memory scales with the entry caps below (staged in batches), not with
    // this byte cap, which only bounds download time and decompression bombs. Large Xtream
    // m3u_plus exports (400k+ live/VOD/episode entries at ~300 B+) exceed 100 MB.
    val maxM3uDecompressedBytes: Long = 512L * 1024L * 1024L,
    val maxM3uLineBytes: Int = 16 * 1024,
    val maxM3uEntries: Int = 500_000,
    val maxM3uCategoriesPerType: Int = 10_000,
    val maxM3uFieldLength: Int = 8_192,
    val maxM3uInvalidEntryRatioPercent: Int = 50
)
