package com.streamvault.domain.usecase

import com.streamvault.domain.manager.ParentalControlManager
import com.streamvault.domain.manager.ParentalPinVerifier
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.DownloadContentType
import com.streamvault.domain.model.DownloadItem
import com.streamvault.domain.model.DownloadSourceType
import com.streamvault.domain.model.RecordingItem
import com.streamvault.domain.repository.CategoryRepository
import com.streamvault.domain.repository.ChannelRepository
import com.streamvault.domain.repository.MovieRepository
import com.streamvault.domain.repository.SeriesRepository
import com.streamvault.domain.settings.SettingsPreferences
import com.streamvault.domain.util.AdultContentNameClassifier
import com.streamvault.domain.util.AdultContentVisibilityPolicy
import javax.inject.Inject
import kotlin.math.abs
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first

/**
 * The parental rules for downloads and recordings. The lock is read from the catalog item the file
 * was made from, or its category. When that item is gone, what is left is the lock remembered when
 * its provider was deleted, and the name.
 */
class LocalMediaParentalAccess @Inject constructor(
    private val preferences: SettingsPreferences,
    private val pinVerifier: ParentalPinVerifier,
    private val parentalControlManager: ParentalControlManager,
    private val movieRepository: MovieRepository,
    private val seriesRepository: SeriesRepository,
    private val channelRepository: ChannelRepository,
    private val categoryRepository: CategoryRepository
) {
    val level: Flow<Int> get() = preferences.parentalControlLevel

    /** The downloads that may be listed: protected ones are left out when adult content is hidden. */
    suspend fun listableDownloads(items: List<DownloadItem>, level: Int): List<DownloadItem> =
        if (!AdultContentVisibilityPolicy.hideAllContent(level)) items
        else items.filterNot { originOf(it).isProtected() }

    suspend fun listableRecordings(items: List<RecordingItem>, level: Int): List<RecordingItem> =
        if (!AdultContentVisibilityPolicy.hideAllContent(level)) items
        else items.filterNot { originOf(it).isProtected() }

    /** True when playing [item] must first be confirmed with the parental PIN. */
    suspend fun requiresPin(item: DownloadItem): Boolean = requiresPin { originOf(item) }

    suspend fun requiresPin(item: RecordingItem): Boolean = requiresPin { originOf(item) }

    /** Checks the PIN for one playback. It unlocks nothing else. */
    suspend fun verifyPin(pin: String): Boolean = pinVerifier.verifyParentalPin(pin)

    fun pinLockoutRemainingMs(): Long = pinVerifier.parentalPinLockoutRemainingMs()

    suspend fun hasPin(): Boolean = preferences.hasParentalPin.first()

    private suspend fun requiresPin(origin: suspend () -> Origin): Boolean {
        if (!AdultContentVisibilityPolicy.requiresPin(level.first())) return false
        val found = origin()
        val categoryId = found.categoryId
        if (categoryId != null &&
            parentalControlManager.isCategoryUnlocked(found.providerId, abs(categoryId))
        ) return false
        return found.isProtected()
    }

    private suspend fun Origin.isProtected(): Boolean =
        flagged || (categoryId != null && categoryRepository.getCategories(providerId).first().any {
            it.id == categoryId && (it.type == type || it.type == ContentType.VOD) &&
                (it.isAdult || it.isUserProtected)
        })

    private suspend fun originOf(item: DownloadItem): Origin =
        catalogOriginOf(item).lockedIf(item.id in preferences.protectedDownloadIds.first())

    private suspend fun originOf(item: RecordingItem): Origin =
        catalogOriginOf(item).lockedIf(item.id in preferences.protectedRecordingIds.first())

    private fun Origin.lockedIf(remembered: Boolean) = if (remembered) copy(flagged = true) else this

    private suspend fun catalogOriginOf(item: DownloadItem): Origin {
        // Only provider downloads hold catalog ids.
        if (item.sourceType == DownloadSourceType.PROVIDER) {
            when (item.contentType) {
                DownloadContentType.MOVIE -> movieRepository.getMovie(item.contentId)
                    ?.takeIf { it.providerId == item.providerId }
                    ?.let {
                        return Origin(it.providerId, it.categoryId, ContentType.MOVIE, it.isAdult || it.isUserProtected)
                    }
                DownloadContentType.SERIES_EPISODE -> item.seriesId
                    ?.let { seriesRepository.getSeriesById(it) }
                    ?.takeIf { it.providerId == item.providerId }
                    ?.let {
                        return Origin(it.providerId, it.categoryId, ContentType.SERIES, it.isAdult || it.isUserProtected)
                    }
            }
        }
        return byName(item.providerId, item.contentName, item.seriesName)
    }

    private suspend fun catalogOriginOf(item: RecordingItem): Origin =
        channelRepository.getChannel(item.channelId)
            ?.takeIf { it.providerId == item.providerId }
            ?.let { Origin(it.providerId, it.categoryId, ContentType.LIVE, it.isAdult || it.isUserProtected) }
            ?: byName(item.providerId, item.channelName, item.programTitle)

    private fun byName(providerId: Long, vararg names: String?) = Origin(
        providerId = providerId,
        categoryId = null,
        type = ContentType.LIVE,
        flagged = names.any(AdultContentNameClassifier::isAdultCategoryName)
    )

    private data class Origin(
        val providerId: Long,
        val categoryId: Long?,
        val type: ContentType,
        val flagged: Boolean
    )
}
