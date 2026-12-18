package com.streamvault.data.trakt

import com.google.gson.Gson
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.streamvault.data.remote.http.useCancellableResponse
import com.streamvault.domain.trakt.TraktShowLookup
import java.text.Normalizer
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import kotlin.coroutines.cancellation.CancellationException

/**
 * Public Trakt search (client id only, no account token) used to recover a show's TMDb id from its
 * IMDb id or, as a last resort, an exact title plus year. Ambiguous results resolve to null so the
 * wrong show is never written to the user's account.
 */
class TraktShowLookupClient(
    private val config: TraktConfig,
    private val client: OkHttpClient,
    private val baseUrl: HttpUrl = "https://api.trakt.tv/".toHttpUrl(),
    private val userAgent: String = "StreamVault",
) : TraktShowLookup {
    private val gson = Gson()
    private val cache = object : LinkedHashMap<String, Long?>(64, .75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Long?>?) = size > 128
    }

    override suspend fun findShowTmdbId(imdbId: String?, title: String, year: Int?): Long? {
        val imdb = imdbId?.trim()?.takeIf { IMDB_ID.matches(it) }
        val normalizedTitle = normalizeTitle(title)
        if (imdb == null && normalizedTitle.isEmpty()) return null
        val key = "${imdb.orEmpty()}|$normalizedTitle|${year ?: ""}"
        synchronized(cache) { if (cache.containsKey(key)) return cache[key] }
        val resolved = try {
            imdb?.let { byImdb(it) } ?: byTitle(title, normalizedTitle, year)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Transient failures are not cached so the next detail open can retry.
            return null
        }
        synchronized(cache) { cache[key] = resolved }
        return resolved
    }

    private suspend fun byImdb(imdb: String): Long? {
        val url = baseUrl.newBuilder().addPathSegment("search").addPathSegment("imdb")
            .addPathSegment(imdb).addQueryParameter("type", "show").build()
        return singleTmdbId(get(url)) { true }
    }

    private suspend fun byTitle(title: String, normalizedTitle: String, year: Int?): Long? {
        if (normalizedTitle.isEmpty()) return null
        val url = baseUrl.newBuilder().addPathSegment("search").addPathSegment("show")
            .addQueryParameter("query", title.trim())
            .apply { if (year != null) addQueryParameter("years", year.toString()) }
            .build()
        return singleTmdbId(get(url)) { show ->
            val showYear = show["year"]?.takeUnless { it.isJsonNull }?.let { runCatching { it.asInt }.getOrNull() }
            normalizeTitle(show["title"]?.takeUnless { it.isJsonNull }?.asString.orEmpty()) == normalizedTitle &&
                (year == null || showYear == year)
        }
    }

    private fun singleTmdbId(results: JsonArray, accept: (JsonObject) -> Boolean): Long? =
        results.mapNotNull { element ->
            val result = element.takeIf { it.isJsonObject }?.asJsonObject ?: return@mapNotNull null
            if (result["type"]?.takeUnless { it.isJsonNull }?.asString != "show") return@mapNotNull null
            val show = result.getAsJsonObject("show") ?: return@mapNotNull null
            if (!accept(show)) return@mapNotNull null
            show.getAsJsonObject("ids")?.get("tmdb")?.takeUnless { it.isJsonNull }
                ?.let { runCatching { it.asLong }.getOrNull() }?.takeIf { it > 0 }
        }.distinct().singleOrNull()

    private suspend fun get(url: HttpUrl): JsonArray = withContext(Dispatchers.IO) {
        val request = Request.Builder().url(url)
            .header("trakt-api-key", config.clientId).header("trakt-api-version", "2")
            .header("Accept", "application/json").header("User-Agent", userAgent).build()
        client.newCall(request).useCancellableResponse { response ->
            if (!response.isSuccessful) throw TraktApiException(response.code)
            gson.fromJson(response.body?.string().orEmpty(), JsonArray::class.java) ?: JsonArray()
        }
    }

    private companion object {
        val IMDB_ID = Regex("tt[0-9]+")
        fun normalizeTitle(value: String): String =
            Normalizer.normalize(value, Normalizer.Form.NFKD)
                .replace(Regex("""\p{M}+"""), "")
                .lowercase(Locale.ROOT)
                .replace(Regex("""[^\p{L}\p{N}]+"""), " ")
                .trim()
    }
}
