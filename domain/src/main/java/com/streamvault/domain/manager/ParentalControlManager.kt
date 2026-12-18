package com.streamvault.domain.manager

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class ParentalControlManager @Inject constructor(
    private val sessionStore: ParentalControlSessionStore
) {
    private val _unlockedCategoriesByProvider = MutableStateFlow<Map<Long, Set<Long>>>(emptyMap())
    val unlockedCategoriesByProvider: StateFlow<Map<Long, Set<Long>>> =
        _unlockedCategoriesByProvider.asStateFlow()

    private val _clearGeneration = MutableStateFlow(0L)

    /** Increments on every [clearUnlockedCategories], so holders of local unlock state can drop it too. */
    val clearGeneration: StateFlow<Long> = _clearGeneration.asStateFlow()

    init {
        if (sessionStore.readSessionState().unlockedCategoryIdsByProvider.isNotEmpty()) {
            sessionStore.writeSessionState(ParentalControlSessionState())
        }
    }

    fun unlockedCategoriesForProvider(providerId: Long) =
        unlockedCategoriesByProvider.map { it[providerId] ?: emptySet() }

    /**
     * Unlocks [categoryId] for [providerId]. By design a provider has a single unlocked slot:
     * unlocking a different category replaces the previous one (Live/Movies/Series call
     * [retainUnlockedCategory] when the user navigates away, so at most one protected group is
     * open at a time). Use [unlockCategories] when one action must unlock several categories.
     */
    fun unlockCategory(providerId: Long, categoryId: Long) {
        unlockCategories(providerId, setOf(categoryId))
    }

    /**
     * Unlocks all of [categoryIds] for [providerId] at once. Like [unlockCategory] this replaces
     * the provider's slot, but with the whole set, so none of the given categories re-locks
     * another. An empty set leaves the current unlocks untouched.
     */
    fun unlockCategories(providerId: Long, categoryIds: Set<Long>) {
        if (categoryIds.isEmpty()) return
        _unlockedCategoriesByProvider.update { current ->
            (current + (providerId to categoryIds.toSet()))
                .filterValues { it.isNotEmpty() }
        }
        sessionStore.writeSessionState(ParentalControlSessionState())
    }

    // StateFlow.value reads are thread-safe without an external lock.
    fun isCategoryUnlocked(providerId: Long, categoryId: Long): Boolean =
        _unlockedCategoriesByProvider.value[providerId]?.contains(categoryId) == true

    fun retainUnlockedCategory(providerId: Long, categoryId: Long?) {
        _unlockedCategoriesByProvider.update { current ->
            val retainedCategoryIds = categoryId
                ?.takeIf { id -> current[providerId]?.contains(id) == true }
                ?.let(::setOf)
                .orEmpty()
            if (retainedCategoryIds.isEmpty()) {
                current - providerId
            } else {
                (current + (providerId to retainedCategoryIds))
                    .filterValues { it.isNotEmpty() }
            }
        }
        sessionStore.writeSessionState(ParentalControlSessionState())
    }

    fun clearUnlockedCategories(providerId: Long? = null) {
        _unlockedCategoriesByProvider.update { current ->
            if (providerId == null) emptyMap() else current - providerId
        }
        _clearGeneration.update { it + 1 }
        sessionStore.writeSessionState(ParentalControlSessionState())
    }
}
