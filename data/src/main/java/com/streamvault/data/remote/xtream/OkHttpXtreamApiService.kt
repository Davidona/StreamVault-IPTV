package com.streamvault.data.remote.xtream

import android.util.Log
import com.google.gson.JsonParser
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import com.google.gson.stream.MalformedJsonException
import com.streamvault.data.remote.dto.XtreamAuthResponse
import com.streamvault.data.remote.dto.XtreamCategory
import com.streamvault.data.remote.dto.XtreamEpgResponse
import com.streamvault.data.remote.dto.XtreamLiveStreamRow
import com.streamvault.data.remote.dto.XtreamSeriesInfoResponse
import com.streamvault.data.remote.dto.XtreamSeriesItem
import com.streamvault.data.remote.dto.XtreamStream
import com.streamvault.data.remote.dto.XtreamVodInfoResponse
import com.streamvault.data.remote.NetworkTimeoutConfig
import com.streamvault.data.remote.http.HttpRequestProfile
import com.streamvault.data.remote.http.safeRequestIdentitySummary
import com.streamvault.data.remote.http.withRequestProfile
import java.io.IOException
import java.io.EOFException
import java.io.InputStream
import java.io.InputStreamReader
import java.io.PushbackInputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.decodeFromStream
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.SerializationException
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody
import java.net.URI
import java.nio.charset.Charset
import java.util.concurrent.TimeUnit.SECONDS
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

