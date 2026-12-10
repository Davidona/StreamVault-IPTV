package com.streamvault.domain.network

import kotlinx.coroutines.flow.StateFlow

enum class PrivateDnsMode {
    AUTO_DETECTED,
    CUSTOM_DOT,
    CUSTOM_DOH,
    SYSTEM_OS,
    DISABLED
}

enum class PrivateDnsDetectionSource {
    LINK_PROPERTIES,
    SETTINGS_GLOBAL,
    LEGACY_DNS_SERVERS,
    NONE
}

data class SystemPrivateDnsSnapshot(
    val isActive: Boolean = false,
    val modeRaw: String? = null,
    val hostname: String? = null,
    val fallbackDnsServers: List<String> = emptyList(),
    val source: PrivateDnsDetectionSource = PrivateDnsDetectionSource.NONE
)

data class PrivateDnsSettings(
    val mode: PrivateDnsMode = PrivateDnsMode.AUTO_DETECTED,
    val customHostname: String = "",
    val customDohUrl: String = "",
    val strictFailClosed: Boolean = false,
    val userOverridden: Boolean = false
)

data class PrivateDnsEffectiveState(
    val activeMode: PrivateDnsMode,
    val activeEndpoint: String?,
    val isPrivateDnsRoutingActive: Boolean,
    val strictFailClosed: Boolean,
    val systemSnapshot: SystemPrivateDnsSnapshot
)

interface PrivateDnsController {
    val systemSnapshot: StateFlow<SystemPrivateDnsSnapshot>
    val settings: StateFlow<PrivateDnsSettings>
    val effectiveState: StateFlow<PrivateDnsEffectiveState>

    fun startMonitoring()
    fun stopMonitoring()
    fun refreshSystemDetection(): SystemPrivateDnsSnapshot
    suspend fun updateSettings(transform: (PrivateDnsSettings) -> PrivateDnsSettings)
}
