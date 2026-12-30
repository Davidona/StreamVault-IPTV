package com.streamvault.data.util

import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Request

object ProviderUrlProtocolResolver {
    @Volatile
    private var probeClient: OkHttpClient = buildProbeClient(Dns.SYSTEM)

    fun configureDns(dns: Dns) {
        probeClient = buildProbeClient(dns)
    }

    suspend fun resolve(url: String, userAgent: String = ""): String {
        // Respect explicit schemes; only schemeless input needs network probing.
        if (URL_SCHEME_REGEX.containsMatchIn(url)) return url
        return withContext(Dispatchers.IO) {
            val httpsUrl = "https://$url"
            val reply = probe(httpsUrl, userAgent)
            if (reply != null && httpsProbeAccepts(reply.code, reply.location)) httpsUrl else "http://$url"
        }
    }

    // For Xtream, which stays on http unless http cannot be reached. The probes carry no credentials.
    suspend fun resolvePreferringHttp(httpUrl: String, userAgent: String = ""): String =
        withContext(Dispatchers.IO) { choosePreferringHttp(httpUrl) { probe(it, userAgent) } }

    internal fun choosePreferringHttp(httpUrl: String, probe: (String) -> ProbeReply?): String {
        if (!httpUrl.startsWith("http://")) return httpUrl
        val plain = probe(httpUrl)
        // A TLS port answers a plain request with 400 or drops it.
        if (plain != null && plain.code != 400) return httpUrl
        val httpsUrl = "https://" + httpUrl.removePrefix("http://")
        val secure = probe(httpsUrl)
        return if (secure != null && httpsProbeAccepts(secure.code, secure.location)) httpsUrl else httpUrl
    }

    internal data class ProbeReply(val code: Int, val location: String? = null)

    private fun probe(url: String, userAgent: String): ProbeReply? = try {
        val request = Request.Builder()
            .url(url)
            .head()
            .apply { if (userAgent.isNotBlank()) header("User-Agent", userAgent) }
            .build()
        probeClient.newCall(request).execute().use { response ->
            ProbeReply(response.code, response.header("Location"))
        }
    } catch (_: Exception) {
        null
    }

    // A completed HTTPS exchange proves HTTPS is reachable. Jellyfin and reverse proxies answer "/"
    // with a 302 to the web UI, so redirects count (they are never followed by the probe), except a
    // redirect that sends the client back to plain http://, which says the server wants HTTP.
    // Refusing the probe itself (no login, HEAD not allowed) also proves the server speaks HTTPS.
    internal fun httpsProbeAccepts(responseCode: Int, location: String? = null): Boolean = when (responseCode) {
        in 200..299 -> true
        in 300..399 -> location?.trim()?.startsWith("http://", ignoreCase = true) != true
        401, 403, 405, 429 -> true
        else -> false
    }

    private fun buildProbeClient(dns: Dns): OkHttpClient = OkHttpClient.Builder()
        .dns(dns)
        .connectTimeout(3, TimeUnit.SECONDS)
        .readTimeout(3, TimeUnit.SECONDS)
        .followRedirects(false)
        .followSslRedirects(false)
        .build()

    private val URL_SCHEME_REGEX = Regex("^[a-zA-Z][a-zA-Z0-9+.-]*://")
}
