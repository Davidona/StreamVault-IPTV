package com.streamvault.player.playback

import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.audio.AudioOutputProvider
import androidx.media3.exoplayer.audio.AudioOutputProvider.ConfigurationException
import androidx.media3.exoplayer.audio.AudioOutputProvider.FormatConfig
import androidx.media3.exoplayer.audio.AudioOutputProvider.FormatSupport
import com.google.common.truth.Truth.assertThat
import java.lang.reflect.Proxy
import org.junit.Assert.assertThrows
import org.junit.Test

@UnstableApi
class SelectivePassthroughAudioOutputProviderTest {
    private val directSupport = FormatSupport.Builder()
        .setFormatSupportLevel(AudioOutputProvider.FORMAT_SUPPORTED_DIRECTLY)
        .setIsFormatSupportedForOffload(true)
        .build()

    private val delegate = Proxy.newProxyInstance(
        AudioOutputProvider::class.java.classLoader,
        arrayOf(AudioOutputProvider::class.java)
    ) { _, method, _ ->
        check(method.name == "getFormatSupport") { "Unexpected delegate call: ${method.name}" }
        directSupport
    } as AudioOutputProvider

    private fun pcmConfig(): FormatConfig = FormatConfig.Builder(
        Format.Builder()
            .setSampleMimeType(MimeTypes.AUDIO_RAW)
            .setPcmEncoding(C.ENCODING_PCM_16BIT)
            .setChannelCount(2)
            .setSampleRate(48_000)
            .build()
    ).build()

    private fun encodedConfig(mimeType: String): FormatConfig = FormatConfig.Builder(
        Format.Builder()
            .setSampleMimeType(mimeType)
            .setChannelCount(6)
            .setSampleRate(48_000)
            .build()
    ).build()

    @Test
    fun `pcmOnly rejects all encoded formats while delegating PCM`() {
        val provider = SelectivePassthroughAudioOutputProvider(delegate = delegate, pcmOnly = true)

        assertThat(provider.getFormatSupport(pcmConfig())).isSameInstanceAs(directSupport)
        assertThat(provider.getFormatSupport(encodedConfig(MimeTypes.AUDIO_AC3)))
            .isSameInstanceAs(FormatSupport.UNSUPPORTED)
        assertThat(provider.getFormatSupport(encodedConfig(MimeTypes.AUDIO_E_AC3)))
            .isSameInstanceAs(FormatSupport.UNSUPPORTED)
        assertThrows(ConfigurationException::class.java) {
            provider.getOutputConfig(encodedConfig(MimeTypes.AUDIO_E_AC3))
        }
    }

    @Test
    fun `blocking eac3 also blocks eac3-joc while allowing ac3 and PCM`() {
        val provider = SelectivePassthroughAudioOutputProvider(
            delegate = delegate,
            blockedMimeTypes = setOf("  AUDIO/EAC3 ")
        )

        assertThat(provider.getFormatSupport(encodedConfig(MimeTypes.AUDIO_E_AC3)))
            .isSameInstanceAs(FormatSupport.UNSUPPORTED)
        assertThat(provider.getFormatSupport(encodedConfig(MimeTypes.AUDIO_E_AC3_JOC)))
            .isSameInstanceAs(FormatSupport.UNSUPPORTED)
        assertThrows(ConfigurationException::class.java) {
            provider.getOutputConfig(encodedConfig(MimeTypes.AUDIO_E_AC3_JOC))
        }
        assertThat(provider.getFormatSupport(encodedConfig(MimeTypes.AUDIO_AC3)))
            .isSameInstanceAs(directSupport)
        assertThat(provider.getFormatSupport(pcmConfig()))
            .isSameInstanceAs(directSupport)
    }

