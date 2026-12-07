package com.streamvault.data.manager.reminder

import android.content.Intent
import com.google.common.truth.Truth.assertThat
import com.streamvault.core.navigation.ExternalItemAction
import com.streamvault.core.navigation.ExternalItemLink
import com.streamvault.core.navigation.ExternalItemLinkUri
import com.streamvault.core.navigation.ExternalItemType
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ProgramReminderNotifierIntentTest {

    @Test
    fun `content intent targets the live channel and provider through the external link contract`() {
        val intent = buildLiveChannelIntent("com.streamvault.app", providerId = 7L, channelId = 45L)!!

        assertThat(intent.action).isEqualTo(Intent.ACTION_VIEW)
        assertThat(intent.`package`).isEqualTo("com.streamvault.app")
        assertThat(intent.dataString).isEqualTo(
            ExternalItemLinkUri.build(
                ExternalItemLink(ExternalItemType.LIVE, 45L, 7L, ExternalItemAction.PLAY)
            )
        )
        assertThat(intent.dataString).isEqualTo("streamvault://live/45?provider=7&action=play")
    }

    @Test
    fun `invalid ids produce no live intent so the caller falls back to the launcher`() {
        assertThat(buildLiveChannelIntent("pkg", providerId = 0L, channelId = 5L)).isNull()
        assertThat(buildLiveChannelIntent("pkg", providerId = 5L, channelId = 0L)).isNull()
    }

    @Test
    fun `request codes are distinct per reminder`() {
        val codes = (1L..500L).map(::reminderRequestCode).toSet()
        assertThat(codes).hasSize(500)
        assertThat(reminderRequestCode(1L)).isNotEqualTo(reminderRequestCode(2L))
    }
}
