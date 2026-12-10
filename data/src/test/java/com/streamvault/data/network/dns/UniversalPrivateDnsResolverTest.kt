package com.streamvault.data.network.dns

import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.network.PrivateDnsDetectionSource
import com.streamvault.domain.network.PrivateDnsMode
import com.streamvault.domain.network.SystemPrivateDnsSnapshot
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.UnknownHostException
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.runBlocking
import okhttp3.Dns
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import org.junit.After
import org.junit.Before
import org.junit.Test

class UniversalPrivateDnsResolverTest {
    private lateinit var server: MockWebServer

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun `auto detected active system Private DNS preselects endpoint in effectiveState`() {
        val snapshot = SystemPrivateDnsSnapshot(
            isActive = true,
            modeRaw = "hostname",
            hostname = "dns.adguard-dns.com",
            source = PrivateDnsDetectionSource.LINK_PROPERTIES
        )
        val resolver = UniversalPrivateDnsResolver(detectSystem = { snapshot })
        val effective = resolver.effectiveState.value

        assertThat(effective.activeMode).isEqualTo(PrivateDnsMode.AUTO_DETECTED)
        assertThat(effective.activeEndpoint).isEqualTo("dns.adguard-dns.com")
        assertThat(effective.isPrivateDnsRoutingActive).isTrue()
    }

    @Test
    fun `custom DoH routes traffic queries interleaves IPv6 and IPv4 and caches results`() = runBlocking {
        val dohHits = AtomicInteger(0)
        val systemHits = AtomicInteger(0)
        val v4Payload = DnsWireCodecTest.buildResponsePacket(
            hostname = "edge.iptv.test",
            type = DnsWireCodec.TYPE_A,
            ttlSeconds = 120,
            rdata = byteArrayOf(203.toByte(), 0, 113, 10)
        )
        val v6Payload = DnsWireCodecTest.buildResponsePacket(
            hostname = "edge.iptv.test",
            type = DnsWireCodec.TYPE_AAAA,
            ttlSeconds = 120,
            rdata = byteArrayOf(
                0x20, 0x01, 0x0d, 0xb8.toByte(), 0, 0, 0, 0,
                0, 0, 0, 0, 0, 0, 0, 1
            )
        )

        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                dohHits.incrementAndGet()
                val reqBytes = request.body.readByteArray()
                // Query QTYPE is the 4th and 3rd bytes from the end of single-question packet.
                val qType = ((reqBytes[reqBytes.size - 4].toInt() and 0xFF) shl 8) or
                    (reqBytes[reqBytes.size - 3].toInt() and 0xFF)
                val reply = if (qType == DnsWireCodec.TYPE_AAAA) v6Payload else v4Payload
                return MockResponse()
                    .setResponseCode(200)
                    .setHeader("Content-Type", "application/dns-message")
                    .setBody(Buffer().write(reply))
            }
        }

        val now = AtomicInteger(10_000)
        val resolver = UniversalPrivateDnsResolver(
            detectSystem = { SystemPrivateDnsSnapshot() },
            dohClient = DoHClient(),
            systemDns = object : Dns {
                override fun lookup(hostname: String): List<InetAddress> {
                    systemHits.incrementAndGet()
                    return listOf(InetAddress.getByName("198.51.100.2"))
                }
            },
            nowMs = { now.get().toLong() }
        )

        resolver.updateSettings {
            it.copy(
                mode = PrivateDnsMode.CUSTOM_DOH,
                customDohUrl = server.url("/dns-query").toString(),
                strictFailClosed = true,
                userOverridden = true
            )
        }

        val first = resolver.lookup("edge.iptv.test")
        assertThat(first).hasSize(2)
        assertThat(first[0]).isInstanceOf(Inet6Address::class.java)
        assertThat(first[1]).isInstanceOf(Inet4Address::class.java)
        assertThat(dohHits.get()).isEqualTo(2) // 1 TYPE_A + 1 TYPE_AAAA
        assertThat(systemHits.get()).isEqualTo(0)

        // Cached within TTL
        val second = resolver.lookup("edge.iptv.test")
        assertThat(second).isEqualTo(first)
        assertThat(dohHits.get()).isEqualTo(2)
    }

    @Test
    fun `strict fail closed throws UnknownHostException without leaking to system DNS`() = runBlocking {
        val systemHits = AtomicInteger(0)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                MockResponse().setResponseCode(503)
        }

        val resolver = UniversalPrivateDnsResolver(
            detectSystem = { SystemPrivateDnsSnapshot() },
            dohClient = DoHClient(),
            systemDns = object : Dns {
                override fun lookup(hostname: String): List<InetAddress> {
                    systemHits.incrementAndGet()
                    return listOf(InetAddress.getByName("198.51.100.99"))
                }
            }
        )

        resolver.updateSettings {
            it.copy(
                mode = PrivateDnsMode.CUSTOM_DOH,
                customDohUrl = server.url("/dns-query").toString(),
                strictFailClosed = true,
                userOverridden = true
            )
        }

        var failed = false
        try {
            resolver.lookup("secret.provider.test")
        } catch (_: UnknownHostException) {
            failed = true
        }
        assertThat(failed).isTrue()
        assertThat(systemHits.get()).isEqualTo(0)
    }
}
