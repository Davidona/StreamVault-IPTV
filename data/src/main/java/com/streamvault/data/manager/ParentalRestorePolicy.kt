package com.streamvault.data.manager

import com.streamvault.data.preferences.ParentalPinBackupData

internal sealed interface ParentalPinRestore {
    data object Keep : ParentalPinRestore
    data object Clear : ParentalPinRestore
    data class Replace(val backup: ParentalPinBackupData) : ParentalPinRestore
}

internal data class ParentalRestoreDecision(
    /** New parental level to store, or null to leave the device level untouched. */
    val level: Int?,
    val pin: ParentalPinRestore
)

/**
 * Decides what a backup restore may do to parental settings.
 *
 * A backup may replace or remove the device PIN, and lower the level, only when the import was
 * PIN-verified or the device has no PIN at all. Otherwise the PIN is kept and the level can only
 * rise. Higher level numbers are more protective.
 */
internal fun decideParentalRestore(
    devicePinPresent: Boolean,
    deviceLevel: Int,
    backupLevel: Int?,
    backupPinPresent: Boolean,
    backupPin: ParentalPinBackupData?,
    verified: Boolean
): ParentalRestoreDecision {
    val mayWeaken = verified || !devicePinPresent
    val level = backupLevel?.takeIf { mayWeaken || it >= deviceLevel }
    val pin = when {
        !backupPinPresent -> ParentalPinRestore.Keep
        backupPin != null -> if (mayWeaken) ParentalPinRestore.Replace(backupPin) else ParentalPinRestore.Keep
        // Backup says "no PIN": clearing an existing PIN is only legitimate when verified.
        mayWeaken -> ParentalPinRestore.Clear
        else -> ParentalPinRestore.Keep
    }
    return ParentalRestoreDecision(level, pin)
}
