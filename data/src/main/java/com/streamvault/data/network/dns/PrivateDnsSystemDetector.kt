package com.streamvault.data.network.dns

import android.content.Context
import android.database.ContentObserver
import android.net.ConnectivityManager
import android.net.Network
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import com.streamvault.domain.network.PrivateDnsDetectionSource
import com.streamvault.domain.network.SystemPrivateDnsSnapshot
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Multi-layer Android Private DNS detector supporting Android TV, Google TV, FireTV/FireOS,
 * Tablets, and Phones across API 25-36.
 */
@Singleton
class PrivateDnsSystemDetector @Inject constructor(
    @ApplicationContext private val context: Context
) {
    fun detect(): SystemPrivateDnsSnapshot {
        val linkSnapshot = readFromLinkProperties()
        val globalMode = readGlobalSetting("private_dns_mode")?.trim()?.lowercase()
        val globalSpecifier = readGlobalSetting("private_dns_specifier")?.trim()?.takeIf { it.isNotEmpty() }

        val activeFromLink = linkSnapshot?.isPrivateDnsActive == true
        val linkHostname = linkSnapshot?.privateDnsHostname?.trim()?.takeIf { it.isNotEmpty() }
        val legacyServers = linkSnapshot?.dnsServers.orEmpty()

        val globalExplicitHostname = when (globalMode) {
            "hostname" -> globalSpecifier
            "opportunistic", "off" -> null
            else -> globalSpecifier
        }

        val effectiveHostname = linkHostname ?: globalExplicitHostname
        val isActive = when {
            activeFromLink -> true
            globalMode == "hostname" && !effectiveHostname.isNullOrEmpty() -> true
            globalMode == "opportunistic" -> !linkHostname.isNullOrEmpty()
            else -> false
        }

        val source = when {
            activeFromLink || !linkHostname.isNullOrEmpty() -> PrivateDnsDetectionSource.LINK_PROPERTIES
            globalMode != null || globalSpecifier != null -> PrivateDnsDetectionSource.SETTINGS_GLOBAL
            legacyServers.isNotEmpty() -> PrivateDnsDetectionSource.LEGACY_DNS_SERVERS
            else -> PrivateDnsDetectionSource.NONE
        }

        return SystemPrivateDnsSnapshot(
            isActive = isActive,
            modeRaw = globalMode ?: if (activeFromLink) "active" else null,
            hostname = effectiveHostname,
            fallbackDnsServers = legacyServers,
            source = source
        )
    }

    fun registerObservers(onChanged: () -> Unit): AutoCloseable {
        val connectivityManager = runCatching {
            context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        }.getOrNull()

        val networkCallback = if (connectivityManager != null) {
            object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) = onChanged()
                override fun onLinkPropertiesChanged(
                    network: Network,
                    linkProperties: android.net.LinkProperties
                ) = onChanged()
                override fun onLost(network: Network) = onChanged()
            }.also { cb ->
                runCatching { connectivityManager.registerDefaultNetworkCallback(cb) }
            }
        } else {
            null
        }

        val mainHandler = Handler(Looper.getMainLooper())
        val contentObserver = object : ContentObserver(mainHandler) {
            override fun onChange(selfChange: Boolean) = onChanged()
        }
        val contentResolver = context.contentResolver
        runCatching {
            Settings.Global.getUriFor("private_dns_mode")?.let {
                contentResolver.registerContentObserver(it, false, contentObserver)
            }
            Settings.Global.getUriFor("private_dns_specifier")?.let {
                contentResolver.registerContentObserver(it, false, contentObserver)
            }
        }

        return AutoCloseable {
            if (connectivityManager != null && networkCallback != null) {
                runCatching { connectivityManager.unregisterNetworkCallback(networkCallback) }
            }
            runCatching { contentResolver.unregisterContentObserver(contentObserver) }
        }
    }

    private data class LinkDnsInfo(
        val isPrivateDnsActive: Boolean,
        val privateDnsHostname: String?,
        val dnsServers: List<String>
    )

    private fun readFromLinkProperties(): LinkDnsInfo? = runCatching {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return null
        val network = cm.activeNetwork ?: return null
        val lp = cm.getLinkProperties(network) ?: return null
        val active = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) lp.isPrivateDnsActive else false
        val host = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) lp.privateDnsServerName else null
        val servers = lp.dnsServers.mapNotNull { it.hostAddress }.filter { it.isNotBlank() }
        LinkDnsInfo(active, host, servers)
    }.getOrNull()

    private fun readGlobalSetting(key: String): String? = runCatching {
        Settings.Global.getString(context.contentResolver, key)
    }.getOrNull()
}
