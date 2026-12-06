package com.streamvault.feature.provider.pairing

import com.google.common.truth.Truth.assertThat
import com.streamvault.feature.provider.pairing.LanAddressResolver.NetworkCandidate
import java.net.Inet4Address
import java.net.InetAddress
import org.junit.Test

class LanAddressResolverTest {

    private fun ip(value: String): Inet4Address = InetAddress.getByName(value) as Inet4Address

    private fun candidate(
        address: String,
        wifi: Boolean = false,
        ethernet: Boolean = false,
        vpn: Boolean = false,
        active: Boolean = false,
    ) = NetworkCandidate(wifi, ethernet, vpn, active, listOf(ip(address)))

    @Test
    fun activeVpnNetworkIsSkippedInFavourOfWifi() {
        val vpn = candidate("10.8.0.2", vpn = true, active = true)
        val wifi = candidate("192.168.1.20", wifi = true)

        assertThat(LanAddressResolver.selectAddress(listOf(vpn, wifi))).isEqualTo("192.168.1.20")
    }

    @Test
    fun vpnReportingWifiTransportIsNotTreatedAsLan() {
        val vpn = candidate("10.8.0.2", wifi = true, vpn = true, active = true)
        val ethernet = candidate("192.168.1.30", ethernet = true)

        assertThat(LanAddressResolver.selectAddress(listOf(vpn, ethernet))).isEqualTo("192.168.1.30")
    }

    @Test
    fun activeLanNetworkWinsOverOtherLanNetworks() {
        val wifi = candidate("192.168.1.20", wifi = true)
        val ethernet = candidate("192.168.1.30", ethernet = true, active = true)

        assertThat(LanAddressResolver.selectAddress(listOf(wifi, ethernet))).isEqualTo("192.168.1.30")
    }

    @Test
    fun ethernetPreferredOverWifiWhenNeitherIsActive() {
        val wifi = candidate("192.168.1.20", wifi = true)
        val ethernet = candidate("192.168.1.30", ethernet = true)

        assertThat(LanAddressResolver.selectAddress(listOf(wifi, ethernet))).isEqualTo("192.168.1.30")
    }

    @Test
    fun noLanAddressYieldsNullAndVpnIsOnlyTheFallback() {
        val vpn = candidate("10.8.0.2", vpn = true, active = true)

        assertThat(LanAddressResolver.selectAddress(listOf(vpn))).isNull()
        assertThat(LanAddressResolver.selectVpnFallback(listOf(vpn))).isEqualTo("10.8.0.2")
    }

    @Test
    fun loopbackAndLinkLocalAddressesAreRejected() {
        val wifi = NetworkCandidate(
            isWifi = true, isEthernet = false, isVpn = false, isActive = true,
            addresses = listOf(ip("169.254.10.1"), ip("127.0.0.1"), ip("192.168.1.9")),
        )

        assertThat(LanAddressResolver.selectAddress(listOf(wifi))).isEqualTo("192.168.1.9")
    }
}
