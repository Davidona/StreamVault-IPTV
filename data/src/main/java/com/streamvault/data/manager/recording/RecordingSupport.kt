package com.streamvault.data.manager.recording

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.os.StatFs
import android.provider.DocumentsContract
import androidx.documentfile.provider.DocumentFile
import com.streamvault.data.local.entity.RecordingRunEntity
import com.streamvault.data.local.entity.RecordingRunWithSchedule
import com.streamvault.data.local.entity.RecordingStorageEntity
import com.streamvault.data.security.CredentialCrypto
import com.streamvault.domain.model.RecordingFailureCategory
import com.streamvault.domain.model.RecordingItem
import com.streamvault.domain.model.RecordingStorageConfig
import com.streamvault.domain.model.RecordingStorageState
import com.streamvault.domain.util.LivePlaybackCaptureBackpressureException
import java.io.File
import java.io.FileOutputStream
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import jcifs.smb.SmbException
import jcifs.util.transport.TransportException
import org.json.JSONObject

private const val DEFAULT_RECORDINGS_DIR_NAME = "recordings"

internal fun RecordingRunWithSchedule.toDomain(): RecordingItem = RecordingItem(
    id = id,
    scheduleId = scheduleId,
    providerId = providerId,
    channelId = channelId,
    channelName = channelName,
    streamUrl = streamUrl,
    scheduledStartMs = scheduledStartMs,
    scheduledEndMs = scheduledEndMs,
    programTitle = programTitle,
    outputPath = outputDisplayPath,
    outputUri = outputUri,
    outputDisplayPath = outputDisplayPath,
    recurrence = recurrence,
    recurringRuleId = recurringRuleId,
    status = status,
    sourceType = sourceType,
    bytesWritten = bytesWritten,
    averageThroughputBytesPerSecond = averageThroughputBytesPerSecond,
    retryCount = retryCount,
    lastProgressAtMs = lastProgressAtMs,
    failureCategory = failureCategory,
    scheduleEnabled = scheduleEnabled,
    exactAlarmArmed = exactAlarmArmed,
    priority = priority,
    failureReason = failureReason,
    terminalAtMs = terminalAtMs
)

internal fun RecordingStorageEntity.toDomain(credentialCrypto: CredentialCrypto): RecordingStorageState {
    val smbCredentials = runCatching {
        decodeSmbCredentials(smbCredentialsEncrypted, credentialCrypto)
    }.getOrNull()
    return RecordingStorageState(
        treeUri = treeUri,
        displayName = displayName,
        // When no SAF tree is selected, outputDirectory holds the resolved local path (default
        // internal dir or a chosen USB folder), so it doubles as the active localDirectory.
        localDirectory = if (treeUri.isNullOrBlank() && smbUrl.isNullOrBlank()) outputDirectory else null,
        smbUrl = smbUrl,
        smbUsername = smbCredentials?.username,
        outputDirectory = outputDirectory,
        availableBytes = availableBytes,
        isWritable = isWritable,
        fileNamePattern = fileNamePattern,
        retentionDays = retentionDays,
        maxSimultaneousRecordings = maxSimultaneousRecordings
    )
}

internal fun RecordingStorageConfig.toEntity(
    existing: RecordingStorageEntity?,
    outputDirectory: String?,
    availableBytes: Long?,
    isWritable: Boolean
): RecordingStorageEntity =
    RecordingStorageEntity(
        id = existing?.id ?: 1L,
        treeUri = treeUri,
        smbUrl = smbUrl,
        smbCredentialsEncrypted = existing
            ?.takeIf { !smbUrl.isNullOrBlank() && it.smbUrl == smbUrl }
            ?.smbCredentialsEncrypted,
        displayName = displayName,
        outputDirectory = outputDirectory,
        availableBytes = availableBytes,
        isWritable = isWritable,
        fileNamePattern = fileNamePattern,
        retentionDays = retentionDays,
        maxSimultaneousRecordings = maxSimultaneousRecordings,
        updatedAt = System.currentTimeMillis()
    )

internal fun headersToJson(headers: Map<String, String>): String {
    val obj = JSONObject()
    headers.forEach { (k, v) -> obj.put(k, v) }
    return obj.toString() ?: "{}"
}

internal fun headersFromJson(raw: String?): Map<String, String> {
    if (raw.isNullOrBlank()) return emptyMap()
    return runCatching {
        val obj = JSONObject(raw)
        buildMap { obj.keys().forEach { key -> put(key, obj.getString(key)) } }
    }.getOrDefault(emptyMap())
}

