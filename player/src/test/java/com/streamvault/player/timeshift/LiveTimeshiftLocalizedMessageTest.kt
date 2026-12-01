package com.streamvault.player.timeshift

import android.content.Context
import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.DrmInfo
import com.streamvault.domain.model.DrmScheme
import com.streamvault.domain.model.StreamInfo
import com.streamvault.domain.util.LivePlaybackByteTap
import com.streamvault.player.R
import java.util.Locale
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class LiveTimeshiftLocalizedMessageTest {
    private val context: Context = RuntimeEnvironment.getApplication()
    private lateinit var originalLocale: Locale

    @Before
    fun setUp() {
        originalLocale = Locale.getDefault()
    }

    @After
    fun tearDown() {
        Locale.setDefault(originalLocale)
    }

    private fun unsupportedMessage(): String? = runBlocking {
        val manager = DefaultLiveTimeshiftManager(context, OkHttpClient(), LivePlaybackByteTap())
        try {
            manager.startSession(
                streamInfo = StreamInfo(
                    url = "https://example.invalid/live.m3u8",
                    drmInfo = DrmInfo(scheme = DrmScheme.WIDEVINE, licenseUrl = "https://license.example/widevine")
                ),
                channelKey = "channel",
                config = TimeshiftConfig(enabled = true)
            )
            assertThat(manager.state.value.status).isEqualTo(LiveTimeshiftStatus.UNSUPPORTED)
            manager.state.value.message
        } finally {
            manager.close()
        }
    }

    @Test
    fun `unsupported stream message is localized from player resources`() {
        Locale.setDefault(Locale.ENGLISH)

        assertThat(unsupportedMessage()).isEqualTo(context.getString(R.string.player_timeshift_drm_unsupported))
    }

    @Test
    fun `unsupported stream message follows the process locale`() {
        Locale.setDefault(Locale.GERMAN)

        assertThat(unsupportedMessage())
            .isEqualTo("DRM-geschützte Streams unterstützen das lokale Zurückspulen noch nicht.")
    }
}
