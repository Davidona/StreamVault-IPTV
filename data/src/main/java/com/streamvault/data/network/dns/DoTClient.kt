package com.streamvault.data.network.dns

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.security.SecureRandom
import javax.net.ssl.HostnameVerifier
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SNIHostName
import javax.net.ssl.SSLPeerUnverifiedException
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory
import okhttp3.Dns

/**
 * DNS-over-TLS (RFC 7858) client on port 853.
 *
 * The TLS socket is layered over an already connected TCP socket and created with the server's
 * host name, so SNI carries that name (personal NextDNS/AdGuard servers identify the account by
 * it) and the certificate is checked against it rather than against the IP. All record types of
 * one lookup are pipelined over a single connection (RFC 7858 section 3.3), and every address
 * attempt shares one overall deadline.
 */
internal class DoTClient(
    private val bootstrapDns: Dns = BootstrapDnsDefaults.create(),
    private val socketFactoryProvider: () -> SSLSocketFactory = { SSLSocketFactory.getDefault() as SSLSocketFactory },
    private val hostnameVerifier: HostnameVerifier = HttpsURLConnection.getDefaultHostnameVerifier(),
    private val port: Int = DEFAULT_DOT_PORT,
    private val timeoutMs: Int = DEFAULT_TIMEOUT_MS,
    private val nowMs: () -> Long = { System.nanoTime() / 1_000_000L }
) {
    private val random = SecureRandom()

    fun query(
        hostname: String,
        serverHostname: String,
        recordType: Int
    ): DnsWireCodec.DnsWireResponse = queryAll(hostname, serverHostname, listOf(recordType)).getValue(recordType)

    /** Sends one query per record type over a single TLS connection and returns each answer by type. */
    fun queryAll(
        hostname: String,
        serverHostname: String,
        recordTypes: List<Int>
    ): Map<Int, DnsWireCodec.DnsWireResponse> {
        val cleanServer = serverHostname.trim().trimEnd('.')
        require(cleanServer.isNotEmpty()) { "DoT server hostname cannot be blank" }
        require(recordTypes.isNotEmpty()) { "No record types requested" }

        val deadline = nowMs() + timeoutMs
        val serverAddresses = bootstrapDns.lookup(cleanServer)
        var lastError: IOException? = null
        for (address in serverAddresses) {
            val remaining = (deadline - nowMs()).toInt()
            if (remaining <= 0) break
            try {
                return exchange(address, cleanServer, hostname, recordTypes, remaining)
            } catch (e: IOException) {
                lastError = e
            }
        }
        throw lastError ?: SocketTimeoutException("No reachable DoT server address for $cleanServer")
    }

    private fun exchange(
        address: InetAddress,
        serverHostname: String,
        hostname: String,
        recordTypes: List<Int>,
        budgetMs: Int
    ): Map<Int, DnsWireCodec.DnsWireResponse> {
        val tcp = Socket()
        try {
            tcp.soTimeout = budgetMs
            tcp.connect(InetSocketAddress(address, port), budgetMs)
            val tls = socketFactoryProvider().createSocket(tcp, serverHostname, port, true) as SSLSocket
            tls.use { socket ->
                socket.sslParameters = socket.sslParameters.apply {
                    endpointIdentificationAlgorithm = "HTTPS"
                    serverNames = listOf(SNIHostName(serverHostname))
                }
                socket.soTimeout = budgetMs
                socket.startHandshake()
                if (!hostnameVerifier.verify(serverHostname, socket.session)) {
                    throw SSLPeerUnverifiedException("DoT certificate does not match $serverHostname")
                }

                val pending = LinkedHashMap<Int, Int>() // transaction id -> record type
                val out = DataOutputStream(socket.getOutputStream().buffered())
                for (type in recordTypes) {
                    var id: Int
                    do { id = random.nextInt(0x10000) } while (id in pending)
                    pending[id] = type
                    val wire = DnsWireCodec.encodeQuery(hostname, type, id)
                    out.writeShort(wire.size)
                    out.write(wire)
                }
                out.flush()

                // Responses may arrive in any order; match them to queries by transaction id.
                val input = DataInputStream(socket.getInputStream())
                val answers = HashMap<Int, DnsWireCodec.DnsWireResponse>()
                while (pending.isNotEmpty()) {
                    val length = input.readUnsignedShort()
                    if (length !in MIN_DNS_BYTES..MAX_DNS_TCP_BYTES) {
                        throw IOException("Invalid DoT response length: $length")
                    }
                    val packet = ByteArray(length)
                    input.readFully(packet)
                    val id = DnsWireCodec.transactionIdOf(packet)
                    val type = pending.remove(id) ?: throw IOException("Unexpected DoT response id $id")
                    answers[type] = DnsWireCodec.decodeResponse(packet, expectedId = id)
                }
                return answers
            }
        } catch (e: IOException) {
            runCatching { tcp.close() }
            throw e
        } catch (e: RuntimeException) {
            // Malformed packets surface as IllegalStateException/IllegalArgumentException from the codec.
            runCatching { tcp.close() }
            throw IOException("Unusable DoT response from $serverHostname", e)
        }
    }

    companion object {
        const val DEFAULT_DOT_PORT = 853
        private const val DEFAULT_TIMEOUT_MS = 4_000
        private const val MIN_DNS_BYTES = 12
        private const val MAX_DNS_TCP_BYTES = 65_535
    }
}
