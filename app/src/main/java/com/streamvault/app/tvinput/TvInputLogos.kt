package com.streamvault.app.tvinput

import android.annotation.SuppressLint
import android.content.Context
import android.media.tv.TvContract
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.InputStream
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

internal const val TV_LOGO_MAX_BYTES = 512 * 1024
internal const val TV_LOGO_MAX_PER_RUN = 300
private const val TV_LOGO_CONCURRENCY = 4
/** Logos downloaded between two saves of the record, so an interrupted run keeps its progress. */
private const val TV_LOGO_SAVE_EVERY = 20
/** Overall budget of one logo run; the remaining logos are picked up by the next sync. */
internal const val TV_LOGO_DEADLINE_MS = 90_000L
private const val TV_LOGO_RECORD_FILE = "tv_input_logos.tsv"
private const val TAG = "TvInputLogos"
private const val MILLIS_PER_DAY = 24L * 60L * 60L * 1000L

/**
 * What was already exported as a channel logo: channel key to the hash of the logo URL.
 * A failed download is remembered for the current day only (`!hash@day`), so a dead logo URL
 * is not requested again on every sync but is retried later.
 */
internal class TvLogoRecord(entries: Map<String, String> = emptyMap()) {
    private val map = LinkedHashMap(entries)

    val size: Int get() = map.size

    fun needsDownload(key: String, urlHash: String, rowInserted: Boolean, today: Long): Boolean {
        if (rowInserted) return true
        val value = map[key] ?: return true
        if (value == urlHash) return false
        if (value.startsWith("!$urlHash@")) {
            return value.substringAfterLast('@').toLongOrNull() != today
        }
        return true
    }

    fun recordSuccess(key: String, urlHash: String) {
        map[key] = urlHash
    }

    fun recordFailure(key: String, urlHash: String, today: Long) {
        map[key] = "!$urlHash@$today"
    }

    /** Forgets channels that are no longer exported. */
    fun retainOnly(keys: Set<String>) {
        map.keys.retainAll(keys)
    }

    fun serialize(): String = map.entries.joinToString("\n") { "${it.key}\t${it.value}" }

    companion object {
        fun parse(text: String): TvLogoRecord = TvLogoRecord(
            text.lineSequence().mapNotNull { line ->
                val tab = line.indexOf('\t')
                if (tab <= 0 || tab == line.length - 1) null else line.substring(0, tab) to line.substring(tab + 1)
            }.toMap()
        )
    }
}

internal fun isHttpLogoUrl(url: String?): Boolean {
    val value = url?.trim().orEmpty()
    return value.startsWith("http://", ignoreCase = true) || value.startsWith("https://", ignoreCase = true)
}

/** TvProvider stores bitmaps; markup, text and vector formats are not decodable there. */
internal fun isAcceptableLogoContentType(contentType: String?): Boolean {
    val type = contentType?.substringBefore(';')?.trim()?.lowercase().orEmpty()
    if (type.isEmpty()) return true
    if (type == "image/svg+xml") return false
    return type.startsWith("image/") || type == "application/octet-stream" || type == "binary/octet-stream"
}

/** Reads at most [maxBytes] bytes; null when the stream is bigger (so a huge logo is never held in memory). */
internal fun readCapped(input: InputStream, maxBytes: Int): ByteArray? {
    val out = java.io.ByteArrayOutputStream()
    val buffer = ByteArray(8 * 1024)
    var total = 0
    while (true) {
        val read = input.read(buffer)
        if (read < 0) break
        total += read
        if (total > maxBytes) return null
        out.write(buffer, 0, read)
    }
    return out.toByteArray().takeIf { it.isNotEmpty() }
}

internal fun tvLogoUrlHash(url: String): String =
    MessageDigest.getInstance("SHA-256")
        .digest(url.trim().toByteArray(Charsets.UTF_8))
        .take(8)
        .joinToString("") { byte -> "%02x".format(byte) }

/** Pending logo for one exported channel. */
internal data class TvLogoRequest(val channelKey: String, val url: String, val urlHash: String)

/** Where a [TvLogoRun] downloads logos to and persists its record. */
internal interface TvLogoSink {
    suspend fun exportLogo(url: String, channelRowId: Long): Boolean
    suspend fun saveRecord(record: TvLogoRecord)
}

/**
 * Collects, during the channel pass, which logos need exporting (new rows, or the logo URL changed
 * since the last export), then downloads and writes them once the TvProvider row ids are known.
 */
