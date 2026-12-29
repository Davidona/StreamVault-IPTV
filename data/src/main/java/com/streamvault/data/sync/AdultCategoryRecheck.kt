package com.streamvault.data.sync

import com.streamvault.data.local.StreamVaultDatabase
import com.streamvault.data.preferences.PreferencesRepository
import com.streamvault.data.util.AdultContentClassifier
import com.streamvault.domain.model.ProviderType
import com.streamvault.domain.util.AdultContentNameClassifier
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.first

/**
 * Categories are checked for adult names while a provider is imported, so a library loaded by an older version keeps
 * what that version missed. This checks the stored names again, once for every [AdultContentNameClassifier.VERSION].
 */
@Singleton
class AdultCategoryRecheck @Inject constructor(
    private val database: StreamVaultDatabase,
    private val preferences: PreferencesRepository
) {
    suspend fun runIfNeeded() {
        if (preferences.adultCategoryCheckVersion() >= AdultContentNameClassifier.VERSION) return
        // The same rule as the import: for Xtream the viewer can turn the check by name off.
        val checkXtreamNames = preferences.useXtreamTextClassification.first()
        val dao = database.adultCategoryDao()
        dao.getUnmarkedCategories()
            .filter { it.providerType != ProviderType.XTREAM_CODES || checkXtreamNames }
            .filter { AdultContentClassifier.isAdultCategoryName(it.name) }
            .forEach { dao.markAdult(it.providerId, it.categoryId, it.type) }
        // Last, so an interrupted run is repeated at the next start.
        preferences.setAdultCategoryCheckVersion(AdultContentNameClassifier.VERSION)
    }
}
