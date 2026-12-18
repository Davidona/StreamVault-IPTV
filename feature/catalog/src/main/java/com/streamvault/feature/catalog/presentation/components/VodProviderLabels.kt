package com.streamvault.feature.catalog.presentation.components

import androidx.compose.runtime.staticCompositionLocalOf

/**
 * Provider names by provider id, for tiles in a Movies or Series section that spans several providers (a combined
 * source). Empty everywhere else, so tiles stay as they were.
 */
val LocalVodProviderLabels = staticCompositionLocalOf<Map<Long, String>> { emptyMap() }

/** The poster's line under the title, with the provider's name added when the section spans several providers. */
internal fun posterSubtitle(detail: String?, providerLabel: String?): String? =
    listOfNotNull(detail?.takeIf { it.isNotBlank() }, providerLabel?.takeIf { it.isNotBlank() })
        .joinToString(" · ")
        .ifBlank { null }
