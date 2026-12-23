package com.streamvault.feature.stremio.presentation

import android.content.Context
import android.content.SharedPreferences
import com.streamvault.domain.model.stremio.StremioMediaType
import com.streamvault.domain.model.stremio.StremioMetaPreview
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Title, poster and genres of saved items, so the Library can show them before (or without) an answer
 * from the add-on. Genres are kept because parental control needs them.
 */
@Singleton
class StremioLibraryMetaCache @Inject constructor(@param:ApplicationContext private val context: Context) {
    private val memory = ConcurrentHashMap<String, StremioMetaPreview>()
    private val store: SharedPreferences? by lazy {
        context.getSharedPreferences("stremio_library_titles", Context.MODE_PRIVATE)
    }

    fun get(addonId: Long, type: StremioMediaType, id: String): StremioMetaPreview? {
        val key = key(addonId, type, id)
        memory[key]?.let { return it }
        val saved = store ?: return null
        val name = saved.getString("$key\nname", null) ?: return null
        return StremioMetaPreview(
            id = id,
            type = type,
            name = name,
            poster = saved.getString("$key\nposter", null),
            genres = saved.getString("$key\ngenres", null)?.split('\n').orEmpty().filter { it.isNotBlank() }
        ).also { memory[key] = it }
    }

    fun put(addonId: Long, preview: StremioMetaPreview) {
        val key = key(addonId, preview.type, preview.id)
        if (memory.put(key, preview) == preview) return
        store?.edit()
            ?.putString("$key\nname", preview.name)
            ?.putString("$key\nposter", preview.poster)
            ?.putString("$key\ngenres", preview.genres.joinToString("\n"))
            ?.apply()
    }

    private fun key(addonId: Long, type: StremioMediaType, id: String) = "$addonId:${type.typeName}:$id"
}