    @Test
    fun `blocking dts expands to dts-hd express and dts-x`() {
        val expanded = SelectivePassthroughAudioOutputProvider.expandBlockedMimeTypes(
            listOf(MimeTypes.AUDIO_DTS)
        )

        assertThat(expanded).containsExactly(
            MimeTypes.AUDIO_DTS,
            MimeTypes.AUDIO_DTS_HD,
            MimeTypes.AUDIO_DTS_EXPRESS,
            MimeTypes.AUDIO_DTS_X
        )
        assertThat(
            SelectivePassthroughAudioOutputProvider.isAnyBlocked(
                mimeTypes = listOf(MimeTypes.AUDIO_DTS_HD),
                blockedMimeTypes = setOf(MimeTypes.AUDIO_DTS)
            )
        ).isTrue()
        assertThat(
            SelectivePassthroughAudioOutputProvider.isAnyBlocked(
                mimeTypes = listOf(MimeTypes.AUDIO_TRUEHD),
                blockedMimeTypes = setOf(MimeTypes.AUDIO_DTS)
            )
        ).isFalse()
    }

    @Test
    fun `supportedPassthroughMimeTypes allows only probed codecs and rejects others`() {
        val provider = SelectivePassthroughAudioOutputProvider(
            delegate = delegate,
            supportedPassthroughMimeTypes = setOf(MimeTypes.AUDIO_AC3, MimeTypes.AUDIO_E_AC3)
        )

        assertThat(provider.getFormatSupport(encodedConfig(MimeTypes.AUDIO_AC3)))
            .isSameInstanceAs(directSupport)
        assertThat(provider.getFormatSupport(encodedConfig(MimeTypes.AUDIO_E_AC3)))
            .isSameInstanceAs(directSupport)
        assertThat(provider.getFormatSupport(encodedConfig(MimeTypes.AUDIO_TRUEHD)))
            .isSameInstanceAs(FormatSupport.UNSUPPORTED)
        assertThrows(ConfigurationException::class.java) {
            provider.getOutputConfig(encodedConfig(MimeTypes.AUDIO_TRUEHD))
        }
    }

    @Test
    fun `null supportedPassthroughMimeTypes delegates unblocked formats and still blocks denied codecs`() {
        val provider = SelectivePassthroughAudioOutputProvider(
            delegate = delegate,
            pcmOnly = false,
            blockedMimeTypes = setOf(MimeTypes.AUDIO_E_AC3),
            supportedPassthroughMimeTypes = null
        )

        assertThat(provider.getFormatSupport(encodedConfig(MimeTypes.AUDIO_TRUEHD)))
            .isSameInstanceAs(directSupport)
        assertThat(provider.getFormatSupport(encodedConfig(MimeTypes.AUDIO_E_AC3)))
            .isSameInstanceAs(FormatSupport.UNSUPPORTED)
    }

    @Test
    fun `normalizeMimeType trims lowercases and drops blanks`() {
        assertThat(SelectivePassthroughAudioOutputProvider.normalizeMimeType("  Audio/EAC3 "))
            .isEqualTo(MimeTypes.AUDIO_E_AC3)
        assertThat(SelectivePassthroughAudioOutputProvider.normalizeMimeType("   ")).isNull()
        assertThat(SelectivePassthroughAudioOutputProvider.normalizeMimeType(null)).isNull()
    }

    @Test
    fun `supported eac3 delegates eac3-joc unless eac3 or eac3-joc is blocked`() {
        val allowed = SelectivePassthroughAudioOutputProvider(
            delegate = delegate,
            supportedPassthroughMimeTypes = setOf(MimeTypes.AUDIO_E_AC3)
        )
        assertThat(allowed.getFormatSupport(encodedConfig(MimeTypes.AUDIO_E_AC3_JOC)))
            .isSameInstanceAs(directSupport)

        val jocBlocked = SelectivePassthroughAudioOutputProvider(
            delegate = delegate,
            blockedMimeTypes = setOf(MimeTypes.AUDIO_E_AC3_JOC),
            supportedPassthroughMimeTypes = setOf(MimeTypes.AUDIO_E_AC3)
        )
        assertThat(jocBlocked.getFormatSupport(encodedConfig(MimeTypes.AUDIO_E_AC3_JOC)))
            .isSameInstanceAs(FormatSupport.UNSUPPORTED)
        assertThat(jocBlocked.getFormatSupport(encodedConfig(MimeTypes.AUDIO_E_AC3)))
            .isSameInstanceAs(directSupport)

        val parentBlocked = SelectivePassthroughAudioOutputProvider(
            delegate = delegate,
            blockedMimeTypes = setOf(MimeTypes.AUDIO_E_AC3),
            supportedPassthroughMimeTypes = setOf(MimeTypes.AUDIO_E_AC3)
        )
        assertThat(parentBlocked.getFormatSupport(encodedConfig(MimeTypes.AUDIO_E_AC3)))
            .isSameInstanceAs(FormatSupport.UNSUPPORTED)
        assertThat(parentBlocked.getFormatSupport(encodedConfig(MimeTypes.AUDIO_E_AC3_JOC)))
            .isSameInstanceAs(FormatSupport.UNSUPPORTED)
    }

