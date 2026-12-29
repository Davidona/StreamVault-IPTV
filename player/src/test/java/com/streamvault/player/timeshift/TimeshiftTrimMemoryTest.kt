package com.streamvault.player.timeshift

import android.content.ComponentCallbacks2
import android.content.Context
import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.StreamInfo
import com.streamvault.domain.model.StreamType
import com.streamvault.domain.model.TimeshiftBackendPreference
import com.streamvault.domain.util.LivePlaybackByteTap
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/** Leaving the app must keep the memory rewind buffer; only memory pressure drops it. */
@RunWith(RobolectricTestRunner::class)
class TimeshiftTrimMemoryTest {

    private val context: Context = RuntimeEnvironment.getApplication()
    private val manager = DefaultLiveTimeshiftManager(context, OkHttpClient(), LivePlaybackByteTap())

    @After
    fun tearDown() = runBlocking { manager.close() }

    private suspend fun startMemorySession() = manager.startSession(
        StreamInfo(url = "https://provider.invalid/live.ts", streamType = StreamType.MPEG_TS),
        channelKey = "trim",
        config = TimeshiftConfig(enabled = true, backendPreference = TimeshiftBackendPreference.MEMORY)
    )

    @Test
    fun `leaving the app keeps the memory buffer`() = runBlocking {
        startMemorySession()

        manager.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN)
        manager.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_BACKGROUND)
        delay(500L)

        assertThat(manager.state.value.status).isEqualTo(LiveTimeshiftStatus.PREPARING)
        assertThat(manager.state.value.bufferReleased).isFalse()
    }

    @Test
    fun `critical memory pressure releases the memory buffer`() = runBlocking {
        startMemorySession()

        manager.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL)

        val state = withTimeout(5_000L) { manager.state.first { it.status == LiveTimeshiftStatus.FAILED } }
        assertThat(state.bufferReleased).isTrue()
    }

    @Test
    fun `a system low memory signal releases the memory buffer`() = runBlocking {
        startMemorySession()

        manager.onLowMemory()

        val state = withTimeout(5_000L) { manager.state.first { it.status == LiveTimeshiftStatus.FAILED } }
        assertThat(state.bufferReleased).isTrue()
    }
}
