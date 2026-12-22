package com.streamvault.domain.streamcheck

import com.streamvault.domain.model.Channel

/**
 * Sorts by check result: working channels first, by resolution, then frame rate, then bitrate, each highest first.
 * After them audio-only channels, channels without a result, black screens, and channels that do not work.
 * Equal channels keep the order they came in, so a list nobody checked stays as it is.
 */
fun <T> List<T>.rankedByCheck(
    results: Map<ChannelCheckKey, ChannelCheckState.Verdict>,
    channelOf: (T) -> Channel
): List<T> {
    if (results.isEmpty()) return this
    fun resultOf(item: T) = results[channelOf(item).streamCheckKey]
    fun qualityOf(item: T) = (resultOf(item) as? ChannelCheckState.Working)?.quality
    return sortedWith(
        compareBy<T> { groupOf(resultOf(it)) }
            .thenByDescending { qualityOf(it)?.pixels ?: 0L }
            .thenByDescending { qualityOf(it)?.framesPerSecond ?: 0 }
            .thenByDescending { qualityOf(it)?.bitrateBps ?: 0L }
    )
}

private fun groupOf(result: ChannelCheckState.Verdict?): Int = when (result) {
    is ChannelCheckState.Working -> 0
    ChannelCheckState.AudioOnly -> 1
    is ChannelCheckState.Unknown, null -> 2
    is ChannelCheckState.BlackScreen -> 3
    is ChannelCheckState.NotWorking -> 4
}

private val StreamQuality.pixels: Long get() = width.toLong() * height
