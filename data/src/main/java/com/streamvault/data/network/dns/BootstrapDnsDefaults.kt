package com.streamvault.data.network.dns

import java.net.InetAddress
import okhttp3.Dns

/**
 * Bootstrap resolver for well-known DoT/DoH hostnames to avoid recursive resolution loops
 * when connecting to encrypted DNS endpoints.
 */
internal object BootstrapDnsDefaults {
    private val literalHosts: Map<String, List<String>> = mapOf(
        "dns.google" to listOf("8.8.8.8", "8.8.4.4", "2001:4860:4860::8888", "2001:4860:4860::8844"),
        "one.one.one.one" to listOf("1.1.1.1", "1.0.0.1", "2606:4700:4700::1111", "2606:4700:4700::1001"),
        "cloudflare-dns.com" to listOf("1.1.1.1", "1.0.0.1", "2606:4700:4700::1111", "2606:4700:4700::1001"),
        "dns.quad9.net" to listOf("9.9.9.9", "149.112.112.112", "2620:fe::fe", "2620:fe::9"),
        "dns.adguard-dns.com" to listOf("94.140.14.14", "94.140.15.15", "2a10:50c0::ad1:ff", "2a10:50c0::ad2:ff"),
        "dns.adguard.com" to listOf("94.140.14.14", "94.140.15.15", "2a10:50c0::ad1:ff", "2a10:50c0::ad2:ff"),
        "dns.nextdns.io" to listOf("45.90.28.0", "45.90.30.0")
    )

    fun create(systemDns: Dns = Dns.SYSTEM): Dns = object : Dns {
        override fun lookup(hostname: String): List<InetAddress> {
            val key = hostname.trim().trimEnd('.').lowercase()
            val pinned = literalHosts[key]
            return if (pinned != null) {
                // IPv4 first so v4-only networks don't spend the DoT time limit on IPv6 attempts.
                pinned.map { InetAddress.getByName(it) }.sortedBy { it is java.net.Inet6Address }
            } else {
                systemDns.lookup(hostname)
            }
        }
    }
}
