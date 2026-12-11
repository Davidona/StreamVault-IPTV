package com.streamvault.data.network.dns

import java.io.IOException
import java.security.SecureRandom
import java.util.concurrent.TimeUnit
import okhttp3.Dns
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * Pure-Kotlin DNS-over-HTTPS (RFC 8484) client sending wireformat application/dns-message POST
 * requests through an isolated bootstrap client to prevent circular DNS lookups.
 */
internal class DoHClient(
    bootstrapDns: Dns = BootstrapDnsDefaults.create(),
    bootstrapClientOverride: OkHttpClient? = null
) {
    private val random = SecureRandom()
    private val client: OkHttpClient = bootstrapClientOverride ?: OkHttpClient.Builder()
        .dns(bootstrapDns)
        .connectTimeout(4, TimeUnit.SECONDS)
        .readTimeout(4, TimeUnit.SECONDS)
        .writeTimeout(4, TimeUnit.SECONDS)
        .callTimeout(6, TimeUnit.SECONDS)
        .retryOnConnectionFailure(false)
        .followRedirects(false)
        .followSslRedirects(false)
        .build()

    fun query(
        hostname: String,
        dohUrl: String,
        recordType: Int
    ): DnsWireCodec.DnsWireResponse {
        val cleanUrl = dohUrl.trim()
        require(cleanUrl.startsWith("https://") || cleanUrl.startsWith("http://")) {
            "Invalid DoH URL scheme"
        }

        val queryBytes = DnsWireCodec.encodeQuery(hostname, recordType, random.nextInt(0x10000))
        val request = Request.Builder()
            .url(cleanUrl)
            .header("Accept", DNS_MESSAGE_MEDIA_TYPE)
            .post(queryBytes.toRequestBody(DNS_MESSAGE_MEDIA_TYPE.toMediaType()))
            .build()

        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                throw IOException("DoH endpoint returned HTTP ${response.code}")
            }
            val bodyBytes = response.body?.bytes() ?: throw IOException("Empty DoH response body")
            return DnsWireCodec.decodeResponse(bodyBytes)
        }
    }

    private companion object {
        const val DNS_MESSAGE_MEDIA_TYPE = "application/dns-message"
    }
}
