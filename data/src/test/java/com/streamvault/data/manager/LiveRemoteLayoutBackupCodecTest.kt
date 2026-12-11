package com.streamvault.data.manager

import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.LiveHoldAction
import com.streamvault.domain.model.LiveRemoteLayout
import com.streamvault.domain.model.LiveZapAxis
import org.junit.Test

class LiveRemoteLayoutBackupCodecTest {

    @Test
    fun `every layout field round-trips`() {
        val layout = LiveRemoteLayout(
            zapAxis = LiveZapAxis.HORIZONTAL,
            swapZap = true,
            swapPanels = true,
            holdChannelListKey = LiveHoldAction.SUBTITLES,
            holdGuideKey = LiveHoldAction.AUDIO_TRACK,
            swapChannelKeys = true
        )

        val encoded = LiveRemoteLayoutBackupCodec.encode(layout)

        assertThat(encoded.keys).containsExactlyElementsIn(LiveRemoteLayoutBackupCodec.keys)
        assertThat(encoded).doesNotContainKey(LiveRemoteLayoutBackupCodec.LEGACY_INVERT)
        assertThat(LiveRemoteLayoutBackupCodec.decode(encoded)).isEqualTo(layout)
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
        val prefs = mapOf("invertLiveZapDirection" to "true", "liveRemoteSwapPanels" to "true")

        assertThat(LiveRemoteLayoutBackupCodec.decode(prefs)).isEqualTo(LiveRemoteLayout(swapPanels = true))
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
            "liveRemoteHoldGuideKey" to "TELEPORT",
            "liveRemoteHoldChannelListKey" to "LAST_CHANNEL"
        )

        assertThat(LiveRemoteLayoutBackupCodec.decode(prefs))
            .isEqualTo(LiveRemoteLayout(holdChannelListKey = LiveHoldAction.LAST_CHANNEL))
    }

    @Test
    fun `every backup key has a portable classification`() {
        (LiveRemoteLayoutBackupCodec.keys + LiveRemoteLayoutBackupCodec.LEGACY_INVERT).forEach { key ->
            assertThat(PreferenceBackupRegistry.classification(key))
                .isEqualTo(PreferenceBackupClassification.PORTABLE_GLOBAL)
        }
    }
}
