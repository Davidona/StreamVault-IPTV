package com.streamvault.domain.model

/**
 * The guide policy a provider that used the retired [ProviderEpgSyncMode.SKIP] must have to keep
 * exactly its old behaviour: SKIP stopped only the provider's own guide, so AUTO becomes
 * EXTERNAL_ONLY and PROVIDER_ONLY (which then had nothing left to fetch) becomes DISABLED.
 * A missing policy means AUTO.
 */
fun GuideSourcePolicy?.afterLegacyEpgSkip(): GuideSourcePolicy = when (this) {
    null, GuideSourcePolicy.AUTO, GuideSourcePolicy.EXTERNAL_ONLY -> GuideSourcePolicy.EXTERNAL_ONLY
    GuideSourcePolicy.PROVIDER_ONLY, GuideSourcePolicy.DISABLED -> GuideSourcePolicy.DISABLED
}

/** Converts the retired SKIP mode on stored or imported configuration; any other value is returned as is. */
@Suppress("DEPRECATION")
fun ProviderConfiguration.normalizeLegacyEpgSkip(): ProviderConfiguration = when (this) {
    is XtreamConfig -> if (epgSyncMode == ProviderEpgSyncMode.SKIP) {
        copy(epgSyncMode = ProviderEpgSyncMode.BACKGROUND, guideSourcePolicy = guideSourcePolicy.afterLegacyEpgSkip())
    } else this
    is M3uConfig -> if (epgSyncMode == ProviderEpgSyncMode.SKIP) {
        copy(epgSyncMode = ProviderEpgSyncMode.BACKGROUND, guideSourcePolicy = guideSourcePolicy.afterLegacyEpgSkip())
    } else this
    is StalkerConfig -> if (epgSyncMode == ProviderEpgSyncMode.SKIP) {
        copy(epgSyncMode = ProviderEpgSyncMode.BACKGROUND, guideSourcePolicy = guideSourcePolicy.afterLegacyEpgSkip())
    } else this
    is JellyfinConfig -> this
}

/** Same conversion for the legacy flattened provider used by revisions, backups and plugin input. */
@Suppress("DEPRECATION")
fun LegacyProvider.normalizeLegacyEpgSkip(): LegacyProvider =
    if (epgSyncMode == ProviderEpgSyncMode.SKIP) {
        copy(epgSyncMode = ProviderEpgSyncMode.BACKGROUND, guideSourcePolicy = guideSourcePolicy.afterLegacyEpgSkip())
    } else this
