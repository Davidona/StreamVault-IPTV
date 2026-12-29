package com.streamvault.player.castbridge

import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class CastBridgeAudioTracksTest {

    private fun format(id: String?, language: String?, mimeType: String = MimeTypes.AUDIO_AC3) =
        Format.Builder().setId(id).setLanguage(language).setSampleMimeType(mimeType).build()

    private val tracks = describeAudioFormats(listOf(format("1/257", "en"), format("1/258", "en"), format("1/259", "fr")))

    @Test
    fun `tracks of one language have their own ids, also when the container names none`() {
        assertThat(tracks.map { it.id }.toSet()).hasSize(3)
        val nameless = describeAudioFormats(listOf(format(null, "en"), format(null, "en")))
        assertThat(nameless.map { it.id }.toSet()).hasSize(2)
        assertThat(matchAudioTrack(nameless[1], nameless)).isEqualTo(1)
    }

    @Test
    fun `the chosen track is found again, not the first of its language`() {
        assertThat(matchAudioTrack(tracks[1], tracks)).isEqualTo(1)
    }

    @Test
    fun `the phone's track is found by the container id`() {
        val phone = CastBridgeAudioTrack(id = "1/258", formatId = "1/258", language = "en", label = "English")

        assertThat(matchAudioTrack(phone, tracks)).isEqualTo(1)
    }

    @Test
    fun `an unknown track is left to the language preference`() {
        val phone = CastBridgeAudioTrack(id = "audio|x", formatId = "audio|x", language = "en", label = "English")

        assertThat(matchAudioTrack(phone, tracks)).isNull()
    }
}