    @Test
    fun `supported dts delegates dts-hd unless dts or dts-hd is blocked`() {
        val allowed = SelectivePassthroughAudioOutputProvider(
            delegate = delegate,
            supportedPassthroughMimeTypes = setOf(MimeTypes.AUDIO_DTS)
        )
        assertThat(allowed.getFormatSupport(encodedConfig(MimeTypes.AUDIO_DTS_HD)))
            .isSameInstanceAs(directSupport)
        assertThat(allowed.getFormatSupport(encodedConfig(MimeTypes.AUDIO_TRUEHD)))
            .isSameInstanceAs(FormatSupport.UNSUPPORTED)

        val hdBlocked = SelectivePassthroughAudioOutputProvider(
            delegate = delegate,
            blockedMimeTypes = setOf(MimeTypes.AUDIO_DTS_HD),
            supportedPassthroughMimeTypes = setOf(MimeTypes.AUDIO_DTS)
        )
        assertThat(hdBlocked.getFormatSupport(encodedConfig(MimeTypes.AUDIO_DTS_HD)))
            .isSameInstanceAs(FormatSupport.UNSUPPORTED)
        assertThat(hdBlocked.getFormatSupport(encodedConfig(MimeTypes.AUDIO_DTS)))
            .isSameInstanceAs(directSupport)

        val parentBlocked = SelectivePassthroughAudioOutputProvider(
            delegate = delegate,
            blockedMimeTypes = setOf(MimeTypes.AUDIO_DTS),
            supportedPassthroughMimeTypes = setOf(MimeTypes.AUDIO_DTS)
        )
        assertThat(parentBlocked.getFormatSupport(encodedConfig(MimeTypes.AUDIO_DTS)))
            .isSameInstanceAs(FormatSupport.UNSUPPORTED)
        assertThat(parentBlocked.getFormatSupport(encodedConfig(MimeTypes.AUDIO_DTS_HD)))
            .isSameInstanceAs(FormatSupport.UNSUPPORTED)
    }

    @Test
    fun `isMimeTypeBlocked and unblockRelatedMimeTypes cover eac3-joc and dts variants`() {
        assertThat(
            SelectivePassthroughAudioOutputProvider.isMimeTypeBlocked("audio/eac3-joc", setOf("audio/eac3"))
        ).isTrue()
        assertThat(isPassthroughMimeTypeBlocked("audio/eac3-joc", setOf("audio/eac3"))).isTrue()
        assertThat(
            SelectivePassthroughAudioOutputProvider.isMimeTypeBlocked(
                "audio/vnd.dts.hd;profile=lbr",
                setOf("audio/vnd.dts")
            )
        ).isTrue()
        assertThat(
            SelectivePassthroughAudioOutputProvider.isMimeTypeBlocked("audio/ac3", setOf("audio/eac3"))
        ).isFalse()

        assertThat(SelectivePassthroughAudioOutputProvider.unblockRelatedMimeTypes("audio/eac3-joc"))
            .containsExactly(MimeTypes.AUDIO_E_AC3_JOC, MimeTypes.AUDIO_E_AC3)
        assertThat(SelectivePassthroughAudioOutputProvider.unblockRelatedMimeTypes("audio/vnd.dts.hd"))
            .containsExactly(MimeTypes.AUDIO_DTS_HD, MimeTypes.AUDIO_DTS)
        assertThat(SelectivePassthroughAudioOutputProvider.unblockRelatedMimeTypes("audio/vnd.dts.hd;profile=lbr"))
            .containsExactly(MimeTypes.AUDIO_DTS_EXPRESS, MimeTypes.AUDIO_DTS)
    }
}
