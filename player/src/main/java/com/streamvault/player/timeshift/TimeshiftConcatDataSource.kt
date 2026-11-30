@file:androidx.media3.common.util.UnstableApi

package com.streamvault.player.timeshift

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSourceException
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile

/**
 * A progressive (MPEG-TS) timeshift snapshot is a small manifest that lists the live chunk files
 * in order. [TimeshiftConcatDataSource] reads them back as one continuous byte stream, so the
 * player sees exactly the bytes a concatenated `buffer.ts` would hold without copying the buffer.
 */
internal const val TIMESHIFT_CONCAT_SUFFIX = ".concat.ts"

internal data class TimeshiftConcatPart(val file: File, val length: Long)

internal fun buildTimeshiftConcatManifest(parts: List<TimeshiftConcatPart>): String = buildString {
    appendLine(TIMESHIFT_CONCAT_HEADER)
    parts.forEach { part -> appendLine("${part.length}\t${part.file.absolutePath}") }
}

internal fun parseTimeshiftConcatManifest(text: String): List<TimeshiftConcatPart> {
    val lines = text.lineSequence().map(String::trim).filter(String::isNotEmpty).toList()
    if (lines.firstOrNull() != TIMESHIFT_CONCAT_HEADER) throw IOException("Not a timeshift concat manifest")
    return lines.drop(1).map { line ->
        val length = line.substringBefore('\t').toLongOrNull() ?: throw IOException("Malformed timeshift concat manifest")
        TimeshiftConcatPart(File(line.substringAfter('\t')), length)
    }
}

internal fun isTimeshiftConcatUri(uri: Uri): Boolean =
    uri.scheme.equals("file", ignoreCase = true) && uri.path?.endsWith(TIMESHIFT_CONCAT_SUFFIX) == true

private const val TIMESHIFT_CONCAT_HEADER = "#STREAMVAULT-TIMESHIFT-CONCAT:1"

internal class TimeshiftConcatDataSource : BaseDataSource(/* isNetwork= */ false) {
    private var parts: List<TimeshiftConcatPart> = emptyList()
    private var partIndex = 0
    private var partOffset = 0L
    private var file: RandomAccessFile? = null
    private var uri: Uri? = null
    private var bytesRemaining = 0L
    private var opened = false

    override fun open(dataSpec: DataSpec): Long {
        uri = dataSpec.uri
        transferInitializing(dataSpec)
        val manifestPath = dataSpec.uri.path ?: throw IOException("Timeshift concat manifest has no path")
        parts = parseTimeshiftConcatManifest(File(manifestPath).readText())
        val total = parts.sumOf { it.length }
        if (dataSpec.position > total) {
            throw DataSourceException(PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE)
        }
        bytesRemaining = if (dataSpec.length != C.LENGTH_UNSET.toLong()) {
            minOf(dataSpec.length, total - dataSpec.position)
        } else {
            total - dataSpec.position
        }
        var skip = dataSpec.position
        partIndex = 0
        while (partIndex < parts.size && skip >= parts[partIndex].length) {
            skip -= parts[partIndex].length
            partIndex++
        }
        partOffset = skip
        opened = true
        transferStarted(dataSpec)
        return bytesRemaining
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (bytesRemaining == 0L) return C.RESULT_END_OF_INPUT
        while (partIndex < parts.size) {
            val part = parts[partIndex]
            if (partOffset >= part.length) {
                closeFile()
                partIndex++
                partOffset = 0L
                continue
            }
            val raf = file ?: RandomAccessFile(part.file, "r").also {
                it.seek(partOffset)
                file = it
            }
            val toRead = minOf(length.toLong(), part.length - partOffset, bytesRemaining).toInt()
            val read = raf.read(buffer, offset, toRead)
            if (read <= 0) throw IOException("Timeshift chunk ended early")
            partOffset += read
            bytesRemaining -= read
            bytesTransferred(read)
            return read
        }
        return C.RESULT_END_OF_INPUT
    }

    override fun getUri(): Uri? = uri

    override fun close() {
        uri = null
        closeFile()
        if (opened) {
            opened = false
            transferEnded()
        }
    }

    private fun closeFile() {
        try {
            file?.close()
        } finally {
            file = null
        }
    }
}

/** Opens timeshift concat manifests locally and hands every other URI to [upstream]. */
internal class TimeshiftConcatRoutingDataSource(private val upstream: DataSource) : DataSource {
    private val concat = TimeshiftConcatDataSource()
    private var active: DataSource? = null

    override fun addTransferListener(transferListener: TransferListener) {
        upstream.addTransferListener(transferListener)
        concat.addTransferListener(transferListener)
    }

    override fun open(dataSpec: DataSpec): Long {
        val source = if (isTimeshiftConcatUri(dataSpec.uri)) concat else upstream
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

    class Factory(private val upstream: DataSource.Factory) : DataSource.Factory {
        override fun createDataSource(): DataSource = TimeshiftConcatRoutingDataSource(upstream.createDataSource())
    }
}
