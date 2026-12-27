package com.streamvault.data.network.dns

import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.network.PrivateDnsMode
import com.streamvault.domain.network.PrivateDnsSettings
import com.streamvault.domain.network.PrivateDnsTestOutcome
import com.streamvault.domain.network.SystemPrivateDnsSnapshot
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.UnknownHostException
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.runBlocking
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Test

class UniversalPrivateDnsResolverTest {
    private lateinit var server: MockWebServer
    private lateinit var dohUrl: String
    private lateinit var trustingClient: OkHttpClient
    private val dohHits = AtomicInteger(0)
    private val systemHits = AtomicInteger(0)
    private val systemDns = object : Dns {
        override fun lookup(hostname: String): List<InetAddress> {
            systemHits.incrementAndGet()
            return listOf(InetAddress.getByName("198.51.100.2"))
        }
    }

    @Before
    fun setUp() {
        val certificate = HeldCertificate.Builder().addSubjectAlternativeName("127.0.0.1").build()
        val serverCertificates = HandshakeCertificates.Builder().heldCertificate(certificate).build()
        val clientCertificates = HandshakeCertificates.Builder().addTrustedCertificate(certificate.certificate).build()
        server = MockWebServer()
        server.useHttps(serverCertificates.sslSocketFactory(), false)
        server.start(InetAddress.getByName("127.0.0.1"), 0)
        dohUrl = "https://127.0.0.1:${server.port}/dns-query"
        trustingClient = OkHttpClient.Builder()
            .sslSocketFactory(clientCertificates.sslSocketFactory(), clientCertificates.trustManager)
            .build()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    private fun resolver(now: AtomicLong = AtomicLong(10_000L)) = UniversalPrivateDnsResolver(
        detectSystem = { SystemPrivateDnsSnapshot() },
        dohClient = DoHClient(bootstrapClientOverride = trustingClient),
        systemDns = systemDns,
        nowMs = { now.get() }
    )

    private fun answerAddresses() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                dohHits.incrementAndGet()
                val query = request.body.readByteArray()
                val id = DnsWireCodec.transactionIdOf(query)
                val reply = if (queryType(query) == DnsWireCodec.TYPE_AAAA) {
                    DnsWireCodecTest.buildResponsePacket("edge.iptv.test", DnsWireCodec.TYPE_AAAA, 120,
                        byteArrayOf(0x20, 0x01, 0x0d, 0xb8.toByte(), 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 1), id)
                } else {
                    DnsWireCodecTest.buildResponsePacket("edge.iptv.test", DnsWireCodec.TYPE_A, 120,
                        byteArrayOf(203.toByte(), 0, 113, 10), id)
                }
                return dnsMessage(reply)
            }
        }
    }

    @Test
    fun `default settings hand every lookup to Android unchanged and uncached`() {
        val resolver = resolver()
        assertThat(resolver.settings.value.mode).isEqualTo(PrivateDnsMode.SYSTEM_OS)
        assertThat(resolver.effectiveState.value.isPrivateDnsRoutingActive).isFalse()

        resolver.lookup("edge.iptv.test")
        resolver.lookup("edge.iptv.test")

        assertThat(systemHits.get()).isEqualTo(2)
        assertThat(dohHits.get()).isEqualTo(0)
    }

    @Test
    fun `system Private DNS on the device never switches routing on`() {
        val resolver = UniversalPrivateDnsResolver(
            detectSystem = { SystemPrivateDnsSnapshot(isActive = true, modeRaw = "hostname", hostname = "dns.adguard-dns.com") },
            systemDns = systemDns
        )
        resolver.refreshSystemDetection()

        assertThat(resolver.systemSnapshot.value.hostname).isEqualTo("dns.adguard-dns.com")
        assertThat(resolver.effectiveState.value.isPrivateDnsRoutingActive).isFalse()
        resolver.lookup("edge.iptv.test")
        assertThat(systemHits.get()).isEqualTo(1)
    }

    @Test
    fun `custom DoH resolves both families IPv4 first and caches within TTL`() = runBlocking {
        answerAddresses()
        val resolver = resolver()
        resolver.updateSettings { it.copy(mode = PrivateDnsMode.CUSTOM_DOH, customDohUrl = dohUrl) }

        val first = resolver.lookup("edge.iptv.test")
        assertThat(first).hasSize(2)
        assertThat(first[0]).isInstanceOf(Inet4Address::class.java)
        assertThat(first[1]).isInstanceOf(Inet6Address::class.java)
        assertThat(dohHits.get()).isEqualTo(2)
        assertThat(systemHits.get()).isEqualTo(0)

        assertThat(resolver.lookup("edge.iptv.test")).isEqualTo(first)
        assertThat(dohHits.get()).isEqualTo(2)
    }

    @Test
    fun `local network names go to Android DNS even with a secure server`() = runBlocking {
        answerAddresses()
        val resolver = resolver()
        resolver.updateSettings {
            it.copy(mode = PrivateDnsMode.CUSTOM_DOH, customDohUrl = dohUrl, strictFailClosed = true)
        }

        listOf("localhost", "nas", "jellyfin.lan", "tv.home.arpa", "box.local", "PC.Internal").forEach {
            resolver.lookup(it)
        }

        assertThat(systemHits.get()).isEqualTo(6)
        assertThat(dohHits.get()).isEqualTo(0)
    }

    @Test
    fun `cached answers expire after their TTL`() = runBlocking {
        answerAddresses()
        val now = AtomicLong(10_000L)
        val resolver = resolver(now)
        resolver.updateSettings { it.copy(mode = PrivateDnsMode.CUSTOM_DOH, customDohUrl = dohUrl) }

        resolver.lookup("edge.iptv.test")
        now.addAndGet(121_000L)
        resolver.lookup("edge.iptv.test")

        assertThat(dohHits.get()).isEqualTo(4)
    }

    @Test
    fun `strict fail closed throws without leaking to Android DNS`() = runBlocking {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = MockResponse().setResponseCode(503)
        }
        val resolver = resolver()
        resolver.updateSettings {
            it.copy(mode = PrivateDnsMode.CUSTOM_DOH, customDohUrl = dohUrl, strictFailClosed = true)
        }

        assertThrows(UnknownHostException::class.java) { resolver.lookup("secret.provider.test") }
        assertThrows(UnknownHostException::class.java) { resolver.lookup("other.provider.test") }
        assertThat(systemHits.get()).isEqualTo(0)
    }

    @Test
    fun `non strict failure falls back and skips the failing server for a while`() = runBlocking {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                dohHits.incrementAndGet()
                return MockResponse().setResponseCode(503)
            }
        }
        val now = AtomicLong(10_000L)
        val resolver = resolver(now)
        resolver.updateSettings { it.copy(mode = PrivateDnsMode.CUSTOM_DOH, customDohUrl = dohUrl) }

        assertThat(resolver.lookup("a.provider.test")).isNotEmpty()
        val hitsAfterFirst = dohHits.get()
        assertThat(resolver.lookup("b.provider.test")).isNotEmpty()
        assertThat(dohHits.get()).isEqualTo(hitsAfterFirst)

        now.addAndGet(31_000L)
        resolver.lookup("c.provider.test")
        assertThat(dohHits.get()).isGreaterThan(hitsAfterFirst)
        assertThat(systemHits.get()).isEqualTo(3)
    }

    @Test
    fun `a name the server says does not exist is not retried through Android DNS`() = runBlocking {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val query = request.body.readByteArray()
                return dnsMessage(nxDomain(query))
            }
        }
        val resolver = resolver()
        resolver.updateSettings { it.copy(mode = PrivateDnsMode.CUSTOM_DOH, customDohUrl = dohUrl) }

        assertThrows(UnknownHostException::class.java) { resolver.lookup("blocked.tracker.test") }
        assertThat(systemHits.get()).isEqualTo(0)
    }

    @Test
    fun `a plain http DoH URL never activates routing`() = runBlocking {
        val resolver = resolver()
        resolver.updateSettings {
            it.copy(mode = PrivateDnsMode.CUSTOM_DOH, customDohUrl = "http://127.0.0.1:${server.port}/dns-query", strictFailClosed = true)
        }

        assertThat(resolver.effectiveState.value.isPrivateDnsRoutingActive).isFalse()
        assertThat(resolver.effectiveState.value.strictFailClosed).isFalse()
        resolver.lookup("edge.iptv.test")
        assertThat(systemHits.get()).isEqualTo(1)
    }

    @Test
    fun `backup values round trip and unknown modes fall back to system`() = runBlocking {
        val source = resolver()
        source.updateSettings {
            PrivateDnsSettings(PrivateDnsMode.CUSTOM_DOT, customHostname = "abc123.dns.nextdns.io", strictFailClosed = true)
        }
        val values = source.backupValues()

        val target = resolver()
        target.restoreFromBackup(values)
        assertThat(target.settings.value).isEqualTo(source.settings.value)

        target.restoreFromBackup(mapOf(UniversalPrivateDnsResolver.BACKUP_KEY_MODE to "AUTO_DETECTED"))
        assertThat(target.settings.value.mode).isEqualTo(PrivateDnsMode.SYSTEM_OS)

        val untouched = resolver()
        untouched.restoreFromBackup(mapOf("appTheme" to "light"))
        assertThat(untouched.settings.value).isEqualTo(PrivateDnsSettings())
    }

    @Test
    fun `test reports a working server, an invalid endpoint and an unreachable one`() = runBlocking {
        answerAddresses()
        val resolver = resolver()

        val working = resolver.test(PrivateDnsSettings(PrivateDnsMode.CUSTOM_DOH, customDohUrl = dohUrl))
        assertThat(working.outcome).isEqualTo(PrivateDnsTestOutcome.WORKING)
        assertThat(resolver.settings.value.mode).isEqualTo(PrivateDnsMode.SYSTEM_OS)

        val invalid = resolver.test(PrivateDnsSettings(PrivateDnsMode.CUSTOM_DOT, customHostname = "not a host"))
        assertThat(invalid.outcome).isEqualTo(PrivateDnsTestOutcome.INVALID_ENDPOINT)

        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = MockResponse().setResponseCode(500)
        }
        val unreachable = resolver.test(PrivateDnsSettings(PrivateDnsMode.CUSTOM_DOH, customDohUrl = dohUrl))
        assertThat(unreachable.outcome).isEqualTo(PrivateDnsTestOutcome.UNREACHABLE)
    }

    private fun dnsMessage(bytes: ByteArray) = MockResponse()
        .setResponseCode(200)
        .setHeader("Content-Type", "application/dns-message")
        .setBody(Buffer().write(bytes))

    companion object {
        fun queryType(query: ByteArray): Int =
            ((query[query.size - 4].toInt() and 0xFF) shl 8) or (query[query.size - 3].toInt() and 0xFF)

        /** NXDOMAIN reply echoing the query's id and question. */
        fun nxDomain(query: ByteArray): ByteArray {
            val buffer = ByteArrayOutputStream()
            val out = DataOutputStream(buffer)
            out.writeShort(DnsWireCodec.transactionIdOf(query))
            out.writeShort(0x8183) // response, RD, RA, NXDOMAIN
            out.writeShort(1)
            out.writeShort(0)
            out.writeShort(0)
            out.writeShort(0)
            out.write(query, 12, query.size - 12)
            return buffer.toByteArray()
        }
    }
}
