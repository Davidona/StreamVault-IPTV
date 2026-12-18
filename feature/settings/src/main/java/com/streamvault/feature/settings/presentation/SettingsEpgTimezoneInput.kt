package com.streamvault.feature.settings.presentation

import java.time.ZoneId

internal sealed interface ProviderEpgTimezoneInput {
    /** [zoneId] is null for the default (UTC). */
    data class Valid(val zoneId: String?) : ProviderEpgTimezoneInput
    data object Invalid : ProviderEpgTimezoneInput
}

private val ZONE_ALIASES = mapOf("Europe/Kyiv" to "Europe/Kiev", "Europe/Kiev" to "Europe/Kyiv")

/**
 * Validates a user-typed provider XMLTV timezone. Blank and "UTC" mean the default and are stored as
 * no entry. Older device tzdata lacks renamed zones, so the known alias spelling is also accepted.
 */
internal fun normalizeProviderEpgTimezone(input: String?): ProviderEpgTimezoneInput {
    val trimmed = input?.trim().orEmpty()
    if (trimmed.isEmpty() || trimmed.equals("UTC", ignoreCase = true)) return ProviderEpgTimezoneInput.Valid(null)
    if (':' in trimmed || ',' in trimmed) return ProviderEpgTimezoneInput.Invalid
    val usable = listOfNotNull(trimmed, ZONE_ALIASES[trimmed]).any { candidate ->
        try {
            ZoneId.of(candidate)
            true
        } catch (_: Exception) {
            false
        }
    }
    return if (usable) ProviderEpgTimezoneInput.Valid(trimmed) else ProviderEpgTimezoneInput.Invalid
}
