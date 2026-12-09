package com.streamvault.data.util

import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

object ProviderUrlProtocolResolver {
    suspend fun resolve(url: String): String {
        // Respect explicit schemes; only schemeless input needs network probing.
        if (URL_SCHEME_REGEX.containsMatchIn(url)) return url
        return withContext(Dispatchers.IO) {
            val httpsUrl = "https://$url"
            try {
                val connection = URL(httpsUrl).openConnection() as HttpURLConnection
                connection.connectTimeout = 3000
                connection.readTimeout = 3000
                connection.requestMethod = "HEAD"
                connection.instanceFollowRedirects = false
                connection.connect()
                val responseCode = connection.responseCode
                val location = connection.getHeaderField("Location")
                connection.disconnect()
                if (httpsProbeAccepts(responseCode, location)) httpsUrl else "http://$url"
            } catch (_: Exception) {
                "http://$url"
            }
        }
    }

    // A completed HTTPS exchange proves HTTPS is reachable. Jellyfin and reverse proxies answer "/"
    // with a 302 to the web UI, so redirects count (they are never followed by the probe), except a
    // redirect that sends the client back to plain http://, which says the server wants HTTP.
    internal fun httpsProbeAccepts(responseCode: Int, location: String? = null): Boolean = when (responseCode) {
        in 200..299 -> true
        in 300..399 -> location?.trim()?.startsWith("http://", ignoreCase = true) != true
        else -> false
    }

    private val URL_SCHEME_REGEX = Regex("^[a-zA-Z][a-zA-Z0-9+.-]*://")
}
