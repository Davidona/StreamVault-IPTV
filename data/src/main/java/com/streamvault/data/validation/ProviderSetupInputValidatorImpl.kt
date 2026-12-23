package com.streamvault.data.validation

import com.streamvault.domain.util.ProviderInputSanitizer
import com.streamvault.domain.util.XtreamPlaylistLink
import com.streamvault.data.util.UrlSecurityPolicy
import com.streamvault.domain.manager.ProviderSetupInputValidator
import com.streamvault.domain.manager.ValidatedJellyfinProviderInput
import com.streamvault.domain.manager.ValidatedJellyfinQuickConnectProviderInput
import com.streamvault.domain.manager.ValidatedM3uProviderInput
import com.streamvault.domain.manager.ValidatedStalkerProviderInput
import com.streamvault.domain.manager.ValidatedXtreamProviderInput
import com.streamvault.data.remote.stalker.StalkerAdvancedOptionsCodec
import com.streamvault.domain.model.Result
import com.streamvault.domain.model.StalkerAuthMode
import com.streamvault.domain.provider.ProviderInputError
import com.streamvault.domain.provider.ProviderInputField
import com.streamvault.domain.provider.ProviderInputIssue
import java.time.ZoneId
import javax.inject.Inject
import javax.inject.Singleton
import okhttp3.Headers

@Singleton
class ProviderSetupInputValidatorImpl @Inject constructor() : ProviderSetupInputValidator {

    override fun validateXtream(
        serverUrl: String,
        username: String,
        password: String,
        allowBlankPassword: Boolean,
        name: String,
        httpUserAgent: String,
        httpHeaders: String
    ): Result<ValidatedXtreamProviderInput> {
        // Accept scheme-less hosts and pasted get.php playlist links, like the M3U tab and phone pairing do.
        val typedUrl = ProviderInputSanitizer.normalizeUrl(serverUrl)
        val xtreamInput = splitXtreamPlaylistLink(typedUrl)
        val normalizedServerUrl = xtreamInput.serverUrl
        val normalizedUsername = ProviderInputSanitizer.normalizeUsername(xtreamInput.username ?: username)
        val normalizedPassword = ProviderInputSanitizer.normalizePassword(xtreamInput.password ?: password)
        val passwordForValidation = xtreamInput.password ?: password
        val normalizedName = ProviderInputSanitizer.normalizeProviderName(name)
        val normalizedHttpUserAgent = ProviderInputSanitizer.normalizeHttpUserAgent(httpUserAgent)
        val normalizedHttpHeaders = ProviderInputSanitizer.normalizeHttpHeaders(httpHeaders)

        if (normalizedServerUrl.isBlank()) {
            return invalid(ProviderInputIssue.SERVER_URL_REQUIRED)
        }
        ProviderInputSanitizer.validateUrlIssue(normalizedServerUrl)?.let { issue ->
            return invalid(issue)
        }
        UrlSecurityPolicy.xtreamServerUrlIssue(normalizedServerUrl)?.let { issue ->
            return invalid(issue)
        }
        if (normalizedUsername.isBlank()) {
            return invalid(ProviderInputIssue.USERNAME_REQUIRED)
        }
        ProviderInputSanitizer.validatePasswordIssue(passwordForValidation, allowBlankPassword)?.let { issue ->
            return invalid(issue)
        }
        validateHttpOverrides(normalizedHttpUserAgent, normalizedHttpHeaders)?.let { error ->
            return invalid(error)
        }

        return Result.success(
            ValidatedXtreamProviderInput(
                serverUrl = normalizedServerUrl,
                username = normalizedUsername,
                password = normalizedPassword,
                name = normalizedName,
                httpUserAgent = normalizedHttpUserAgent,
                httpHeaders = normalizedHttpHeaders,
                serverUrlSchemeAdded = !SCHEME_PREFIX_REGEX.containsMatchIn(typedUrl)
            )
        )
    }

