package com.streamvault.domain.provider

/**
 * Typed reasons a provider setup form can be rejected locally.
 *
 * [englishMessage] is diagnostic text only (logs, tests, plugin/automation callers). The UI must
 * map the [issue] to a localized string resource and never render [englishMessage].
 */
enum class ProviderInputIssue(val englishMessage: String) {
    SERVER_URL_REQUIRED("Please enter server URL"),
    M3U_URL_REQUIRED("Please enter M3U URL"),
    PORTAL_URL_REQUIRED("Please enter portal URL"),
    JELLYFIN_SERVER_URL_REQUIRED("Server URL is required"),
    URL_WHITESPACE("URLs cannot contain spaces or line breaks."),

    XTREAM_URL_SCHEME("Xtream server URLs must use HTTP or HTTPS."),
    XTREAM_URL_HOST("Xtream server URLs must include a host."),
    XTREAM_URL_CREDENTIALS("Xtream server URLs must not include embedded credentials."),
    XTREAM_URL_QUERY("Xtream server URLs must not include query parameters or fragments."),

    PORTAL_URL_SCHEME("Portal URLs must use HTTP or HTTPS."),
    PORTAL_URL_HOST("Portal URLs must include a host."),
    PORTAL_URL_CREDENTIALS("Portal URLs must not include embedded credentials."),
    PORTAL_URL_QUERY("Portal URLs must not include query parameters or fragments."),

    PLAYLIST_URL_SCHEME("Playlist sources must use HTTP, HTTPS, or point to a local file."),
    PLAYLIST_URL_HOST("Playlist sources must include a host."),
    PLAYLIST_URL_CREDENTIALS("Playlist sources must not include embedded credentials in the URL authority."),
    PLAYLIST_URL_FRAGMENT("Playlist sources must not include URL fragments."),
    PLAYLIST_USERNAME_TOO_LONG("Playlist username is too long."),
    PLAYLIST_PASSWORD_TOO_LONG("Playlist password is too long."),

    STALKER_URL_MAC_INVALID("Stalker URL must include a valid MAC address."),
    STALKER_URL_HOST("Stalker URL must include a host."),

    USERNAME_REQUIRED("Please enter username"),
    PASSWORD_REQUIRED("Please enter password"),
    JELLYFIN_PASSWORD_REQUIRED("Password is required"),
    PASSWORD_TOO_LONG("Password is too long"),
    PASSWORD_CONTROL_CHARACTERS("Password cannot contain control characters."),

    MAC_REQUIRED("Please enter MAC address"),
    MAC_INVALID("MAC address must be six hex pairs like 00:1A:79:12:34:56."),
    MAC_OR_USERNAME_REQUIRED("Please enter a MAC address or username"),

    USER_AGENT_MULTILINE("User-Agent must stay on a single line."),
    HEADERS_TOO_MANY("Too many custom headers. Limit the override to 12 entries."),
    HEADERS_FORMAT("Custom headers must use 'Header-Name: value' format. Separate multiple headers with '|'."),
    HEADERS_NAME_AND_VALUE("Custom headers must include both a header name and a value."),
    HEADERS_USER_AGENT_FIELD("Set the User-Agent in the dedicated field instead of custom headers."),
    HEADERS_NOT_OVERRIDABLE("%s cannot be overridden here."),
    HEADERS_INVALID("Invalid custom header: %s"),
    HEADERS_DUPLICATE("Duplicate custom header: %s"),

    DEVICE_PROFILE_INVALID(
        "Device profile must contain only letters, digits, dots, hyphens, and underscores (e.g. MAG250)."
    ),
    TIMEZONE_CHARACTERS("Timezone contains characters that are not allowed in this field."),
    TIMEZONE_UNKNOWN(
        "Timezone is not a recognized identifier (e.g. America/New_York, Europe/London, UTC)."
    ),
    LOCALE_INVALID("Locale must be a language tag like 'en' or 'en-US'."),
    IDENTITY_CHARACTERS("%s contains characters that are not allowed in this field."),
    IDENTITY_UNSUPPORTED("%s contains unsupported characters."),

