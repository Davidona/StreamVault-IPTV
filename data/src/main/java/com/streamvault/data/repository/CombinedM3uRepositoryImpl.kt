package com.streamvault.data.repository

import com.streamvault.data.util.rethrowIfCancellation
import com.streamvault.data.local.DatabaseTransactionRunner
import com.streamvault.data.local.dao.CategoryDao
import com.streamvault.data.local.dao.CombinedM3uProfileDao
import com.streamvault.data.local.dao.CombinedM3uProfileMemberDao
import com.streamvault.data.local.entity.CombinedM3uProfileEntity
import com.streamvault.data.local.entity.CombinedM3uProfileMemberEntity
import com.streamvault.data.mapper.toDomain
import com.streamvault.data.preferences.PreferencesRepository
import com.streamvault.domain.model.ActiveLiveSource
import com.streamvault.domain.model.ActiveLiveSourceOption
import com.streamvault.domain.model.Category
import com.streamvault.domain.model.Channel
import com.streamvault.domain.model.CombinedCategory
import com.streamvault.domain.model.CombinedCategoryBinding
import com.streamvault.domain.model.CombinedCategoryIdentity
import com.streamvault.domain.util.joinProviderNames
import com.streamvault.domain.model.CombinedM3uProfile
import com.streamvault.domain.model.CombinedVodScope
import com.streamvault.domain.model.CategorySortMode
import com.streamvault.domain.model.CombinedSourceOptions
import com.streamvault.domain.model.CombinedSourceException
import com.streamvault.domain.model.ManagedPlaylists
import com.streamvault.domain.model.CombinedSourceFailure
import com.streamvault.domain.model.isCombinable
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.LegacyProvider as Provider
import com.streamvault.domain.model.Result
import com.streamvault.domain.model.LiveWatchUsage
import com.streamvault.domain.repository.ChannelRepository
import com.streamvault.domain.repository.CombinedM3uRepository
import com.streamvault.domain.repository.ProviderRepository
import com.streamvault.domain.repository.LiveChannelOrderRepository
import com.streamvault.domain.repository.LiveWatchUsageRepository
import com.streamvault.domain.policy.combinedCategoryMemberOrderKeys
import com.streamvault.domain.policy.combinedLiveChannelOrderScope
import com.streamvault.domain.policy.liveProviderOrderIdentity
import com.streamvault.domain.policy.liveOrderKeys
import com.streamvault.domain.policy.effectiveMode
import com.streamvault.domain.policy.orderLiveChannels
import com.streamvault.domain.settings.SettingsPreferences
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flowOn

