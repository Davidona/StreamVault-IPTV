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
     * Ids of the categories of a split profile, by (provider id, category id). Two categories can share
     * a name key ("Sports" and "SPORTS", or two members with the same name). The one with the lowest
     * (provider id, category id) keeps [idForKey], which is what saved orders and choices hold; each
     * later one gets its own id. Pass hidden categories too, so hiding one does not move another's id.
     */
    fun splitIds(composedNames: Map<Pair<Long, Long>, String>): Map<Pair<Long, Long>, Long> =
        composedNames.keys
            .sortedWith(compareBy({ it.first }, { it.second }))
            .groupBy { keyForName(composedNames.getValue(it)) }
            .flatMap { (key, sources) ->
                sources.mapIndexed { index, source ->
                    source to idForKey(if (index == 0) key else "$key\u0000${source.first}:${source.second}")
                }
            }
            .toMap()

    /**
     * Name a combined live category carries for a given source category. Merged profiles use the raw
     * category name; split profiles prefix the provider name (matching Combined M3U category generation).
     */
    fun effectiveName(mergeLiveCategories: Boolean, providerName: String, categoryName: String): String =
        if (mergeLiveCategories || providerName.isBlank()) categoryName else "$providerName › $categoryName"
}
