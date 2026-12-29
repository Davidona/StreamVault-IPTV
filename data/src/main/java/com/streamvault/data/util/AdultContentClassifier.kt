package com.streamvault.data.util

import com.streamvault.domain.util.AdultContentNameClassifier
import java.util.Collections
import java.util.LinkedHashMap

object AdultContentClassifier {
    private const val MAX_CLASSIFICATION_CACHE_SIZE = 4096

    // Keyed by the exact name: a simplified key would drop other scripts and mix their names up.
    private val classificationCache: MutableMap<String, Boolean> = Collections.synchronizedMap(
        object : LinkedHashMap<String, Boolean>(256, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Boolean>?): Boolean {
                return size > MAX_CLASSIFICATION_CACHE_SIZE
            }
        }
    )

    fun isAdultCategoryName(name: String?): Boolean {
        if (name.isNullOrBlank()) return false
        synchronized(classificationCache) {
            classificationCache[name]?.let { return it }
        }
        val isAdult = AdultContentNameClassifier.isAdultCategoryName(name)
        synchronized(classificationCache) {
            classificationCache[name] = isAdult
        }
        return isAdult
    }

    fun adultCategoryIds(namesById: Map<Long, String>): Set<Long> {
        return namesById
            .filterValues(::isAdultCategoryName)
            .keys
    }

    internal fun resetCacheForTesting() {
        synchronized(classificationCache) {
            classificationCache.clear()
        }
    }

    internal fun cacheSizeForTesting(): Int =
        synchronized(classificationCache) { classificationCache.size }

    internal fun isCachedForTesting(name: String): Boolean =
        synchronized(classificationCache) { classificationCache.containsKey(name) }
}
