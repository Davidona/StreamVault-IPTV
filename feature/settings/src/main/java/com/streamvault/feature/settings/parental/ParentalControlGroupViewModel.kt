package com.streamvault.feature.settings.parental

import android.content.Context
import androidx.annotation.StringRes
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.streamvault.domain.manager.ParentalControlManager
import com.streamvault.domain.settings.SettingsPreferences
import com.streamvault.domain.model.Category
import com.streamvault.domain.model.CombinedVodScope
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.Result
import com.streamvault.domain.repository.CategoryRepository
import com.streamvault.domain.repository.CombinedM3uRepository
import com.streamvault.feature.settings.R
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** A combined source that hides one of this provider's categories under its own [scopeId]. */
data class HiddenInSource(val scopeId: Long, val name: String)

data class CategoryControlItem(
    val category: Category,
    val isProtected: Boolean,
    val isHidden: Boolean,
    val isInitiallyProtected: Boolean,
    /** Combined sources in which this category was hidden; restoring it here restores it there too. */
    val hiddenInSources: List<HiddenInSource> = emptyList()
) {
    val key: String = categoryControlKey(category)
}

data class ParentalControlGroupUiState(
    val providerId: Long = -1L,
    val categories: List<CategoryControlItem> = emptyList(),
    val searchQuery: String = "",
    val isLoading: Boolean = true,
    val hasParentalPin: Boolean = false,
    val hasPendingProtectionChanges: Boolean = false,
    val pendingProtectionChangeCount: Int = 0,
    val hiddenCategoryCount: Int = 0,
    val visibleCategoryCount: Int = 0,
    val userMessage: String? = null
)

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class ParentalControlGroupViewModel @Inject constructor(
    @ApplicationContext private val appContext: Context,
    private val categoryRepository: CategoryRepository,
    private val preferencesRepository: SettingsPreferences,
    private val parentalControlManager: ParentalControlManager,
    private val combinedM3uRepository: CombinedM3uRepository,
    savedStateHandle: SavedStateHandle
) : ViewModel() {

    private val providerId: Long = checkNotNull(savedStateHandle["providerId"])

    private val _searchQuery = MutableStateFlow("")
    private val _pendingProtection = MutableStateFlow<Map<String, Boolean>>(emptyMap())
    private val _userMessage = MutableStateFlow<String?>(null)
    private val _showUnsavedChangesPrompt = MutableStateFlow(false)
    private val _exitRequested = MutableStateFlow(false)
    private var exitAfterSave = false

    /** True while the "unsaved category lock changes" prompt is shown after Back. */
    val showUnsavedChangesPrompt: StateFlow<Boolean> = _showUnsavedChangesPrompt.asStateFlow()

    /** True once the screen may leave; the UI navigates back and calls [onExitHandled]. */
    val exitRequested: StateFlow<Boolean> = _exitRequested.asStateFlow()

    private val hiddenCategoriesByType = combine(
        preferencesRepository.getHiddenCategoryIds(providerId, ContentType.LIVE),
        preferencesRepository.getHiddenCategoryIds(providerId, ContentType.MOVIE),
        preferencesRepository.getHiddenCategoryIds(providerId, ContentType.SERIES),
        preferencesRepository.getHiddenCategoryIds(providerId, ContentType.VOD)
    ) { hiddenLive: Set<Long>, hiddenMovies: Set<Long>, hiddenSeries: Set<Long>, hiddenVod: Set<Long> ->
        mapOf(
            ContentType.LIVE to hiddenLive,
            ContentType.MOVIE to hiddenMovies,
            ContentType.SERIES to hiddenSeries,
            ContentType.VOD to hiddenVod
        )
    }

    // Movies and series hidden on a combined source's screens are stored under that source, not the provider.
    private val combinedHidden: Flow<List<CombinedHidden>> = combinedM3uRepository.getProfiles()
        .map { profiles -> profiles.filter { profile -> profile.members.any { it.providerId == providerId } } }
        .flatMapLatest { profiles ->
            if (profiles.isEmpty()) {
                flowOf(emptyList())
            } else {
                combine(profiles.map { profile ->
                    val scopeId = CombinedVodScope.scopeId(profile.id)
                    combine(
                        preferencesRepository.getHiddenCategoryIds(scopeId, ContentType.MOVIE),
                        preferencesRepository.getHiddenCategoryIds(scopeId, ContentType.SERIES)
                    ) { movies, series ->
                        CombinedHidden(
                            source = HiddenInSource(scopeId, profile.name),
                            idsByType = mapOf(ContentType.MOVIE to movies, ContentType.SERIES to series)
                        )
                    }
                }) { it.toList() }
            }
        }

    val uiState: StateFlow<ParentalControlGroupUiState> = categoryRepository.getCategories(providerId)
        .combine(hiddenCategoriesByType) { categories, hiddenByType ->
            categories to hiddenByType
        }
        .combine(preferencesRepository.hasParentalPin) { (categories, hiddenByType), hasParentalPin ->
            Triple(categories, hiddenByType, hasParentalPin)
        }
        .combine(_searchQuery) { (categories, hiddenByType, hasParentalPin), query ->
            CategoryUiInputs(
                categories = categories,
                hiddenByType = hiddenByType,
                hasParentalPin = hasParentalPin,
                query = query,
                pendingProtection = _pendingProtection.value,
                userMessage = _userMessage.value
            )
        }
        .combine(combinedHidden) { inputs, combined ->
            inputs.copy(combinedHidden = combined)
        }
        .combine(_pendingProtection) { inputs, pendingProtection ->
            inputs.copy(pendingProtection = pendingProtection)
        }
        .combine(_userMessage) { inputs, userMessage ->
            inputs.copy(userMessage = userMessage)
        }
        .combine(MutableStateFlow(false)) { inputs, isLoading ->
            buildUiState(
                providerId = providerId,
                inputs = inputs,
                isLoading = isLoading
            )
        }
        .stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = ParentalControlGroupUiState(providerId = providerId, isLoading = true)
    )

    fun onSearchQueryChange(query: String) {
        _searchQuery.value = query
    }

    fun toggleCategoryProtection(category: Category) {
        if (category.isAdult) return
        val key = categoryControlKey(category)
        val original = category.isUserProtected
        val current = _pendingProtection.value[key] ?: original
        val updated = !current
        _pendingProtection.update { pending ->
            if (updated == original) pending - key else pending + (key to updated)
        }
    }

    fun resetProtectionChanges() {
        _pendingProtection.value = emptyMap()
    }

    /** Back was pressed: leave at once, or ask first when lock changes are still pending. */
    fun requestExit() {
        if (_pendingProtection.value.isEmpty()) {
            _exitRequested.value = true
        } else {
            _showUnsavedChangesPrompt.value = true
        }
    }

    /** "Keep editing" in the prompt: stay on the screen with the pending changes intact. */
    fun keepEditing() {
        _showUnsavedChangesPrompt.value = false
        exitAfterSave = false
    }

    /** "Discard" in the prompt: drop the pending changes and leave. */
    fun discardChangesAndExit() {
        _pendingProtection.value = emptyMap()
        _showUnsavedChangesPrompt.value = false
        exitAfterSave = false
        _exitRequested.value = true
    }

    /**
     * "Save" in the prompt: the UI now asks for the PIN. A fully successful save then leaves
     * the screen; a cancelled PIN entry ([cancelSaveAndExit]) or a failed save stays.
     */
    fun saveAndExitRequested() {
        _showUnsavedChangesPrompt.value = false
        exitAfterSave = true
    }

    fun cancelSaveAndExit() {
        exitAfterSave = false
    }

    fun onExitHandled() {
        _exitRequested.value = false
    }

    fun toggleCategoryHidden(item: CategoryControlItem) {
        viewModelScope.launch {
            preferencesRepository.setCategoryHidden(
                providerId = providerId,
                type = item.category.type,
                categoryId = item.category.id,
                hidden = !item.isHidden
            )
            if (item.isHidden) {
                item.hiddenInSources.forEach { source ->
                    preferencesRepository.setCategoryHidden(
                        providerId = source.scopeId,
                        type = item.category.type,
                        categoryId = CombinedVodScope.categoryId(providerId, item.category.id),
                        hidden = false
                    )
                }
            }
            _userMessage.value = if (item.isHidden) {
                appContext.getString(R.string.settings_msg_category_restored, item.category.name)
            } else {
                appContext.getString(R.string.settings_msg_category_hidden, item.category.name)
            }
        }
    }

    fun hideAllCategories(type: ContentType) {
        viewModelScope.launch {
            val categoryIds = categoryRepository.getCategories(providerId)
                .first()
                .asSequence()
                .filter { it.type == type }
                .map(Category::id)
                .toSet()
            preferencesRepository.setHiddenCategoryIds(
                providerId = providerId,
                type = type,
                categoryIds = categoryIds
            )
            _userMessage.value = appContext.getString(R.string.settings_msg_type_categories_hidden, appContext.getString(contentTypeMessageLabel(type)))
        }
    }

    fun unhideAllCategories(type: ContentType) {
        viewModelScope.launch {
            preferencesRepository.setHiddenCategoryIds(
                providerId = providerId,
                type = type,
                categoryIds = emptySet()
            )
            unhideInCombinedSources(type)
            _userMessage.value = appContext.getString(R.string.settings_msg_type_categories_restored, appContext.getString(contentTypeMessageLabel(type)))
        }
    }

    /** Restores this provider's categories only; the other members of a combined source keep theirs hidden. */
    private suspend fun unhideInCombinedSources(type: ContentType) {
        val sources = combinedHidden.first().filter { !it.idsByType[type].isNullOrEmpty() }
        if (sources.isEmpty()) return
        val ownIds = categoryRepository.getCategories(providerId).first()
            .filter { it.type == type }
            .mapTo(mutableSetOf()) { CombinedVodScope.categoryId(providerId, it.id) }
        sources.forEach { hidden ->
            preferencesRepository.setHiddenCategoryIds(
                providerId = hidden.source.scopeId,
                type = type,
                categoryIds = hidden.idsByType[type].orEmpty() - ownIds
            )
        }
    }

    suspend fun verifyPin(pin: String): Boolean = preferencesRepository.verifyParentalPin(pin)

    fun pinLockoutRemainingMs(): Long = preferencesRepository.parentalPinLockoutRemainingMs()

    fun setParentalPin(pin: String) {
        viewModelScope.launch {
            preferencesRepository.setParentalPin(pin)
            _userMessage.value = appContext.getString(R.string.settings_msg_parental_pin_saved)
        }
    }

    fun saveProtectionChanges() {
        val currentItems = uiState.value.categories
        if (_pendingProtection.value.isEmpty()) return
        viewModelScope.launch {
            var failed = false
            val savedKeys = mutableSetOf<String>()
            currentItems
                .filter { item ->
                    !item.category.isAdult && item.isProtected != item.category.isUserProtected
                }
                .forEach { item ->
                    when (
                        categoryRepository.setCategoryProtection(
                            providerId = providerId,
                            categoryId = item.category.id,
                            type = item.category.type,
                            isProtected = item.isProtected
                        )
                    ) {
                        is Result.Success -> savedKeys += categoryControlKey(item.category)
                        is Result.Error -> failed = true
                        Result.Loading -> Unit
                    }
                }
            if (savedKeys.isNotEmpty()) {
                // New protections must apply at once, so PIN unlocks given earlier are dropped.
                parentalControlManager.clearUnlockedCategories(providerId)
            }
            if (failed) {
                // Keep only the changes that still need saving so the pending count stays accurate.
                _pendingProtection.update { pending -> pending - savedKeys }
                _userMessage.value = appContext.getString(R.string.settings_msg_category_lock_partial)
                exitAfterSave = false
            } else {
                _pendingProtection.value = emptyMap()
                _userMessage.value = appContext.getString(R.string.settings_msg_category_lock_saved)
                if (exitAfterSave) {
                    exitAfterSave = false
                    _exitRequested.value = true
                }
            }
        }
    }

    fun userMessageShown() {
        _userMessage.value = null
    }
}

