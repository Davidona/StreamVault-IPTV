package com.streamvault.domain.util

import com.streamvault.domain.model.LegacyProvider
import com.streamvault.domain.model.ManagedPlaylists
import com.streamvault.domain.model.ProviderType
import java.util.Locale

/**
 * The name a provider gets when the user leaves the name empty: the server's host, or the playlist's own
 * file name when it says something. Never the login, port or a generic file such as "get.php": the name is
 * shown on Live TV, posters and in Settings.
 */
object AutomaticProviderName {
    private const val MAX_FILE_NAME_LENGTH = 32
    private const val UNNAMED_PLAYLIST = "M3U Playlist"
    private val genericFileNames = setOf(
        "get", "index", "playlist", "playlists", "list", "live", "tv", "iptv", "m3u", "m3u8", "stream", "streams",
        "channels", "download", "export", "main", "master"
    )
    private val playlistExtension = Regex("\\.m3u8?$", RegexOption.IGNORE_CASE)

    /** A long run of letters and digits is an access token or a timestamp, not a name. */
    private val token = Regex("(?=\\S*\\d)[A-Za-z0-9]{12,}")

    /** [takenNames] are the other providers' names; two accounts on one server become "host" and "host (2)". */
    fun forUrl(url: String, takenNames: Collection<String>): String {
        val base = baseName(url)
        val taken = takenNames.mapTo(HashSet()) { it.trim().lowercase(Locale.ROOT) }
        return generateSequence(1) { it + 1 }
            .map { if (it == 1) base else "$base ($it)" }
            .first { it.lowercase(Locale.ROOT) !in taken }
    }

    private fun baseName(url: String): String {
        playlistFileName(url)?.let { return it }
        if (url.startsWith("file:", ignoreCase = true)) return UNNAMED_PLAYLIST
        return ManagedPlaylists.hostOf(url)
            .lowercase(Locale.ROOT)
            .removePrefix("www.")
            .take(ProviderInputSanitizer.MAX_PROVIDER_NAME_LENGTH - 4)
            .ifBlank { UNNAMED_PLAYLIST }
    }

    private fun playlistFileName(url: String): String? {
        val path = url.substringAfter("://").substringBefore('?').substringBefore('#')
        val file = path.substringAfter('/', missingDelimiterValue = "").substringAfterLast('/')
        if (!playlistExtension.containsMatchIn(file)) return null
        val name = file.replace(playlistExtension, "").replace('_', ' ').replace("%20", " ").trim()
        return name.takeIf {
            it.length in 3..MAX_FILE_NAME_LENGTH &&
                '%' !in it &&
                it.lowercase(Locale.ROOT) !in genericFileNames &&
                // Xtream panels download as "tv_channels_<login>_plus.m3u"; imported files are stored as "m3u_<time>".
                !it.startsWith("tv channels", ignoreCase = true) &&
                !it.startsWith("m3u ", ignoreCase = true) &&
                !token.containsMatchIn(it)
        }
    }

    /**
     * True when [provider] still carries the name older versions made up ("login@server:8080", "get.php").
     * Compared exactly, so a name the user typed is left alone.
     */
    fun isOutdated(provider: LegacyProvider): Boolean {
        val server = provider.serverUrl.substringAfter("://").substringBefore('/')
        return when (provider.type) {
            ProviderType.XTREAM_CODES -> provider.username.isNotBlank() && provider.name == "${provider.username}@$server"
            ProviderType.STALKER_PORTAL -> provider.stalkerMacAddress.isNotBlank() &&
                provider.name == "${provider.stalkerMacAddress.takeLast(8)}@$server"
            ProviderType.M3U -> !ManagedPlaylists.isManagedPlaylist(provider) && '.' in provider.name &&
                provider.name == provider.m3uUrl.substringAfterLast("/").substringBefore("?")
            ProviderType.JELLYFIN -> ':' in server && provider.name == server
            else -> false
        }
    }
}

/** Every name stays readable on a one-line label: cutting only the end of "A + B" would hide B. */
fun joinProviderNames(names: List<String>, maxLength: Int = 40): String {
    val joined = names.joinToString(NAME_SEPARATOR)
    if (joined.length <= maxLength || names.size < 2) return joined
    // Shortest first, so the room a short name leaves goes to the long ones.
    var room = maxLength - NAME_SEPARATOR.length * (names.size - 1)
    val shortened = names.toMutableList()
    names.indices.sortedBy { names[it].length }.forEachIndexed { done, index ->
        val share = (room / (names.size - done)).coerceAtLeast(MIN_SHORTENED_NAME)
        val name = names[index]
        if (name.length > share) shortened[index] = name.take(share - 1).trimEnd() + "…"
        room -= shortened[index].length
    }
    return shortened.joinToString(NAME_SEPARATOR)
}

/** A source name for a one-line label; a combined source the app named "A + B" keeps both ends recognizable. */
fun shortSourceName(name: String, maxLength: Int = 40): String =
    joinProviderNames(name.split(NAME_SEPARATOR), maxLength)

private const val NAME_SEPARATOR = " + "
private const val MIN_SHORTENED_NAME = 8
