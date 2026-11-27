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
 * Reads an `rtp://host:port` multicast or unicast stream and strips the RTP headers, so the
 * MPEG-TS extractor sees a plain transport stream. `udp://` links are handled by Media3's
 * [UdpDataSource] through `DefaultDataSource`.
 */
internal class RtpMulticastDataSource(
    private val socketTimeoutMs: Int = UdpDataSource.DEFAULT_SOCKET_TIMEOUT_MILLIS,
    maxPacketSize: Int = MAX_PACKET_SIZE
) : BaseDataSource(/* isNetwork= */ true) {
    private val packetBuffer = ByteArray(maxPacketSize)
    private val packet = DatagramPacket(packetBuffer, 0, maxPacketSize)
    private var socket: DatagramSocket? = null
    private var multicastSocket: MulticastSocket? = null
    private var groupAddress: InetAddress? = null
    private var uri: Uri? = null
    private var opened = false
    private var payloadStart = 0
    private var payloadEnd = 0

    override fun open(dataSpec: DataSpec): Long {
        uri = dataSpec.uri
        val host = dataSpec.uri.host ?: throw IOException("RTP stream has no host")
        val port = dataSpec.uri.port.takeIf { it > 0 } ?: throw IOException("RTP stream has no port")
        transferInitializing(dataSpec)
        try {
            val address = InetAddress.getByName(host)
            val socketAddress = InetSocketAddress(address, port)
            socket = if (address.isMulticastAddress) {
                MulticastSocket(socketAddress).also { multicast ->
                    @Suppress("DEPRECATION")
                    multicast.joinGroup(address)
                    multicastSocket = multicast
                    groupAddress = address
                }
            } else {
                DatagramSocket(socketAddress)
            }
            socket?.soTimeout = socketTimeoutMs
        } catch (error: SecurityException) {
            throw IOException(error)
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
        socket?.close()
        socket = null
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

internal fun isRtpUri(uri: Uri): Boolean = uri.scheme.equals("rtp", ignoreCase = true)

/** Sends `rtp://` URIs to [RtpMulticastDataSource]; everything else goes to [upstream]. */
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
        private val transferListener: TransferListener? = null
    ) : DataSource.Factory {
        override fun createDataSource(): DataSource {
            val rtp = RtpMulticastDataSource()
            transferListener?.let(rtp::addTransferListener)
            return RtpRoutingDataSource(upstream.createDataSource(), rtp)
        }
    }
}