/** A write refused because the drive cannot hold a larger file: FAT32 stops at 4 GB. */
internal fun isFileSizeLimitFailure(error: Throwable): Boolean =
    generateSequence(error) { it.cause }.take(5).any { cause ->
        val message = cause.message.orEmpty()
        "EFBIG" in message || "File too large" in message
    }

internal fun inferFailureCategory(error: Throwable?, fallback: RecordingFailureCategory = RecordingFailureCategory.UNKNOWN): RecordingFailureCategory {
    if (error is UnsupportedRecordingException) return error.category
    if (error is LivePlaybackCaptureBackpressureException) return RecordingFailureCategory.STORAGE
    if (error != null && isFileSizeLimitFailure(error)) return RecordingFailureCategory.STORAGE
    if (error is RecordingStalledException) return RecordingFailureCategory.NETWORK
    val rootCause = error?.cause ?: error
    when (rootCause) {
        is java.net.SocketTimeoutException,
        is java.net.SocketException,
        is java.net.UnknownHostException,
        is java.net.ConnectException -> return RecordingFailureCategory.NETWORK
        is javax.net.ssl.SSLException -> return RecordingFailureCategory.NETWORK
    }
    val normalized = error?.message.orEmpty().lowercase(Locale.ROOT)
    return when {
        normalized.isBlank() -> fallback
        "drm" in normalized -> RecordingFailureCategory.DRM_UNSUPPORTED
        "storage" in normalized || "space" in normalized || "writable" in normalized -> RecordingFailureCategory.STORAGE
        "conflict" in normalized -> RecordingFailureCategory.SCHEDULE_CONFLICT
        "connection limit" in normalized || "too many connections" in normalized || "max connections" in normalized ->
            RecordingFailureCategory.PROVIDER_LIMIT
        "http 401" in normalized || "http 403" in normalized || "forbidden" in normalized -> RecordingFailureCategory.AUTH
        // A bare "connection" message ("Connection reset", "requires Wi-Fi connection") is a network
        // problem, not a credential problem.
        "connection" in normalized -> RecordingFailureCategory.NETWORK
        "expired" in normalized || "token" in normalized -> RecordingFailureCategory.TOKEN_EXPIRED
        "unsupported" in normalized || "dash" in normalized -> RecordingFailureCategory.FORMAT_UNSUPPORTED
        "network" in normalized || "timeout" in normalized || "http" in normalized -> RecordingFailureCategory.NETWORK
        else -> fallback
    }
}

internal fun sanitizeRecordingFileName(
    channelName: String,
    programTitle: String?,
    startMs: Long,
    pattern: String
): String {
    val formatter = SimpleDateFormat("yyyy-MM-dd_HH-mm", Locale.US)
    val startLabel = formatter.format(Date(startMs))
    val safeChannel = sanitizeRecordingNamePart(channelName).ifBlank { "Channel" }
    val safeProgram = programTitle
        ?.let(::sanitizeRecordingNamePart)
        ?.takeIf { it.isNotBlank() }
        ?: "Program"
    val rendered = pattern
        .replace("ChannelName", safeChannel)
        .replace("ProgramTitle", safeProgram)
        .replace("yyyy-MM-dd_HH-mm", startLabel)
    return if (rendered.endsWith(".ts", ignoreCase = true)) rendered else "$rendered.ts"
}

/** Characters that are illegal in file names on Android, FAT/exFAT USB storage, SAF providers or SMB. */
private val ILLEGAL_RECORDING_NAME_CHARS = Regex("[\\\\/:*?\"<>|\\p{Cc}]")
/** Keeps each name part well below the 255-byte file-name limit once combined with the date and suffix. */
internal const val MAX_RECORDING_NAME_PART_BYTES = 90

/**
 * Keeps letters of every script (Arabic, Hebrew, Cyrillic, CJK, ...) readable and replaces only
 * characters that file systems reject. Leading and trailing dots and spaces are trimmed, and the
 * result is cut to [MAX_RECORDING_NAME_PART_BYTES] UTF-8 bytes on a code point boundary.
 */
internal fun sanitizeRecordingNamePart(raw: String): String {
    val cleaned = raw.replace(ILLEGAL_RECORDING_NAME_CHARS, "_").trim { it == '.' || it.isWhitespace() }
    return cleaned.truncateUtf8Bytes(MAX_RECORDING_NAME_PART_BYTES).trimEnd { it == '.' || it.isWhitespace() }
}

