package com.streamvault.app.navigation

import android.annotation.SuppressLint
import android.app.SearchManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import android.speech.RecognizerIntent
import com.streamvault.app.MainActivity
import com.streamvault.app.backup.BackupFileBridge
import com.streamvault.core.navigation.AppDestination
import com.streamvault.core.navigation.ExternalNavigationRequest
import com.streamvault.core.navigation.PlayerNavigationRequest
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.Locale
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val MAX_SINGLE_STREAM_URL = 4096
private val SINGLE_STREAM_MEDIA_TYPES = setOf(
    "application/x-mpegurl",
    "application/vnd.apple.mpegurl",
    "application/dash+xml",
)
private val PLAYLIST_MEDIA_TYPES = setOf(
    "audio/x-mpegurl",
    "audio/mpegurl",
    "application/x-mpegurl",
    "application/vnd.apple.mpegurl",
    "application/mpegurl",
)
private val JSON_MEDIA_TYPES = setOf("application/json", "text/json", "application/x-json")
/** Types that say nothing about the file: file managers give them to playlists and backups too. */
private val GENERIC_MEDIA_TYPES = setOf("", "*/*", "application/octet-stream", "text/plain")
private const val FILE_HEAD_BYTES = 4096

class ExternalNavigationRequestParser @Inject constructor(
    @ApplicationContext private val context: Context
) {
    /**
     * Parses an intent delivered to the exported [MainActivity]. Malformed extras (for example an
     * unknown or incompatible Serializable, which throws while the bundle is unparcelled) fall
     * back to Home instead of crashing the activity.
     */
    fun parse(intent: Intent): ExternalNavigationRequest? = try {
        parseIntent(intent)
    } catch (_: RuntimeException) {
        ExternalNavigationRequest.Destination(AppDestination.Home)
    }

    /**
     * [parse] may copy a shared backup file into the import inbox (up to 16 MiB of
     * content-provider I/O), so callers on the main thread should use this variant.
     */
    suspend fun parseOffMainThread(intent: Intent): ExternalNavigationRequest? =
        withContext(Dispatchers.IO) { parse(intent) }

    private fun parseIntent(intent: Intent): ExternalNavigationRequest? {
        if (intent.action == Intent.ACTION_VIEW && intent.data?.scheme == "streamvault") {
            return intent.data?.let(ExternalItemLinkCodec::decode)
                ?.let(ExternalNavigationRequest::Item)
                ?: ExternalNavigationRequest.Destination(AppDestination.Home)
        }
        intent.getStringExtra("com.streamvault.app.extra.STREMIO_ITEM")?.let { route ->
            val path = route.substringBefore('?').split('/')
            if (route.length <= 16000 && route.startsWith("addons/item/") &&
                !route.any(Char::isISOControl) && path.size == 5 &&
                path[2].toLongOrNull()?.let { it > 0 } == true &&
                path[3].matches(Regex("[A-Za-z0-9_-]{1,64}")) && path[4].isNotBlank() &&
                hasValidStremioItemQuery(route)) {
                return ExternalNavigationRequest.StremioItem(route)
            }
            return ExternalNavigationRequest.Destination(AppDestination.Home)
        }
        readPlayerRequestExtra(intent)?.let { return ExternalNavigationRequest.Player(it) }
        readExternalDestinationExtra(intent)?.let { return ExternalNavigationRequest.Destination(it) }

        intent.getStringExtra(MainActivity.EXTRA_EXTERNAL_ROUTE)
            ?.let(AppRouteCodec::decodeLegacyExternalRoute)
            ?.let { return ExternalNavigationRequest.Destination(it) }
        if (intent.hasExtra(MainActivity.EXTRA_EXTERNAL_ROUTE)) {
            return ExternalNavigationRequest.Destination(AppDestination.Home)
        }

        readImportedPlaylistUri(intent)?.let { return ExternalNavigationRequest.ImportM3u(it) }
        readSingleStreamUrl(intent)?.let { url ->
            return ExternalNavigationRequest.Destination(AppDestination.SingleStream(prefillUrl = url))
        }
        readImportedFile(intent)?.let { return it }

        val query = when (intent.action) {
            Intent.ACTION_SEARCH,
            Intent.ACTION_ASSIST,
            RecognizerIntent.ACTION_VOICE_SEARCH_HANDS_FREE -> {
                intent.getStringExtra(SearchManager.QUERY)
                    ?: intent.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
            }
            else -> null
        }?.trim().orEmpty()
        query.takeIf(String::isNotBlank)?.let { return ExternalNavigationRequest.Search(it) }

        return if (intent.action == Intent.ACTION_VIEW) {
            ExternalNavigationRequest.Destination(AppDestination.Home)
        } else {
            null
        }
    }

    /**
     * The Stremio item destination requires `name` (no default) and a boolean
     * `replayRequiresOrigin`. A route missing them matches no destination and would make
     * `NavController.navigate` throw, so it is rejected here.
     */
    private fun hasValidStremioItemQuery(route: String): Boolean {
        val query = route.substringAfter('?', missingDelimiterValue = "")
            .split('&')
            .filter(String::isNotBlank)
            .associate { it.substringBefore('=') to it.substringAfter('=', missingDelimiterValue = "") }
        if (!query.containsKey("name")) return false
        val replayRequiresOrigin = query["replayRequiresOrigin"] ?: return true
        return replayRequiresOrigin == "true" || replayRequiresOrigin == "false"
    }

    private fun readImportedPlaylistUri(intent: Intent): String? {
        val targetUri = readFileUri(intent) ?: return null
        val isPlaylist = intent.mediaType() in PLAYLIST_MEDIA_TYPES || hasExtension(targetUri, ".m3u", ".m3u8")
        return targetUri.toString().takeIf { isPlaylist }
    }

    /**
     * "Open with" for a network stream link. It only prefills the Single stream dialog: another
     * app's link never starts playback on its own.
     */
    private fun readSingleStreamUrl(intent: Intent): String? {
        if (intent.action != Intent.ACTION_VIEW) return null
        val url = intent.dataString?.trim()?.takeIf { it.length <= MAX_SINGLE_STREAM_URL } ?: return null
        if (!com.streamvault.domain.model.ManagedPlaylists.isSupportedStreamUrl(url)) return null
        // A plain web link is a page, not a stream: http(s) needs a media type, as in the manifest filter.
        val scheme = intent.data?.scheme?.lowercase()
        if (scheme == "http" || scheme == "https") {
            val type = intent.type?.lowercase() ?: return null
            if (!type.startsWith("video/") && type !in SINGLE_STREAM_MEDIA_TYPES) return null
        }
        return url
    }

    /**
     * A shared or opened file that is not typed or named as a playlist. The manifest claims generic
     * types, so only the content tells a backup or a playlist from any other file.
     */
    private fun readImportedFile(intent: Intent): ExternalNavigationRequest? {
        val targetUri = readFileUri(intent) ?: return null
        val isJson = intent.mediaType() in JSON_MEDIA_TYPES || hasExtension(targetUri, ".json")
        if (!isJson && intent.mediaType() !in GENERIC_MEDIA_TYPES) return null
        val head = readFileHead(targetUri)
        return when {
            // A file that cannot be read but says it is JSON goes on to the import, which reports why.
            head?.startsWith("{") == true || (head == null && isJson) -> ExternalNavigationRequest.ImportBackup(
                BackupFileBridge.copyToImportInbox(context, targetUri)?.toString() ?: targetUri.toString()
            )
            head?.startsWith("#EXTM3U") == true || head?.startsWith("#EXTINF") == true ->
                ExternalNavigationRequest.ImportM3u(targetUri.toString())
            else -> ExternalNavigationRequest.UnsupportedFile
        }
    }

    /** The local file an "Open with" or "Share" intent carries. */
    private fun readFileUri(intent: Intent): Uri? = when (intent.action) {
        Intent.ACTION_VIEW -> intent.data
        Intent.ACTION_SEND -> readStreamUriExtra(intent)
        else -> null
    }?.takeIf { it.scheme?.lowercase(Locale.ROOT) in setOf("content", "file") }

    private fun Intent.mediaType(): String = type?.lowercase(Locale.ROOT).orEmpty()

    /** Document URIs often carry no file name, so the provider's display name is asked too. */
    private fun hasExtension(uri: Uri, vararg extensions: String): Boolean {
        val path = uri.toString().substringBefore('?')
        if (extensions.any { path.endsWith(it, ignoreCase = true) }) return true
        if (!"content".equals(uri.scheme, ignoreCase = true)) return false
        val name = runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
        }.getOrNull() ?: return false
        return extensions.any { name.endsWith(it, ignoreCase = true) }
    }

    /** The start of the file as text, without a byte order mark or leading space; null if unreadable. */
    @SuppressLint("Recycle") // Closed by use.
    private fun readFileHead(uri: Uri): String? = runCatching {
        context.contentResolver.openInputStream(uri)?.use { input ->
            val buffer = ByteArray(FILE_HEAD_BYTES)
            var length = 0
            while (length < buffer.size) {
                val read = input.read(buffer, length, buffer.size - length)
                if (read < 0) break
                length += read
            }
            String(buffer, 0, length, Charsets.UTF_8).removePrefix("\uFEFF").trimStart()
        }
    }.getOrNull()

    @Suppress("DEPRECATION")
    private fun readStreamUriExtra(intent: Intent): Uri? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
        } else {
            intent.getParcelableExtra(Intent.EXTRA_STREAM) as? Uri
        } ?: intent.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.uri

    private fun isBackupJsonCandidate(intent: Intent, uri: Uri): Boolean {
        val normalizedPath = uri.toString().substringBefore('?').lowercase(Locale.ROOT)
        val mimeType = intent.type?.lowercase(Locale.ROOT).orEmpty()
        val isJsonMime = mimeType in setOf(
            "application/json",
            "text/json",
            "application/x-json",
            "application/octet-stream",
            "text/plain"
        )
        val isJsonPath = normalizedPath.endsWith(".json")
        if (!isJsonMime && !isJsonPath) return false
        return uri.scheme?.lowercase(Locale.ROOT) in setOf("content", "file")
    }

    @Suppress("DEPRECATION")
    private fun readPlayerRequestExtra(intent: Intent): PlayerNavigationRequest? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getSerializableExtra(
                MainActivity.EXTRA_PLAYER_REQUEST,
                PlayerNavigationRequest::class.java
            )
        } else {
            intent.getSerializableExtra(MainActivity.EXTRA_PLAYER_REQUEST) as? PlayerNavigationRequest
        }

    @Suppress("DEPRECATION")
    private fun readExternalDestinationExtra(intent: Intent): AppDestination? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getSerializableExtra(
                MainActivity.EXTRA_EXTERNAL_DESTINATION,
                AppDestination::class.java
            )
        } else {
            intent.getSerializableExtra(MainActivity.EXTRA_EXTERNAL_DESTINATION) as? AppDestination
        }
}

/**
 * The launch intent is handled only for a fresh activity instance. A recreated activity
 * (configuration change or process-death restore) and a relaunch from Recents carry the original
 * intent again, which must not be re-submitted. New intents arrive through onNewIntent instead.
 */
internal fun shouldHandleLaunchIntent(isRestoredInstance: Boolean, intentFlags: Int): Boolean =
    !isRestoredInstance && (intentFlags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY) == 0
