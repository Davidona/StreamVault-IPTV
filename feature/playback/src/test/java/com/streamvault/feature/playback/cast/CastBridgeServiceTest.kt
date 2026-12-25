package com.streamvault.feature.playback.cast

import android.app.Application
import android.os.PowerManager
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.doThrow
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf

@RunWith(RobolectricTestRunner::class)
class CastBridgeServiceTest {

    @Test
    fun `start followed immediately by stop dispatches foreground start and stop intents`() {
        val app: Application = RuntimeEnvironment.getApplication()
        val controller = DefaultCastBridgeForegroundController(app)

        controller.start("Living Room")
        controller.stop()

        val started = shadowOf(app).nextStartedService
        assertThat(started?.action).isEqualTo(CastBridgeService.ACTION_START)
        assertThat(started?.getStringExtra(CastBridgeService.EXTRA_RECEIVER_NAME)).isEqualTo("Living Room")
        assertThat(shadowOf(app).nextStoppedService?.component?.className)
            .isEqualTo(CastBridgeService::class.java.name)
    }

    @Test
    fun `onDestroy stops foreground and swallows lock release failures`() {
        val service = Robolectric.buildService(CastBridgeService::class.java).get()
        val wakeLock = mock<PowerManager.WakeLock> {
            whenever(it.isHeld).thenReturn(true)
            doThrow(RuntimeException("already released")).whenever(it).release()
        }
        CastBridgeService::class.java.getDeclaredField("wakeLock").apply {
            isAccessible = true
            set(service, wakeLock)
        }

        service.onDestroy()

        assertThat(shadowOf(service).isForegroundStopped).isTrue()
    }
}