    STALKER_OPTIONS_UNREADABLE("Stalker advanced options could not be read."),
    PROXY_HOST_REQUIRED("Proxy host is required when HTTP proxy is enabled."),
    PROXY_HOST_WHITESPACE("Proxy host must not contain spaces."),
    PROXY_PORT_RANGE("Proxy port must be between 1 and 65535."),
    PLAYER_HEADERS_PREFIX("Player headers: %s"),
    RULE_ACTION_REQUIRED("Each request rule needs an action name."),
    RULE_ACTION_INVALID("Request rule action '%s' contains invalid characters."),
    RULE_ACTION_DUPLICATE("Request rule action '%s' is duplicated."),
    RULE_PARAM_BLANK("Request rule '%s' contains a blank parameter name."),
    RULE_PARAM_INVALID("Request rule parameter '%s' contains invalid characters."),
    RULE_PARAM_DUPLICATE("Request rule '%s' contains duplicate parameter '%s'."),

    // Rejections raised while saving, not while parsing the form.
    XTREAM_ACCOUNT_EXPIRED("The account has expired."),
    XTREAM_ACCOUNT_DISABLED("The account is disabled or banned."),
    JELLYFIN_USERNAME_REQUIRED("Please enter Jellyfin username"),
    JELLYFIN_PASSWORD_ENTRY_REQUIRED("Please enter Jellyfin password"),
    JELLYFIN_ACCOUNT_CHANGED("The server or user name changed. Enter the password again."),
    DUPLICATE_XTREAM_PROVIDER("A provider with this server URL and username already exists."),
    DUPLICATE_M3U_PROVIDER("A playlist provider with this URL already exists."),
    DUPLICATE_JELLYFIN_PROVIDER("A Jellyfin provider with this server URL and username already exists."),
    DUPLICATE_STALKER_PROVIDER("A Stalker provider with this portal URL and identity already exists."),
    MINISTRA_API_V3_UNSUPPORTED(
        "This portal requires the licensed Ministra API-v3 flow. API-v3 activation is isolated from classic MAG and needs provider-issued OAuth/license configuration."
    ),
    NO_CONTENT_SECTION_ENABLED("Turn on at least one of Live TV, Movies or Series."),
    STALKER_PROFILE_NEEDS_IDENTITY(
        "%s is experimental and has no verified hardware UID algorithm. Enter captured serial/device identity fields or use Automatic."
    ),
}

/** Which Stalker identity field an [ProviderInputIssue.IDENTITY_CHARACTERS] style issue refers to. */
enum class ProviderInputField(val englishLabel: String) {
    SERIAL_NUMBER("Serial number"),
    DEVICE_ID("Device ID"),
    DEVICE_ID2("Device ID2"),
    SIGNATURE("Signature"),
}

/**
 * A validation failure: an [issue] plus the values to splice into its message.
 *
 * [args] are user-entered values (header name, rule action) and are inserted verbatim.
 * [identityField] names the identity field for the IDENTITY_* issues. [nested] carries the wrapped error
 * for [ProviderInputIssue.PLAYER_HEADERS_PREFIX].
 */
data class ProviderInputError(
    val issue: ProviderInputIssue,
    val args: List<String> = emptyList(),
    val identityField: ProviderInputField? = null,
    val nested: ProviderInputError? = null,
) {
    /** English diagnostic text. Never shown in the UI. */
    val englishMessage: String
        get() = when (issue) {
            ProviderInputIssue.PLAYER_HEADERS_PREFIX ->
                issue.englishMessage.format(nested?.englishMessage.orEmpty())
            ProviderInputIssue.IDENTITY_CHARACTERS,
            ProviderInputIssue.IDENTITY_UNSUPPORTED ->
                issue.englishMessage.format(identityField?.englishLabel.orEmpty())
            else -> if (args.isEmpty()) issue.englishMessage else issue.englishMessage.format(*args.toTypedArray())
        }

    fun toException(): ProviderInputException = ProviderInputException(this)
}

/** Carries a [ProviderInputError] through `Result.Error.exception` so presentation can localize it. */
class ProviderInputException(val error: ProviderInputError) : IllegalArgumentException(error.englishMessage)

fun Throwable?.findProviderInputError(): ProviderInputError? =
    generateSequence(this) { it.cause }
        .filterIsInstance<ProviderInputException>()
        .firstOrNull()
        ?.error
