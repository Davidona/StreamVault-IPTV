package com.streamvault.player

import android.content.Context
import com.google.common.truth.Truth.assertThat
import java.io.IOException
import java.net.SocketTimeoutException
import java.util.Locale
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class PlayerErrorLocalizationTest {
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

    @Test
    fun `without a context the message stays English and carries a typed reason`() {
        val error = PlayerError.fromException(IOException("HTTP 509"))

        assertThat(error.reason).isEqualTo(PlayerErrorReason.PROVIDER_LIMIT)
        assertThat(error.message).contains("HTTP 509")
    }

    @Test
    fun `with a context the message comes from the player string resources`() {
        Locale.setDefault(Locale.ENGLISH)

        val error = PlayerError.fromException(IOException("HTTP 404"), context)

        assertThat(error.reason).isEqualTo(PlayerErrorReason.NOT_FOUND)
        assertThat(error.message).isEqualTo(context.getString(R.string.player_error_http_404))
    }

    @Test
    fun `message follows the process locale instead of the device configuration`() {
        Locale.setDefault(Locale.GERMAN)

        val error = PlayerError.fromException(IOException("HTTP 509"), context)

        assertThat(error.reason).isEqualTo(PlayerErrorReason.PROVIDER_LIMIT)
        assertThat(error.message).isEqualTo(
            "Der Anbieter hat die Wiedergabe abgelehnt, vermutlich wegen eines Verbindungs- oder Bandbreitenlimits (HTTP 509)."
        )
    }

    @Test
    fun `network timeout is reported with the timeout reason`() {
        val error = PlayerError.fromException(SocketTimeoutException("slow"), context)

        assertThat(error).isInstanceOf(PlayerError.NetworkError::class.java)
        assertThat(error.reason).isEqualTo(PlayerErrorReason.TIMEOUT)
    }

    @Test
    fun `deferred live stall is detected from the reason even when the text is localized`() {
        val error = PlayerError.DecoderError("Der Videostream hängt.", PlayerErrorReason.VIDEO_STALL_DEFERRED)

        assertThat(error.isDeferredLiveStall).isTrue()
        assertThat(PlayerError.DecoderError("Der Videostream hängt.", PlayerErrorReason.VIDEO_STALL).isDeferredLiveStall)
            .isFalse()
    }
}
