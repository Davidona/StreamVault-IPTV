package com.streamvault.data.manager.recording

import android.content.Context
import android.os.Handler
import android.os.HandlerThread
import android.os.ParcelFileDescriptor
import android.os.ProxyFileDescriptorCallback
import android.os.storage.StorageManager
import android.system.ErrnoException
import android.system.OsConstants
import androidx.annotation.RequiresApi
import java.io.Closeable

/** A file that can be read from any position. */
internal interface RecordingRandomAccess : Closeable {
    fun length(): Long
    fun seek(position: Long)
    fun read(buffer: ByteArray, offset: Int, length: Int): Int
}

/**
 * Positioned reads over [open]. The file is opened on the first use, and opened again after a
 * failed read so that a dropped connection does not end playback for good. Not thread safe.
 */
internal class SeekableRecordingReader(private val open: () -> RecordingRandomAccess) : Closeable {
    private var file: RecordingRandomAccess? = null

    fun size(): Long = withFile { it.length() }

    /** Fills [data] with up to [size] bytes from [position]; fewer only at the end of the file. */
    fun read(position: Long, size: Int, data: ByteArray): Int = withFile { file ->
        file.seek(position)
        var total = 0
        while (total < size) {
            val count = file.read(data, total, size - total)
            if (count <= 0) break
            total += count
        }
        total
    }

    private fun <T> withFile(block: (RecordingRandomAccess) -> T): T = try {
        block(file ?: open().also { file = it })
    } catch (error: Exception) {
        close()
        throw error
    }

    override fun close() {
        val current = file
        file = null
        runCatching { current?.close() }
    }
}

/**
 * A read-only descriptor with a length and seeking over [reader]. All reads run on a thread of its
 * own, which ends and closes [reader] when the last copy of the descriptor is closed.
 */
@RequiresApi(26)
internal fun openSeekableRecordingDescriptor(
    context: Context,
    reader: SeekableRecordingReader
): ParcelFileDescriptor {
    val storageManager = requireNotNull(context.getSystemService(StorageManager::class.java))
    val thread = HandlerThread("recording-smb-seek").apply { start() }
    val callback = object : ProxyFileDescriptorCallback() {
        override fun onGetSize(): Long = asErrno("size") { reader.size() }

        override fun onRead(offset: Long, size: Int, data: ByteArray): Int =
            asErrno("read") { reader.read(offset, size, data) }

        override fun onRelease() {
            reader.close()
            thread.quitSafely()
        }
    }
    return try {
        storageManager.openProxyFileDescriptor(
            ParcelFileDescriptor.MODE_READ_ONLY,
            callback,
            Handler(thread.looper)
        )
    } catch (error: Throwable) {
        thread.quitSafely()
        throw error
    }
}

private inline fun <T> asErrno(operation: String, block: () -> T): T = try {
    block()
} catch (error: Exception) {
    throw ErrnoException(operation, OsConstants.EIO, error)
}
