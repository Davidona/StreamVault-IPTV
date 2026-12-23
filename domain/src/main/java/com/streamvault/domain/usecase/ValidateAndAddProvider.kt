package com.streamvault.domain.usecase

import com.streamvault.domain.manager.ProviderSetupInputValidator
import com.streamvault.domain.model.ChannelLogoSourcePolicy
import com.streamvault.domain.model.GuideSourcePolicy
import com.streamvault.domain.model.LiveStreamFormatMode
import com.streamvault.domain.model.LegacyProvider as Provider
import com.streamvault.domain.model.CatalogLayout
import com.streamvault.domain.model.ProviderConfiguration
import com.streamvault.domain.model.ProviderContentPolicy
import com.streamvault.domain.model.ProviderContentSection
import com.streamvault.domain.model.ProviderEpgSyncMode
import com.streamvault.domain.model.ProviderXtreamLiveSyncMode
import com.streamvault.domain.model.ProviderSavedWithSyncErrorException
import com.streamvault.domain.model.Result
import com.streamvault.domain.provider.ProviderInputError
import com.streamvault.domain.provider.ProviderInputIssue
import com.streamvault.domain.provider.ProviderSetupProgress
import com.streamvault.domain.provider.findProviderInputError
import com.streamvault.domain.model.StalkerAuthMode
import com.streamvault.domain.model.StalkerCatalogMode
import com.streamvault.domain.model.StalkerCompatibilityProfileIds
import com.streamvault.domain.model.StalkerProtocolPreference
import com.streamvault.domain.model.StalkerReadinessInconclusiveException
import com.streamvault.domain.model.StalkerTransportChallenge
import com.streamvault.domain.model.StalkerTransportChallengeReason
import com.streamvault.domain.model.StalkerTransportGrant
import com.streamvault.domain.model.StalkerTransportConsentRequiredException
import com.streamvault.domain.repository.ProviderRepository
import com.streamvault.domain.repository.ProviderSetupRequest
import com.streamvault.domain.model.XtreamConfig
import com.streamvault.domain.model.M3uConfig
import com.streamvault.domain.model.StalkerConfig
import com.streamvault.domain.model.StalkerDeviceIdentity
import com.streamvault.domain.model.JellyfinConfig
import com.streamvault.domain.model.contentPolicy
import java.net.URI
import com.streamvault.domain.util.XtreamPlaylistLink
import javax.inject.Inject

data class XtreamProviderSetupCommand(
    val serverUrl: String,
    val username: String,
    val password: String,
    val name: String,
    val httpUserAgent: String = "",
    val httpHeaders: String = "",
    val epgSyncMode: ProviderEpgSyncMode = ProviderEpgSyncMode.BACKGROUND,
    val xtreamLiveSyncMode: ProviderXtreamLiveSyncMode = ProviderXtreamLiveSyncMode.AUTO,
    val guideSourcePolicy: GuideSourcePolicy = GuideSourcePolicy.AUTO,
    val channelLogoSourcePolicy: ChannelLogoSourcePolicy = ChannelLogoSourcePolicy.SUPPLIER_PREFERRED,
    val disabledContentSections: Set<ProviderContentSection>? = null,
    val existingProviderId: Long? = null
)

data class M3uProviderSetupCommand(
    val url: String,
    val name: String,
    val httpUserAgent: String = "",
    val httpHeaders: String = "",
    val epgSyncMode: ProviderEpgSyncMode = ProviderEpgSyncMode.BACKGROUND,
    val m3uVodClassificationEnabled: Boolean = false,
    val guideSourcePolicy: GuideSourcePolicy = GuideSourcePolicy.AUTO,
    val channelLogoSourcePolicy: ChannelLogoSourcePolicy = ChannelLogoSourcePolicy.SUPPLIER_PREFERRED,
    val disabledContentSections: Set<ProviderContentSection>? = null,
    val existingProviderId: Long? = null
)

