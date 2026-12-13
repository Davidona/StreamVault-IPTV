package com.streamvault.data.network.dns

import com.google.common.truth.Truth.assertThat
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.net.InetAddress
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import javax.net.ssl.ExtendedSSLSession
import javax.net.ssl.SNIHostName
import javax.net.ssl.SSLServerSocket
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
    private val serverSocket = serverCertificates.sslContext().serverSocketFactory
        .createServerSocket(0, 1, InetAddress.getByName("127.0.0.1")) as SSLServerSocket
    private val requestedSni = AtomicReference<String?>()
    private val connections = AtomicInteger(0)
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

    /** Answers every pipelined query of one connection, in reverse order. */
    private fun serveOnce() = thread(isDaemon = true) {
        (serverSocket.accept() as SSLSocket).use { socket ->
            connections.incrementAndGet()
            socket.startHandshake()
            requestedSni.set(
                (socket.session as ExtendedSSLSession).requestedServerNames
                    .filterIsInstance<SNIHostName>().firstOrNull()?.asciiName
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

        val answers = client().queryAll("cdn.example.test", serverName, listOf(DnsWireCodec.TYPE_A, DnsWireCodec.TYPE_AAAA))
        server.join(3_000)

        assertThat(requestedSni.get()).isEqualTo(serverName)
        assertThat(connections.get()).isEqualTo(1)
        assertThat(answers.getValue(DnsWireCodec.TYPE_A).addresses.single().hostAddress).isEqualTo("192.0.2.7")
        assertThat(answers.getValue(DnsWireCodec.TYPE_AAAA).addresses).hasSize(1)
    }

    @Test
    fun `rejects a server whose certificate is for another name`() {
        thread(isDaemon = true) {
            runCatching { (serverSocket.accept() as SSLSocket).use { it.startHandshake() } }
        }

        assertThrows(IOException::class.java) {
            client().queryAll("cdn.example.test", "other.dns.example.test", listOf(DnsWireCodec.TYPE_A))
        }
    }
}
