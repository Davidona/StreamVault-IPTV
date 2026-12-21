package com.streamvault.player.playback

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import androidx.media3.datasource.UdpDataSource
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.MulticastSocket
import java.net.SocketTimeoutException

/**
 * Byte range of the payload inside one RTP datagram, or the whole datagram when it is not RTP.
 *
 * Many IPTV playlists label raw MPEG-TS multicast as `rtp://`, so a datagram that starts with the
 * TS sync byte (0x47) or does not carry RTP version 2 is passed through unchanged.
 */
internal fun rtpPayloadRange(packet: ByteArray, length: Int): IntRange {
    if (length <= 0) return IntRange.EMPTY
    val first = packet[0].toInt() and 0xFF
    if (first == TS_SYNC_BYTE || first ushr 6 != RTP_VERSION || length < RTP_FIXED_HEADER_SIZE) {
        return 0 until length
    }
    val csrcCount = first and 0x0F
    var headerSize = RTP_FIXED_HEADER_SIZE + csrcCount * 4
    if (first and 0x10 != 0) {
        if (length < headerSize + 4) return IntRange.EMPTY
        val extensionWords = ((packet[headerSize + 2].toInt() and 0xFF) shl 8) or
            (packet[headerSize + 3].toInt() and 0xFF)
        headerSize += 4 + extensionWords * 4
    }
    var end = length
    if (first and 0x20 != 0) {
        end -= packet[length - 1].toInt() and 0xFF
    }
    return if (headerSize >= end) IntRange.EMPTY else headerSize until end
}

private const val TS_SYNC_BYTE = 0x47
private const val RTP_VERSION = 2
private const val RTP_FIXED_HEADER_SIZE = 12

/**
 * Reads a `udp://` or `rtp://` multicast or unicast stream and strips any RTP headers, so the
 * MPEG-TS extractor sees a plain transport stream (raw TS datagrams pass through unchanged).
 *
 * Media3's `UdpDataSource` is not used for `udp://`: it resolves the playlist form `udp://@:port`
 * ("listen on every interface") to localhost, so it never receives a stream from the network.
 * While a multicast group is joined, [acquireMulticastLock] keeps Wi-Fi from filtering multicast.
 */
internal class RtpMulticastDataSource(
    private val socketTimeoutMs: Int = UdpDataSource.DEFAULT_SOCKET_TIMEOUT_MILLIS,
    maxPacketSize: Int = MAX_PACKET_SIZE,
    private val acquireMulticastLock: () -> (() -> Unit)? = { null },
    private val multicastSocketFactory: (InetSocketAddress) -> MulticastSocket = { MulticastSocket(it) }
) : BaseDataSource(/* isNetwork= */ true) {
    private val packetBuffer = ByteArray(maxPacketSize)
    private val packet = DatagramPacket(packetBuffer, 0, maxPacketSize)
    private var socket: DatagramSocket? = null
    private var multicastSocket: MulticastSocket? = null
    private var groupAddress: InetAddress? = null
    private var releaseMulticastLock: (() -> Unit)? = null
    private var uri: Uri? = null
    private var opened = false
    private var payloadStart = 0
    private var payloadEnd = 0

    override fun open(dataSpec: DataSpec): Long {
        uri = dataSpec.uri
        val port = dataSpec.uri.port.takeIf { it > 0 } ?: throw IOException("UDP stream has no port")
        transferInitializing(dataSpec)
        try {
            val socketAddress = datagramBindAddress(dataSpec.uri.host, port)
            val address = socketAddress.address
            if (address.isMulticastAddress) {
                releaseMulticastLock = acquireMulticastLock()
                val multicast = multicastSocketFactory(socketAddress)
                // Track the socket first so close() can release it if joining fails.
                socket = multicast
                multicastSocket = multicast
                @Suppress("DEPRECATION")
                multicast.joinGroup(address)
                groupAddress = address
            } else {
                socket = DatagramSocket(socketAddress)
            }
            socket?.soTimeout = socketTimeoutMs
        } catch (error: Throwable) {
            // open() failed, so the player will not call close(): release the socket and lock here.
            close()
            throw if (error is SecurityException) IOException(error) else error
        }
        opened = true
        transferStarted(dataSpec)
        return C.LENGTH_UNSET.toLong()
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        while (payloadStart >= payloadEnd) {
            val active = socket ?: throw IOException("RTP data source is not open")
            try {
                active.receive(packet)
            } catch (error: SocketTimeoutException) {
                throw IOException("RTP stream timed out", error)
            }
            val range = rtpPayloadRange(packetBuffer, packet.length)
            payloadStart = range.first
            payloadEnd = if (range.isEmpty()) range.first else range.last + 1
        }
        val count = minOf(length, payloadEnd - payloadStart)
        System.arraycopy(packetBuffer, payloadStart, buffer, offset, count)
        payloadStart += count
        bytesTransferred(count)
        return count
    }

    override fun getUri(): Uri? = uri

    override fun close() {
        uri = null
        val group = groupAddress
        if (group != null) {
            @Suppress("DEPRECATION")
            runCatching { multicastSocket?.leaveGroup(group) }
        }
        groupAddress = null
        multicastSocket = null
        runCatching { socket?.close() }
        socket = null
        releaseMulticastLock?.let { release -> runCatching { release() } }
        releaseMulticastLock = null
        payloadStart = 0
        payloadEnd = 0
        if (opened) {
            opened = false
            transferEnded()
        }
    }

    companion object {
        const val MAX_PACKET_SIZE = 2048
    }
}