    override fun validateM3u(
        url: String,
        name: String,
        httpUserAgent: String,
        httpHeaders: String
    ): Result<ValidatedM3uProviderInput> {
        val normalizedUrl = withSchemeForProviderLink(ProviderInputSanitizer.normalizeUrl(url))
        val normalizedName = ProviderInputSanitizer.normalizeProviderName(name)
        val normalizedHttpUserAgent = ProviderInputSanitizer.normalizeHttpUserAgent(httpUserAgent)
        val normalizedHttpHeaders = ProviderInputSanitizer.normalizeHttpHeaders(httpHeaders)

        if (normalizedUrl.isBlank()) {
            return invalid(ProviderInputIssue.M3U_URL_REQUIRED)
        }
        ProviderInputSanitizer.validateUrlIssue(normalizedUrl)?.let { issue ->
            return invalid(issue)
        }
        UrlSecurityPolicy.playlistSourceUrlIssue(normalizedUrl)?.let { issue ->
            return invalid(issue)
        }
        validateHttpOverrides(normalizedHttpUserAgent, normalizedHttpHeaders)?.let { error ->
            return invalid(error)
        }

        return Result.success(
            ValidatedM3uProviderInput(
                url = normalizedUrl,
                name = normalizedName,
                httpUserAgent = normalizedHttpUserAgent,
                httpHeaders = normalizedHttpHeaders
            )
        )
    }