data class StalkerProviderSetupCommand(
    val portalUrl: String,
    val macAddress: String,
    val name: String,
    val authMode: StalkerAuthMode = StalkerAuthMode.AUTO,
    val username: String = "",
    val password: String = "",
    val httpUserAgent: String = "",
    val httpHeaders: String = "",
    val deviceProfile: String = "",
    val timezone: String = "",
    val locale: String = "",
    val serialNumber: String = "",
    val deviceId: String = "",
    val deviceId2: String = "",
    val signature: String = "",
    val stalkerAdvancedOptionsJson: String = "",
    val protocolPreference: StalkerProtocolPreference = StalkerProtocolPreference.AUTO,
    val transportGrant: StalkerTransportGrant? = null,
    val saveWithoutVerification: Boolean = false,
    val repairConnection: Boolean = false,
    val requestedProfileId: String = StalkerCompatibilityProfileIds.AUTO,
    val epgSyncMode: ProviderEpgSyncMode = ProviderEpgSyncMode.BACKGROUND,
    val catalogMode: StalkerCatalogMode = StalkerCatalogMode.BACKGROUND_INDEX,
    val guideSourcePolicy: GuideSourcePolicy = GuideSourcePolicy.AUTO,
    val channelLogoSourcePolicy: ChannelLogoSourcePolicy = ChannelLogoSourcePolicy.SUPPLIER_PREFERRED,
    val disabledContentSections: Set<ProviderContentSection>? = null,
    val existingProviderId: Long? = null
)

data class JellyfinProviderSetupCommand(
    val serverUrl: String,
    val username: String,
    val password: String,
    val name: String,
    val disabledContentSections: Set<ProviderContentSection>? = null,
    val existingProviderId: Long? = null
)

data class JellyfinQuickConnectProviderSetupCommand(
    val serverUrl: String,
    val name: String,
    val existingProviderId: Long? = null
)

sealed class ValidateAndAddProviderResult {
    data class Success(val provider: Provider) : ValidateAndAddProviderResult()
    /** [syncFailure] is set when the first sync failed; null when the sync simply continues later. */
    data class SavedWithWarning(
        val provider: Provider,
        val warning: String,
        val syncFailure: Throwable? = null
    ) : ValidateAndAddProviderResult()
    /**
     * [error] is the typed reason and is what the UI must localize; [message] is English
     * diagnostic text. [error] is null only when a custom validator supplied no typed reason.
     */
    data class ValidationError(
        val message: String,
        val error: ProviderInputError? = null
    ) : ValidateAndAddProviderResult()
    data class TransportConsentRequired(
        val challenge: StalkerTransportChallenge
    ) : ValidateAndAddProviderResult()
    data class VerificationInconclusive(
        val message: String
    ) : ValidateAndAddProviderResult()
    data class Error(val message: String, val exception: Throwable? = null) : ValidateAndAddProviderResult()
}

