package com.streamvault.domain.network

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class PrivateDnsEndpointsTest {
    @Test
    fun `DoH accepts https host names and IP literals only`() {
        assertThat(PrivateDnsEndpoints.isValidDohUrl("https://cloudflare-dns.com/dns-query")).isTrue()
        assertThat(PrivateDnsEndpoints.isValidDohUrl(" https://dns.nextdns.io/abc123 ")).isTrue()
        assertThat(PrivateDnsEndpoints.isValidDohUrl("https://1.1.1.1/dns-query")).isTrue()
        assertThat(PrivateDnsEndpoints.isValidDohUrl("https://[2606:4700:4700::1111]:443/dns-query")).isTrue()
        assertThat(PrivateDnsEndpoints.isValidDohUrl("http://cloudflare-dns.com/dns-query")).isFalse()
        assertThat(PrivateDnsEndpoints.isValidDohUrl("cloudflare-dns.com/dns-query")).isFalse()
        assertThat(PrivateDnsEndpoints.isValidDohUrl("https://")).isFalse()
        assertThat(PrivateDnsEndpoints.isValidDohUrl("https://999.1.1.1/dns-query")).isFalse()
    }

    @Test
    fun `DoT accepts host names the way Android Private DNS does`() {
        assertThat(PrivateDnsEndpoints.isValidHostname("dns.adguard-dns.com")).isTrue()
        assertThat(PrivateDnsEndpoints.isValidHostname("abc123.dns.nextdns.io.")).isTrue()
        assertThat(PrivateDnsEndpoints.isValidHostname("1.1.1.1")).isFalse()
        assertThat(PrivateDnsEndpoints.isValidHostname("localhost")).isFalse()
        assertThat(PrivateDnsEndpoints.isValidHostname("tls://dns.google")).isFalse()
        assertThat(PrivateDnsEndpoints.isValidHostname("-bad.example.com")).isFalse()
        assertThat(PrivateDnsEndpoints.isValidHostname("")).isFalse()
    }

    @Test
    fun `stored modes from older builds fall back to the system resolver`() {
        assertThat(PrivateDnsMode.fromStorage("CUSTOM_DOT")).isEqualTo(PrivateDnsMode.CUSTOM_DOT)
        assertThat(PrivateDnsMode.fromStorage("AUTO_DETECTED")).isEqualTo(PrivateDnsMode.SYSTEM_OS)
        assertThat(PrivateDnsMode.fromStorage(null)).isEqualTo(PrivateDnsMode.SYSTEM_OS)
        assertThat(PrivateDnsSettings().mode).isEqualTo(PrivateDnsMode.SYSTEM_OS)
    }
}