    override fun validateStalker(
        portalUrl: String,
        macAddress: String,
        name: String,
        authMode: StalkerAuthMode,
        username: String,
        password: String,
        allowBlankPassword: Boolean,
        httpUserAgent: String,
        httpHeaders: String,
        deviceProfile: String,
        timezone: String,
        locale: String,
        serialNumber: String,
        deviceId: String,
        deviceId2: String,
        signature: String,
        stalkerAdvancedOptionsJson: String
    ): Result<ValidatedStalkerProviderInput> {
        val normalizedPortalUrl = ProviderInputSanitizer.normalizeUrl(portalUrl)
        val normalizedMacAddress = ProviderInputSanitizer.normalizeMacAddress(macAddress)
        val normalizedName = ProviderInputSanitizer.normalizeProviderName(name)
        val normalizedUsername = ProviderInputSanitizer.normalizeUsername(username)
        val normalizedPassword = ProviderInputSanitizer.normalizePassword(password)
        val normalizedHttpUserAgent = ProviderInputSanitizer.normalizeHttpUserAgent(httpUserAgent)
        val normalizedHttpHeaders = ProviderInputSanitizer.normalizeHttpHeaders(httpHeaders)
        val normalizedDeviceProfile = ProviderInputSanitizer.normalizeDeviceProfile(deviceProfile)
        val normalizedTimezone = ProviderInputSanitizer.normalizeTimezone(timezone)
        val normalizedLocale = ProviderInputSanitizer.normalizeLocale(locale)
        val normalizedSerialNumber = ProviderInputSanitizer.normalizeStalkerSerial(serialNumber)
        val normalizedDeviceId = ProviderInputSanitizer.normalizeStalkerDeviceId(deviceId)
        val normalizedDeviceId2 = ProviderInputSanitizer.normalizeStalkerDeviceId(deviceId2)
        val normalizedSignature = ProviderInputSanitizer.normalizeStalkerSignature(signature)

        if (normalizedPortalUrl.isBlank()) {
            return invalid(ProviderInputIssue.PORTAL_URL_REQUIRED)
        }
        ProviderInputSanitizer.validateUrlIssue(normalizedPortalUrl)?.let { issue ->
            return invalid(issue)
        }
        UrlSecurityPolicy.stalkerPortalUrlIssue(normalizedPortalUrl)?.let { issue ->
            return invalid(issue)
        }

        when (authMode) {
            StalkerAuthMode.MAC_ONLY -> {
                ProviderInputSanitizer.validateMacAddressIssue(normalizedMacAddress)?.let { issue ->
                    return invalid(issue)
                }
            }

            StalkerAuthMode.MAC_PLUS_CREDENTIALS -> {
                ProviderInputSanitizer.validateMacAddressIssue(normalizedMacAddress)?.let { issue ->
                    return invalid(issue)
                }
                if (normalizedUsername.isBlank()) {
                    return invalid(ProviderInputIssue.USERNAME_REQUIRED)
                }
                ProviderInputSanitizer.validatePasswordIssue(normalizedPassword, allowBlankPassword)?.let { issue ->
                    return invalid(issue)
                }
            }

            StalkerAuthMode.CREDENTIALS_ONLY -> {
                if (normalizedUsername.isBlank()) {
                    return invalid(ProviderInputIssue.USERNAME_REQUIRED)
                }
                ProviderInputSanitizer.validatePasswordIssue(normalizedPassword, allowBlankPassword)?.let { issue ->
                    return invalid(issue)
                }
                if (normalizedMacAddress.isNotBlank()) {
                    ProviderInputSanitizer.validateMacAddressIssue(normalizedMacAddress)?.let { issue ->
                        return invalid(issue)
                    }
                }
            }

            StalkerAuthMode.AUTO -> {
                val hasMac = normalizedMacAddress.isNotBlank()
                val hasUsername = normalizedUsername.isNotBlank()
                if (!hasMac && !hasUsername) {
                    return invalid(ProviderInputIssue.MAC_OR_USERNAME_REQUIRED)
                }
                if (hasMac) {
                    ProviderInputSanitizer.validateMacAddressIssue(normalizedMacAddress)?.let { issue ->
                        return invalid(issue)
                    }
                }
                if (hasUsername || password.isNotBlank()) {
                    if (!hasUsername) {
                        return invalid(ProviderInputIssue.USERNAME_REQUIRED)
                    }
                    ProviderInputSanitizer.validatePasswordIssue(normalizedPassword, allowBlankPassword)?.let { issue ->
                        return invalid(issue)
                    }
                }
            }
        }

        validateHttpOverrides(
            normalizedHttpUserAgent,
            normalizedHttpHeaders,
            allowBlankHeaderValues = true,
            allowRestrictedHeaderOverrides = true
        )?.let { error ->
            return invalid(error)
        }

        // deviceProfile becomes the X-User-Agent model and part of the device signature. Blank
        // is fine (defaults to MAG250 internally); a non-blank value must be a safe ASCII token.
        if (normalizedDeviceProfile.isNotBlank() && !DEVICE_PROFILE_SAFE_REGEX.matches(normalizedDeviceProfile)) {
            return invalid(ProviderInputIssue.DEVICE_PROFILE_INVALID)
        }

        // timezone is embedded literally in the Cookie header:
        //   Cookie: mac=...; stb_lang=...; timezone=<value>
        // A semicolon in the value would inject additional cookie pairs. An unknown zone ID
        // would silently cause MAG portals to reject authentication or use the wrong time.
        if (normalizedTimezone.isNotBlank()) {
            if (!COOKIE_VALUE_SAFE_REGEX.matches(normalizedTimezone)) {
                return invalid(ProviderInputIssue.TIMEZONE_CHARACTERS)
            }
            runCatching { ZoneId.of(normalizedTimezone) }.onFailure {
                return invalid(ProviderInputIssue.TIMEZONE_UNKNOWN)
            }
        }

        // locale is embedded in the Cookie header as stb_lang. Apply the same cookie-safety
        // check and require a conservative BCP-47 language-tag shape.
        if (normalizedLocale.isNotBlank()) {
            if (!LOCALE_SAFE_REGEX.matches(normalizedLocale)) {
                return invalid(ProviderInputIssue.LOCALE_INVALID)
            }
        }

        validateOptionalIdentityToken(normalizedSerialNumber, ProviderInputField.SERIAL_NUMBER, allowHexOnly = false)?.let { error ->
            return invalid(error)
        }
        validateOptionalIdentityToken(normalizedDeviceId, ProviderInputField.DEVICE_ID)?.let { error ->
            return invalid(error)
        }
        validateOptionalIdentityToken(normalizedDeviceId2, ProviderInputField.DEVICE_ID2)?.let { error ->
            return invalid(error)
        }
        validateOptionalIdentityToken(normalizedSignature, ProviderInputField.SIGNATURE)?.let { error ->
            return invalid(error)
        }
        validateStalkerAdvancedOptions(stalkerAdvancedOptionsJson)?.let { error ->
            return invalid(error)
        }

        return Result.success(
            ValidatedStalkerProviderInput(
                portalUrl = normalizedPortalUrl,
                macAddress = normalizedMacAddress,
                name = normalizedName,
                authMode = authMode,
                username = normalizedUsername,
                password = normalizedPassword,
                httpUserAgent = normalizedHttpUserAgent,
                httpHeaders = normalizedHttpHeaders,
                deviceProfile = normalizedDeviceProfile,
                timezone = normalizedTimezone,
                locale = normalizedLocale,
                serialNumber = normalizedSerialNumber,
                deviceId = normalizedDeviceId,
                deviceId2 = normalizedDeviceId2,
                signature = normalizedSignature,
                stalkerAdvancedOptionsJson = stalkerAdvancedOptionsJson.trim()
            )
        )
    }

