package com.streamvault.domain.repository

import com.streamvault.domain.model.LiveChannelOrder
import com.streamvault.domain.model.LiveChannelOrderScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first

interface LiveChannelOrderRepository {
    /** Atomically copy and redirect a legacy source; safe to retry. */
    suspend fun migrateSourceIdentity(oldSource: String, newSource: String): Unit = throw UnsupportedOperationException()
    /** Copy a shared legacy source once without redirecting other profiles. */
    suspend fun copySourceIdentity(oldSource: String, newSource: String): Unit = throw UnsupportedOperationException()
    /**
     * Rewrite combined-source manual keys of the form "$oldIdentity|stream:N" to use [newIdentity]
     * after a member provider's identity changed. Idempotent.
     */
    suspend fun migrateMemberIdentity(oldIdentity: String, newIdentity: String) = Unit
    /** Carry the orders of combined "provider › category" lists over to a renamed provider. Idempotent. */
    suspend fun migrateCombinedProviderName(oldName: String, newName: String) = Unit
    /**
     * Gives same-named combined categories their own orders. [memberKeysByName] maps each name key to the
     * member keys of the categories that carry the name now. When several do, each one without an order of
     * its own starts with a copy of the order saved under the name. When one is left, its own order goes
     * back under the name. Idempotent.
     */
    suspend fun settleCategoryScopes(sourceKey: String, memberKeysByName: Map<String, Collection<String>>) = Unit
    /** Removes every order of a deleted combined source. */
    suspend fun removeSource(sourceKey: String) = Unit
    /** Removes a deleted provider's orders, and those of its categories in combined sources. */
    suspend fun removeProvider(providerIdentity: String) = Unit
    fun observe(scope: LiveChannelOrderScope): Flow<LiveChannelOrder>
    /** Distinguishes an absent legacy scope from an explicit Use default override. */
    suspend fun hasSavedOrder(scope: LiveChannelOrderScope): Boolean = false
    /** Atomically installs an initial migrated scope only when another writer has not saved one. */
    suspend fun initializeIfAbsent(scope: LiveChannelOrderScope, order: LiveChannelOrder): LiveChannelOrder =
        observe(scope).first()

    /** Atomic compare-and-save. Unchanged saves do not increment the revision. */
    suspend fun save(scope: LiveChannelOrderScope, expectedRevision: Long, order: LiveChannelOrder): LiveChannelOrderSaveResult

    /** Reconcile only from a successful complete provider catalog snapshot. */
    suspend fun reconcileCompleteCatalog(sourceKey: String, completeMembershipByCategory: Map<String, List<String>>)
}

sealed interface LiveChannelOrderSaveResult {
    data class Saved(val order: LiveChannelOrder) : LiveChannelOrderSaveResult
    data class Conflict(val current: LiveChannelOrder) : LiveChannelOrderSaveResult
}
