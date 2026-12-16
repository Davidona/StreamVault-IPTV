package com.streamvault.app.navigation

import android.app.SearchManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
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
        readImportedBackupUri(intent)?.let { return ExternalNavigationRequest.ImportBackup(it) }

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
        if (intent.action != Intent.ACTION_VIEW) return null
        val targetUri = intent.data ?: return null
        val normalizedPath = targetUri.toString().substringBefore('?').lowercase(Locale.ROOT)
        val mimeType = intent.type?.lowercase(Locale.ROOT).orEmpty()
        val isPlaylistMime = mimeType in setOf(
            "audio/x-mpegurl",
            "audio/mpegurl",
            "application/x-mpegurl",
            "application/vnd.apple.mpegurl",
            "application/mpegurl"
        )
        val isPlaylistPath = normalizedPath.endsWith(".m3u") || normalizedPath.endsWith(".m3u8")
        if (!isPlaylistMime && !isPlaylistPath) return null
        return targetUri.toString().takeIf {
            targetUri.scheme?.lowercase(Locale.ROOT) in setOf("content", "file")
        }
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

    private fun readImportedBackupUri(intent: Intent): String? {
        val targetUri = when (intent.action) {
            Intent.ACTION_VIEW -> intent.data
            Intent.ACTION_SEND -> readStreamUriExtra(intent)
            else -> null
        } ?: return null
        if (!isBackupJsonCandidate(intent, targetUri)) return null
        return BackupFileBridge.copyToImportInbox(context, targetUri)?.toString()
            ?: targetUri.toString()
    }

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