    override fun validateJellyfin(
        serverUrl: String,
        username: String,
        password: String,
        name: String,
        allowBlankPassword: Boolean
    ): Result<ValidatedJellyfinProviderInput> {
        val url = when (val urlResult = normalizeJellyfinServerUrl(serverUrl)) {
            is Result.Error -> return urlResult
            is Result.Success -> urlResult.data
            is Result.Loading -> return invalid(ProviderInputIssue.JELLYFIN_SERVER_URL_REQUIRED)
        }
        val trimmedName = jellyfinProviderName(name, url)
        val trimmedUser = ProviderInputSanitizer.normalizeUsername(username)
        if (trimmedUser.isBlank()) return invalid(ProviderInputIssue.JELLYFIN_USERNAME_REQUIRED)
        if (!allowBlankPassword && password.isBlank()) return invalid(ProviderInputIssue.JELLYFIN_PASSWORD_REQUIRED)
        return Result.success(ValidatedJellyfinProviderInput(serverUrl = url, username = trimmedUser, password = password.trim(), name = trimmedName))
    }

    override fun validateJellyfinQuickConnect(serverUrl: String, name: String): Result<ValidatedJellyfinQuickConnectProviderInput> {
        val url = when (val urlResult = normalizeJellyfinServerUrl(serverUrl)) {
            is Result.Error -> return urlResult
            is Result.Success -> urlResult.data
            is Result.Loading -> return invalid(ProviderInputIssue.JELLYFIN_SERVER_URL_REQUIRED)
        }
        return Result.success(ValidatedJellyfinQuickConnectProviderInput(serverUrl = url, name = jellyfinProviderName(name, url)))
    }

    /**
     * Sanitises a Jellyfin server URL the same way the other provider types do (lowercase scheme,
     * whitespace check) and drops trailing slashes. A scheme-less address such as `192.168.1.10:8096`
     * is kept scheme-less: the setup repository probes HTTPS and falls back to `http://`
     * (ProviderUrlProtocolResolver), so a plain-HTTP LAN server is not forced onto TLS.
     */
    private fun normalizeJellyfinServerUrl(serverUrl: String): Result<String> {
        val normalized = withoutJellyfinWebPath(ProviderInputSanitizer.normalizeUrl(serverUrl))
        if (normalized.isBlank()) return invalid(ProviderInputIssue.JELLYFIN_SERVER_URL_REQUIRED)
        ProviderInputSanitizer.validateUrlIssue(normalized)?.let { return invalid(it) }
        return Result.success(normalized)
    }

    // An address copied from the browser ends in the web client's page, such as /web/index.html#!/home.
    private fun withoutJellyfinWebPath(url: String): String {
        val address = url.substringBefore('#').substringBefore('?').trimEnd('/')
        val page = JELLYFIN_WEB_PATH_REGEX.find(address) ?: return address
        val hostStart = address.indexOf("//").let { if (it < 0) 0 else it + 2 }
        // "http://web" is a host called web, not a path.
        return if (page.range.first > hostStart) address.substring(0, page.range.first) else address
    }

