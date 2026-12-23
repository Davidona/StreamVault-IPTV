package com.streamvault.data.epg

import com.google.common.truth.Truth.assertThat
import com.streamvault.data.local.entity.ChannelEpgMappingEntity
import com.streamvault.domain.model.EpgSourceType
import org.junit.Test

class ManualPinMergeTest {

    @Test
    fun `a pin made or changed during the pass wins over the resolved row`() {
        val current = listOf(pin(1, "new.one"), pin(2, "new.two"))

        val merged = mergeWithCurrentPins(current, listOf(automatic(1, "auto"), pin(2, "old.two")))

        assertThat(merged).containsExactlyElementsIn(current).inOrder()
    }

    @Test
    fun `a pin removed during the pass is not written back`() {
        val resolvedMeanwhile = automatic(1, "auto")

        val merged = mergeWithCurrentPins(listOf(resolvedMeanwhile), listOf(pin(1, "cleared"), pin(2, "cleared")))

        assertThat(merged).containsExactly(resolvedMeanwhile)
    }

    @Test
    fun `an unchanged pin and automatic rows take the resolved values`() {
        val resolved = listOf(pin(1, "same").copy(matchedAt = 99L), automatic(2, "auto"))

        val merged = mergeWithCurrentPins(listOf(pin(1, "same"), automatic(2, "stale")), resolved)

        assertThat(merged).isEqualTo(resolved)
    }

    @Test
    fun `a pass can set a pin aside but cannot bring back one removed meanwhile`() {
        val setAside = automatic(1, "auto").withDormantPin(pin(1, "mine"))

        assertThat(mergeWithCurrentPins(listOf(pin(1, "mine")), listOf(setAside))).containsExactly(setAside)
        assertThat(mergeWithCurrentPins(listOf(pin(1, "newer")), listOf(setAside))).containsExactly(pin(1, "newer"))
        assertThat(mergeWithCurrentPins(listOf(automatic(1, "auto")), listOf(setAside)).single().storedPin()).isNull()
        assertThat(mergeWithCurrentPins(listOf(setAside), listOf(pin(1, "mine")))).containsExactly(pin(1, "mine"))
    }

    private fun automatic(channelId: Long, xmltvId: String) = ChannelEpgMappingEntity(
        providerChannelId = channelId,
        providerId = 1L,
        sourceType = EpgSourceType.EXTERNAL.name,
        epgSourceId = 10L,
        xmltvChannelId = xmltvId,
        updatedAt = 1L
    )

    private fun pin(channelId: Long, xmltvId: String) =
        automatic(channelId, xmltvId).copy(isManualOverride = true)
}
