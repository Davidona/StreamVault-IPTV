package com.streamvault.data.provider

import com.streamvault.domain.provider.ProviderSetupProgress
import com.streamvault.domain.provider.ProviderSetupStep
import com.streamvault.data.preferences.PreferencesRepository
import com.streamvault.data.remote.http.buildGenericProviderRequestProfile
import com.streamvault.data.remote.jellyfin.JellyfinProvider
import com.streamvault.data.remote.stalker.StalkerApiService
import com.streamvault.data.remote.stalker.StalkerPlaybackMode
import com.streamvault.data.remote.stalker.StalkerPortalStateStore
import com.streamvault.data.remote.stalker.StalkerProvider
import com.streamvault.data.remote.stalker.StalkerRemoteIdentityResolver
import com.streamvault.data.remote.stalker.StalkerResolvedCategoryHandoff
import com.streamvault.data.remote.xtream.XtreamApiService
import com.streamvault.data.remote.xtream.XtreamProvider
import com.streamvault.domain.model.JellyfinConfig
import com.streamvault.domain.model.LiveStreamFormatMode
import com.streamvault.domain.model.LegacyProvider as Provider
import com.streamvault.domain.model.ProviderSnapshot
import com.streamvault.domain.model.StalkerBootstrapRecipe
import com.streamvault.domain.model.StalkerConfig
import com.streamvault.domain.model.StalkerCookieMode
import com.streamvault.domain.model.StalkerEndpointPreference
import com.streamvault.domain.model.StalkerMagPreset
import com.streamvault.domain.model.StalkerPlaybackBackendHint
import com.streamvault.domain.model.StalkerPortalFingerprint
import com.streamvault.domain.model.StalkerPortalProfile
import com.streamvault.domain.model.XtreamConfig
import com.streamvault.domain.provider.CapabilityResolution
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.first
import com.streamvault.data.remote.xtream.XtreamStreamKind
import com.streamvault.data.remote.xtream.XtreamUrlFactory

/**
 * Constructs provider protocol clients from the typed snapshot boundary.
 *
 * This is deliberately stateless. Playback's existing Stalker cache and learning side effects
 * remain owned by its resolver adapter until ARCH-004 is handled in WP5.
 */
