package com.streamvault.player.tracks

import android.content.Context
import android.net.NetworkCapabilities
import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.settings.PlaybackConnectionType
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.shadows.ShadowNetworkCapabilities

@RunWith(RobolectricTestRunner::class)
class PlayerTrackControllerConnectionCacheTest {

    private val context: Context = RuntimeEnvironment.getApplication()

    @Test
    fun `callback updates are served from the cache`() {
        val controller = PlayerTrackController(context)
        val ethernet = ShadowNetworkCapabilities.newInstance().also {
            shadowOfCaps(it).addTransportType(NetworkCapabilities.TRANSPORT_ETHERNET)
        }

        controller.onDefaultNetworkCapabilities(ethernet)
        assertThat(controller.currentPlaybackConnectionType()).isEqualTo(PlaybackConnectionType.ETHERNET)

        controller.onDefaultNetworkLost()
        assertThat(controller.currentPlaybackConnectionType()).isEqualTo(PlaybackConnectionType.OFFLINE)
    }

    @Test
    fun `invalidate forces a fresh query`() {
        val controller = PlayerTrackController(context)
        controller.onDefaultNetworkLost()
        assertThat(controller.currentPlaybackConnectionType()).isEqualTo(PlaybackConnectionType.OFFLINE)

        controller.invalidateConnectionType()

        // Robolectric's default ConnectivityManager reports an active (unclassified) network.
        assertThat(controller.currentPlaybackConnectionType()).isNotEqualTo(PlaybackConnectionType.ETHERNET)
    }

    private fun shadowOfCaps(caps: NetworkCapabilities) = org.robolectric.Shadows.shadowOf(caps)
}
