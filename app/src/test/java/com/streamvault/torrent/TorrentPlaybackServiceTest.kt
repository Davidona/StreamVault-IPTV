package com.streamvault.torrent

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.mock
import org.mockito.kotlin.verifyNoInteractions
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

@RunWith(RobolectricTestRunner::class)
class TorrentPlaybackServiceTest {

    @Test
    fun `refreshNotification returns immediately when service is destroyed`() {
        val service = Robolectric.buildService(TorrentPlaybackService::class.java).get()
        val engine = mock<TorrentEngine>()
        TorrentPlaybackService::class.java.getDeclaredField("engine").apply {
            isAccessible = true
            set(service, engine)
        }
        TorrentPlaybackService::class.java.getDeclaredField("destroyed").apply {
            isAccessible = true
            setBoolean(service, true)
        }
        val refresh = TorrentPlaybackService::class.java.getDeclaredField("refreshNotification").run {
            isAccessible = true
            get(service) as Runnable
        }

        refresh.run()

        verifyNoInteractions(engine)
    }

    @Test
    fun `onDestroy marks service destroyed and stops foreground`() {
        val service = Robolectric.buildService(TorrentPlaybackService::class.java).get()

        service.onDestroy()

        val destroyed = TorrentPlaybackService::class.java.getDeclaredField("destroyed").run {
            isAccessible = true
            getBoolean(service)
        }
        assertThat(destroyed).isTrue()
        assertThat(shadowOf(service).isForegroundStopped).isTrue()
    }
}