    private fun jellyfinProviderName(name: String, url: String): String =
        ProviderInputSanitizer.normalizeProviderName(name)
            .ifBlank { url.substringAfter("//").substringBefore("/").ifBlank { "Jellyfin" } }

    /**
     * A scheme-less Xtream `get.php` or Stalker `play/live.php` link pasted into the M3U field must
     * get `http://` here, like the Xtream field does, so the later Xtream/Stalker detection (which
     * needs a scheme) still recognises it. Other scheme-less input (plain playlists, local paths)
     * is left untouched so the repository can still probe HTTPS.
     */
    private fun withSchemeForProviderLink(normalizedUrl: String): String {
        if (normalizedUrl.isBlank() || SCHEME_PREFIX_REGEX.containsMatchIn(normalizedUrl)) return normalizedUrl
        if (normalizedUrl.startsWith("/") || normalizedUrl.startsWith("\\") ||
            LOCAL_SCHEME_REGEX.containsMatchIn(normalizedUrl) || WINDOWS_PATH_REGEX.containsMatchIn(normalizedUrl)
        ) {
            return normalizedUrl
        }
        val candidate = "http://$normalizedUrl"
        val uri = runCatching { java.net.URI(candidate) }.getOrNull() ?: return normalizedUrl
        if (uri.host.isNullOrBlank()) return normalizedUrl
        val path = uri.path.orEmpty().lowercase()
        val isProviderLink = XtreamPlaylistLink.isGetPhpPath(uri) || path.endsWith("/play/live.php")
        return if (isProviderLink) candidate else normalizedUrl
    }

    private data class XtreamServerInput(
        val serverUrl: String,
        val username: String? = null,
        val password: String? = null
    )

    /**
     * Adds `http://` when the scheme is missing and splits a pasted
     * `.../get.php?username=u&password=p` link into server URL, username and password.
     */
    private fun splitXtreamPlaylistLink(normalizedUrl: String): XtreamServerInput {
        if (normalizedUrl.isBlank()) return XtreamServerInput(normalizedUrl)
        val withScheme = if (SCHEME_PREFIX_REGEX.containsMatchIn(normalizedUrl)) {
            normalizedUrl
        } else {
            "http://$normalizedUrl"
        }
        val uri = runCatching { java.net.URI(withScheme) }.getOrNull() ?: return XtreamServerInput(withScheme)
        val scheme = uri.scheme?.lowercase()
        if (scheme != "http" && scheme != "https") return XtreamServerInput(withScheme)
        val playerApi = isPlayerApiPhpPath(uri)
        if (!playerApi && !XtreamPlaylistLink.isGetPhpPath(uri)) return XtreamServerInput(withScheme)
        val query = XtreamPlaylistLink.parseQuery(uri.rawQuery)
        val linkUser = query["username"]?.takeIf { it.isNotBlank() }
        val linkPassword = query["password"]?.takeIf { it.isNotBlank() }
        if (linkUser == null || linkPassword == null || !uri.userInfo.isNullOrBlank()) {
            return XtreamServerInput(withScheme)
        }
        val authority = uri.rawAuthority?.takeIf { it.isNotBlank() } ?: return XtreamServerInput(withScheme)
        val prefix = if (playerApi) {
            uri.rawPath.orEmpty().dropLast(PLAYER_API_SUFFIX.length).trimEnd('/')
        } else {
            XtreamPlaylistLink.pathPrefix(uri)
        }
        return XtreamServerInput("$scheme://$authority$prefix", linkUser, linkPassword)
    }

    private fun isPlayerApiPhpPath(uri: java.net.URI): Boolean =
        uri.rawPath.orEmpty().lowercase().endsWith(PLAYER_API_SUFFIX)

