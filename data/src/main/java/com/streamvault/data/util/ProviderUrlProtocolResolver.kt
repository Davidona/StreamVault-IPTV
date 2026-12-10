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

    suspend fun resolve(url: String): String {
        // Respect explicit schemes; only schemeless input needs network probing.
        if (URL_SCHEME_REGEX.containsMatchIn(url)) return url
        return withContext(Dispatchers.IO) {
            val httpsUrl = "https://$url"
            try {
                val request = Request.Builder()
                    .url(httpsUrl)
                    .head()
                    .build()
                probeClient.newCall(request).execute().use { response ->
                    if (httpsProbeAccepts(response.code)) httpsUrl else "http://$url"
                }
            } catch (_: Exception) {
                "http://$url"
            }
        }
    }

    internal fun httpsProbeAccepts(responseCode: Int): Boolean = responseCode in 200..299

    private fun buildProbeClient(dns: Dns): OkHttpClient = OkHttpClient.Builder()
        .dns(dns)
        .connectTimeout(3, TimeUnit.SECONDS)
        .readTimeout(3, TimeUnit.SECONDS)
        .followRedirects(false)
        .followSslRedirects(false)
        .build()

    private val URL_SCHEME_REGEX = Regex("^[a-zA-Z][a-zA-Z0-9+.-]*://")
}
