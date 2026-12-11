package com.streamvault.data.manager

import com.streamvault.domain.model.LiveHoldAction
import com.streamvault.domain.model.LiveRemoteLayout
import com.streamvault.domain.model.LiveZapAxis

/**
 * Portable backup keys for the Live TV remote layout. New backups write the six fields; restoring a
 * backup made before them maps the legacy reverse toggle, which reversed the D-pad and CH keys.
 */
internal object LiveRemoteLayoutBackupCodec {
    const val ZAP_AXIS = "liveRemoteZapAxis"
    const val SWAP_ZAP = "liveRemoteSwapZap"
    const val SWAP_PANELS = "liveRemoteSwapPanels"
    const val HOLD_CHANNEL_LIST_KEY = "liveRemoteHoldChannelListKey"
    const val HOLD_GUIDE_KEY = "liveRemoteHoldGuideKey"
    const val SWAP_CHANNEL_KEYS = "liveRemoteSwapChannelKeys"
    const val LEGACY_INVERT = "invertLiveZapDirection"

    val keys: Set<String> = setOf(ZAP_AXIS, SWAP_ZAP, SWAP_PANELS, HOLD_CHANNEL_LIST_KEY, HOLD_GUIDE_KEY, SWAP_CHANNEL_KEYS)

    fun encode(layout: LiveRemoteLayout): Map<String, String> = mapOf(
        ZAP_AXIS to layout.zapAxis.name,
        SWAP_ZAP to layout.swapZap.toString(),
        SWAP_PANELS to layout.swapPanels.toString(),
        HOLD_CHANNEL_LIST_KEY to layout.holdChannelListKey.name,
        HOLD_GUIDE_KEY to layout.holdGuideKey.name,
        SWAP_CHANNEL_KEYS to layout.swapChannelKeys.toString()
    )

    /**
     * Null when the backup holds no layout at all (nothing to restore). Unknown or malformed values
     * fall back to the default for that field, so a backup from a newer version still restores.
     */
    fun decode(prefs: Map<String, String>): LiveRemoteLayout? {
        if (keys.none(prefs::containsKey)) {
            return prefs[LEGACY_INVERT]?.toBooleanStrictOrNull()?.let(LiveRemoteLayout::fromLegacyInvert)
        }
        val defaults = LiveRemoteLayout.DEFAULT
        return LiveRemoteLayout(
            zapAxis = prefs[ZAP_AXIS].toEnumOrNull<LiveZapAxis>() ?: defaults.zapAxis,
            swapZap = prefs[SWAP_ZAP]?.toBooleanStrictOrNull() ?: defaults.swapZap,
            swapPanels = prefs[SWAP_PANELS]?.toBooleanStrictOrNull() ?: defaults.swapPanels,
            holdChannelListKey = prefs[HOLD_CHANNEL_LIST_KEY].toEnumOrNull<LiveHoldAction>() ?: defaults.holdChannelListKey,
            holdGuideKey = prefs[HOLD_GUIDE_KEY].toEnumOrNull<LiveHoldAction>() ?: defaults.holdGuideKey,
            swapChannelKeys = prefs[SWAP_CHANNEL_KEYS]?.toBooleanStrictOrNull() ?: defaults.swapChannelKeys
        )
    }

    private inline fun <reified T : Enum<T>> String?.toEnumOrNull(): T? =
        this?.let { name -> enumValues<T>().firstOrNull { it.name == name } }
}
