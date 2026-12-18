package com.streamvault.feature.stremio.presentation

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

class FakeStremioCatalogParentalAccess(
    initial: StremioCatalogParentalState = StremioCatalogParentalState(isReady = true, parentalControlLevel = 0)
) : StremioCatalogParentalAccess {
    val mutableState = MutableStateFlow(initial)
    val mutableGeneration = MutableStateFlow(0L)
    val unlockCalls = mutableListOf<Pair<Long, Set<Long>>>()
    override val state: StateFlow<StremioCatalogParentalState> = mutableState
    override val relockGeneration: StateFlow<Long> get() = mutableGeneration
    override suspend fun verifyPin(pin: String): Boolean = pin == "1234"
    override fun unlockCategories(providerId: Long, categoryIds: Set<Long>) {
        unlockCalls += providerId to categoryIds
    }
}
