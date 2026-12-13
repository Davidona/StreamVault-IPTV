package com.streamvault.domain.network

import kotlinx.coroutines.flow.StateFlow

/**
 * How StreamVault resolves host names.
 *
 * [SYSTEM_OS] is the default and hands every lookup to Android unchanged, so the device's own
 * Private DNS setting (enforced by the OS for all apps) keeps applying. The custom modes are an
 * explicit opt-in for devices that hide that setting, and apply to StreamVault only.
 */
enum class PrivateDnsMode {
    SYSTEM_OS,
    CUSTOM_DOH,
    CUSTOM_DOT;

    companion object {
        /** Unknown or retired stored values fall back to the system resolver. */
        fun fromStorage(raw: String?): PrivateDnsMode = entries.firstOrNull { it.name == raw } ?: SYSTEM_OS
    }
}

enum class PrivateDnsDetectionSource {
    LINK_PROPERTIES,
    SETTINGS_GLOBAL,
    LEGACY_DNS_SERVERS,
    NONE
}

/** What Android reports about its own Private DNS. Informational: routing never depends on it. */
data class SystemPrivateDnsSnapshot(
    val isActive: Boolean = false,
    val modeRaw: String? = null,
    val hostname: String? = null,
    val fallbackDnsServers: List<String> = emptyList(),
    val source: PrivateDnsDetectionSource = PrivateDnsDetectionSource.NONE
)

data class PrivateDnsSettings(
    val mode: PrivateDnsMode = PrivateDnsMode.SYSTEM_OS,
    val customHostname: String = "",
    val customDohUrl: String = "",
    /** When true, a failing custom resolver blocks the lookup instead of falling back to Android's DNS. */
    val strictFailClosed: Boolean = false
)

data class PrivateDnsEffectiveState(
    val activeMode: PrivateDnsMode,
    val activeEndpoint: String?,
    val isPrivateDnsRoutingActive: Boolean,
    val strictFailClosed: Boolean,
    val systemSnapshot: SystemPrivateDnsSnapshot
)

enum class PrivateDnsTestOutcome {
    /** The server answered with at least one address. */
    WORKING,
    /** The server could not be reached, refused the query, or sent an unusable answer. */
    UNREACHABLE,
    /** The endpoint is not a valid https:// URL or DNS host name. */
    INVALID_ENDPOINT
}

data class PrivateDnsTestResult(val outcome: PrivateDnsTestOutcome, val elapsedMs: Long = 0L)

/** Well-known encrypted DNS services offered as one-tap choices. */
enum class PrivateDnsPreset(val dohUrl: String, val dotHostname: String) {
    CLOUDFLARE("https://cloudflare-dns.com/dns-query", "one.one.one.one"),
    GOOGLE("https://dns.google/dns-query", "dns.google"),
    QUAD9("https://dns.quad9.net/dns-query", "dns.quad9.net"),
    ADGUARD("https://dns.adguard-dns.com/dns-query", "dns.adguard-dns.com");

    companion object {
        fun matchingDohUrl(url: String): PrivateDnsPreset? =
            entries.firstOrNull { it.dohUrl.equals(url.trim(), ignoreCase = true) }
    }
}

/** Endpoint validation shared by the resolver and the settings screen. */
object PrivateDnsEndpoints {
    private val HOST_LABEL = Regex("^(?!-)[A-Za-z0-9-]{1,63}(?<!-)$")

    /** DoH must be https: a plain-http resolver would send every lookup in clear text. */
    fun isValidDohUrl(raw: String): Boolean {
        val url = raw.trim()
        if (!url.startsWith("https://", ignoreCase = true)) return false
        val host = url.substring("https://".length).substringBefore('/').substringBefore('?')
            .substringBefore('#').substringAfterLast('@').let { authority ->
                if (authority.startsWith("[")) authority.substringBefore(']') + "]" else authority.substringBefore(':')
            }
        return host.isNotEmpty() && (isIpv6Literal(host) || isIpv4Literal(host) || isValidHostname(host))
    }

    private fun isIpv4Literal(host: String): Boolean {
        val parts = host.split('.')
        return parts.size == 4 && parts.all { part -> part.length in 1..3 && part.all(Char::isDigit) && part.toInt() <= 255 }
    }

    private fun isIpv6Literal(host: String): Boolean =
        host.length > 2 && host.startsWith("[") && host.endsWith("]") &&
            host.substring(1, host.length - 1).all { it.isLetterOrDigit() || it == ':' || it == '.' }

    /** A DoT server name as Android's Private DNS setting accepts it: a DNS host name, not an IP or URL. */
    fun isValidHostname(raw: String): Boolean {
        val host = raw.trim().trimEnd('.')
        if (host.isEmpty() || host.length > 253 || '.' !in host) return false
        val labels = host.split('.')
        if (labels.last().all(Char::isDigit)) return false
        return labels.all { HOST_LABEL.matches(it) }
    }
}

interface PrivateDnsController {
    val systemSnapshot: StateFlow<SystemPrivateDnsSnapshot>
    val settings: StateFlow<PrivateDnsSettings>
    val effectiveState: StateFlow<PrivateDnsEffectiveState>

    /** Watches Android's Private DNS for display while a screen shows it. Routing never needs this. */
    fun startMonitoring()
    fun stopMonitoring()
    fun refreshSystemDetection(): SystemPrivateDnsSnapshot
    suspend fun updateSettings(transform: (PrivateDnsSettings) -> PrivateDnsSettings)

    /** Resolves a well-known name through [settings] without saving them. */
    suspend fun test(settings: PrivateDnsSettings): PrivateDnsTestResult
}
