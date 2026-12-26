package com.streamvault.data.trakt

import com.google.gson.Gson
import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.streamvault.data.remote.http.useCancellableResponse
import com.streamvault.domain.trakt.TraktShowLookup
import com.streamvault.domain.trakt.traktShowSearchTerm
import com.streamvault.domain.util.withoutProviderTags
import java.text.Normalizer
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request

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
        val term = traktShowSearchTerm(title, year)
        val normalizedTitle = normalizeTitle(term.title)
        if (imdb == null && normalizedTitle.isEmpty()) return null
        val key = "${imdb.orEmpty()}|$normalizedTitle|${term.year ?: ""}"
        synchronized(cache) { if (cache.containsKey(key)) return cache[key] }
        // Failures propagate and are not cached, so the next detail open can retry.
        val resolved = imdb?.let { byImdb(it) }
            ?: sameShows(term.title, term.year).mapNotNull(::tmdbId).distinct().singleOrNull()
        synchronized(cache) { cache[key] = resolved }
        return resolved
    }

    override suspend fun findShowForTracking(title: String, year: Int): Long? {
        val normalizedTitle = normalizeTitle(title)
        if (normalizedTitle.isEmpty()) return null
        // Kept apart from the answers above, which are less strict.
        val key = "tracking|$normalizedTitle|$year"
        synchronized(cache) { if (cache.containsKey(key)) return cache[key] }
        // Failures propagate and are not cached.
        // A second matching show counts even without a TMDb id: the title alone cannot tell them apart.
        val resolved = sameShows(title, year).singleOrNull()?.let(::tmdbId)
        synchronized(cache) { cache[key] = resolved }
        return resolved
    }

    private suspend fun byImdb(imdb: String): Long? {
        val url = baseUrl.newBuilder().addPathSegment("search").addPathSegment("imdb")
            .addPathSegment(imdb).addQueryParameter("type", "show").build()
        return get(url).mapNotNull(::show).mapNotNull(::tmdbId).distinct().singleOrNull()
    }

    /** Every show with exactly this title: as the provider writes it or, only if there is none, without its tags. */
    private suspend fun sameShows(title: String, year: Int?): List<JsonObject> {
        val names = listOf(title, withoutProviderTags(title, dropCountry = year != null))
            .distinctBy(::normalizeTitle)
        for (name in names) {
            val normalized = normalizeTitle(name)
            if (normalized.isEmpty()) continue
            val shows = get(titleSearchUrl(name, year)).mapNotNull(::show).filter { isSameShow(it, normalized, year) }
            if (shows.isNotEmpty()) return shows
        }
        return emptyList()
    }

    private fun titleSearchUrl(title: String, year: Int?): HttpUrl =
        baseUrl.newBuilder().addPathSegment("search").addPathSegment("show")
            .addQueryParameter("query", title.trim())
            .apply { if (year != null) addQueryParameter("years", year.toString()) }
            .build()

    private fun isSameShow(show: JsonObject, normalizedTitle: String, year: Int?): Boolean {
        val showYear = show["year"]?.takeUnless { it.isJsonNull }?.let { runCatching { it.asInt }.getOrNull() }
        return normalizeTitle(show["title"]?.takeUnless { it.isJsonNull }?.asString.orEmpty()) == normalizedTitle &&
            (year == null || showYear == year)
    }

    private fun show(element: JsonElement): JsonObject? {
        val result = element.takeIf { it.isJsonObject }?.asJsonObject ?: return null
        if (result["type"]?.takeUnless { it.isJsonNull }?.asString != "show") return null
        return result.getAsJsonObject("show")
    }

    private fun tmdbId(show: JsonObject): Long? =
        show.getAsJsonObject("ids")?.get("tmdb")?.takeUnless { it.isJsonNull }
            ?.let { runCatching { it.asLong }.getOrNull() }?.takeIf { it > 0 }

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
