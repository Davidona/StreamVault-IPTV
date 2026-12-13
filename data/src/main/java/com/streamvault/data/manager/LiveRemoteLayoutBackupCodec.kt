package com.streamvault.data.manager

import com.streamvault.domain.model.LiveKeyAction
import com.streamvault.domain.model.LiveRemoteLayout
import com.streamvault.domain.model.LiveZapAxis

/**
 * Portable backup keys for the Live TV remote layout. New backups write the seven fields; restoring a
 * backup made before them maps the legacy reverse toggle, which reversed the D-pad and CH keys.
 */
internal object LiveRemoteLayoutBackupCodec {
    const val ZAP_AXIS = "liveRemoteZapAxis"
    const val SWAP_ZAP = "liveRemoteSwapZap"
    const val FIRST_KEY_PRESS = "liveRemoteFirstKeyPress"
    const val FIRST_KEY_HOLD = "liveRemoteFirstKeyHold"
    const val SECOND_KEY_PRESS = "liveRemoteSecondKeyPress"
    const val SECOND_KEY_HOLD = "liveRemoteSecondKeyHold"
    const val SWAP_CHANNEL_KEYS = "liveRemoteSwapChannelKeys"
    const val LEGACY_INVERT = "invertLiveZapDirection"

    val keys: Set<String> = setOf(
        ZAP_AXIS, SWAP_ZAP, FIRST_KEY_PRESS, FIRST_KEY_HOLD, SECOND_KEY_PRESS, SECOND_KEY_HOLD, SWAP_CHANNEL_KEYS
    )

    fun encode(layout: LiveRemoteLayout): Map<String, String> = mapOf(
        ZAP_AXIS to layout.zapAxis.name,
        SWAP_ZAP to layout.swapZap.toString(),
        FIRST_KEY_PRESS to layout.firstKeyPress.name,
        FIRST_KEY_HOLD to layout.firstKeyHold.name,
        SECOND_KEY_PRESS to layout.secondKeyPress.name,
        SECOND_KEY_HOLD to layout.secondKeyHold.name,
        SWAP_CHANNEL_KEYS to layout.swapChannelKeys.toString()
    )

    /**
     * Null when the backup holds no layout at all (nothing to restore). Unknown or malformed values
     * fall back to the default for that field, so a backup from a newer version still restores. A
     * press of "no action" is not offered, so it falls back too.
     */
    fun decode(prefs: Map<String, String>): LiveRemoteLayout? {
        if (keys.none(prefs::containsKey)) {
            return prefs[LEGACY_INVERT]?.toBooleanStrictOrNull()?.let(LiveRemoteLayout::fromLegacyInvert)
        }
        val defaults = LiveRemoteLayout.DEFAULT
        return LiveRemoteLayout(
            zapAxis = prefs[ZAP_AXIS].toEnumOrNull<LiveZapAxis>() ?: defaults.zapAxis,
            swapZap = prefs[SWAP_ZAP]?.toBooleanStrictOrNull() ?: defaults.swapZap,
            firstKeyPress = prefs[FIRST_KEY_PRESS].toEnumOrNull<LiveKeyAction>()
                ?.takeIf { it != LiveKeyAction.NONE } ?: defaults.firstKeyPress,
            firstKeyHold = prefs[FIRST_KEY_HOLD].toEnumOrNull<LiveKeyAction>() ?: defaults.firstKeyHold,
            secondKeyPress = prefs[SECOND_KEY_PRESS].toEnumOrNull<LiveKeyAction>()
                ?.takeIf { it != LiveKeyAction.NONE } ?: defaults.secondKeyPress,
            secondKeyHold = prefs[SECOND_KEY_HOLD].toEnumOrNull<LiveKeyAction>() ?: defaults.secondKeyHold,
            swapChannelKeys = prefs[SWAP_CHANNEL_KEYS]?.toBooleanStrictOrNull() ?: defaults.swapChannelKeys
        )
    }

    private inline fun <reified T : Enum<T>> String?.toEnumOrNull(): T? =
        this?.let { name -> enumValues<T>().firstOrNull { it.name == name } }
}
