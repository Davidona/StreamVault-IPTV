package com.streamvault.player.playback

import android.content.Context
import android.content.SharedPreferences
import java.util.concurrent.Executor
import java.util.concurrent.Executors

/**
 * Channels that measured as heavy live HLS (see [LiveHeavyChannelClassifier]), keyed by the
 * mode-independent media id. Reads are lock-free from memory; all disk work (load, write,
 * eviction) runs on one background thread, so until the first load finishes nothing is heavy.
 * The map holds the last time each channel was seen heavy, and evicts the oldest past [MAX_ENTRIES].
 */
internal class LiveHeavyChannelStore(
    private val preferencesProvider: () -> SharedPreferences,
    private val executor: Executor = defaultExecutor,
    private val clockMs: () -> Long = System::currentTimeMillis,
    private val maxEntries: Int = MAX_ENTRIES
) {
    @Volatile private var heavyIds: Set<String> = emptySet()
    private val lastSeen = LinkedHashMap<String, Long>() // executor thread only
    private var preferences: SharedPreferences? = null // executor thread only

    init {
        executor.execute {
            val prefs = prefs()
            prefs.all.forEach { (key, value) ->
                if (value is Long) lastSeen[key] = value
            }
            val evicted = evictOverflow()
            if (evicted.isNotEmpty()) prefs.edit().also { editor -> evicted.forEach(editor::remove) }.apply()
            publish()
        }
    }

    fun isHeavy(mediaId: String): Boolean = mediaId in heavyIds

    /** Remember the channel as heavy, or refresh the time it was last seen heavy. */
    fun markHeavy(mediaId: String) {
        executor.execute {
            lastSeen.remove(mediaId) // re-insert last so ties evict the older entries first
            lastSeen[mediaId] = clockMs()
            val evicted = evictOverflow()
            prefs().edit().apply {
                putLong(mediaId, lastSeen.getValue(mediaId))
                evicted.forEach(::remove)
            }.apply()
            publish()
        }
    }

    fun clearHeavy(mediaId: String) {
        executor.execute {
            if (lastSeen.remove(mediaId) != null) prefs().edit().remove(mediaId).apply()
            publish()
        }
    }

    private fun prefs(): SharedPreferences =
        preferences ?: preferencesProvider().also { preferences = it }

    private fun evictOverflow(): List<String> {
        val excess = lastSeen.size - maxEntries
        if (excess <= 0) return emptyList()
        val oldest = lastSeen.entries.sortedBy { it.value }.take(excess).map { it.key }
        oldest.forEach(lastSeen::remove)
        return oldest
    }

    private fun publish() {
        heavyIds = lastSeen.keys.toSet()
    }

    companion object {
        const val MAX_ENTRIES = 300
        private const val PREFS_NAME = "live_heavy_channels"

        private val defaultExecutor: Executor by lazy {
            Executors.newSingleThreadExecutor { runnable ->
                Thread(runnable, "live-heavy-store").apply { isDaemon = true }
            }
        }

        @Volatile private var instance: LiveHeavyChannelStore? = null

        /** One store per process, shared by the main, preview and multiview engines. */
        fun get(context: Context): LiveHeavyChannelStore {
            instance?.let { return it }
            synchronized(this) {
                instance?.let { return it }
                val appContext = context.applicationContext
                return LiveHeavyChannelStore(
                    preferencesProvider = {
                        appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    }
                ).also { instance = it }
            }
        }
    }
}
