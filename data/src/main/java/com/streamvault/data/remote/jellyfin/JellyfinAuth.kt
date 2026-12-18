package com.streamvault.data.remote.jellyfin

import android.content.Context
import java.io.File
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.security.MessageDigest
import java.util.UUID

private const val JELLYFIN_CLIENT_NAME = "StreamVault"
private const val JELLYFIN_CLIENT_VERSION = "1.0.0"

internal fun buildJellyfinAuthorizationHeader(
    installId: String,
    serverUrl: String,
    username: String,
    accessToken: String? = null
): String {
    val deviceId = buildJellyfinDeviceId(installId, serverUrl, username)
    return buildString {
        append("MediaBrowser Client=\"$JELLYFIN_CLIENT_NAME\", Device=\"$JELLYFIN_CLIENT_NAME\", DeviceId=\"$deviceId\", Version=\"$JELLYFIN_CLIENT_VERSION\"")
        accessToken?.takeIf { it.isNotBlank() }?.let { token ->
            append(", Token=\"$token\"")
        }
    }
}

/**
 * Jellyfin ends the other sessions of a user that share a DeviceId, so the id must differ between
 * installs. It is derived from a random per-install id plus the server and user, so two accounts on
 * one install also stay separate.
 */
internal fun buildJellyfinDeviceId(installId: String, serverUrl: String, username: String): String {
    val digest = MessageDigest.getInstance("SHA-256").digest("$installId|$serverUrl|$username".toByteArray(Charsets.UTF_8))
    return digest.take(16).joinToString("") { byte -> "%02x".format(byte) }
}

/** Source of the random per-install id used to build Jellyfin DeviceIds. */
fun interface JellyfinInstallIdProvider {
    fun installId(): String
}

/**
 * Persists the install id once in the no-backup directory, so a restored backup never copies one
 * device's id onto another. It stays stable across app restarts.
 */
class FileJellyfinInstallIdProvider(directory: File) : JellyfinInstallIdProvider {
    constructor(context: Context) : this(context.noBackupFilesDir)

    private val file = File(directory, "jellyfin_install_id")
    @Volatile private var cached: String? = null

    override fun installId(): String = cached ?: synchronized(this) {
        cached ?: load().also { cached = it }
    }

    private fun load(): String {
        runCatching { file.takeIf { it.isFile }?.readText()?.trim() }.getOrNull()
            ?.takeIf { it.isNotEmpty() }?.let { return it }
        val created = UUID.randomUUID().toString()
        runCatching {
            file.parentFile?.mkdirs()
            file.writeText(created)
        }
        return created
    }
}

/**
 * Without `static=true` Jellyfin answers /Videos/{id}/stream with a live-muxed stream: no
 * duration, one audio track, no subtitle tracks. Direct play serves the original container,
 * so the player sees the full timeline and every embedded track. Idempotent, so it also
 * upgrades URLs stored before this was added.
 */
internal fun toJellyfinDirectPlayUrl(streamUrl: String): String {
    val url = streamUrl.toHttpUrlOrNull() ?: return streamUrl
    val itemId = jellyfinItemIdOfStreamUrl(streamUrl) ?: return streamUrl
    val builder = url.newBuilder()
    if (url.queryParameter("static") == null) builder.addQueryParameter("static", "true")
    if (url.queryParameter("MediaSourceId") == null) builder.addQueryParameter("MediaSourceId", itemId)
    return builder.build().toString()
}

/** The item id of a `/Videos/{id}/stream` URL, or null for any other URL. */
internal fun jellyfinItemIdOfStreamUrl(streamUrl: String): String? {
    val segments = streamUrl.toHttpUrlOrNull()?.pathSegments ?: return null
    if (segments.lastOrNull() != "stream") return null
    return segments.dropLast(1).lastOrNull()?.takeIf { it.isNotBlank() }
}