    private companion object {
        private const val PLAYER_API_SUFFIX = "/player_api.php"
        private val SCHEME_PREFIX_REGEX = Regex("^[A-Za-z][A-Za-z0-9+.-]*://")
        private val LOCAL_SCHEME_REGEX = Regex("^(content|file):", RegexOption.IGNORE_CASE)
        private val WINDOWS_PATH_REGEX = Regex("^[A-Za-z]:[\\\\/]")
        private val JELLYFIN_WEB_PATH_REGEX = Regex("/web(/index\\.html)?$", RegexOption.IGNORE_CASE)
        private val HEADER_SEPARATOR_REGEX = Regex("\\s*\\|\\s*|[\\r\\n]+")
        private val DISALLOWED_GENERIC_HEADER_NAMES = setOf(
            "authorization",
            "cookie",
            "proxy-authorization",
            "set-cookie",
            "user-agent"
        )

        // Safe ASCII token for device profiles (MAG250, MAG254, etc.). Excludes cookie
        // delimiters (;, ,, =, ") and HTTP header-breaking characters.
        private val DEVICE_PROFILE_SAFE_REGEX = Regex("^[A-Za-z0-9._-]+$")

        // Validates that a value can be safely embedded in a cookie without breaking the
        // Cookie: header. Semicolons, commas, double-quotes, and backslashes are all cookie
        // delimiters or quoting characters defined in RFC 6265 §4.1.1. Control characters
        // are already stripped by ProviderInputSanitizer before this point.
        private val COOKIE_VALUE_SAFE_REGEX = Regex("^[^;,\"\\\\]+$")

        // BCP-47 language tag: primary subtag (2–8 letters) optionally followed by
        // hyphen-separated extension subtags (1–8 alphanumeric characters each).
        private val LOCALE_SAFE_REGEX = Regex("^[a-zA-Z]{1,8}(-[a-zA-Z0-9]{1,8})*$")
        private val IDENTITY_TOKEN_SAFE_REGEX = Regex("^[A-Za-z0-9._-]+$")
        private val HEX_TOKEN_SAFE_REGEX = Regex("^[A-F0-9]+$")
        private val ACTION_NAME_SAFE_REGEX = Regex("^[A-Za-z0-9_:-]+$")
        private val PARAM_NAME_SAFE_REGEX = Regex("^[A-Za-z0-9_.:-]+$")
    }

    private fun invalid(issue: ProviderInputIssue): Result.Error = invalid(ProviderInputError(issue))

    private fun invalid(error: ProviderInputError): Result.Error =
        Result.Error(error.englishMessage, error.toException())

    private fun validateStalkerAdvancedOptions(raw: String): ProviderInputError? {
        if (raw.isBlank()) return null
        val options = runCatching { StalkerAdvancedOptionsCodec.decodeStrict(raw) }
            .getOrElse { return ProviderInputError(ProviderInputIssue.STALKER_OPTIONS_UNREADABLE) }
        if (options.proxyEnabled) {
            if (options.proxyHost.isBlank()) {
                return ProviderInputError(ProviderInputIssue.PROXY_HOST_REQUIRED)
            }
            if (options.proxyHost.any { it.isWhitespace() }) {
                return ProviderInputError(ProviderInputIssue.PROXY_HOST_WHITESPACE)
            }
            val port = options.proxyPort
            if (port == null || port !in 1..65535) {
                return ProviderInputError(ProviderInputIssue.PROXY_PORT_RANGE)
            }
        }
        validateHttpOverrides(
            httpUserAgent = options.playerUserAgent.trim(),
            httpHeaders = options.playerHeaders.trim(),
            allowBlankHeaderValues = true,
            allowRestrictedHeaderOverrides = true
        )?.let { error ->
            return ProviderInputError(ProviderInputIssue.PLAYER_HEADERS_PREFIX, nested = error)
        }
        val actions = mutableSetOf<String>()
        options.requestRules.forEach { rule ->
            val action = rule.action.trim()
            if (action.isBlank()) {
                return ProviderInputError(ProviderInputIssue.RULE_ACTION_REQUIRED)
            }
            if (!ACTION_NAME_SAFE_REGEX.matches(action)) {
                return ProviderInputError(ProviderInputIssue.RULE_ACTION_INVALID, listOf(action))
            }
            if (!actions.add(action)) {
                return ProviderInputError(ProviderInputIssue.RULE_ACTION_DUPLICATE, listOf(action))
            }
            val params = mutableSetOf<String>()
            rule.paramOverrides.forEach { override ->
                val name = override.name.trim()
                if (name.isBlank()) {
                    return ProviderInputError(ProviderInputIssue.RULE_PARAM_BLANK, listOf(action))
                }
                if (!PARAM_NAME_SAFE_REGEX.matches(name)) {
                    return ProviderInputError(ProviderInputIssue.RULE_PARAM_INVALID, listOf(name))
                }
                if (!params.add(name)) {
                    return ProviderInputError(ProviderInputIssue.RULE_PARAM_DUPLICATE, listOf(action, name))
                }
            }
        }
        return null
    }

