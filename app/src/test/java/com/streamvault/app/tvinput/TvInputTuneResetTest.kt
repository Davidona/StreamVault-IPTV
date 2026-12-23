package com.streamvault.app.tvinput

import androidx.media3.common.Player
import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.sync.AutomaticSyncActivity
import org.junit.Test
import org.mockito.kotlin.inOrder
import org.mockito.kotlin.mock

class TvInputTuneResetTest {

    @Test
    fun `tuning another channel stops the previous one and releases background sync`() {
        val player = mock<Player>()
        val owner = Any()
        AutomaticSyncActivity.started(owner, 77L)

        endPreviousTune(player, owner)

        inOrder(player) {
            verify(player).stop()
            verify(player).clearMediaItems()
        }
        assertThat(AutomaticSyncActivity.isProviderPlaybackActive(77L)).isFalse()
    }
}