class ValidateAndAddProvider @Inject constructor(
    private val providerSetupInputValidator: ProviderSetupInputValidator,
    private val providerRepository: ProviderRepository
) {
    companion object {
        private const val MAX_XTREAM_PLAYLIST_USERNAME_LENGTH = 128
        private const val MAX_XTREAM_PLAYLIST_PASSWORD_LENGTH = 256
        private const val MAX_STALKER_TRANSPORT_AUTO_GRANTS = 6
        private val STALKER_MAC_ADDRESS = Regex("^[0-9a-f]{2}(?::[0-9a-f]{2}){5}$", RegexOption.IGNORE_CASE)
        private val STALKER_MAC_IN_PLAYBACK_ROUTE =
            Regex("live\\.php\\?mac=([0-9a-f]{2}(?::[0-9a-f]{2}){5})", RegexOption.IGNORE_CASE)
    }

    /**
     * Performs local input validation only — no network calls, no persistence, no side effects.
     * Returns the [ValidateAndAddProviderResult.ValidationError] if the input is invalid, or
     * `null` if the input passed all local checks and is ready for [loginXtream].
     */
    fun validateXtreamInput(command: XtreamProviderSetupCommand): ValidateAndAddProviderResult.ValidationError? {
        return when (
            val result = providerSetupInputValidator.validateXtream(
                serverUrl = command.serverUrl,
                username = command.username,
                password = command.password,
                allowBlankPassword = command.existingProviderId != null,
                name = command.name,
                httpUserAgent = command.httpUserAgent,
                httpHeaders = command.httpHeaders
            )
        ) {
            is Result.Error -> ValidateAndAddProviderResult.ValidationError(result.message, result.exception.findProviderInputError())
            else -> null
        }
    }

    /**
     * Performs local input validation only — no network calls, no persistence, no side effects.
     * Returns the [ValidateAndAddProviderResult.ValidationError] if the input is invalid, or
     * `null` if the input passed all local checks and is ready for [addM3u].
     */
    fun validateM3uInput(command: M3uProviderSetupCommand): ValidateAndAddProviderResult.ValidationError? {
        return when (
            val result = providerSetupInputValidator.validateM3u(
                url = command.url,
                name = command.name,
                httpUserAgent = command.httpUserAgent,
                httpHeaders = command.httpHeaders
            )
        ) {
            is Result.Error -> ValidateAndAddProviderResult.ValidationError(result.message, result.exception.findProviderInputError())
            else -> null
        }
    }

    /**
     * Performs local input validation only — no network calls, no persistence, no side effects.
     * Returns the [ValidateAndAddProviderResult.ValidationError] if the input is invalid, or
     * `null` if the input passed all local checks and is ready for [loginStalker].
     */
    fun validateStalkerInput(command: StalkerProviderSetupCommand): ValidateAndAddProviderResult.ValidationError? {
        return when (
            val result = providerSetupInputValidator.validateStalker(
                portalUrl = command.portalUrl,
                macAddress = command.macAddress,
                name = command.name,
                authMode = command.authMode,
                username = command.username,
                password = command.password,
                allowBlankPassword = command.existingProviderId != null,
                httpUserAgent = command.httpUserAgent,
                httpHeaders = command.httpHeaders,
                deviceProfile = command.deviceProfile,
                timezone = command.timezone,
                locale = command.locale,
                serialNumber = command.serialNumber,
                deviceId = command.deviceId,
                deviceId2 = command.deviceId2,
                signature = command.signature,
                stalkerAdvancedOptionsJson = command.stalkerAdvancedOptionsJson
            )
        ) {
            is Result.Error -> ValidateAndAddProviderResult.ValidationError(result.message, result.exception.findProviderInputError())
            else -> null
        }
    }

    suspend fun loginXtream(
        command: XtreamProviderSetupCommand,
        onProgress: ((ProviderSetupProgress) -> Unit)? = null
    ): ValidateAndAddProviderResult {
        return when (
            val validated = providerSetupInputValidator.validateXtream(
                serverUrl = command.serverUrl,
                username = command.username,
                password = command.password,
                allowBlankPassword = command.existingProviderId != null,
                name = command.name,
                httpUserAgent = command.httpUserAgent,
                httpHeaders = command.httpHeaders
            )
        ) {
            is Result.Success -> {
                val configuration = XtreamConfig(
                    serverUrl = validated.data.serverUrl,
                    username = validated.data.username,
                    password = validated.data.password,
                    httpUserAgent = validated.data.httpUserAgent,
                    httpHeaders = validated.data.httpHeaders,
                    epgSyncMode = command.epgSyncMode,
                    liveSyncMode = command.xtreamLiveSyncMode,
                    guideSourcePolicy = command.guideSourcePolicy,
                    channelLogoSourcePolicy = command.channelLogoSourcePolicy,
                    disabledContentSections = ProviderContentPolicy.toStored(command.disabledContentSections)
                )
                configuration.noContentSectionError() ?: providerRepository.setupProvider(
                    ProviderSetupRequest.Configured(
                        name = validated.data.name,
                        configuration = configuration,
                        existingProviderId = command.existingProviderId,
                        serverUrlSchemeAdded = validated.data.serverUrlSchemeAdded
                    ),
                    onProgress = onProgress
                ).toUseCaseResult()
            }

            is Result.Error -> ValidateAndAddProviderResult.ValidationError(validated.message, validated.exception.findProviderInputError())
            is Result.Loading -> ValidateAndAddProviderResult.Error("Unexpected loading state")
        }
    }

    suspend fun addM3u(
        command: M3uProviderSetupCommand,
        onProgress: ((ProviderSetupProgress) -> Unit)? = null
    ): ValidateAndAddProviderResult {
        return when (
            val validated = providerSetupInputValidator.validateM3u(
                url = command.url,
                name = command.name,
                httpUserAgent = command.httpUserAgent,
                httpHeaders = command.httpHeaders
            )
        ) {
            is Result.Success -> {
                val validatedInput = validated.data
                // Only a new link is converted to a login: an edited playlist stays a playlist.
                val isNew = command.existingProviderId == null
                val stalkerLink = if (isNew) {
                    parseStalkerPlaylistUrl(validatedInput.url)
                } else {
                    ParsedStalkerUrlResult.NotStalkerUrl
                }
                when (val parsedStalker = stalkerLink) {
                    is ParsedStalkerUrlResult.ValidationError ->
                        return ValidateAndAddProviderResult.ValidationError(parsedStalker.error.englishMessage, parsedStalker.error)

                    is ParsedStalkerUrlResult.Success -> return loginStalker(
                        StalkerProviderSetupCommand(
                            portalUrl = parsedStalker.portalUrl,
                            macAddress = parsedStalker.macAddress,
                            name = validatedInput.name,
                            authMode = StalkerAuthMode.AUTO,
                            httpUserAgent = validatedInput.httpUserAgent,
                            httpHeaders = validatedInput.httpHeaders,
                            epgSyncMode = command.epgSyncMode,
                            guideSourcePolicy = command.guideSourcePolicy,
                            channelLogoSourcePolicy = command.channelLogoSourcePolicy,
                            disabledContentSections = command.disabledContentSections,
                            existingProviderId = command.existingProviderId
                        ),
                        onProgress = onProgress
                    )

                    ParsedStalkerUrlResult.NotStalkerUrl -> Unit
                }
                val xtreamLink = if (isNew) {
                    parseXtreamPlaylistUrl(validatedInput.url)
                } else {
                    ParsedXtreamPlaylistUrlResult.NotXtreamPlaylist
                }
                when (val parsedXtream = xtreamLink) {
                    is ParsedXtreamPlaylistUrlResult.ValidationError ->
                        ValidateAndAddProviderResult.ValidationError(parsedXtream.error.englishMessage, parsedXtream.error)

                    is ParsedXtreamPlaylistUrlResult.Success -> {
                        val configuration = XtreamConfig(
                            serverUrl = parsedXtream.serverUrl,
                            username = parsedXtream.username,
                            password = parsedXtream.password,
                            httpUserAgent = validatedInput.httpUserAgent,
                            httpHeaders = validatedInput.httpHeaders,
                            epgSyncMode = command.epgSyncMode,
                            liveSyncMode = ProviderXtreamLiveSyncMode.AUTO,
                            guideSourcePolicy = command.guideSourcePolicy,
                            channelLogoSourcePolicy = command.channelLogoSourcePolicy,
                            preferredLiveStreamFormat = parsedXtream.preferredLiveStreamFormat,
                            disabledContentSections = ProviderContentPolicy.toStored(command.disabledContentSections)
                        )
                        configuration.noContentSectionError() ?: providerRepository.setupProvider(
                            ProviderSetupRequest.Configured(
                                name = validatedInput.name,
                                configuration = configuration,
                                existingProviderId = command.existingProviderId
                            ),
                            onProgress = onProgress
                        ).toUseCaseResult()
                    }

                    ParsedXtreamPlaylistUrlResult.NotXtreamPlaylist -> {
                        val configuration = M3uConfig(
                            playlistUrl = validatedInput.url,
                            httpUserAgent = validatedInput.httpUserAgent,
                            httpHeaders = validatedInput.httpHeaders,
                            epgSyncMode = command.epgSyncMode,
                            vodClassificationEnabled = command.m3uVodClassificationEnabled,
                            guideSourcePolicy = command.guideSourcePolicy,
                            channelLogoSourcePolicy = command.channelLogoSourcePolicy,
                            disabledContentSections = ProviderContentPolicy.toStored(command.disabledContentSections)
                        )
                        configuration.noContentSectionError() ?: providerRepository.setupProvider(
                            ProviderSetupRequest.Configured(
                                name = validatedInput.name,
                                configuration = configuration,
                                existingProviderId = command.existingProviderId
                            ),
                            onProgress = onProgress
                        ).toUseCaseResult()
                    }
                }
            }

            is Result.Error -> ValidateAndAddProviderResult.ValidationError(validated.message, validated.exception.findProviderInputError())
            is Result.Loading -> ValidateAndAddProviderResult.Error("Unexpected loading state")
        }
    }

    suspend fun loginStalker(
        command: StalkerProviderSetupCommand,
        onProgress: ((ProviderSetupProgress) -> Unit)? = null
    ): ValidateAndAddProviderResult = loginStalker(
        command = command,
        onProgress = onProgress,
        transportGrantAttempts = 0
    )

    private suspend fun loginStalker(
        command: StalkerProviderSetupCommand,
        onProgress: ((ProviderSetupProgress) -> Unit)?,
        transportGrantAttempts: Int
    ): ValidateAndAddProviderResult {
        return when (
            val validated = providerSetupInputValidator.validateStalker(
                portalUrl = command.portalUrl,
                macAddress = command.macAddress,
                name = command.name,
                authMode = command.authMode,
                username = command.username,
                password = command.password,
                allowBlankPassword = command.existingProviderId != null,
                httpUserAgent = command.httpUserAgent,
                httpHeaders = command.httpHeaders,
                deviceProfile = command.deviceProfile,
                timezone = command.timezone,
                locale = command.locale,
                serialNumber = command.serialNumber,
                deviceId = command.deviceId,
                deviceId2 = command.deviceId2,
                signature = command.signature,
                stalkerAdvancedOptionsJson = command.stalkerAdvancedOptionsJson
            )
        ) {
            is Result.Success -> {
                val configuration = StalkerConfig(
                    portalUrl = validated.data.portalUrl,
                    device = StalkerDeviceIdentity(
                        macAddress = validated.data.macAddress,
                        deviceProfile = validated.data.deviceProfile,
                        timezone = validated.data.timezone,
                        locale = validated.data.locale,
                        serialNumber = validated.data.serialNumber,
                        deviceId = validated.data.deviceId,
                        deviceId2 = validated.data.deviceId2,
                        signature = validated.data.signature
                    ),
                    authMode = validated.data.authMode,
                    username = validated.data.username,
                    password = validated.data.password,
                    httpUserAgent = validated.data.httpUserAgent,
                    httpHeaders = validated.data.httpHeaders,
                    advancedOptionsJson = validated.data.stalkerAdvancedOptionsJson,
                    protocolPreference = command.protocolPreference,
                    transportGrant = command.transportGrant,
                    requestedProfileId = command.requestedProfileId,
                    epgSyncMode = command.epgSyncMode,
                    catalogMode = command.catalogMode,
                    guideSourcePolicy = command.guideSourcePolicy,
                    channelLogoSourcePolicy = command.channelLogoSourcePolicy,
                    disabledContentSections = ProviderContentPolicy.toStored(command.disabledContentSections)
                )
                configuration.noContentSectionError()?.let { return it }
                val setupResult = providerRepository.setupProvider(
                    ProviderSetupRequest.Configured(
                        name = validated.data.name,
                        configuration = configuration,
                        existingProviderId = command.existingProviderId,
                        saveWithoutVerification = command.saveWithoutVerification,
                        repairConnection = command.repairConnection
                    ),
                    onProgress = onProgress
                ).toUseCaseResult()

                val challenge = (setupResult as? ValidateAndAddProviderResult.TransportConsentRequired)
                    ?.challenge
                    ?: return setupResult
                val nextGrant = challenge.acceptedGrant()
                val existingGrant = command.transportGrant
                val grantAlreadyMatches = existingGrant != null &&
                    existingGrant.mode == nextGrant.mode &&
                    existingGrant.origin.authority == nextGrant.origin.authority &&
                    existingGrant.spkiSha256 == nextGrant.spkiSha256
                if (
                    transportGrantAttempts >= MAX_STALKER_TRANSPORT_AUTO_GRANTS ||
                    (challenge.reason == StalkerTransportChallengeReason.INVALID_TLS &&
                        nextGrant.spkiSha256.isNullOrBlank()) ||
                    grantAlreadyMatches
                ) {
                    setupResult
                } else {
                    loginStalker(
                        command = command.copy(transportGrant = nextGrant),
                        onProgress = onProgress,
                        transportGrantAttempts = transportGrantAttempts + 1
                    )
                }
            }

            is Result.Error -> ValidateAndAddProviderResult.ValidationError(validated.message, validated.exception.findProviderInputError())
            is Result.Loading -> ValidateAndAddProviderResult.Error("Unexpected loading state")
        }
    }

    suspend fun loginJellyfin(
        command: JellyfinProviderSetupCommand,
        onProgress: ((ProviderSetupProgress) -> Unit)? = null
    ): ValidateAndAddProviderResult {
        return when (
            val validated = providerSetupInputValidator.validateJellyfin(
                serverUrl = command.serverUrl,
                username = command.username,
                password = command.password,
                allowBlankPassword = command.existingProviderId != null,
                name = command.name
            )
        ) {
            is Result.Success -> {
                val configuration = JellyfinConfig(
                    serverUrl = validated.data.serverUrl,
                    username = validated.data.username,
                    credential = validated.data.password,
                    disabledContentSections = ProviderContentPolicy.toStored(command.disabledContentSections)
                )
                configuration.noContentSectionError() ?: providerRepository.setupProvider(
                    ProviderSetupRequest.Configured(
                        name = validated.data.name,
                        configuration = configuration,
                        existingProviderId = command.existingProviderId
                    ),
                    onProgress = onProgress
                ).toUseCaseResult()
            }

            is Result.Error -> ValidateAndAddProviderResult.ValidationError(validated.message, validated.exception.findProviderInputError())
            is Result.Loading -> ValidateAndAddProviderResult.Error("Unexpected loading state")
        }
    }

    suspend fun loginJellyfinQuickConnect(
        command: JellyfinQuickConnectProviderSetupCommand,
        onCode: ((String) -> Unit)? = null,
        onProgress: ((ProviderSetupProgress) -> Unit)? = null
    ): ValidateAndAddProviderResult {
        return when (
            val validated = providerSetupInputValidator.validateJellyfinQuickConnect(
                serverUrl = command.serverUrl,
                name = command.name
            )
        ) {
            is Result.Success -> providerRepository.setupProvider(
                ProviderSetupRequest.JellyfinQuickConnect(
                    serverUrl = validated.data.serverUrl,
                    name = validated.data.name,
                    existingProviderId = command.existingProviderId
                ),
                onProgress = onProgress,
                onCode = onCode
            ).toUseCaseResult()

            is Result.Error -> ValidateAndAddProviderResult.ValidationError(validated.message, validated.exception.findProviderInputError())
            is Result.Loading -> ValidateAndAddProviderResult.Error("Unexpected loading state")
        }
    }

    /** Decision D8: at least one section the provider type supports must stay on. */
    private fun ProviderConfiguration.noContentSectionError(): ValidateAndAddProviderResult.ValidationError? {
        if (contentPolicy(CatalogLayout.UNKNOWN).hasAnyContentEnabled) return null
        val issue = ProviderInputIssue.NO_CONTENT_SECTION_ENABLED
        return ValidateAndAddProviderResult.ValidationError(issue.englishMessage, ProviderInputError(issue))
    }

    private fun Result<Provider>.toUseCaseResult(): ValidateAndAddProviderResult = when (this) {
        is Result.Success -> ValidateAndAddProviderResult.Success(data)
        is Result.Error -> {
            val transportConsent = generateSequence(exception) { it.cause }
                .filterIsInstance<StalkerTransportConsentRequiredException>()
                .firstOrNull()
            if (transportConsent != null) {
                ValidateAndAddProviderResult.TransportConsentRequired(
                    transportConsent.challenge
                )
            } else {
                val readinessInconclusive = generateSequence(exception) { it.cause }
                    .filterIsInstance<StalkerReadinessInconclusiveException>()
                    .firstOrNull()
                if (readinessInconclusive != null) {
                    ValidateAndAddProviderResult.VerificationInconclusive(
                        readinessInconclusive.message
                            ?: "Authentication succeeded, but Live TV could not be verified."
                    )
                } else {
                    val savedWithWarning = exception as? ProviderSavedWithSyncErrorException
                    if (savedWithWarning != null) {
                        ValidateAndAddProviderResult.SavedWithWarning(
                            provider = savedWithWarning.provider,
                            warning = savedWithWarning.message ?: message,
                            syncFailure = savedWithWarning.cause
                        )
                    } else {
                        ValidateAndAddProviderResult.Error(message, exception)
                    }
                }
            }
        }
        is Result.Loading -> ValidateAndAddProviderResult.Error("Unexpected loading state")
    }

    private sealed interface ParsedXtreamPlaylistUrlResult {
        data object NotXtreamPlaylist : ParsedXtreamPlaylistUrlResult
        data class ValidationError(val error: ProviderInputError) : ParsedXtreamPlaylistUrlResult
        data class Success(
            val serverUrl: String,
            val username: String,
            val password: String,
            val preferredLiveStreamFormat: LiveStreamFormatMode?
        ) : ParsedXtreamPlaylistUrlResult
    }

    private sealed interface ParsedStalkerUrlResult {
        data object NotStalkerUrl : ParsedStalkerUrlResult
        data class ValidationError(val error: ProviderInputError) : ParsedStalkerUrlResult
        data class Success(val portalUrl: String, val macAddress: String) : ParsedStalkerUrlResult
    }

    /**
     * Some Stalker portals publish an Xtream-shaped get.php URL whose password contains the
     * actual Stalker live.php?mac=... identity. Detect that signature before the Xtream parser
     * sees it, then set up the portal with the MAC instead of treating the playback route as a
     * Xtream password.
     */
    private fun parseStalkerPlaylistUrl(url: String): ParsedStalkerUrlResult {
        val uri = runCatching { URI(url) }.getOrNull()
            ?: return ParsedStalkerUrlResult.NotStalkerUrl
        val scheme = uri.scheme?.lowercase()
            ?.takeIf { it == "http" || it == "https" }
            ?: return ParsedStalkerUrlResult.NotStalkerUrl

        val path = uri.path.orEmpty().lowercase()
        val query = parseQueryParameters(uri.rawQuery)
        val password = query["password"].orEmpty()
        val nestedPlaybackQuery = password.substringAfter('?', missingDelimiterValue = "")
        val nestedQuery = parseQueryParameters(nestedPlaybackQuery)
        val macAddress = query["mac"] ?: nestedQuery["mac"]
            ?: STALKER_MAC_IN_PLAYBACK_ROUTE.find(password)?.groupValues?.getOrNull(1)
        val hasStreamRoute = (!query["stream"].isNullOrBlank() || !nestedQuery["stream"].isNullOrBlank()) &&
            (!query["extension"].isNullOrBlank() || !nestedQuery["extension"].isNullOrBlank())
        val isStalkerGetPhpExport = path.endsWith("/get.php") &&
            query["username"].isNullOrBlank().not() &&
            query["type"]?.lowercase() in setOf("m3u", "m3u_plus") &&
            password.startsWith("live.php?", ignoreCase = true) &&
            hasStreamRoute
        val isStalkerPlaybackUrl = path.endsWith("/play/live.php") && hasStreamRoute
        if (!isStalkerGetPhpExport && !isStalkerPlaybackUrl) {
            return ParsedStalkerUrlResult.NotStalkerUrl
        }

        val validatedMacAddress = macAddress?.takeIf(STALKER_MAC_ADDRESS::matches)
            ?: return ParsedStalkerUrlResult.ValidationError(
                ProviderInputError(ProviderInputIssue.STALKER_URL_MAC_INVALID)
            )
        val host = uri.host?.takeIf { it.isNotBlank() }
            ?: return ParsedStalkerUrlResult.ValidationError(ProviderInputError(ProviderInputIssue.STALKER_URL_HOST))
        val portalPath = when {
            path.endsWith("/get.php") -> uri.path.orEmpty().dropLast("/get.php".length).trimEnd('/')
            path.endsWith("/play/live.php") -> uri.path.orEmpty().dropLast("/play/live.php".length).trimEnd('/')
            else -> ""
        }
        val portalUrl = buildString {
            append(scheme)
            append("://")
            append(host)
            if (uri.port != -1) {
                append(":")
                append(uri.port)
            }
            append(portalPath)
        }
        return ParsedStalkerUrlResult.Success(portalUrl, validatedMacAddress)
    }

    private fun parseXtreamPlaylistUrl(url: String): ParsedXtreamPlaylistUrlResult {
        val uri = runCatching { URI(url) }.getOrNull() ?: return ParsedXtreamPlaylistUrlResult.NotXtreamPlaylist
        val scheme = uri.scheme?.lowercase() ?: return ParsedXtreamPlaylistUrlResult.NotXtreamPlaylist
        if (scheme != "http" && scheme != "https") return ParsedXtreamPlaylistUrlResult.NotXtreamPlaylist

        if (!XtreamPlaylistLink.isGetPhpPath(uri)) return ParsedXtreamPlaylistUrlResult.NotXtreamPlaylist

        val query = parseQueryParameters(uri.rawQuery)
        val username = query["username"]?.takeIf { it.isNotBlank() }
            ?: return ParsedXtreamPlaylistUrlResult.NotXtreamPlaylist
        val password = query["password"]?.takeIf { it.isNotBlank() }
            ?: return ParsedXtreamPlaylistUrlResult.NotXtreamPlaylist
        val type = query["type"]?.lowercase()?.takeIf { it.isNotBlank() }
            ?: return ParsedXtreamPlaylistUrlResult.NotXtreamPlaylist
        if (type != "m3u" && type != "m3u_plus") return ParsedXtreamPlaylistUrlResult.NotXtreamPlaylist

        if (username.length > MAX_XTREAM_PLAYLIST_USERNAME_LENGTH) {
            return ParsedXtreamPlaylistUrlResult.ValidationError(ProviderInputError(ProviderInputIssue.PLAYLIST_USERNAME_TOO_LONG))
        }
        if (password.length > MAX_XTREAM_PLAYLIST_PASSWORD_LENGTH) {
            return ParsedXtreamPlaylistUrlResult.ValidationError(ProviderInputError(ProviderInputIssue.PLAYLIST_PASSWORD_TOO_LONG))
        }

        if (!uri.userInfo.isNullOrBlank()) {
            return ParsedXtreamPlaylistUrlResult.ValidationError(
                ProviderInputError(ProviderInputIssue.PLAYLIST_URL_CREDENTIALS)
            )
        }

        val host = uri.host?.takeIf { it.isNotBlank() }
            ?: return ParsedXtreamPlaylistUrlResult.ValidationError(ProviderInputError(ProviderInputIssue.PLAYLIST_URL_HOST))
        val authority = buildString {
            append(host.asXtreamServerHost())
            if (uri.port != -1) {
                append(":")
                append(uri.port)
            }
        }
        return ParsedXtreamPlaylistUrlResult.Success(
            serverUrl = "$scheme://$authority${XtreamPlaylistLink.pathPrefix(uri)}",
            username = username,
            password = password,
            preferredLiveStreamFormat = when (query["output"]?.lowercase()) {
                "ts" -> LiveStreamFormatMode.MPEG_TS
                "m3u8" -> LiveStreamFormatMode.HLS
                else -> null
            }
        )
    }

    private fun parseQueryParameters(rawQuery: String?): Map<String, String> =
        XtreamPlaylistLink.parseQuery(rawQuery)

    private fun String.asXtreamServerHost(): String =
        if (contains(':') && !startsWith("[")) "[$this]" else this
}
