package com.streamvault.data.network.dns

import com.streamvault.domain.network.PrivateDnsEndpoints
import java.io.IOException
import java.io.InterruptedIOException
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Dns
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response

/**
 * DNS-over-HTTPS (RFC 8484) client sending wire-format application/dns-message POSTs through an
 * isolated client whose own DNS uses [BootstrapDnsDefaults], so it never recurses into the app
 * resolver. The record types of one lookup are sent in parallel over the same pooled connection.
 */
internal class DoHClient(
    bootstrapDns: Dns = BootstrapDnsDefaults.create(),
    bootstrapClientOverride: OkHttpClient? = null,
    private val timeoutMs: Long = DEFAULT_TIMEOUT_MS
) {
    private val random = SecureRandom()
    private val client: OkHttpClient = bootstrapClientOverride ?: OkHttpClient.Builder()
        .dns(bootstrapDns)
        .connectTimeout(timeoutMs, TimeUnit.MILLISECONDS)
        .readTimeout(timeoutMs, TimeUnit.MILLISECONDS)
        .writeTimeout(timeoutMs, TimeUnit.MILLISECONDS)
        .callTimeout(timeoutMs, TimeUnit.MILLISECONDS)
        .retryOnConnectionFailure(false)
        .followRedirects(false)
        .followSslRedirects(false)
        .build()

    fun query(
        hostname: String,
        dohUrl: String,
        recordType: Int
    ): DnsWireCodec.DnsWireResponse = queryAll(hostname, dohUrl, listOf(recordType)).getValue(recordType)

    /**
     * Sends every record type at once and waits for all of them. Types that failed are missing from
     * the result; if all failed, the first error is thrown.
     */
    fun queryAll(
        hostname: String,
        dohUrl: String,
        recordTypes: List<Int>
    ): Map<Int, DnsWireCodec.DnsWireResponse> {
        val cleanUrl = dohUrl.trim()
        if (!PrivateDnsEndpoints.isValidDohUrl(cleanUrl)) throw IOException("DoH URL must be https://")
        require(recordTypes.isNotEmpty()) { "No record types requested" }

        val answers = ConcurrentHashMap<Int, DnsWireCodec.DnsWireResponse>()
        val errors = ConcurrentHashMap<Int, IOException>()
        val done = CountDownLatch(recordTypes.size)
        val calls = recordTypes.map { type ->
            val id = random.nextInt(0x10000)
            val request = Request.Builder()
                .url(cleanUrl)
                .header("Accept", DNS_MESSAGE_MEDIA_TYPE)
                .post(DnsWireCodec.encodeQuery(hostname, type, id).toRequestBody(DNS_MESSAGE_MEDIA_TYPE.toMediaType()))
                .build()
            client.newCall(request).also { call ->
                call.enqueue(object : Callback {
                    override fun onFailure(call: Call, e: IOException) {
                        errors[type] = e
                        done.countDown()
                    }

                    override fun onResponse(call: Call, response: Response) {
                        try {
                            answers[type] = decode(response, id)
                        } catch (e: IOException) {
                            errors[type] = e
                        } catch (e: RuntimeException) {
                            errors[type] = IOException("Unusable DoH response", e)
                        } finally {
                            done.countDown()
                        }
                    }
                })
            }
        }
        try {
            if (!done.await(timeoutMs + AWAIT_GRACE_MS, TimeUnit.MILLISECONDS)) {
                calls.forEach(Call::cancel)
            }
        } catch (e: InterruptedException) {
            calls.forEach(Call::cancel)
            Thread.currentThread().interrupt()
            throw InterruptedIOException("DoH lookup interrupted")
        }
        if (answers.isEmpty()) {
            throw errors.values.firstOrNull() ?: IOException("DoH lookup timed out")
        }
        return answers.toMap()
    }

    private fun decode(response: Response, id: Int): DnsWireCodec.DnsWireResponse = response.use {
        if (!it.isSuccessful) throw IOException("DoH endpoint returned HTTP ${it.code}")
        val body = it.body ?: throw IOException("Empty DoH response body")
        if (body.contentLength() > MAX_DNS_BYTES) throw IOException("DoH response too large")
        val bytes = body.source().let { source ->
            source.request(MAX_DNS_BYTES + 1L)
            if (source.buffer.size > MAX_DNS_BYTES) throw IOException("DoH response too large")
            source.buffer.readByteArray()
        }
        DnsWireCodec.decodeResponse(bytes, expectedId = id)
    }

    private companion object {
        const val DNS_MESSAGE_MEDIA_TYPE = "application/dns-message"
        const val DEFAULT_TIMEOUT_MS = 4_000L
        const val AWAIT_GRACE_MS = 500L
        const val MAX_DNS_BYTES = 65_535
    }
}
