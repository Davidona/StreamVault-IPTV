package com.streamvault.data.network.dns

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.net.InetSocketAddress
import java.security.SecureRandom
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLPeerUnverifiedException
import javax.net.ssl.SSLParameters
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory
import okhttp3.Dns

/**
 * Pure-Kotlin DNS-over-TLS (RFC 7858) client operating on port 853 with SNI and certificate
 * hostname verification.
 */
internal class DoTClient(
    private val bootstrapDns: Dns = BootstrapDnsDefaults.create(),
    private val socketFactoryProvider: () -> SSLSocketFactory = { SSLSocketFactory.getDefault() as SSLSocketFactory },
    private val port: Int = DEFAULT_DOT_PORT,
    private val timeoutMs: Int = DEFAULT_TIMEOUT_MS,
    private val verifyHostname: Boolean = true
) {
    private val random = SecureRandom()

    fun query(
        hostname: String,
        serverHostname: String,
        recordType: Int
    ): DnsWireCodec.DnsWireResponse {
        val cleanServer = serverHostname.trim()
        require(cleanServer.isNotEmpty()) { "DoT server hostname cannot be blank" }

        val serverAddresses = bootstrapDns.lookup(cleanServer)
        var lastError: IOException? = null
        val txId = random.nextInt(0x10000)
        val wireQuery = DnsWireCodec.encodeQuery(hostname, recordType, txId)

        for (address in serverAddresses) {
            val rawSocket = socketFactoryProvider().createSocket()
            val sslSocket = rawSocket as? SSLSocket
            try {
                if (sslSocket != null) {
                    val params: SSLParameters = sslSocket.sslParameters
                    if (verifyHostname) {
                        params.endpointIdentificationAlgorithm = "HTTPS"
                    }
                    sslSocket.sslParameters = params
                }
                rawSocket.soTimeout = timeoutMs
                rawSocket.connect(InetSocketAddress(address, port), timeoutMs)
                if (sslSocket != null) {
                    sslSocket.startHandshake()
                    if (verifyHostname &&
                        !HttpsURLConnection.getDefaultHostnameVerifier().verify(cleanServer, sslSocket.session)
                    ) {
                        throw SSLPeerUnverifiedException("DoT hostname verification failed for $cleanServer")
                    }
                }

                val out = DataOutputStream(rawSocket.getOutputStream())
                out.writeShort(wireQuery.size)
                out.write(wireQuery)
                out.flush()

                val input = DataInputStream(rawSocket.getInputStream())
                val responseLen = input.readUnsignedShort()
                if (responseLen !in 12..MAX_DNS_TCP_BYTES) {
                    throw IOException("Invalid DoT response length: $responseLen")
                }
                val responseBytes = ByteArray(responseLen)
                input.readFully(responseBytes)
                return DnsWireCodec.decodeResponse(responseBytes)
            } catch (e: IOException) {
                lastError = e
            } finally {
                runCatching { rawSocket.close() }
            }
        }
        throw lastError ?: IOException("No reachable DoT server address for $cleanServer")
    }

    companion object {
        const val DEFAULT_DOT_PORT = 853
        private const val DEFAULT_TIMEOUT_MS = 4_000
        private const val MAX_DNS_TCP_BYTES = 65_535
    }
}