private fun String.truncateUtf8Bytes(maxBytes: Int): String {
    if (toByteArray(Charsets.UTF_8).size <= maxBytes) return this
    val builder = StringBuilder()
    var bytes = 0
    var index = 0
    while (index < length) {
        val codePoint = codePointAt(index)
        val charCount = Character.charCount(codePoint)
        val codePointBytes = substring(index, index + charCount).toByteArray(Charsets.UTF_8).size
        if (bytes + codePointBytes > maxBytes) break
        builder.append(this, index, index + charCount)
        bytes += codePointBytes
        index += charCount
    }
    return builder.toString()
}

internal fun resolveStorageDetails(
    context: Context,
    treeUriString: String?,
    localDirectory: String? = null
): Triple<String?, Long?, Boolean> {
    if (treeUriString.isNullOrBlank()) {
        val recordingsDir = localDirectory
            ?.takeIf { it.isNotBlank() }
            ?.let(::File)
            ?.also { runCatching { it.mkdirs() } }
            ?: defaultRecordingDirectory(context)
        val available = runCatching { StatFs(recordingsDir.absolutePath).availableBytes }.getOrNull()
            ?.takeIf { it > 0L }
            ?: recordingsDir.usableSpace.takeIf { it > 0L }
        return Triple(recordingsDir.absolutePath, available, recordingsDir.canWrite())
    }

    val treeUri = runCatching { Uri.parse(treeUriString) }.getOrNull() ?: return Triple(null, null, false)
    val documentTree = DocumentFile.fromTreeUri(context, treeUri)
    val isWritable = documentTree?.canWrite() == true
    return Triple(documentTree?.name ?: treeUriString, null, isWritable)
}

sealed interface RecordingOutputTarget {
    data class FileTarget(val file: File) : RecordingOutputTarget
    data class DocumentTarget(val uri: Uri, val displayPath: String?) : RecordingOutputTarget
    data class SmbTarget(
        val url: String,
        val credentials: SmbRecordingCredentials,
        val displayPath: String?
    ) : RecordingOutputTarget
}

internal fun createOutputTarget(
    context: Context,
    storage: RecordingStorageEntity,
    fileName: String,
    credentialCrypto: CredentialCrypto
): RecordingOutputTarget {
    storage.smbUrl?.takeIf { it.isNotBlank() }?.let { smbUrl ->
        val credentials = decodeSmbCredentials(storage.smbCredentialsEncrypted, credentialCrypto)
            ?: throw IllegalStateException("SMB credentials are unavailable. Reconfigure the SMB recording folder.")
        val outputUrl = SmbRecordingStorage.findAvailableFileUrl(smbUrl, fileName, credentials)
        return RecordingOutputTarget.SmbTarget(
            url = outputUrl,
            credentials = credentials,
            displayPath = outputUrl
        )
    }

    val treeUri = storage.treeUri
    if (treeUri.isNullOrBlank()) {
        val baseDirectory = storage.outputDirectory
            ?.takeIf { it.isNotBlank() }
            ?.let(::File)
            ?: defaultRecordingDirectory(context)
        return RecordingOutputTarget.FileTarget(createUniqueRecordingFile(baseDirectory, fileName))
    }

    val uri = Uri.parse(treeUri)
    val documentTree = DocumentFile.fromTreeUri(context, uri)
        ?: throw IllegalStateException("Recording folder is unavailable.")
    val baseName = fileName.removeSuffix(".ts")
    var candidateName = fileName
    var counter = 1
    while (documentTree.findFile(candidateName) != null) {
        candidateName = "${baseName}_$counter.ts"
        counter++
    }
    val document = documentTree.createFile("video/mp2t", candidateName.removeSuffix(".ts"))
    requireNotNull(document?.uri) { "Failed to create recording file." }
    return RecordingOutputTarget.DocumentTarget(document.uri, "${documentTree.name ?: "Recordings"}/$candidateName")
}

/**
 * Reserves a file name that no other recording uses, like the SAF and SMB branches do. The file is
 * created atomically, so two runs that render the same name never write (or later delete) one file.
 */
internal fun createUniqueRecordingFile(baseDirectory: File, fileName: String): File {
    val baseName = fileName.removeSuffix(".ts")
    var candidate = File(baseDirectory, fileName)
    var counter = 1
    while (true) {
        candidate.parentFile?.mkdirs()
        if (candidate.createNewFile()) return candidate
        candidate = File(baseDirectory, "${baseName}_$counter.ts")
        counter++
        if (counter > 10_000) {
            throw java.io.IOException("Could not choose a unique recording file name.")
        }
    }
}

/**
 * Deletes a recording's file. False when it may still exist: the share is offline, the drive is
 * unplugged, the folder permission is gone or the delete was refused.
 */