internal class TvLogoRun(
    private val publisher: TvLogoSink,
    private val record: TvLogoRecord,
    private val now: Long = System.currentTimeMillis(),
    private val log: (String) -> Unit = { Log.i(TAG, it) }
) {
    private val today = now / MILLIS_PER_DAY
    private val seen = HashSet<String>()
    private val pending = ArrayList<TvLogoRequest>()

    fun consider(channelKey: String, logoUrl: String?, rowInserted: Boolean) {
        seen += channelKey
        if (!isHttpLogoUrl(logoUrl)) return
        val url = logoUrl!!.trim()
        val hash = tvLogoUrlHash(url)
        if (record.needsDownload(channelKey, hash, rowInserted, today)) {
            pending += TvLogoRequest(channelKey, url, hash)
        }
    }

    /**
     * Never throws except for cancellation: a logo problem must not fail the export. Downloads in
     * small batches, saves the record after each one and stops at [deadlineMs], so a dead logo
     * host costs a bounded amount of time and finished logos are not downloaded again.
     */
    suspend fun publish(rowIdsByKey: Map<String, Long>, deadlineMs: Long = TV_LOGO_DEADLINE_MS) {
        try {
            record.retainOnly(seen)
            val batch = pending.filter { it.channelKey in rowIdsByKey }.take(TV_LOGO_MAX_PER_RUN)
            val gate = Semaphore(TV_LOGO_CONCURRENCY)
            var ok = 0
            var failed = 0
            val finished = withTimeoutOrNull(deadlineMs) {
                batch.chunked(TV_LOGO_SAVE_EVERY).forEach { chunk ->
                    coroutineScope {
                        chunk.map { request ->
                            async(Dispatchers.IO) {
                                gate.withPermit {
                                    val rowId = rowIdsByKey.getValue(request.channelKey)
                                    publisher.exportLogo(request.url, rowId)
                                }
                            }
                        }.awaitAll().forEachIndexed { index, success ->
                            val request = chunk[index]
                            if (success) {
                                ok++
                                record.recordSuccess(request.channelKey, request.urlHash)
                            } else {
                                failed++
                                record.recordFailure(request.channelKey, request.urlHash, today)
                            }
                        }
                    }
                    publisher.saveRecord(record)
                }
                true
            } != null
            // Also persists the pruned record when nothing was downloaded.
            publisher.saveRecord(record)
            log(
                "TV input logos exported=$ok failed=$failed deferred=${pending.size - ok - failed} " +
                    "deadlineHit=${!finished}"
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Log.w(TAG, "TV input logo export failed (${error.javaClass.simpleName})")
        }
    }
}

/** Downloads channel logos with the app's HTTP client (size capped, short timeouts) into TvProvider. */
internal class TvInputLogoPublisher(
    private val context: Context,
    okHttpClient: OkHttpClient
) : TvLogoSink {
    private val client: OkHttpClient = okHttpClient.newBuilder()
        .cache(null)
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .callTimeout(15, TimeUnit.SECONDS)
        .build()

    private val recordFile: File get() = File(context.noBackupFilesDir, TV_LOGO_RECORD_FILE)

    suspend fun newRun(): TvLogoRun = TvLogoRun(this, loadRecord())

    private suspend fun loadRecord(): TvLogoRecord = withContext(Dispatchers.IO) {
        try {
            recordFile.takeIf { it.isFile }?.readText()?.let(TvLogoRecord::parse) ?: TvLogoRecord()
        } catch (error: Exception) {
            TvLogoRecord()
        }
    }

    override suspend fun saveRecord(record: TvLogoRecord): Unit = withContext(Dispatchers.IO) {
        try {
            val target = recordFile
            val temp = File(target.parentFile, "$TV_LOGO_RECORD_FILE.tmp")
            temp.writeText(record.serialize())
            if (!temp.renameTo(target)) {
                target.delete()
                temp.renameTo(target)
            }
        } catch (error: Exception) {
            Log.w(TAG, "TV input logo record not saved (${error.javaClass.simpleName})")
        }
    }

    /** True when the logo was downloaded and written. Never throws except for cancellation. */
    override suspend fun exportLogo(url: String, channelRowId: Long): Boolean {
        return try {
            val bytes = runInterruptible { download(url) } ?: return false
            runInterruptible { writeLogo(channelRowId, bytes) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            currentCoroutineContext().ensureActive()
            false
        }
    }

    // The stream is closed by `use`; lint's Recycle check does not follow `use` with a lambda here.
    @SuppressLint("Recycle")
    private fun writeLogo(channelRowId: Long, bytes: ByteArray): Boolean {
        val out = context.contentResolver.openOutputStream(TvContract.buildChannelLogoUri(channelRowId))
            ?: return false
        out.use { it.write(bytes) }
        return true
    }

    private fun download(url: String): ByteArray? {
        val request = Request.Builder().url(url).header("Accept", "image/*").build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return null
            val body = response.body ?: return null
            if (!isAcceptableLogoContentType(body.contentType()?.toString())) return null
            val length = body.contentLength()
            if (length > TV_LOGO_MAX_BYTES) return null
            return readCapped(body.byteStream(), TV_LOGO_MAX_BYTES)
        }
    }
}
