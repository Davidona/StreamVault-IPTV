package com.streamvault.data.network.dns

import com.google.common.truth.Truth.assertThat
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import javax.net.ssl.ExtendedSSLSession
import javax.net.ssl.SNIHostName
import javax.net.ssl.SSLSocket
import kotlin.concurrent.thread
import okhttp3.Dns
import okhttp3.internal.tls.OkHostnameVerifier
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.junit.After
import org.junit.Assert.assertThrows
import org.junit.Test

class DoTClientTest {
    private val serverName = "abc123.dns.example.test"
    private val certificate = HeldCertificate.Builder().addSubjectAlternativeName(serverName).build()
    private val serverCertificates = HandshakeCertificates.Builder().heldCertificate(certificate).build()
    private val clientCertificates = HandshakeCertificates.Builder().addTrustedCertificate(certificate.certificate).build()
    // A plain listener whose connections are wrapped in TLS with an explicit host, as MockWebServer does.
    // Robolectric tests earlier in the same JVM install Conscrypt and BouncyCastle; the JDK's TLS then
    // fails to start and Conscrypt's own SSLServerSocket cannot run on a desktop JDK, but this path works
    // with either provider.
    private val serverSocket = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
    private val requestedSni = AtomicReference<String?>()
    private val connections = AtomicInteger(0)
    private val serverError = AtomicReference<Throwable?>()
    private val loopback = object : Dns {
        override fun lookup(hostname: String) = listOf(InetAddress.getByName("127.0.0.1"))
    }

    @After
    fun tearDown() {
        serverSocket.close()
    }

    private fun client() = DoTClient(
        bootstrapDns = loopback,
        socketFactoryProvider = { clientCertificates.sslSocketFactory() },
        hostnameVerifier = OkHostnameVerifier,
        port = serverSocket.localPort,
        timeoutMs = 3_000
    )

    private fun acceptTls(): SSLSocket {
        val raw = serverSocket.accept()
        return (serverCertificates.sslSocketFactory().createSocket(raw, raw.inetAddress.hostAddress, raw.port, true) as SSLSocket)
            .apply { useClientMode = false }
    }

    /** Answers every pipelined query of one connection, in reverse order. */
    private fun serveOnce() = thread(isDaemon = true) {
        runCatching { serveConnection() }.onFailure(serverError::set)
    }

    private fun serveConnection() {
        acceptTls().use { socket ->
            connections.incrementAndGet()
            socket.startHandshake()
            requestedSni.set(
                try {
                    (socket.session as ExtendedSSLSession).requestedServerNames
                        .filterIsInstance<SNIHostName>().firstOrNull()?.asciiName
                } catch (_: UnsupportedOperationException) {
                    SNI_NOT_REPORTED // Conscrypt, installed by Robolectric tests in the same JVM
                }
            )
            val input = DataInputStream(socket.inputStream)
            val queries = List(2) { ByteArray(input.readUnsignedShort()).also(input::readFully) }
            val out = DataOutputStream(socket.outputStream)
            queries.reversed().forEach { query ->
                val type = UniversalPrivateDnsResolverTest.queryType(query)
                val id = DnsWireCodec.transactionIdOf(query)
                val reply = if (type == DnsWireCodec.TYPE_AAAA) {
                    DnsWireCodecTest.buildResponsePacket("cdn.example.test", type, 300,
                        byteArrayOf(0x20, 0x01, 0x0d, 0xb8.toByte(), 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 2), id)
                } else {
                    DnsWireCodecTest.buildResponsePacket("cdn.example.test", type, 300, byteArrayOf(192.toByte(), 0, 2, 7), id)
                }
                out.writeShort(reply.size)
                out.write(reply)
            }
            out.flush()
        }
    }

    @Test
    fun `sends SNI and pipelines both record types over one connection`() {
        val server = serveOnce()

        val result = runCatching {
            client().queryAll("cdn.example.test", serverName, listOf(DnsWireCodec.TYPE_A, DnsWireCodec.TYPE_AAAA))
        }
        server.join(3_000)
        serverError.get()?.let { throw AssertionError("test server failed", it) }
        val answers = result.getOrThrow()

        // The JDK's TLS reports the SNI the client sent; Conscrypt's server session cannot.
        if (requestedSni.get() != SNI_NOT_REPORTED) assertThat(requestedSni.get()).isEqualTo(serverName)
        assertThat(connections.get()).isEqualTo(1)
        assertThat(answers.getValue(DnsWireCodec.TYPE_A).addresses.single().hostAddress).isEqualTo("192.0.2.7")
        assertThat(answers.getValue(DnsWireCodec.TYPE_AAAA).addresses).hasSize(1)
    }

    @Test
    fun `rejects a server whose certificate is for another name`() {
        thread(isDaemon = true) {
            runCatching { acceptTls().use { it.startHandshake() } }
        }

        assertThrows(IOException::class.java) {
            client().queryAll("cdn.example.test", "other.dns.example.test", listOf(DnsWireCodec.TYPE_A))
        }
    }

    private companion object {
        const val SNI_NOT_REPORTED = "<not reported by this TLS provider>"
    }
}
