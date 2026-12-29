package com.streamvault.feature.playback.cast

import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.CastAudioConversionPreference
import com.streamvault.domain.model.StreamInfo
import com.streamvault.domain.settings.SettingsPreferences
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.mock

class CastVodBridgeSourceFactoryTest {

    private val stream = StreamInfo(url = "http://provider.test/movie.mkv")

    private fun factory(preference: CastAudioConversionPreference) = CastVodBridgeSourceFactory(
        mock<SettingsPreferences> { on { castAudioConversionPreference } doReturn flowOf(preference) }
    )

    @Test
    fun `only audio the receiver cannot play is converted`() = runBlocking<Unit> {
        val source = factory(CastAudioConversionPreference.KEEP_DOLBY).create(stream, 90_000L)!!

        assertThat(source.needsConversion("audio/vnd.dts", "video/avc")).isTrue()
        assertThat(source.needsConversion("audio/ac3", "video/avc")).isFalse()
        assertThat(source.needsConversion("audio/mp4a-latm", "video/avc")).isFalse()
    }

    @Test
    fun `conversion needs the setting and a duration`() = runBlocking<Unit> {
        assertThat(factory(CastAudioConversionPreference.OFF).create(stream, 90_000L)).isNull()
        assertThat(factory(CastAudioConversionPreference.KEEP_DOLBY).create(stream, 0L)).isNull()
    }
}
