package com.streamvault.data.manager

import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.LiveKeyAction
import com.streamvault.domain.model.LiveRemoteLayout
import com.streamvault.domain.model.LiveZapAxis
import org.junit.Test

class LiveRemoteLayoutBackupCodecTest {

    @Test
    fun `every layout field round-trips`() {
        val layout = LiveRemoteLayout(
            zapAxis = LiveZapAxis.HORIZONTAL,
            swapZap = true,
            firstKeyPress = LiveKeyAction.GUIDE,
            firstKeyHold = LiveKeyAction.SUBTITLES,
            secondKeyPress = LiveKeyAction.CHANNEL_LIST,
            secondKeyHold = LiveKeyAction.AUDIO_TRACK,
            swapChannelKeys = true
        )

        val encoded = LiveRemoteLayoutBackupCodec.encode(layout)

        assertThat(encoded.keys).containsExactlyElementsIn(LiveRemoteLayoutBackupCodec.keys)
        assertThat(encoded).doesNotContainKey(LiveRemoteLayoutBackupCodec.LEGACY_INVERT)
        assertThat(LiveRemoteLayoutBackupCodec.decode(encoded)).isEqualTo(layout)
    }

    @Test
    fun `a remapped layout round-trips with its readable key names`() {
        val layout = LiveRemoteLayout(
            firstKeyPress = LiveKeyAction.LAST_CHANNEL,
            firstKeyHold = LiveKeyAction.CATEGORIES,
            secondKeyPress = LiveKeyAction.SUBTITLES,
            secondKeyHold = LiveKeyAction.GUIDE
        )

        val encoded = LiveRemoteLayoutBackupCodec.encode(layout)

        assertThat(encoded).containsEntry("liveRemoteFirstKeyPress", "LAST_CHANNEL")
        assertThat(encoded).containsEntry("liveRemoteFirstKeyHold", "CATEGORIES")
        assertThat(encoded).containsEntry("liveRemoteSecondKeyPress", "SUBTITLES")
        assertThat(encoded).containsEntry("liveRemoteSecondKeyHold", "GUIDE")
        assertThat(LiveRemoteLayoutBackupCodec.decode(encoded)).isEqualTo(layout)
    }

    @Test
    fun `the default layout round-trips`() {
        val encoded = LiveRemoteLayoutBackupCodec.encode(LiveRemoteLayout.DEFAULT)

        assertThat(LiveRemoteLayoutBackupCodec.decode(encoded)).isEqualTo(LiveRemoteLayout.DEFAULT)
    }

    @Test
    fun `a stored press of none decodes to that key's default`() {
        val prefs = mapOf(
            "liveRemoteFirstKeyPress" to "NONE",
            "liveRemoteSecondKeyPress" to "NONE",
            "liveRemoteFirstKeyHold" to "NONE",
            "liveRemoteSecondKeyHold" to "NONE"
        )

        assertThat(LiveRemoteLayoutBackupCodec.decode(prefs))
            .isEqualTo(LiveRemoteLayout(secondKeyHold = LiveKeyAction.NONE))
    }

    @Test
    fun `a pre-layout backup restores the legacy reverse toggle`() {
        assertThat(LiveRemoteLayoutBackupCodec.decode(mapOf("invertLiveZapDirection" to "true")))
            .isEqualTo(LiveRemoteLayout(swapZap = true, swapChannelKeys = true))
        assertThat(LiveRemoteLayoutBackupCodec.decode(mapOf("invertLiveZapDirection" to "false")))
            .isEqualTo(LiveRemoteLayout.DEFAULT)
    }

    @Test
    fun `new keys win over a legacy toggle in the same backup`() {
        val prefs = mapOf("invertLiveZapDirection" to "true", "liveRemoteFirstKeyPress" to "GUIDE")

        assertThat(LiveRemoteLayoutBackupCodec.decode(prefs))
            .isEqualTo(LiveRemoteLayout(firstKeyPress = LiveKeyAction.GUIDE))
    }

    @Test
    fun `a backup without any layout restores nothing`() {
        assertThat(LiveRemoteLayoutBackupCodec.decode(emptyMap())).isNull()
        assertThat(LiveRemoteLayoutBackupCodec.decode(mapOf("invertLiveZapDirection" to "maybe"))).isNull()
    }

    @Test
    fun `unknown or malformed values fall back per field`() {
        val prefs = mapOf(
            "liveRemoteZapAxis" to "DIAGONAL",
            "liveRemoteSwapZap" to "yes",
            "liveRemoteSecondKeyPress" to "TELEPORT",
            "liveRemoteFirstKeyHold" to "LAST_CHANNEL"
        )

        assertThat(LiveRemoteLayoutBackupCodec.decode(prefs))
            .isEqualTo(LiveRemoteLayout(firstKeyHold = LiveKeyAction.LAST_CHANNEL))
    }

    @Test
    fun `every backup key has a portable classification`() {
        (LiveRemoteLayoutBackupCodec.keys + LiveRemoteLayoutBackupCodec.LEGACY_INVERT).forEach { key ->
            assertThat(PreferenceBackupRegistry.classification(key))
                .isEqualTo(PreferenceBackupClassification.PORTABLE_GLOBAL)
        }
    }
}