    private fun validateOptionalIdentityToken(
        value: String,
        field: ProviderInputField,
        allowHexOnly: Boolean = true
    ): ProviderInputError? {
        if (value.isBlank()) return null
        if (!COOKIE_VALUE_SAFE_REGEX.matches(value)) {
            return ProviderInputError(ProviderInputIssue.IDENTITY_CHARACTERS, identityField = field)
        }
        val validShape = if (allowHexOnly) HEX_TOKEN_SAFE_REGEX.matches(value) else IDENTITY_TOKEN_SAFE_REGEX.matches(value)
        return if (validShape) null else ProviderInputError(ProviderInputIssue.IDENTITY_UNSUPPORTED, identityField = field)
    }

    private fun validateHttpOverrides(
        httpUserAgent: String,
        httpHeaders: String,
        allowBlankHeaderValues: Boolean = false,
        allowRestrictedHeaderOverrides: Boolean = false
    ): ProviderInputError? {
        if (httpUserAgent.any { it == '\r' || it == '\n' }) {
            return ProviderInputError(ProviderInputIssue.USER_AGENT_MULTILINE)
        }
        if (httpHeaders.isBlank()) {
            return null
        }
        val entries = httpHeaders
            .split(HEADER_SEPARATOR_REGEX)
            .map { it.trim() }
            .filter { it.isNotEmpty() }
        if (entries.size > 12) {
            return ProviderInputError(ProviderInputIssue.HEADERS_TOO_MANY)
        }
        val seenNames = linkedSetOf<String>()
        entries.forEach { entry ->
            val separatorIndex = entry.indexOf(':')
            if (separatorIndex <= 0 || (!allowBlankHeaderValues && separatorIndex == entry.lastIndex)) {
                return ProviderInputError(ProviderInputIssue.HEADERS_FORMAT)
            }
            val name = entry.substring(0, separatorIndex).trim()
            val value = entry.substring(separatorIndex + 1).trim()
            if (name.isEmpty() || (!allowBlankHeaderValues && value.isEmpty())) {
                return ProviderInputError(ProviderInputIssue.HEADERS_NAME_AND_VALUE)
            }
            if (!allowRestrictedHeaderOverrides && name.lowercase() in DISALLOWED_GENERIC_HEADER_NAMES) {
                return if (name.equals("User-Agent", ignoreCase = true)) {
                    ProviderInputError(ProviderInputIssue.HEADERS_USER_AGENT_FIELD)
                } else {
                    ProviderInputError(ProviderInputIssue.HEADERS_NOT_OVERRIDABLE, listOf(name))
                }
            }
            try {
                Headers.Builder().add(name, value.ifEmpty { "x" })
            } catch (_: IllegalArgumentException) {
                return ProviderInputError(ProviderInputIssue.HEADERS_INVALID, listOf(name))
            }
            if (!seenNames.add(name.lowercase())) {
                return ProviderInputError(ProviderInputIssue.HEADERS_DUPLICATE, listOf(name))
            }
        }
        return null
    }
}
