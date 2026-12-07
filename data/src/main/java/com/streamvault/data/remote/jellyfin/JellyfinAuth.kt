package com.streamvault.data.remote.jellyfin

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.security.MessageDigest

private const val JELLYFIN_CLIENT_NAME = "StreamVault"
private const val JELLYFIN_CLIENT_VERSION = "1.0.0"

internal fun buildJellyfinAuthorizationHeader(
    serverUrl: String,
    username: String,
    accessToken: String? = null
): String {
    val deviceId = buildJellyfinDeviceId(serverUrl, username)
    return buildString {
        append("MediaBrowser Client=\"$JELLYFIN_CLIENT_NAME\", Device=\"$JELLYFIN_CLIENT_NAME\", DeviceId=\"$deviceId\", Version=\"$JELLYFIN_CLIENT_VERSION\"")
        accessToken?.takeIf { it.isNotBlank() }?.let { token ->
            append(", Token=\"$token\"")
        }
    }
}

internal fun buildJellyfinDeviceId(serverUrl: String, username: String): String {
    val digest = MessageDigest.getInstance("SHA-256").digest("$serverUrl|$username".toByteArray(Charsets.UTF_8))
    return digest.take(16).joinToString("") { byte -> "%02x".format(byte) }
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