@Singleton
class TypedProviderClientFactory @Inject constructor(
    private val xtreamApiService: XtreamApiService,
    private val stalkerApiService: StalkerApiService,
    private val jellyfinProvider: JellyfinProvider,
    private val preferencesRepository: PreferencesRepository,
    private val stalkerRemoteIdentityResolver: StalkerRemoteIdentityResolver,
    private val stalkerPortalStateStore: StalkerPortalStateStore
) {
    private data class SharedXtreamKey(
        val providerId: Long,
        val serverUrl: String,
        val username: String,
        val password: String,
        val allowedOutputFormats: List<String>,
        val serverTimezone: String?,
        val httpUserAgent: String,
        val httpHeaders: String,
        val options: XtreamClientOptions,
        val base64Compatibility: Boolean
    )

    private class SharedXtreamEntry(val provider: XtreamProvider, val createdAtMs: Long)

    private val sharedXtreamLock = Any()
    private val sharedXtream = object : LinkedHashMap<SharedXtreamKey, SharedXtreamEntry>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<SharedXtreamKey, SharedXtreamEntry>?) =
            size > SHARED_XTREAM_MAX_ENTRIES
    }

    internal var clockMs: () -> Long = System::currentTimeMillis

    /**
     * Like [xtream] but reuses the client per provider id + connection settings, so its adult
     * category cache survives across details opens. Any credential, server, or option change
     * produces a new key and therefore a new client; entries also expire after a short TTL.
     */
    suspend fun xtreamShared(
        snapshot: ProviderSnapshot,
        options: XtreamClientOptions = XtreamClientOptions()
    ): CapabilityResolution<XtreamProvider> {
        val config = snapshot.configuration as? XtreamConfig
            ?: return xtream(snapshot, options)
        val base64 = options.enableBase64TextCompatibility
            ?: preferencesRepository.xtreamBase64TextCompatibility.first()
        // The detail pages come through here, so the user's detection switch has to apply.
        val applied = options.copy(
            useTextClassification = options.useTextClassification &&
                preferencesRepository.useXtreamTextClassification.first(),
            enableBase64TextCompatibility = base64
        )
        val key = SharedXtreamKey(
            providerId = snapshot.provider.id,
            serverUrl = config.serverUrl,
            username = config.username,
            password = config.password,
            allowedOutputFormats = snapshot.accountRuntime.allowedOutputFormats,
            serverTimezone = snapshot.accountRuntime.serverTimezone,
            httpUserAgent = config.httpUserAgent,
            httpHeaders = config.httpHeaders,
            options = applied,
            base64Compatibility = base64
        )
        val now = clockMs()
        synchronized(sharedXtreamLock) {
            sharedXtream[key]?.let { entry ->
                if (now - entry.createdAtMs < SHARED_XTREAM_TTL_MS) {
                    return CapabilityResolution.Available(entry.provider)
                }
                sharedXtream.remove(key)
            }
        }
        val resolved = xtream(snapshot, applied)
        if (resolved is CapabilityResolution.Available) {
            synchronized(sharedXtreamLock) {
                // Another caller may have raced us; keep the first so all callers share one cache.
                val existing = sharedXtream[key]
                if (existing != null && now - existing.createdAtMs < SHARED_XTREAM_TTL_MS) {
                    return CapabilityResolution.Available(existing.provider)
                }
                sharedXtream[key] = SharedXtreamEntry(resolved.capability, now)
            }
        }
        return resolved
    }

    suspend fun xtream(
        snapshot: ProviderSnapshot,
        options: XtreamClientOptions = XtreamClientOptions()
    ): CapabilityResolution<XtreamProvider> {
        val config = snapshot.configuration as? XtreamConfig
            ?: return CapabilityResolution.ConfigurationError("Xtream capability requires XtreamConfig")
        if (config.serverUrl.isBlank() || config.username.isBlank() || config.password.isBlank()) {
            return CapabilityResolution.ConfigurationError("Xtream server URL and credentials are required")
        }
        return CapabilityResolution.Available(
            XtreamProvider(
                providerId = snapshot.provider.id,
                api = xtreamApiService,
                serverUrl = XtreamUrlFactory.normalizeServerUrl(config.serverUrl),
                username = config.username,
                password = config.password,
                allowedOutputFormats = snapshot.accountRuntime.allowedOutputFormats,
                useTextClassification = options.useTextClassification,
                enableBase64TextCompatibility = options.enableBase64TextCompatibility
                    ?: preferencesRepository.xtreamBase64TextCompatibility.first(),
                requestProfile = buildGenericProviderRequestProfile(
                    ownerTag = "provider:${snapshot.provider.id}/xtream",
                    httpUserAgent = config.httpUserAgent,
                    httpHeaders = config.httpHeaders
                ),
                serverTimezone = snapshot.accountRuntime.serverTimezone
            )
        )
    }

    fun stalker(
        snapshot: ProviderSnapshot,
        options: StalkerClientOptions = StalkerClientOptions()
    ): CapabilityResolution<StalkerProvider> {
        val config = snapshot.configuration as? StalkerConfig
            ?: return CapabilityResolution.ConfigurationError("Stalker capability requires StalkerConfig")
        if (config.portalUrl.isBlank() || config.device.macAddress.isBlank()) {
            return CapabilityResolution.ConfigurationError("Stalker portal URL and MAC address are required")
        }
        val learning = snapshot.stalkerLearning
        val identity = learning?.effectiveIdentity?.value ?: config.device
        return CapabilityResolution.Available(
            StalkerProvider(
                providerId = snapshot.provider.id,
                api = stalkerApiService,
                portalUrl = config.portalUrl,
                macAddress = identity.macAddress,
                authMode = config.authMode,
                username = config.username,
                password = config.password,
                httpUserAgent = config.httpUserAgent,
                httpHeaders = config.httpHeaders,
                portalFingerprintHint = learning?.portalFingerprint?.value
                    ?: StalkerPortalFingerprint.BASIC_MAC,
                magPresetHint = learning?.magPreset?.value ?: StalkerMagPreset.GENERIC_SAFE,
                bootstrapRecipeHint = learning?.bootstrapRecipe?.value
                    ?: StalkerBootstrapRecipe.GENERIC_SAFE,
                endpointPreferenceHint = learning?.endpointPreference?.value
                    ?: StalkerEndpointPreference.AUTO,
                cookieModeHint = learning?.cookieMode?.value ?: StalkerCookieMode.NONE,
                playbackBackendHint = learning?.playbackBackendHint?.value
                    ?: StalkerPlaybackBackendHint.AUTO,
                portalProfileHint = learning?.portalProfile?.value ?: StalkerPortalProfile.MAG_BASIC,
                preferredPlaybackMode = learning?.lastPlaybackMode?.value
                    ?.let { runCatching { StalkerPlaybackMode.valueOf(it) }.getOrNull() },
                deviceProfile = identity.deviceProfile,
                timezone = identity.timezone,
                locale = identity.locale,
                serialNumber = identity.serialNumber,
                deviceId = identity.deviceId,
                deviceId2 = identity.deviceId2,
                signature = identity.signature,
                stalkerAdvancedOptionsJson = config.advancedOptionsJson,
                protocolPreference = config.protocolPreference,
                transportGrant = config.transportGrant,
                requestedProfileId = config.requestedProfileId,
                learnedProfileId = learning?.profileId?.value.orEmpty(),
                configurationGeneration = snapshot.configurationGeneration,
                requireCatalogValidation = options.requireCatalogValidation,
                catalogLayoutHint = snapshot.accountRuntime.catalogLayout,
                catalogLayoutDetectionVersionHint = snapshot.accountRuntime.catalogLayoutDetectionVersion,
                identityResolver = stalkerRemoteIdentityResolver,
                portalStateStore = stalkerPortalStateStore,
                onProgress = options.onProgress,
                resolvedCategoryHandoffKey = StalkerResolvedCategoryHandoff.key(
                    snapshot.provider.id, snapshot.configurationGeneration, config
                )
            )
        )
    }

    fun jellyfin(snapshot: ProviderSnapshot): CapabilityResolution<JellyfinClientContext> {
        val config = snapshot.configuration as? JellyfinConfig
            ?: return CapabilityResolution.ConfigurationError("Jellyfin capability requires JellyfinConfig")
        if (config.serverUrl.isBlank() || config.credential.isBlank()) {
            return CapabilityResolution.ConfigurationError("Jellyfin server URL and credential are required")
        }
        return CapabilityResolution.Available(
            JellyfinClientContext(
                client = jellyfinProvider,
                provider = Provider(
                    id = snapshot.provider.id,
                    name = snapshot.provider.name,
                    type = snapshot.provider.type,
                    serverUrl = config.serverUrl,
                    username = config.username,
                    password = config.credential,
                    isActive = snapshot.provider.isActive,
                    status = snapshot.provider.status,
                    lastSyncedAt = snapshot.provider.lastSyncedAt,
                    createdAt = snapshot.provider.createdAt
                )
            )
        )
    }

    suspend fun resolveLiveContainerExtension(
        snapshot: ProviderSnapshot,
        kind: XtreamStreamKind,
        value: String?
    ): String? {
        if (kind != XtreamStreamKind.LIVE) return value
        val providerPreference = (snapshot.configuration as? XtreamConfig)?.preferredLiveStreamFormat
        return when (preferencesRepository.playerLiveStreamFormatMode.first()) {
            LiveStreamFormatMode.AUTO -> when (providerPreference) {
                LiveStreamFormatMode.HLS -> "m3u8"
                LiveStreamFormatMode.MPEG_TS -> "ts"
                LiveStreamFormatMode.AUTO, null -> value
            }
            LiveStreamFormatMode.HLS -> "m3u8"
            LiveStreamFormatMode.MPEG_TS -> "ts"
        }
    }
}

private const val SHARED_XTREAM_MAX_ENTRIES = 8
private const val SHARED_XTREAM_TTL_MS = 10L * 60L * 1000L

data class XtreamClientOptions(
    val useTextClassification: Boolean = true,
    val enableBase64TextCompatibility: Boolean? = null
)

data class StalkerClientOptions(
    /**
     * Also prove live TV playback during login. Only for adding, editing and repairing a portal:
     * on a runtime re-login one bad channel would otherwise block films, series and the guide.
     */
    val requireCatalogValidation: Boolean = false,
    val onProgress: ((ProviderSetupProgress) -> Unit)? = null
)

data class JellyfinClientContext(
    val client: JellyfinProvider,
    val provider: Provider
)