@OptIn(ExperimentalSerializationApi::class)
class OkHttpXtreamApiService(
    private val client: OkHttpClient,
    private val json: Json,
    private val defaultRequestProfile: HttpRequestProfile = HttpRequestProfile()
) : XtreamApiService {
    private companion object {
        const val TAG = "OkHttpXtreamApi"
        const val PREVIEW_INPUT_LIMIT = 512
        private val UTF8_BOM = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte())
        const val PREVIEW_OUTPUT_LIMIT = 140
        const val RESPONSE_BUDGET_HEADROOM_BYTES = 1L * 1024L * 1024L
        const val MAX_FULL_LIVE_CATALOG_BYTES = 96L * 1024L * 1024L
        const val MAX_FULL_VOD_CATALOG_BYTES = 80L * 1024L * 1024L
        // Streamed rows are handed off in batches, so the body size does not bound memory. Large
        // panels (200k+ movies) exceed 80 MB; failing there forces hundreds of category requests.
        const val MAX_STREAMED_FULL_VOD_CATALOG_BYTES = 256L * 1024L * 1024L
        const val MAX_STREAMED_FULL_SERIES_CATALOG_BYTES = 256L * 1024L * 1024L
        const val MAX_FULL_SERIES_CATALOG_BYTES = 100L * 1024L * 1024L
        const val MAX_PARTIAL_CATALOG_BYTES = 40L * 1024L * 1024L
        const val MAX_EPG_BYTES = 12L * 1024L * 1024L
    }

    private enum class RequestProfile {
        STANDARD,
        SEGMENTED_CATALOG,
        HEAVY_CATALOG
    }

    private data class EndpointDescriptor(
        val action: String?,
        val host: String?,
        val path: String?,
        val hint: String,
        val queryKeys: Set<String>
    )

    // Catalog bodies can reach hundreds of MB and URLs carry credentials; keep them out of the
    // shared HTTP disk cache. Built once so the connection pool and dispatcher stay shared.
    private val uncachedClient: OkHttpClient by lazy {
        client.newBuilder().cache(null).build()
    }

    private val heavyCatalogClient: OkHttpClient by lazy {
        uncachedClient.newBuilder()
            .readTimeout(NetworkTimeoutConfig.XTREAM_HEAVY_READ_TIMEOUT_SECONDS, SECONDS)
            .writeTimeout(NetworkTimeoutConfig.XTREAM_HEAVY_WRITE_TIMEOUT_SECONDS, SECONDS)
            .callTimeout(NetworkTimeoutConfig.XTREAM_HEAVY_CALL_TIMEOUT_SECONDS, SECONDS)
            .build()
    }

    private val segmentedCatalogClient: OkHttpClient by lazy {
        uncachedClient.newBuilder()
            .readTimeout(NetworkTimeoutConfig.XTREAM_SEGMENTED_READ_TIMEOUT_SECONDS, SECONDS)
            .writeTimeout(NetworkTimeoutConfig.XTREAM_SEGMENTED_WRITE_TIMEOUT_SECONDS, SECONDS)
            .callTimeout(NetworkTimeoutConfig.XTREAM_SEGMENTED_CALL_TIMEOUT_SECONDS, SECONDS)
            .build()
    }

    override suspend fun authenticate(
        endpoint: String,
        requestProfile: HttpRequestProfile
    ): XtreamAuthResponse = get(endpoint, requestProfile = requestProfile)

    override suspend fun getLiveCategories(
        endpoint: String,
        requestProfile: HttpRequestProfile
    ): List<XtreamCategory> = get(endpoint, requestProfile = requestProfile, emptyBody = "[]")

    override suspend fun getLiveStreams(
        endpoint: String,
        requestProfile: HttpRequestProfile
    ): List<XtreamStream> = get(endpoint, RequestProfile.HEAVY_CATALOG, requestProfile, emptyBody = "[]")

    override suspend fun getVodCategories(
        endpoint: String,
        requestProfile: HttpRequestProfile
    ): List<XtreamCategory> = get(endpoint, requestProfile = requestProfile, emptyBody = "[]")

    override suspend fun getVodStreams(
        endpoint: String,
        requestProfile: HttpRequestProfile
    ): List<XtreamStream> = get(endpoint, RequestProfile.HEAVY_CATALOG, requestProfile, emptyBody = "[]")

    override suspend fun streamVodStreams(
        endpoint: String,
        requestProfile: HttpRequestProfile,
        onItem: suspend (XtreamStream) -> Unit
    ): Int =
        streamArray(
            endpoint = endpoint,
            profile = RequestProfile.HEAVY_CATALOG,
            requestProfile = requestProfile,
            deserializer = XtreamStream.serializer(),
            onItem = onItem
        )

    suspend fun streamLiveStreams(
        endpoint: String,
        requestProfile: HttpRequestProfile = HttpRequestProfile(),
        onItem: suspend (XtreamStream) -> Unit
    ): Int =
        streamArray(
            endpoint = endpoint,
            profile = RequestProfile.HEAVY_CATALOG,
            requestProfile = requestProfile,
            deserializer = XtreamStream.serializer(),
            onItem = onItem
        )

    suspend fun streamLiveStreamRows(
        endpoint: String,
        requestProfile: HttpRequestProfile = HttpRequestProfile(),
        onItem: suspend (XtreamLiveStreamRow) -> Unit
    ): Int =
        streamArray(
            endpoint = endpoint,
            profile = RequestProfile.HEAVY_CATALOG,
            requestProfile = requestProfile,
            deserializer = XtreamLiveStreamRow.serializer(),
            readItem = { XtreamLiveRowReader.read(it, json.configuration.ignoreUnknownKeys) },
            onItem = onItem
        )

    override suspend fun getVodInfo(
        endpoint: String,
        requestProfile: HttpRequestProfile
    ): XtreamVodInfoResponse = get(endpoint, requestProfile = requestProfile)

    override suspend fun getSeriesCategories(
        endpoint: String,
        requestProfile: HttpRequestProfile
    ): List<XtreamCategory> = get(endpoint, requestProfile = requestProfile, emptyBody = "[]")

    override suspend fun getSeriesList(
        endpoint: String,
        requestProfile: HttpRequestProfile
    ): List<XtreamSeriesItem> = get(endpoint, RequestProfile.HEAVY_CATALOG, requestProfile, emptyBody = "[]")

    override suspend fun streamSeriesList(
        endpoint: String,
        requestProfile: HttpRequestProfile,
        onItem: suspend (XtreamSeriesItem) -> Unit
    ): Int =
        streamArray(
            endpoint = endpoint,
            profile = RequestProfile.HEAVY_CATALOG,
            requestProfile = requestProfile,
            deserializer = XtreamSeriesItem.serializer(),
            onItem = onItem
        )

    override suspend fun getSeriesInfo(
        endpoint: String,
        requestProfile: HttpRequestProfile
    ): XtreamSeriesInfoResponse = get(endpoint, requestProfile = requestProfile)

    override suspend fun getShortEpg(
        endpoint: String,
        requestProfile: HttpRequestProfile
    ): XtreamEpgResponse = get(endpoint, requestProfile = requestProfile, emptyBody = "{}")

    override suspend fun getFullEpg(
        endpoint: String,
        requestProfile: HttpRequestProfile
    ): XtreamEpgResponse = get(endpoint, requestProfile = requestProfile, emptyBody = "{}")

    private suspend inline fun <reified T> get(
        endpoint: String,
        profile: RequestProfile = RequestProfile.STANDARD,
        requestProfile: HttpRequestProfile = HttpRequestProfile(),
        emptyBody: String? = null
    ): T = withContext(Dispatchers.IO) {
        val descriptor = describeEndpoint(endpoint)
        val effectiveProfile = requestProfileFor(descriptor, profile)
        val effectiveRequestProfile = requestProfile.mergedWithDefaults(defaultRequestProfile)
        val request = Request.Builder()
            .url(endpoint)
            .get()
            .build()
            .withRequestProfile(effectiveRequestProfile)
        try {
            val call = clientFor(effectiveProfile).newCall(request)
            withCancellableResponse(call) { response ->
                if (!response.isSuccessful) {
                    val message = "HTTP ${response.code}"
                    Log.w(
                        TAG,
                        "Xtream request failed for ${descriptor.hint} (${response.request.safeRequestIdentitySummary(effectiveRequestProfile)}): $message"
                    )
                    when (response.code) {
                        401 -> throw XtreamAuthenticationException(response.code, message)
                        403 -> {
                            if (descriptor.action.isNullOrBlank()) {
                                throw XtreamAuthenticationException(response.code, message)
                            }
                            throw XtreamRequestException(response.code, message)
                        }
                        in 500..599, 429 -> throw XtreamNetworkException(message, statusCode = response.code, retryAfterMs = parseXtreamRetryAfter(response.header("Retry-After")))
                        else -> throw XtreamRequestException(response.code, message)
                    }
                }
                val body = response.body
                    ?: throw XtreamParsingException("Empty response body from ${descriptor.hint}")
                decodeBodyBounded(
                    body = body,
                    descriptor = descriptor,
                    contentType = response.header("Content-Type"),
                    maxBytes = responseBudgetFor(descriptor),
                    emptyBody = emptyBody
                )
            }
        } catch (e: XtreamApiException) {
            throw e
        } catch (e: IOException) {
            currentCoroutineContext().ensureActive()
            if (e is XtreamNetworkException) throw e
            Log.w(
                TAG,
                "Xtream request network failure for ${descriptor.hint} (${request.safeRequestIdentitySummary(effectiveRequestProfile)}): ${XtreamUrlFactory.sanitizeLogMessage(e.message ?: "Network request failed")}"
            )
            throw XtreamNetworkException(XtreamUrlFactory.sanitizeLogMessage(e.message ?: "Network request failed"), e)
        }
    }

    private fun clientFor(profile: RequestProfile): OkHttpClient = when (profile) {
        RequestProfile.STANDARD -> uncachedClient
        RequestProfile.SEGMENTED_CATALOG -> segmentedCatalogClient
        RequestProfile.HEAVY_CATALOG -> heavyCatalogClient
    }

    private fun requestProfileFor(
        descriptor: EndpointDescriptor,
        requestedProfile: RequestProfile
    ): RequestProfile {
        return when {
            requestedProfile == RequestProfile.HEAVY_CATALOG && isSegmentedCatalogRequest(descriptor) ->
                RequestProfile.SEGMENTED_CATALOG
            else -> requestedProfile
        }
    }

    private fun describeEndpoint(endpoint: String): EndpointDescriptor {
        val uri = runCatching { URI(endpoint) }.getOrNull()
        val queryParams = uri?.rawQuery
            ?.split('&')
            ?.mapNotNull { token ->
                val key = token.substringBefore('=', "").trim()
                if (key.isBlank()) null else key.lowercase() to token.substringAfter('=', "")
            }
            .orEmpty()
        val action = queryParams
            .firstOrNull { (key, _) -> key == "action" }
            ?.second
            ?.takeIf { it.isNotBlank() }
        val host = uri?.host
        val path = uri?.path?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
        val hint = buildString {
            append(host ?: "<unknown-host>")
            if (!path.isNullOrBlank()) append("/").append(path)
            if (!action.isNullOrBlank()) append("?action=").append(action)
        }
        return EndpointDescriptor(
            action = action,
            host = host,
            path = path,
            hint = XtreamUrlFactory.sanitizeLogMessage(hint),
            queryKeys = queryParams.mapTo(linkedSetOf()) { (key, _) -> key }
        )
    }

    private fun responseBudgetFor(descriptor: EndpointDescriptor): Long? {
        val action = descriptor.action?.lowercase().orEmpty()
        val isSegmentedCatalogRequest = isSegmentedCatalogRequest(descriptor)
        return when {
            (action == "get_live_streams" || action == "get_vod_streams" || action == "get_series") &&
                isSegmentedCatalogRequest -> MAX_PARTIAL_CATALOG_BYTES
            action == "get_live_streams" -> MAX_FULL_LIVE_CATALOG_BYTES
            action == "get_vod_streams" -> MAX_FULL_VOD_CATALOG_BYTES
            action == "get_series" -> MAX_FULL_SERIES_CATALOG_BYTES
            action == "get_short_epg" || action == "get_simple_data_table" -> MAX_EPG_BYTES
            else -> null
        }
    }

    /** Budget for [streamArray]: rows are not retained, so full VOD/series streams may be larger. */
    private fun streamedResponseBudgetFor(descriptor: EndpointDescriptor): Long? {
        if (isSegmentedCatalogRequest(descriptor)) return responseBudgetFor(descriptor)
        return when (descriptor.action?.lowercase().orEmpty()) {
            "get_vod_streams" -> MAX_STREAMED_FULL_VOD_CATALOG_BYTES
            "get_series" -> MAX_STREAMED_FULL_SERIES_CATALOG_BYTES
            else -> responseBudgetFor(descriptor)
        }
    }

    private fun isSegmentedCatalogRequest(descriptor: EndpointDescriptor): Boolean {
        val queryKeys = descriptor.queryKeys
        return queryKeys.any { key ->
            key == "category_id" || key == "page" || key == "offset" || key == "items_per_page" || key == "limit"
        }
    }

    private suspend fun <T> streamArray(
        endpoint: String,
        profile: RequestProfile,
        requestProfile: HttpRequestProfile,
        deserializer: DeserializationStrategy<T>,
        readItem: ((JsonReader) -> T)? = null,
        onItem: suspend (T) -> Unit
    ): Int = withContext(Dispatchers.IO) {
        val descriptor = describeEndpoint(endpoint)
        val timingEnabled = descriptor.action == "get_live_streams"
        val startedNanos = if (timingEnabled) System.nanoTime() else 0L
        var callbackNanos = 0L
        var emittedRows = 0
        var completed = false
        val effectiveProfile = requestProfileFor(descriptor, profile)
        val effectiveRequestProfile = requestProfile.mergedWithDefaults(defaultRequestProfile)
        val request = Request.Builder()
            .url(endpoint)
            .get()
            .build()
            .withRequestProfile(effectiveRequestProfile)
        try {
            val call = clientFor(effectiveProfile).newCall(request)
            withCancellableResponse(call) { response ->
                if (!response.isSuccessful) {
                    val message = "HTTP ${response.code}"
                    Log.w(
                        TAG,
                        "Xtream streamed request failed for ${descriptor.hint} (${response.request.safeRequestIdentitySummary(effectiveRequestProfile)}): $message"
                    )
                    when (response.code) {
                        401 -> throw XtreamAuthenticationException(response.code, message)
                        403 -> {
                            if (descriptor.action.isNullOrBlank()) {
                                throw XtreamAuthenticationException(response.code, message)
                            }
                            throw XtreamRequestException(response.code, message)
                        }
                        in 500..599, 429 -> throw XtreamNetworkException(message, statusCode = response.code, retryAfterMs = parseXtreamRetryAfter(response.header("Retry-After")))
                        else -> throw XtreamRequestException(response.code, message)
                    }
                }
                val body = response.body
                    ?: throw XtreamParsingException("Empty response body from ${descriptor.hint}")
                streamBodyBounded(
                    body = body,
                    descriptor = descriptor,
                    contentType = response.header("Content-Type"),
                    maxBytes = streamedResponseBudgetFor(descriptor),
                    deserializer = deserializer,
                    readItem = readItem,
                    onItem = if (timingEnabled) { item ->
                        val callbackStart = System.nanoTime()
                        try {
                            onItem(item)
                            emittedRows++
                            Unit
                        } finally {
                            callbackNanos += System.nanoTime() - callbackStart
                        }
                    } else onItem
                ).also { completed = true }
            }
        } catch (e: XtreamApiException) {
            // A cancelled call closes the socket mid-read; never let that surface as a parsing failure.
            currentCoroutineContext().ensureActive()
            throw e
        } catch (e: EOFException) {
            currentCoroutineContext().ensureActive()
            throw XtreamParsingException("Incomplete JSON array from ${descriptor.hint}", e)
        } catch (e: MalformedJsonException) {
            currentCoroutineContext().ensureActive()
            throw XtreamParsingException("Malformed JSON array from ${descriptor.hint}", e)
        } catch (e: IOException) {
            currentCoroutineContext().ensureActive()
            if (e is XtreamNetworkException) throw e
            Log.w(
                TAG,
                "Xtream streamed request network failure for ${descriptor.hint} (${request.safeRequestIdentitySummary(effectiveRequestProfile)}): ${XtreamUrlFactory.sanitizeLogMessage(e.message ?: "Network request failed")}"
            )
            throw XtreamNetworkException(XtreamUrlFactory.sanitizeLogMessage(e.message ?: "Network request failed"), e)
        } finally {
            if (timingEnabled) {
                // Wall time includes network waits and decoding; callback time
                // includes downstream mapping/staging. Neither is CPU time.
                Log.i("XtreamSyncTiming", "phase=live-response elapsed_ms=${(System.nanoTime() - startedNanos) / 1_000_000} callback_ms=${callbackNanos / 1_000_000} rows=$emittedRows completed=$completed")
            }
        }
    }

    private suspend fun <T> withCancellableResponse(call: Call, block: suspend (Response) -> T): T = coroutineScope {
        // Cancellation stays connected while a response body is being read.
        val watcher = launch(Dispatchers.Default, start = CoroutineStart.UNDISPATCHED) {
            try { awaitCancellation() } finally { call.cancel() }
        }
        try {
            executeCancellable(call).use { block(it) }
        } finally {
            watcher.cancel()
        }
    }

    private suspend fun executeCancellable(call: Call) = suspendCancellableCoroutine { continuation ->
        continuation.invokeOnCancellation {
            call.cancel()
        }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (continuation.isActive) {
                    continuation.resumeWithException(e)
                }
            }

            override fun onResponse(call: Call, response: Response) {
                if (continuation.isActive) {
                    continuation.resume(response) { _, deliveredResponse, _ -> deliveredResponse.close() }
                } else {
                    response.close()
                }
            }
        })
    }

    private inline fun <reified T> decodeBodyBounded(
        body: ResponseBody,
        descriptor: EndpointDescriptor,
        contentType: String?,
        maxBytes: Long?,
        emptyBody: String? = null
    ): T {
        val effectiveMaxBytes = maxBytes?.plus(RESPONSE_BUDGET_HEADROOM_BYTES)
        val announcedLength = body.contentLength()
        if (effectiveMaxBytes != null && announcedLength > effectiveMaxBytes) {
            throw XtreamResponseTooLargeException(
                hint = descriptor.hint,
                observedBytes = announcedLength,
                maxAllowedBytes = effectiveMaxBytes
            )
        }

        val charset = body.contentType()?.charset(Charsets.UTF_8) ?: Charsets.UTF_8
        val input = PushbackInputStream(
            BoundedInputStream(
                delegate = body.byteStream(),
                descriptor = descriptor,
                maxAllowedBytes = effectiveMaxBytes
            ),
            PREVIEW_INPUT_LIMIT
        )
        input.use { stream ->
            val rawPreviewBytes = readPreviewBytes(stream)
            // Some panels prepend a UTF-8 BOM; neither JSON decoder accepts it, so drop it here.
            val previewBytes = stripUtf8Bom(rawPreviewBytes)
            if (previewBytes.isEmpty()) {
                throw XtreamParsingException("Empty response body from ${descriptor.hint}")
            }
            val preview = previewBytes.toString(charset)
            if (emptyBody != null && isEmptyLiteralBody(preview)) {
                // Older panels answer "no data" with a bare null/false for list and EPG endpoints.
                return json.decodeFromString<T>(emptyBody)
            }
            inspectResponseShape(
                body = preview,
                contentType = contentType,
                descriptor = descriptor
            )?.let { throw it }
            stream.unread(previewBytes)
            while (true) {
                return try {
                    if (charset == Charsets.UTF_8) {
                        json.decodeFromStream<T>(stream)
                    } else {
                        // decodeFromStream is UTF-8 only; honour the declared charset (e.g. Latin-1 panels).
                        json.decodeFromString<T>(InputStreamReader(stream, charset).readText())
                    }
                } catch (e: SerializationException) {
                    throw XtreamParsingException(
                        "Malformed JSON from ${descriptor.hint}${sanitizedPreview(preview)?.let { " (preview=$it)" } ?: ""}",
                        e
                    )
                }
            }
        }
    }

    private suspend fun <T> streamBodyBounded(
        body: ResponseBody,
        descriptor: EndpointDescriptor,
        contentType: String?,
        maxBytes: Long?,
        deserializer: DeserializationStrategy<T>,
        readItem: ((JsonReader) -> T)?,
        onItem: suspend (T) -> Unit
    ): Int {
        val effectiveMaxBytes = maxBytes?.plus(RESPONSE_BUDGET_HEADROOM_BYTES)
        val announcedLength = body.contentLength()
        if (effectiveMaxBytes != null && announcedLength > effectiveMaxBytes) {
            throw XtreamResponseTooLargeException(
                hint = descriptor.hint,
                observedBytes = announcedLength,
                maxAllowedBytes = effectiveMaxBytes
            )
        }

        val charset = body.contentType()?.charset(Charsets.UTF_8) ?: Charsets.UTF_8
        val input = PushbackInputStream(
            BoundedInputStream(
                delegate = body.byteStream(),
                descriptor = descriptor,
                maxAllowedBytes = effectiveMaxBytes
            ),
            PREVIEW_INPUT_LIMIT
        )
        input.use { stream ->
            val rawPreviewBytes = readPreviewBytes(stream)
            // Some panels prepend a UTF-8 BOM; neither JSON decoder accepts it, so drop it here.
            val previewBytes = stripUtf8Bom(rawPreviewBytes)
            if (previewBytes.isEmpty()) {
                throw XtreamParsingException("Empty response body from ${descriptor.hint}")
            }
            val preview = previewBytes.toString(charset)
            // Older panels answer an empty catalog with a bare null/false; the shape check below
            // would reject it as non-JSON before the JSON null branch is reached.
            if (isEmptyLiteralBody(preview)) return 0
            inspectResponseShape(
                body = preview,
                contentType = contentType,
                descriptor = descriptor
            )?.let { throw it }
            stream.unread(previewBytes)

            val rowBudget = if (descriptor.action == "get_live_streams") {
                XtreamLiveRowBudgetReader(InputStreamReader(stream, charset))
            } else null
            val reader = JsonReader(rowBudget ?: InputStreamReader(stream, charset))
            reader.isLenient = true
            return when (reader.peek()) {
                JsonToken.BEGIN_ARRAY -> {
                    var emittedCount = 0
                    reader.beginArray()
                    while (reader.hasNext()) {
                        currentCoroutineContext().ensureActive()
                        rowBudget?.beginRow()
                        val item = try {
                            if (readItem != null) readItem(reader) else {
                                val element = JsonParser.parseReader(reader)
                                json.decodeFromString(deserializer, element.toString())
                            }
                        } catch (e: XtreamLiveRowTooLargeException) {
                            throw e
                        } catch (e: RuntimeException) {
                            // Gson wraps socket IOExceptions in JsonIOException. Hand real transport
                            // failures back to the outer IOException handler so they are classified
                            // as retryable network errors (or cancellation) rather than parsing.
                            val transportFailure = generateSequence<Throwable>(e) { it.cause }
                                .firstOrNull { it is IOException && it !is EOFException && it !is MalformedJsonException }
                            if (transportFailure != null) throw transportFailure
                            throw XtreamParsingException(
                                "Malformed JSON from ${descriptor.hint}${sanitizedPreview(preview)?.let { " (preview=$it)" } ?: ""}",
                                e
                            )
                        } finally {
                            rowBudget?.endRow()
                        }
                        onItem(item)
                        emittedCount++
                    }
                    reader.endArray()
                    if (reader.peek() != JsonToken.END_DOCUMENT) {
                        throw XtreamParsingException("Trailing data after JSON array from ${descriptor.hint}")
                    }
                    emittedCount
                }
                JsonToken.NULL -> {
                    reader.nextNull()
                    if (reader.peek() != JsonToken.END_DOCUMENT) {
                        throw XtreamParsingException("Trailing data after JSON null from ${descriptor.hint}")
                    }
                    0
                }
                else -> throw XtreamParsingException(
                    "Expected JSON array from ${descriptor.hint}${sanitizedPreview(preview)?.let { " (preview=$it)" } ?: ""}"
                )
            }
        }
    }

    private fun stripUtf8Bom(bytes: ByteArray): ByteArray =
        if (bytes.size >= UTF8_BOM.size && UTF8_BOM.indices.all { bytes[it] == UTF8_BOM[it] }) {
            bytes.copyOfRange(UTF8_BOM.size, bytes.size)
        } else {
            bytes
        }

    private fun readPreviewBytes(input: InputStream): ByteArray {
        val buffer = ByteArray(PREVIEW_INPUT_LIMIT)
        var totalRead = 0
        while (totalRead < PREVIEW_INPUT_LIMIT) {
            val read = input.read(buffer, totalRead, PREVIEW_INPUT_LIMIT - totalRead)
            if (read == -1) break
            totalRead += read
        }
        return if (totalRead == buffer.size) buffer else buffer.copyOf(totalRead)
    }

    private class BoundedInputStream(
        private val delegate: InputStream,
        private val descriptor: EndpointDescriptor,
        private val maxAllowedBytes: Long?
    ) : InputStream() {
        private var totalBytesRead = 0L

        override fun read(): Int {
            val value = delegate.read()
            if (value != -1) {
                recordBytesRead(1)
            }
            return value
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            val read = delegate.read(b, off, len)
            if (read > 0) {
                recordBytesRead(read.toLong())
            }
            return read
        }

        override fun close() {
            delegate.close()
        }

        private fun recordBytesRead(bytesRead: Long) {
            totalBytesRead += bytesRead
            val limit = maxAllowedBytes ?: return
            if (totalBytesRead > limit) {
                throw XtreamResponseTooLargeException(
                    hint = descriptor.hint,
                    observedBytes = totalBytesRead,
                    maxAllowedBytes = limit
                )
            }
        }
    }

    private fun isEmptyLiteralBody(body: String): Boolean {
        val trimmed = body.removePrefix("\uFEFF").trim()
        return trimmed == "null" || trimmed == "false"
    }

    private fun inspectResponseShape(
        body: String,
        contentType: String?,
        descriptor: EndpointDescriptor
    ): XtreamParsingException? {
        val trimmed = body.removePrefix("\uFEFF").trimStart()
        val normalizedContentType = contentType?.lowercase().orEmpty()
        val preview = sanitizedPreview(body)
        val previewSuffix = if (preview != null) " (preview=$preview)" else ""
        return when {
            trimmed.isBlank() ->
                XtreamParsingException("Blank response body from ${descriptor.hint}")
            // Sniff the body first: many panels send valid JSON labelled text/html.
            trimmed.startsWith("{") || trimmed.startsWith("[") -> null
            normalizedContentType.contains("html") ||
                trimmed.startsWith("<!doctype html", ignoreCase = true) ||
                trimmed.startsWith("<html", ignoreCase = true) ||
                trimmed.contains("<body", ignoreCase = true) ||
                trimmed.contains("</html>", ignoreCase = true) ->
                XtreamParsingException("HTML error page returned from ${descriptor.hint}$previewSuffix")
            trimmed.startsWith("<") ->
                XtreamParsingException("Markup/non-JSON response returned from ${descriptor.hint}$previewSuffix")
            else ->
                XtreamParsingException("Non-JSON text response returned from ${descriptor.hint}$previewSuffix")
        }
    }

    private fun sanitizedPreview(body: String): String? {
        val boundedInput = body
            .take(PREVIEW_INPUT_LIMIT)
            .replace(Regex("\\s+"), " ")
            .trim()
        return boundedInput
            .takeIf { it.isNotEmpty() }
            ?.take(PREVIEW_OUTPUT_LIMIT)
            ?.let(XtreamUrlFactory::sanitizeLogMessage)
    }
}
