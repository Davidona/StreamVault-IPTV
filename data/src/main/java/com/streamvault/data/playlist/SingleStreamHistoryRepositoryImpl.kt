package com.streamvault.data.playlist

import android.content.Context
import android.content.SharedPreferences
import com.streamvault.domain.model.ManagedPlaylistEntry
import com.streamvault.domain.repository.SingleStreamHistoryRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import com.streamvault.domain.model.StreamDrm
import com.streamvault.domain.model.ManagedPlaylists
import androidx.core.content.edit

@Singleton
class SingleStreamHistoryRepositoryImpl internal constructor(
    private val preferences: SharedPreferences
) : SingleStreamHistoryRepository {

    @Inject
    constructor(@ApplicationContext context: Context) :
        this(context.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE))

    private val lock = Mutex()
    private val recent = MutableStateFlow(load())

    override fun observeRecent(): Flow<List<ManagedPlaylistEntry>> = recent.asStateFlow()

    override suspend fun record(entry: ManagedPlaylistEntry) = update { current ->
        val url = entry.url.trim()
        if (url.isEmpty()) return@update current
        val cleaned = entry.copy(url = url, name = entry.name.trim())
        (listOf(cleaned) + current.filterNot { ManagedPlaylistCodec.sameStream(it.url, url) })
            .take(MAX_ENTRIES)
    }

    override suspend fun remove(url: String) = update { current ->
        current.filterNot { ManagedPlaylistCodec.sameStream(it.url, url) }
    }

    private suspend fun update(transform: (List<ManagedPlaylistEntry>) -> List<ManagedPlaylistEntry>) {
        lock.withLock {
            val next = transform(recent.value)
            if (next == recent.value) return
            withContext(Dispatchers.IO) {
                preferences.edit { putString(KEY_ENTRIES, encode(next)) }
            }
            recent.value = next
        }
    }

    private fun load(): List<ManagedPlaylistEntry> =
        runCatching { decode(preferences.getString(KEY_ENTRIES, null).orEmpty()) }.getOrDefault(emptyList())

    internal companion object {
        const val PREFERENCES_NAME = "single_stream_history"
        const val KEY_ENTRIES = "recent_entries"
        const val MAX_ENTRIES = 10

        fun encode(entries: List<ManagedPlaylistEntry>): String = JSONArray().apply {
            entries.forEach { entry ->
                put(
                    JSONObject()
                        .put("url", entry.url)
                        .put("name", entry.name)
                        .put("userAgent", entry.userAgent)
                        .put("referer", entry.referer)
                        .put("headers", JSONObject().apply { entry.headers.forEach { (name, value) -> put(name, value) } })
                        .put("drmScheme", entry.drmScheme?.name.orEmpty())
                        .put("drmLicense", entry.drmLicense)
                )
            }
        }.toString()

        private fun decodeHeaders(json: JSONObject?): Map<String, String> {
            if (json == null) return emptyMap()
            val headers = linkedMapOf<String, String>()
            json.keys().forEach { name ->
                val value = json.optString(name).trim()
                if (ManagedPlaylists.isValidHeaderName(name) && value.isNotEmpty() && ManagedPlaylists.isValidHeaderValue(value)) {
                    headers[name] = value
                }
            }
            return headers
        }

        fun decode(raw: String): List<ManagedPlaylistEntry> {
            if (raw.isBlank()) return emptyList()
            val array = JSONArray(raw)
            return (0 until array.length()).mapNotNull { index ->
                val item = array.optJSONObject(index) ?: return@mapNotNull null
                val url = item.optString("url").trim()
                url.takeIf { it.isNotEmpty() }?.let {
                    ManagedPlaylistEntry(
                        name = item.optString("name"),
                        url = it,
                        userAgent = item.optString("userAgent"),
                        referer = item.optString("referer"),
                        headers = decodeHeaders(item.optJSONObject("headers")),
                        drmScheme = StreamDrm.schemeFromName(item.optString("drmScheme")),
                        drmLicense = item.optString("drmLicense").takeIf {
                            StreamDrm.schemeFromName(item.optString("drmScheme")) != null
                        }.orEmpty()
                    )
                }
            }.take(MAX_ENTRIES)
        }
    }
}
