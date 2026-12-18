package com.streamvault.domain.model

import java.util.Locale

/** Stable identity shared by Combined M3U category generation and portable settings backups. */
object CombinedCategoryIdentity {
    private const val ID_BASE = -2_000_000_000L

    fun keyForName(name: String): String =
        name.trim().lowercase(Locale.ROOT).replace("\\s+".toRegex(), " ")

    fun idForKey(key: String): Long = ID_BASE - kotlin.math.abs(key.hashCode().toLong())

    fun idForName(name: String): Long = idForKey(keyForName(name))

    /**
     * Name a combined live category carries for a given source category. Merged profiles use the raw
     * category name; split profiles prefix the provider name (matching Combined M3U category generation).
     */
    fun effectiveName(mergeLiveCategories: Boolean, providerName: String, categoryName: String): String =
        if (mergeLiveCategories || providerName.isBlank()) categoryName else "$providerName › $categoryName"
}
