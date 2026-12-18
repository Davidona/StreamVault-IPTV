package com.streamvault.feature.live.presentation.epg

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.delay

private val LocalLiveGuideNow = compositionLocalOf { 0L }

@Composable
fun rememberLiveGuideNow(): Long {
    var currentTime by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            val now = System.currentTimeMillis()
            currentTime = now
            delay(millisUntilNextMinute(now))
        }
    }
    return currentTime
}

@Composable
fun LiveGuideNowProvider(content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalLiveGuideNow provides rememberLiveGuideNow()) {
        content()
    }
}

@Composable
fun currentLiveGuideNow(): Long = LocalLiveGuideNow.current

/** Delay to the next minute boundary; the guide shows minute-resolution times only. */
internal fun millisUntilNextMinute(now: Long): Long = 60_000L - Math.floorMod(now, 60_000L)
