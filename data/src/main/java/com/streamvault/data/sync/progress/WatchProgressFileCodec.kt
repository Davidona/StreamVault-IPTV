package com.streamvault.data.sync.progress

import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.PlaybackWatchedStatus
import com.streamvault.domain.sync.progress.SYNCABLE_PROGRESS_TYPES
import com.streamvault.domain.sync.progress.SyncedProgressEntry
import com.streamvault.domain.sync.progress.SyncedProgressRemoval
import java.net.URI
import java.util.Locale
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** What one device publishes: its progress and the removals it recorded. No stream URLs, no provider URLs. */
data class WatchProgressFile(
    val deviceId: String,
    val deviceName: String,
    val writtenAt: Long,
    val entries: List<SyncedProgressEntry>,
    val removed: List<SyncedProgressRemoval>,
)

/** Reads and writes `streamvault_progress_<deviceId>.json` (format `streamvault-progress-v1`). */
object WatchProgressFileCodec {
    const val FORMAT = "streamvault-progress-v1"
    const val MAX_FILE_BYTES: Long = 2L * 1024 * 1024
    const val FILE_PREFIX = "streamvault_progress_"

    fun fileName(deviceId: String): String = "$FILE_PREFIX$deviceId.json"

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        isLenient = false
    }

    fun encode(file: WatchProgressFile): ByteArray {
        val dto = FileDto(
            format = FORMAT,
            deviceId = file.deviceId,
            deviceName = file.deviceName,
            writtenAt = file.writtenAt,
            entries = file.entries.filter { it.contentType in SYNCABLE_PROGRESS_TYPES }.map { it.toDto() },
            removed = file.removed.filter { it.contentType in SYNCABLE_PROGRESS_TYPES }.map { it.toDto() },
        )
        return json.encodeToString(FileDto.serializer(), dto).toByteArray(Charsets.UTF_8)
    }

    /** Null when the bytes are too large, malformed or of another format. Single bad entries are skipped. */
    fun decode(bytes: ByteArray): WatchProgressFile? {
        if (bytes.size > MAX_FILE_BYTES) return null
        val dto = try {
            json.decodeFromString(FileDto.serializer(), bytes.toString(Charsets.UTF_8))
        } catch (_: Exception) {
            return null
        }
        if (dto.format != FORMAT || dto.deviceId.isBlank()) return null
        return WatchProgressFile(
            deviceId = dto.deviceId,
            deviceName = dto.deviceName,
            writtenAt = dto.writtenAt,
            entries = dto.entries.mapNotNull { it.toEntry() },
            removed = dto.removed.mapNotNull { it.toRemoval() },
        )
    }

    /**
     * Keeps a poster URL only when it is plain http(s) without a userinfo part and without query parameters
     * that look like credentials. When unsure, drops it.
     */
    fun safePosterUrl(url: String?): String? {
        val value = url?.trim().orEmpty()
        if (value.isEmpty() || value.length > MAX_POSTER_LENGTH) return null
        val uri = try {
            URI(value)
        } catch (_: Exception) {
            return null
        }
        val scheme = uri.scheme?.lowercase(Locale.ROOT)
        if (scheme != "http" && scheme != "https") return null
        if (uri.host.isNullOrBlank() || uri.rawUserInfo != null) return null
        val query = uri.rawQuery
        if (!query.isNullOrEmpty()) {
            val unsafe = query.split('&', ';').any { part ->
                val name = part.substringBefore('=').lowercase(Locale.ROOT)
                UNSAFE_QUERY_MARKERS.any { name.contains(it) }
            }
            if (unsafe) return null
        }
        return value
    }

    private const val MAX_POSTER_LENGTH = 2048
    private val UNSAFE_QUERY_MARKERS = listOf(
        "pass", "pwd", "token", "user", "login", "auth", "key", "secret", "sig", "session", "cred", "mac",
    )

    @Serializable
    private data class FileDto(
        val format: String = "",
        val deviceId: String = "",
        val deviceName: String = "",
        val writtenAt: Long = 0,
        val entries: List<EntryDto> = emptyList(),
        val removed: List<RemovalDto> = emptyList(),
    )

    @Serializable
    private data class EntryDto(
        @SerialName("provider") val provider: String = "",
        val type: String = "",
        val remoteId: String = "",
        val parentRemoteId: String? = null,
        val season: Int? = null,
        val episode: Int? = null,
        val positionMs: Long = 0,
        val durationMs: Long = 0,
        val status: String = "",
        val watchCount: Int = 1,
        val lastWatchedAt: Long = 0,
        val title: String = "",
        val posterUrl: String? = null,
    )

    @Serializable
    private data class RemovalDto(
        val provider: String = "",
        val type: String = "",
        val remoteId: String = "",
        val parentRemoteId: String? = null,
        val removedAt: Long = 0,
    )

    private fun SyncedProgressEntry.toDto() = EntryDto(
        provider = providerKey,
        type = contentType.name,
        remoteId = remoteContentId,
        parentRemoteId = remoteSeriesId,
        season = seasonNumber,
        episode = episodeNumber,
        positionMs = resumePositionMs,
        durationMs = totalDurationMs,
        status = watchedStatus.name,
        watchCount = watchCount,
        lastWatchedAt = lastWatchedAt,
        title = title,
        posterUrl = safePosterUrl(posterUrl),
    )

    private fun RemovalDto.toRemoval(): SyncedProgressRemoval? {
        val contentType = syncableType(type) ?: return null
        if (provider.isBlank() || remoteId.isBlank() || removedAt < 0) return null
        return SyncedProgressRemoval(provider, contentType, remoteId, parentRemoteId, removedAt)
    }

    private fun SyncedProgressRemoval.toDto() = RemovalDto(
        provider = providerKey,
        type = contentType.name,
        remoteId = remoteContentId,
        parentRemoteId = remoteSeriesId,
        removedAt = removedAt,
    )

    private fun EntryDto.toEntry(): SyncedProgressEntry? {
        val contentType = syncableType(type) ?: return null
        val watched = PlaybackWatchedStatus.entries.firstOrNull { it.name == status } ?: return null
        if (provider.isBlank() || remoteId.isBlank()) return null
        if (positionMs < 0 || durationMs < 0 || lastWatchedAt < 0) return null
        return SyncedProgressEntry(
            providerKey = provider,
            contentType = contentType,
            remoteContentId = remoteId,
            remoteSeriesId = parentRemoteId,
            seasonNumber = season?.takeIf { it >= 0 },
            episodeNumber = episode?.takeIf { it >= 0 },
            resumePositionMs = positionMs,
            totalDurationMs = durationMs,
            watchedStatus = watched,
            watchCount = watchCount.coerceAtLeast(1),
            lastWatchedAt = lastWatchedAt,
            title = title,
            posterUrl = safePosterUrl(posterUrl),
        )
    }

    private fun syncableType(name: String): ContentType? =
        ContentType.entries.firstOrNull { it.name == name }?.takeIf { it in SYNCABLE_PROGRESS_TYPES }
}