private fun categoryControlKey(category: Category): String = "${category.type.name}:${category.id}"

@StringRes
private fun contentTypeMessageLabel(type: ContentType): Int = when (type) {
    ContentType.LIVE -> R.string.nav_live_tv
    ContentType.MOVIE,
    ContentType.VOD -> R.string.nav_movies
    ContentType.SERIES,
    ContentType.SERIES_EPISODE -> R.string.nav_series
}

private data class CategoryUiInputs(
    val categories: List<Category>,
    val hiddenByType: Map<ContentType, Set<Long>>,
    val hasParentalPin: Boolean,
    val query: String,
    val pendingProtection: Map<String, Boolean>,
    val userMessage: String?,
    val combinedHidden: List<CombinedHidden> = emptyList()
)

private data class CombinedHidden(
    val source: HiddenInSource,
    val idsByType: Map<ContentType, Set<Long>>
)

private fun buildUiState(
    providerId: Long,
    inputs: CategoryUiInputs,
    isLoading: Boolean
): ParentalControlGroupUiState {
    val items = inputs.categories.map { category ->
        val isInitiallyProtected = category.isAdult || category.isUserProtected
        val isProtected = if (category.isAdult) {
            true
        } else {
            inputs.pendingProtection[categoryControlKey(category)] ?: category.isUserProtected
        }
        val combinedId = CombinedVodScope.categoryId(providerId, category.id)
        val hiddenInSources = inputs.combinedHidden
            .filter { combinedId in it.idsByType[category.type].orEmpty() }
            .map { it.source }
        CategoryControlItem(
            category = category,
            isProtected = isProtected,
            isHidden = category.id in inputs.hiddenByType[category.type].orEmpty() || hiddenInSources.isNotEmpty(),
            isInitiallyProtected = isInitiallyProtected,
            hiddenInSources = hiddenInSources
        )
    }
    return ParentalControlGroupUiState(
        providerId = providerId,
        categories = items,
        searchQuery = inputs.query,
        isLoading = isLoading,
        hasParentalPin = inputs.hasParentalPin,
        hasPendingProtectionChanges = inputs.pendingProtection.isNotEmpty(),
        pendingProtectionChangeCount = inputs.pendingProtection.size,
        hiddenCategoryCount = items.count { it.isHidden },
        visibleCategoryCount = items.count { !it.isHidden },
        userMessage = inputs.userMessage
    )
}