internal fun isRtpUri(uri: Uri): Boolean =
    uri.scheme.equals("rtp", ignoreCase = true) || uri.scheme.equals("udp", ignoreCase = true)

/**
 * Local address to bind for a `udp://` / `rtp://` link. A missing host (`udp://@:1234`,
 * `udp://:1234`) means every interface; a multicast host binds the group so only its traffic
 * arrives; any other host is the local interface address to listen on.
 */
internal fun datagramBindAddress(host: String?, port: Int): InetSocketAddress {
    val trimmed = host?.trim()?.removePrefix("@").orEmpty()
    return if (trimmed.isEmpty()) {
        InetSocketAddress(port)
    } else {
        InetSocketAddress(InetAddress.getByName(trimmed), port)
    }
}

/** Sends `udp://` and `rtp://` URIs to [RtpMulticastDataSource]; everything else goes to [upstream]. */
internal class RtpRoutingDataSource(
    private val upstream: DataSource,
    private val rtp: DataSource = RtpMulticastDataSource()
) : DataSource {
    private var active: DataSource? = null

    override fun addTransferListener(transferListener: TransferListener) {
        upstream.addTransferListener(transferListener)
        rtp.addTransferListener(transferListener)
    }

    override fun open(dataSpec: DataSpec): Long {
        val source = if (isRtpUri(dataSpec.uri)) rtp else upstream
        active = source
        return source.open(dataSpec)
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int =
        (active ?: throw IOException("Data source is not open")).read(buffer, offset, length)

    override fun getUri(): Uri? = active?.uri

    override fun getResponseHeaders(): Map<String, List<String>> = active?.responseHeaders ?: emptyMap()

    override fun close() {
        val source = active
        active = null
        source?.close()
    }

    class Factory(
        private val upstream: DataSource.Factory,
        private val transferListener: TransferListener? = null,
        private val acquireMulticastLock: () -> (() -> Unit)? = { null }
    ) : DataSource.Factory {
        override fun createDataSource(): DataSource {
            val rtp = RtpMulticastDataSource(acquireMulticastLock = acquireMulticastLock)
            transferListener?.let(rtp::addTransferListener)
            return RtpRoutingDataSource(upstream.createDataSource(), rtp)
        }
    }
}

/**
 * Holds a Wi-Fi multicast lock so the radio delivers multicast datagrams; returns its release
 * function, or null when Wi-Fi is unavailable (wired Ethernet needs no lock).
 */
internal fun acquireWifiMulticastLock(context: android.content.Context): (() -> Unit)? {
    val wifi = context.applicationContext.getSystemService(android.content.Context.WIFI_SERVICE)
        as? android.net.wifi.WifiManager ?: return null
    return runCatching {
        val lock = wifi.createMulticastLock("StreamVault:udp").apply {
            setReferenceCounted(false)
            acquire()
        }
        val release: () -> Unit = { if (lock.isHeld) lock.release() }
        release
    }.getOrNull()
}