internal fun deleteOutputTarget(
    context: Context,
    outputUri: String?,
    outputPath: String?,
    outputCredentialsEncrypted: String?,
    credentialCrypto: CredentialCrypto,
    onSmbFailure: (Throwable) -> Unit = {}
): Boolean {
    if (outputUri?.startsWith("smb://", ignoreCase = true) == true) {
        return runCatching {
            val credentials = decodeSmbCredentials(outputCredentialsEncrypted, credentialCrypto)
                ?: throw IllegalStateException("SMB credentials are unavailable.")
            SmbRecordingStorage.deleteFile(outputUri, credentials)
        }.onFailure(onSmbFailure).isSuccess
    }

    val documentGone = outputUri.isNullOrBlank() || runCatching {
        val uri = Uri.parse(outputUri)
        val document = DocumentFile.fromSingleUri(context, uri)
        when {
            document == null -> true
            document.exists() -> document.delete()
            // "Not there" is also the answer for a folder that cannot be reached.
            else -> isDocumentFolderReachable(context, uri)
        }
    }.getOrDefault(false)
    val fileGone = outputPath.isNullOrBlank() || runCatching {
        val file = File(outputPath)
        if (file.exists()) file.delete() else !isStorageVolumeMissing(outputPath)
    }.getOrDefault(false)
    return documentGone && fileGone
}

/** `server/share` of an SMB link, in lower case; null for any other output. */
internal fun smbShareOf(outputUri: String?): String? =
    outputUri?.takeIf { it.startsWith("smb://", ignoreCase = true) }
        ?.substring("smb://".length)
        ?.split('/')
        ?.take(2)
        ?.joinToString("/")
        ?.lowercase(Locale.ROOT)

private const val SMB_STATUS_BAD_NETWORK_NAME = 0xC00000CC.toInt()
private const val SMB_STATUS_LOGON_FAILURE = 0xC000006D.toInt()

/** True when [error] is about reaching the share at all, not about one file on it. */
internal fun isShareUnreachable(error: Throwable): Boolean =
    generateSequence(error) { it.cause }.take(8).any { cause ->
        cause is UnknownHostException || cause is SocketException || cause is SocketTimeoutException ||
            cause is TransportException ||
            cause is SmbException &&
            (cause.ntStatus == SMB_STATUS_BAD_NETWORK_NAME || cause.ntStatus == SMB_STATUS_LOGON_FAILURE)
    }

private fun isDocumentFolderReachable(context: Context, documentUri: Uri): Boolean {
    // Only a document inside a picked folder tells which folder that is.
    val treeId = runCatching { DocumentsContract.getTreeDocumentId(documentUri) }.getOrNull() ?: return true
    val folder = DocumentsContract.buildDocumentUriUsingTree(documentUri, treeId)
    return DocumentFile.fromSingleUri(context, folder)?.exists() == true
}

private val STORAGE_VOLUME_ROOT = Regex("^/storage/(emulated/\\d+|[^/]+)")

/** Whether [path] is on a drive under /storage that is not mounted now. */
internal fun isStorageVolumeMissing(
    path: String,
    isDirectory: (String) -> Boolean = { File(it).isDirectory }
): Boolean = STORAGE_VOLUME_ROOT.find(path)?.value?.let { !isDirectory(it) } ?: false

internal fun RecordingOutputTarget.asPersistenceValues(): Pair<String?, String?> = when (this) {
    is RecordingOutputTarget.FileTarget -> null to file.absolutePath
    is RecordingOutputTarget.DocumentTarget -> uri.toString() to displayPath
    is RecordingOutputTarget.SmbTarget -> url to displayPath
}

internal fun RecordingOutputTarget.encryptedSmbCredentials(credentialCrypto: CredentialCrypto): String? =
    (this as? RecordingOutputTarget.SmbTarget)?.credentials?.encodeEncrypted(credentialCrypto)

internal fun RecordingOutputTarget.openOutputStream(contentResolver: ContentResolver, append: Boolean = false) = when (this) {
    is RecordingOutputTarget.FileTarget -> FileOutputStream(file, append).buffered()
    is RecordingOutputTarget.DocumentTarget -> contentResolver.openOutputStream(uri, if (append) "wa" else "w")
    is RecordingOutputTarget.SmbTarget -> SmbRecordingStorage.openOutputStream(url, credentials, append)
}

private fun defaultRecordingDirectory(context: Context): File {
    val externalAppMoviesDir = context.getExternalFilesDir(Environment.DIRECTORY_MOVIES)
        ?.let { File(it, DEFAULT_RECORDINGS_DIR_NAME) }
    val targetDir = externalAppMoviesDir ?: File(context.filesDir, DEFAULT_RECORDINGS_DIR_NAME)
    if (!targetDir.exists()) {
        targetDir.mkdirs()
    }
    return targetDir
}