@Singleton
@OptIn(ExperimentalCoroutinesApi::class)
class CombinedM3uRepositoryImpl @Inject constructor(
    private val profileDao: CombinedM3uProfileDao,
    private val memberDao: CombinedM3uProfileMemberDao,
    private val channelRepository: ChannelRepository,
    private val preferencesRepository: PreferencesRepository,
    private val providerRepository: ProviderRepository,
    private val liveChannelOrders: LiveChannelOrderRepository,
    private val settings: SettingsPreferences,
    private val liveUsage: LiveWatchUsageRepository,
    private val transactionRunner: DatabaseTransactionRunner,
    private val legacyIdentityMigrator: LegacyCombinedIdentityMigrator? = null,
    private val categoryDao: CategoryDao? = null
) : CombinedM3uRepository {

    override fun getProfiles(): Flow<List<CombinedM3uProfile>> = flow {
        legacyIdentityMigrator?.migrate()
        emitAll(profileDao.getAll().flatMapLatest { profiles ->
            if (profiles.isEmpty()) {
                flowOf(emptyList())
            } else {
                combine(profiles.map { profile ->
                    memberDao.getForProfile(profile.id).map { members ->
                        profile.toDomain(members.map { it.toDomain() })
                    }
                }) { it.toList() }
            }
        })
    }

    override suspend fun getProfile(profileId: Long): CombinedM3uProfile? {
        legacyIdentityMigrator?.migrate()
        val profile = profileDao.getById(profileId) ?: return null
        return profile.toDomain(memberDao.getForProfileSync(profileId).map { it.toDomain() })
    }

    override suspend fun createProfile(
        name: String,
        providerIds: List<Long>,
        options: CombinedSourceOptions
    ): Result<CombinedM3uProfile> {
        return try {
        val normalizedName = name.trim()
        if (normalizedName.isBlank()) {
            return combinedError(CombinedSourceFailure.NAME_REQUIRED, "Combined profile name is required.")
        }
        val distinctProviderIds = providerIds.distinct()
        if (distinctProviderIds.isEmpty()) {
            return combinedError(CombinedSourceFailure.NO_PROVIDERS_SELECTED, "Select at least one provider.")
        }
        val providers = distinctProviderIds.mapNotNull { providerId ->
            providerRepository.getProvider(providerId)
        }
        if (providers.size != distinctProviderIds.size) {
            return combinedError(CombinedSourceFailure.PROVIDER_NOT_FOUND, "One or more providers were not found.")
        }
        if (providers.any { !it.type.isCombinable }) {
            return combinedError(CombinedSourceFailure.UNSUPPORTED_PROVIDER_TYPE, "Provider type cannot be combined.")
        }
        val now = System.currentTimeMillis()
        // One transaction: a failing member insert must not leave a profile with a partial member list.
        val profileId = transactionRunner.inTransaction {
            val newProfileId = profileDao.insert(
                CombinedM3uProfileEntity(
                    name = normalizedName,
                    enabled = true,
                    createdAt = now,
                    updatedAt = now,
                    mergeLiveCategories = options.mergeLiveCategories,
                    includeMovies = options.includeMovies,
                    includeSeries = options.includeSeries
                )
            )
            distinctProviderIds.forEachIndexed { index, providerId ->
                memberDao.insert(
                    CombinedM3uProfileMemberEntity(
                        profileId = newProfileId,
                        providerId = providerId,
                        priority = index,
                        enabled = true
                    )
                )
            }
            newProfileId
        }
        Result.success(getProfile(profileId)!!)
    } catch (e: Exception) {
        e.rethrowIfCancellation()
        combinedError(CombinedSourceFailure.STORAGE_FAILURE, "Failed to create combined profile: ${e.message}", e)
    }
    }

    override suspend fun updateProfileName(profileId: Long, name: String): Result<Unit> {
        return try {
        val current = profileDao.getById(profileId) ?: return combinedError(CombinedSourceFailure.PROFILE_NOT_FOUND, "Combined profile not found.")
        val normalizedName = name.trim()
        if (normalizedName.isBlank()) {
            return combinedError(CombinedSourceFailure.NAME_REQUIRED, "Combined profile name is required.")
        }
        profileDao.rename(current.id, normalizedName, System.currentTimeMillis())
        Result.success(Unit)
    } catch (e: Exception) {
        e.rethrowIfCancellation()
        combinedError(CombinedSourceFailure.STORAGE_FAILURE, "Failed to update combined profile: ${e.message}", e)
    }
    }

    override suspend fun updateProfileOptions(profileId: Long, options: CombinedSourceOptions): Result<Unit> {
        return try {
            val current = profileDao.getById(profileId)
                ?: return combinedError(CombinedSourceFailure.PROFILE_NOT_FOUND, "Combined profile not found.")
            profileDao.updateOptions(
                id = current.id,
                mergeLiveCategories = options.mergeLiveCategories,
                includeMovies = options.includeMovies,
                includeSeries = options.includeSeries,
                updatedAt = System.currentTimeMillis()
            )
            Result.success(Unit)
        } catch (e: Exception) {
            e.rethrowIfCancellation()
            combinedError(CombinedSourceFailure.STORAGE_FAILURE, "Failed to update combined profile options: ${e.message}", e)
        }
    }

    override suspend fun deleteProfile(profileId: Long): Result<Unit> {
        return try {
        val activeSource = preferencesRepository.activeLiveSource.first()
        val identity = profileDao.getById(profileId)?.identityKey.orEmpty()
        profileDao.delete(profileId)
        if (identity.isNotBlank() && profileDao.getAll().first().none { it.identityKey == identity }) {
            liveChannelOrders.removeSource("combined:$identity")
        }
        // Hidden and pinned categories and the sort order of this source's screens belong to it alone.
        val vodScopeId = CombinedVodScope.scopeId(profileId)
        listOf(ContentType.MOVIE, ContentType.SERIES).forEach { type ->
            preferencesRepository.setHiddenCategoryIds(vodScopeId, type, emptySet())
            preferencesRepository.setPinnedCategoryIds(vodScopeId, type, emptySet())
            preferencesRepository.setCategorySortMode(vodScopeId, type, CategorySortMode.DEFAULT)
        }
        if (activeSource is ActiveLiveSource.CombinedM3uSource && activeSource.profileId == profileId) {
            preferencesRepository.setActiveLiveSource(null)
        }
        Result.success(Unit)
    } catch (e: Exception) {
        e.rethrowIfCancellation()
        combinedError(CombinedSourceFailure.STORAGE_FAILURE, "Failed to delete combined profile: ${e.message}", e)
    }
    }

    override suspend fun addProvider(profileId: Long, providerId: Long): Result<Unit> {
        return try {
        val profile = profileDao.getById(profileId) ?: return combinedError(CombinedSourceFailure.PROFILE_NOT_FOUND, "Combined profile not found.")
        val provider = providerRepository.getProvider(providerId)
            ?: return combinedError(CombinedSourceFailure.PROVIDER_NOT_FOUND, "Provider not found.")
        if (!provider.type.isCombinable) {
            return combinedError(CombinedSourceFailure.UNSUPPORTED_PROVIDER_TYPE, "Provider type cannot be added to a combined profile.")
        }
        if (memberDao.getMember(profileId, providerId) != null) {
            return Result.success(Unit)
        }
        transactionRunner.inTransaction {
            val nextPriority = memberDao.countForProfile(profileId)
            memberDao.insert(
                CombinedM3uProfileMemberEntity(
                    profileId = profileId,
                    providerId = providerId,
                    priority = nextPriority,
                    enabled = true
                )
            )
            profileDao.touch(profile.id, System.currentTimeMillis())
        }
        Result.success(Unit)
    } catch (e: Exception) {
        e.rethrowIfCancellation()
        combinedError(CombinedSourceFailure.STORAGE_FAILURE, "Failed to update combined profile: ${e.message}", e)
    }
    }

    override suspend fun removeProvider(profileId: Long, providerId: Long): Result<Unit> {
        return try {
        val profile = profileDao.getById(profileId) ?: return combinedError(CombinedSourceFailure.PROFILE_NOT_FOUND, "Combined profile not found.")
        transactionRunner.inTransaction {
            memberDao.delete(profileId, providerId)
            profileDao.touch(profile.id, System.currentTimeMillis())
        }
        Result.success(Unit)
    } catch (e: Exception) {
        e.rethrowIfCancellation()
        combinedError(CombinedSourceFailure.STORAGE_FAILURE, "Failed to update combined profile: ${e.message}", e)
    }
    }

    override suspend fun setMemberEnabled(profileId: Long, providerId: Long, enabled: Boolean): Result<Unit> {
        return try {
        val profile = profileDao.getById(profileId) ?: return combinedError(CombinedSourceFailure.PROFILE_NOT_FOUND, "Combined profile not found.")
        val member = memberDao.getMember(profileId, providerId) ?: return combinedError(CombinedSourceFailure.MEMBER_NOT_FOUND, "Member not found.")
        transactionRunner.inTransaction {
            memberDao.update(member.copy(enabled = enabled))
            profileDao.touch(profile.id, System.currentTimeMillis())
        }
        Result.success(Unit)
    } catch (e: Exception) {
        e.rethrowIfCancellation()
        combinedError(CombinedSourceFailure.STORAGE_FAILURE, "Failed to update combined profile: ${e.message}", e)
    }
    }

    override suspend fun reorderMembers(profileId: Long, orderedProviderIds: List<Long>): Result<Unit> {
        return try {
        val profile = profileDao.getById(profileId) ?: return combinedError(CombinedSourceFailure.PROFILE_NOT_FOUND, "Combined profile not found.")
        val currentMembers = memberDao.getForProfileSync(profileId)
        if (orderedProviderIds.toSet() != currentMembers.map { it.providerId }.toSet()) {
            return combinedError(CombinedSourceFailure.INVALID_ORDER, "Combined profile reorder list is invalid.")
        }
        val reordered = orderedProviderIds.mapIndexed { index, providerId ->
            val existing = currentMembers.first { it.providerId == providerId }
            CombinedM3uProfileMemberEntity(
                id = existing.id,
                profileId = profileId,
                providerId = providerId,
                priority = index,
                enabled = existing.enabled
            )
        }
        transactionRunner.inTransaction {
            memberDao.replacePriorities(profileId, reordered)
            profileDao.touch(profile.id, System.currentTimeMillis())
        }
        Result.success(Unit)
    } catch (e: Exception) {
        e.rethrowIfCancellation()
        combinedError(CombinedSourceFailure.STORAGE_FAILURE, "Failed to reorder combined profile: ${e.message}", e)
    }
    }

    override fun getCombinableProviders(): Flow<List<Provider>> =
        providerRepository.getProviders().map { providers ->
            providers.filter { it.type.isCombinable }
        }

    override fun getActiveLiveSource(): Flow<ActiveLiveSource?> =
        combine(
            preferencesRepository.activeLiveSource,
            providerRepository.getProviders()
        ) { activeSource, providers ->
            when (activeSource) {
                is ActiveLiveSource.ProviderSource -> activeSource.takeIf { source ->
                    providers.any { provider -> provider.id == source.providerId }
                }
                else -> activeSource
            }
        }

    override suspend fun setActiveLiveSource(source: ActiveLiveSource?): Result<Unit> = try {
        preferencesRepository.setActiveLiveSource(source)
        Result.success(Unit)
    } catch (e: Exception) {
        e.rethrowIfCancellation()
        combinedError(CombinedSourceFailure.STORAGE_FAILURE, "Failed to switch live source: ${e.message}", e)
    }

    override fun getActiveLiveSourceOptions(): Flow<List<ActiveLiveSourceOption>> =
        // Every saved provider is a live source, whatever its type: picking one also makes it the active provider.
        combine(providerRepository.getProviders(), getProfiles()) { providers, profiles ->
            buildList {
                providers.forEach { provider ->
                    add(
                        ActiveLiveSourceOption(
                            source = ActiveLiveSource.ProviderSource(provider.id),
                            title = provider.name,
                            providerType = provider.type,
                            isEnabled = true,
                            isManagedPlaylist = ManagedPlaylists.isManagedPlaylist(provider)
                        )
                    )
                }
                profiles.forEach { profile ->
                    add(
                        ActiveLiveSourceOption(
                            source = ActiveLiveSource.CombinedM3uSource(profile.id),
                            title = profile.name,
                            isEnabled = profile.enabled && profile.members.any { it.enabled }
                        )
                    )
                }
            }
        }

    override suspend fun getActiveCombinedProfile(): CombinedM3uProfile? {
        val source = preferencesRepository.activeLiveSource.first()
        return if (source is ActiveLiveSource.CombinedM3uSource) getProfile(source.profileId) else null
    }

    override fun getCombinedCategories(profileId: Long): Flow<List<CombinedCategory>> =
        buildCombinedProfileFlow(profileId).flatMapLatest { profile ->
            val memberProviders = profile?.members.orEmpty().filter { it.enabled }
            if (memberProviders.isEmpty()) {
                flowOf(emptyList())
            } else {
                val categoryFlows = memberProviders.map { member ->
                    combine(
                        channelRepository.getCategories(member.providerId),
                        preferencesRepository.getHiddenCategoryIds(member.providerId, ContentType.LIVE)
                    ) { categories, hiddenCategoryIds ->
                        Triple(member, categories, hiddenCategoryIds)
                    }
                }
                combine(categoryFlows) { memberCategories ->
                    if (profile?.options?.mergeLiveCategories == false) {
                        // The channel repository leaves out what the parental level hides. Those rows count too,
                        // or a category would take over the id of a hidden one with the same name.
                        val storedNames = categoryDao?.let { dao ->
                            memberCategories.flatMap { (member, _, _) ->
                                dao.getByProviderAndTypeSync(member.providerId, ContentType.LIVE.name).map { stored ->
                                    (member.providerId to stored.categoryId) to CombinedCategoryIdentity.effectiveName(
                                        mergeLiveCategories = false,
                                        providerName = member.providerName,
                                        categoryName = stored.name
                                    )
                                }
                            }.toMap()
                        }.orEmpty()
                        val composedNames =
                            storedNames + memberCategories.flatMap { (member, categories, _) ->
                                categories
                                    .filter {
                                        !it.isVirtual &&
                                            it.id != com.streamvault.domain.repository.ChannelRepository.ALL_CHANNELS_ID
                                    }
                                    .map { category ->
                                        (member.providerId to category.id) to CombinedCategoryIdentity.effectiveName(
                                            mergeLiveCategories = false,
                                            providerName = member.providerName,
                                            categoryName = category.name
                                        )
                                    }
                            }.toMap()
                        val ids = CombinedCategoryIdentity.splitIds(composedNames)
                        val orderKeys = settleSameNamedOrders(checkNotNull(profile), composedNames)
                        return@combine memberCategories.asList()
                            .sortedBy { it.first.priority }
                            .flatMap { (member, categories, hiddenCategoryIds) ->
                                categories
                                    .filter {
                                        !it.isVirtual &&
                                            it.id != com.streamvault.domain.repository.ChannelRepository.ALL_CHANNELS_ID &&
                                            it.id !in hiddenCategoryIds
                                    }
                                    .map { category ->
                                        val composedName = CombinedCategoryIdentity.effectiveName(
                                            mergeLiveCategories = false,
                                            providerName = member.providerName,
                                            categoryName = category.name
                                        )
                                        val id = ids.getValue(member.providerId to category.id)
                                        CombinedCategory(
                                            category = category.copy(
                                                id = id,
                                                roomId = id,
                                                // Identity for ids, channel orders and backups; lists show
                                                // the category's own name with the provider under it.
                                                name = composedName,
                                                displayName = category.name.takeIf { composedName != category.name },
                                                providerLabel = member.providerName.takeIf { composedName != category.name },
                                                isVirtual = false,
                                                orderKey = orderKeys[member.providerId to category.id]
                                            ),
                                            bindings = listOf(
                                                CombinedCategoryBinding(
                                                    providerId = member.providerId,
                                                    providerName = member.providerName,
                                                    categoryId = category.id
                                                )
                                            )
                                        )
                                    }
                            }
                    }
                    memberCategories.asList()
                        .flatMap { (member, categories, hiddenCategoryIds) ->
                            categories
                                .filter {
                                    !it.isVirtual &&
                                        it.id != com.streamvault.domain.repository.ChannelRepository.ALL_CHANNELS_ID &&
                                        it.id !in hiddenCategoryIds
                                }
                                .map { category ->
                                    Triple(member, category, CombinedCategoryIdentity.keyForName(category.name))
                                }
                        }
                        .groupBy { it.third }
                        .values
                        .map { group ->
                            val first = group.first()
                            val bindings = group.map { (member, category, _) ->
                                CombinedCategoryBinding(
                                    providerId = member.providerId,
                                    providerName = member.providerName,
                                    categoryId = category.id
                                )
                            }
                            CombinedCategory(
                                category = first.second.copy(
                                    id = CombinedCategoryIdentity.idForKey(first.third),
                                    roomId = CombinedCategoryIdentity.idForKey(first.third),
                                    name = first.second.name,
                                    // Merged or not, a combined list always says where its categories come from.
                                    providerLabel = bindings.map { it.providerName }
                                        .filter(String::isNotBlank)
                                        .distinct()
                                        .let(::joinProviderNames)
                                        .ifBlank { null },
                                    count = group.sumOf { it.second.count },
                                    primaryCount = group.sumOf { it.second.countForTotals },
                                    isVirtual = false,
                                    isAdult = group.any { it.second.isAdult },
                                    isUserProtected = group.any { it.second.isUserProtected }
                                ),
                                bindings = bindings
                            )
                        }
                        .sortedWith(
                            compareBy<CombinedCategory>(
                                { category -> category.bindings.minOfOrNull { binding ->
                                    memberProviders.firstOrNull { it.providerId == binding.providerId }?.priority ?: Int.MAX_VALUE
                                } ?: Int.MAX_VALUE },
                                { it.category.name.lowercase(Locale.ROOT) }
                            )
                        )
                }
            }
        }

    /** The order key of every category that shares its name with another, after giving each its own order. */
    private suspend fun settleSameNamedOrders(
        profile: CombinedM3uProfile,
        composedNames: Map<Pair<Long, Long>, String>
    ): Map<Pair<Long, Long>, String> {
        val identities = composedNames.keys.map { it.first }.distinct().mapNotNull { providerId ->
            providerRepository.getProvider(providerId)?.let { providerId to liveProviderOrderIdentity(it) }
        }.toMap()
        val memberKeys = combinedCategoryMemberOrderKeys(composedNames, identities)
        liveChannelOrders.settleCategoryScopes("combined:${profile.identityKey}", memberKeys.mapValues { it.value.values })
        return buildMap { memberKeys.values.filter { it.size > 1 }.forEach { putAll(it) } }
    }

    override fun getCombinedChannels(profileId: Long, category: CombinedCategory): Flow<List<Channel>> =
        combineMemberChannelFlows(profileId, category, query = null, applyOrder = true)

    override fun searchCombinedChannels(profileId: Long, category: CombinedCategory, query: String): Flow<List<Channel>> =
        combineMemberChannelFlows(profileId, category, query = query.trim(), applyOrder = true)

    override fun getCombinedAllChannels(profileId: Long): Flow<List<Channel>> =
        getCombinedCategories(profileId).flatMapLatest { combinedCategories ->
            if (combinedCategories.isEmpty()) {
                flowOf(emptyList())
            } else {
                // Position of each member category in the combined category list. One channel flow
                // per member replaces one per category per member (large Xtream catalogs have
                // hundreds of categories); sorting by this position keeps the category-major order.
                val categoryPositionByProvider = mutableMapOf<Long, MutableMap<Long, Int>>()
                combinedCategories.forEachIndexed { position, combined ->
                    combined.bindings.forEach { binding ->
                        categoryPositionByProvider.getOrPut(binding.providerId) { mutableMapOf() }
                            .putIfAbsent(binding.categoryId, position)
                    }
                }
                buildCombinedProfileFlow(profileId).flatMapLatest { profile ->
                    val members = profile?.members.orEmpty()
                        .filter { it.enabled && it.providerId in categoryPositionByProvider }
                    if (profile == null || members.isEmpty()) {
                        flowOf(emptyList())
                    } else {
                        orderCombinedMembership(
                            profile = profile,
                            category = Category(ChannelRepository.ALL_CHANNELS_ID, name = "", type = ContentType.LIVE),
                            membership = combinedAllMembership(members, categoryPositionByProvider)
                        )
                    }
                }
            }
        }

    private data class AllChannelsRow(val categoryPosition: Int, val memberPriority: Int, val channel: Channel)

    private fun combinedAllMembership(
        members: List<com.streamvault.domain.model.CombinedM3uProfileMember>,
        categoryPositionByProvider: Map<Long, Map<Long, Int>>
    ): Flow<List<Channel>> {
        val memberFlows: List<Flow<List<AllChannelsRow>>> = members.map { member ->
            val positions = categoryPositionByProvider.getValue(member.providerId)
            channelRepository.getChannels(member.providerId).map { channels ->
                channels.mapNotNull { channel ->
                    channel.categoryId?.let(positions::get)?.let { position ->
                        AllChannelsRow(position, member.priority, channel)
                    }
                }
            }
        }
        return combine(memberFlows) { rows: Array<List<AllChannelsRow>> ->
            rows.asList()
                .flatten()
                // Stable: within one category and member, the provider's own number order stays.
                .sortedWith(compareBy<AllChannelsRow>({ it.categoryPosition }, { it.memberPriority }))
                .map { it.channel }
        }
    }

    private fun combineMemberChannelFlows(
        profileId: Long,
        category: CombinedCategory,
        query: String?,
        applyOrder: Boolean
    ): Flow<List<Channel>> =
        buildCombinedProfileFlow(profileId).flatMapLatest { profile ->
            val enabledProviders = profile?.members.orEmpty().filter { it.enabled }.associateBy { it.providerId }
            val bindings = category.bindings.filter { enabledProviders.containsKey(it.providerId) }
            if (bindings.isEmpty()) {
                flowOf(emptyList())
            } else {
                val flows = bindings.map { binding ->
                    val baseFlow = when {
                        query.isNullOrBlank() -> channelRepository.getChannelsByCategory(binding.providerId, binding.categoryId)
                        else -> channelRepository.searchChannelsByCategory(binding.providerId, binding.categoryId, query)
                    }
                    baseFlow.map { channels ->
                        val priority = enabledProviders[binding.providerId]?.priority ?: Int.MAX_VALUE
                        priority to channels
                    }
                }
                val membership = combine(flows) { prioritizedChannels ->
                    prioritizedChannels.asList()
                        .sortedBy { it.first }
                        .flatMap { it.second }
                }
                if (!applyOrder || profile == null) {
                    membership
                } else {
                    orderCombinedMembership(profile, category.category, membership)
                }
            }
        }

    private fun orderCombinedMembership(
        profile: CombinedM3uProfile,
        category: Category,
        membership: Flow<List<Channel>>
    ): Flow<List<Channel>> {
        val scope = combinedLiveChannelOrderScope(profile, category)
        val providerIdentityFlow = flow {
            val identities = linkedMapOf<Long, String>()
            profile.members.forEach { member ->
                providerRepository.getProvider(member.providerId)?.let { provider ->
                    identities[member.providerId] = liveProviderOrderIdentity(provider)
                }
            }
            emit(identities)
        }
        return providerIdentityFlow.flatMapLatest { providerIdentity ->
            val statsFlows = profile.members.filter { it.enabled }.map { member ->
                val identity = checkNotNull(providerIdentity[member.providerId])
                liveUsage.observe(member.providerId).map { stats ->
                    stats.mapKeys { (key, _) -> "$identity|$key" }
                }
            }
            val stats = if (statsFlows.isEmpty()) flowOf(emptyMap<String, LiveWatchUsage>()) else combine(statsFlows) { arrays ->
                arrays.toList().flatMap { it.entries }.associate { it.toPair() }
            }
            data class OrderRequest(
                val order: com.streamvault.domain.model.LiveChannelOrder,
                val defaultMode: com.streamvault.domain.model.LiveChannelOrderMode,
                val privateMode: Boolean,
                val resetVersion: Long
            )
            data class OrderSnapshot(
                val order: com.streamvault.domain.model.LiveChannelOrder,
                val defaultMode: com.streamvault.domain.model.LiveChannelOrderMode,
                val usage: Map<String, LiveWatchUsage>
            )
            val orderSnapshots = combine(
                liveChannelOrders.observe(scope),
                settings.defaultLiveChannelOrder,
                settings.isIncognitoMode,
                liveUsage.resetVersion
            ) { order, defaultMode, privateMode, resetVersion ->
                OrderRequest(order, defaultMode, privateMode, resetVersion)
            }.distinctUntilChanged().mapLatest { request ->
                val dynamic = request.order.effectiveMode(request.defaultMode) in setOf(
                    com.streamvault.domain.model.LiveChannelOrderMode.RECENTLY_WATCHED,
                    com.streamvault.domain.model.LiveChannelOrderMode.MOST_WATCHED
                )
                val usageSnapshot = if (!request.privateMode && dynamic) stats.first() else emptyMap()
                OrderSnapshot(request.order, request.defaultMode, usageSnapshot)
            }
            combine(
                membership,
                orderSnapshots
            ) { rows, snapshot ->
                orderLiveChannels(
                    channels = rows,
                    order = snapshot.order,
                    defaultMode = snapshot.defaultMode,
                    usage = snapshot.usage,
                    keySelector = { channel -> channel.liveOrderKeys(checkNotNull(providerIdentity[channel.providerId])) }
                )
            }
            // Merging and ordering every member's channels is too slow for the collector's (main) thread.
        }.flowOn(Dispatchers.Default)
    }

    private fun buildCombinedProfileFlow(profileId: Long): Flow<CombinedM3uProfile?> = flow {
        legacyIdentityMigrator?.migrate()
        emitAll(profileDao.getAll().map { profiles -> profiles.firstOrNull { it.id == profileId } }
            .combine(memberDao.getForProfile(profileId)) { profile, members ->
                profile?.toDomain(members.map { it.toDomain() })
            })
    }

}

private fun combinedError(
    failure: CombinedSourceFailure,
    message: String,
    cause: Throwable? = null
): Result.Error = Result.error(message, CombinedSourceException(failure, message, cause))
