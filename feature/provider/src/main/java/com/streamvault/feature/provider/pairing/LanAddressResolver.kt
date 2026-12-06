package com.streamvault.feature.provider.pairing

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import java.net.Inet4Address
import java.net.NetworkInterface

/**
 * Resolves the IPv4 address phones on the local network can use to reach this device.
 *
 * A VPN tunnel (`tun0`, `wg0`, ...) is never a LAN address: when a VPN is the active network the
 * address of the underlying Wi-Fi/Ethernet network is preferred. The tunnel address is only a
 * last resort when no LAN address exists at all.
 */
object LanAddressResolver {
    /** One network as seen through `ConnectivityManager`, reduced to what address selection needs. */
    data class NetworkCandidate(
        val isWifi: Boolean,
        val isEthernet: Boolean,
        val isVpn: Boolean,
        val isActive: Boolean,
        val addresses: List<Inet4Address>,
    ) {
        val isLan: Boolean get() = (isWifi || isEthernet) && !isVpn
    }

    fun resolve(context: Context): String? {
        val connectivity = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        val candidates = connectivity?.let { collectCandidates(it) }.orEmpty()
        return selectAddress(candidates)
            ?: scanInterfaces()
            ?: selectVpnFallback(candidates)
    }

    /**
     * Picks the LAN address from [candidates]: the active Wi-Fi/Ethernet network first, then
     * Ethernet, then Wi-Fi. VPN networks are ignored.
     */
    internal fun selectAddress(candidates: List<NetworkCandidate>): String? =
        candidates
            .filter { it.isLan }
            .sortedBy { candidate ->
                when {
                    candidate.isActive -> 0
                    candidate.isEthernet -> 1
                    else -> 2
                }
            }
            .firstNotNullOfOrNull { candidate -> candidate.addresses.firstOrNull(::isUsableLanAddress)?.hostAddress }
            ?.takeIf { it.isNotBlank() }

    /** Only used when no LAN address exists anywhere: the tunnel address is better than nothing. */
    internal fun selectVpnFallback(candidates: List<NetworkCandidate>): String? =
        candidates
            .filter { it.isVpn }
            .firstNotNullOfOrNull { candidate -> candidate.addresses.firstOrNull(::isUsableLanAddress)?.hostAddress }
            ?.takeIf { it.isNotBlank() }

    @Suppress("DEPRECATION")
    private fun collectCandidates(connectivity: ConnectivityManager): List<NetworkCandidate> {
        val active: Network? = runCatching { connectivity.activeNetwork }.getOrNull()
        val networks = runCatching { connectivity.allNetworks.toList() }.getOrDefault(emptyList())
            .let { all -> if (active != null && active !in all) all + active else all }
        return networks.mapNotNull { network ->
            val capabilities = runCatching { connectivity.getNetworkCapabilities(network) }.getOrNull()
                ?: return@mapNotNull null
            val addresses = runCatching { connectivity.getLinkProperties(network) }.getOrNull()
                ?.linkAddresses
                ?.mapNotNull { it.address as? Inet4Address }
                .orEmpty()
            NetworkCandidate(
                isWifi = capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI),
                isEthernet = capabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET),
                isVpn = capabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN),
                isActive = network == active,
                addresses = addresses,
            )
        }
    }

    private fun scanInterfaces(): String? {
        return runCatching {
            NetworkInterface.getNetworkInterfaces()
                ?.toList()
                .orEmpty()
                .asSequence()
                .filter { networkInterface ->
                    networkInterface.name.startsWith("wlan", ignoreCase = true) ||
                        networkInterface.name.startsWith("eth", ignoreCase = true) ||
                        networkInterface.name.startsWith("en", ignoreCase = true) ||
                        networkInterface.name.startsWith("p2p", ignoreCase = true)
                }
                .filter { runCatching { it.isUp && !it.isLoopback }.getOrDefault(false) }
                .flatMap { networkInterface ->
                    val priority = when {
                        networkInterface.name.startsWith("wlan", ignoreCase = true) -> 0
                        networkInterface.name.startsWith("eth", ignoreCase = true) -> 1
                        networkInterface.name.startsWith("en", ignoreCase = true) -> 2
                        else -> 3
                    }
                    networkInterface.inetAddresses.toList().asSequence()
                        .filterIsInstance<Inet4Address>()
                        .filter(::isUsableLanAddress)
                        .map { priority to it }
                }
                .sortedBy { it.first }
                .firstOrNull()
                ?.second
                ?.hostAddress
        }.getOrNull()
    }

    private fun isUsableLanAddress(address: Inet4Address): Boolean =
        !address.isLoopbackAddress && !address.isLinkLocalAddress && !address.isAnyLocalAddress
}
