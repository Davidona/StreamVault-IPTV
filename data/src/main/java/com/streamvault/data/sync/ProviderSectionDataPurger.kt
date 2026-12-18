package com.streamvault.data.sync

import com.streamvault.data.local.DatabaseTransactionRunner
import com.streamvault.data.local.dao.CatalogSyncDao
import com.streamvault.data.local.dao.CategoryDao
import com.streamvault.data.local.dao.ChannelDao
import com.streamvault.data.local.dao.ChannelEpgMappingDao
import com.streamvault.data.local.dao.MovieCategoryHydrationDao
import com.streamvault.data.local.dao.MovieDao
import com.streamvault.data.local.dao.ProgramDao
import com.streamvault.data.local.dao.SeriesCategoryHydrationDao
import com.streamvault.data.local.dao.SeriesDao
import com.streamvault.data.local.dao.StalkerLiveCategoryRetryDao
import com.streamvault.data.local.dao.SyncMetadataDao
import com.streamvault.data.local.dao.VodCatalogEntryDao
import com.streamvault.data.local.dao.VodCategoryHydrationDao
import com.streamvault.data.local.dao.VodGroupIndexDao
import com.streamvault.data.local.dao.XtreamContentIndexDao
import com.streamvault.data.local.dao.XtreamLiveOnboardingDao
import com.streamvault.domain.model.CatalogLayout
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.ProviderContentPolicy
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.yield

/** A block of catalogue data the user can turn off, and the purger can delete. */
enum class PurgedSection {
    LIVE,
    MOVIES,
    SERIES,

    /** The single VOD catalogue of a [CatalogLayout.UNIFIED_VOD] provider (movies and series together). */
    UNIFIED_VOD,

    /** The guide alone: Live stays on. Turning Live off covers the guide through [LIVE]. */
    GUIDE
}

/**
 * The sections whose data must be deleted because they went from enabled to disabled between
 * [old] and [new]. Pure: a section that was already off, one that stayed on, one that was
 * switched on, and an unknown previous policy ([old] == null, a new provider) all purge nothing.
 */
fun sectionsTurnedOff(old: ProviderContentPolicy?, new: ProviderContentPolicy): Set<PurgedSection> {
    if (old == null) return emptySet()
    return buildSet {
        if (old.liveEnabled && !new.liveEnabled) add(PurgedSection.LIVE)
        // The guide needs Live, so a Live purge already covers it; GUIDE is the Live-stays-on case.
        if (new.liveEnabled && old.guideEnabled && !new.guideEnabled) add(PurgedSection.GUIDE)
        if (new.catalogLayout == CatalogLayout.UNIFIED_VOD) {
            if (old.vodEnabled && !new.vodEnabled) add(PurgedSection.UNIFIED_VOD)
        } else {
            if (old.moviesEnabled && !new.moviesEnabled) add(PurgedSection.MOVIES)
            if (old.seriesEnabled && !new.seriesEnabled) add(PurgedSection.SERIES)
        }
    }
}

/** Index/job content types that belong to [this] section, in the names the index tables use. */
internal fun PurgedSection.indexContentTypes(): List<ContentType> = when (this) {
    PurgedSection.LIVE -> listOf(ContentType.LIVE)
    PurgedSection.MOVIES -> listOf(ContentType.MOVIE)
    PurgedSection.SERIES -> listOf(ContentType.SERIES)
    PurgedSection.UNIFIED_VOD -> listOf(ContentType.MOVIE, ContentType.SERIES)
    PurgedSection.GUIDE -> emptyList()
}

/**
 * Deletes one provider's catalogue data for sections the user turned off (decision D6).
 *
 * Deletes in bounded chunks, one short transaction each, so the single Room writer is never held
 * for the whole job. Safe to run again after an interruption: every step is a plain delete.
 *
 * Never touches favorites, virtual groups, playback history, resume points, search history,
 * channel preferences, or external EPG source assignments. None of those has a foreign key to
 * channels, movies, series or categories (only to the provider), and `UserContentBinder` re-attaches
 * them by their stable remote key when the section is turned back on and synced.
 */
@Singleton
class ProviderSectionDataPurger @Inject constructor(
    private val channelDao: ChannelDao,
    private val movieDao: MovieDao,
    private val seriesDao: SeriesDao,
    private val categoryDao: CategoryDao,
    private val programDao: ProgramDao,
    private val channelEpgMappingDao: ChannelEpgMappingDao,
    private val catalogSyncDao: CatalogSyncDao,
    private val xtreamContentIndexDao: XtreamContentIndexDao,
    private val xtreamLiveOnboardingDao: XtreamLiveOnboardingDao,
    private val stalkerLiveCategoryRetryDao: StalkerLiveCategoryRetryDao,
    private val movieCategoryHydrationDao: MovieCategoryHydrationDao,
    private val seriesCategoryHydrationDao: SeriesCategoryHydrationDao,
    private val vodCategoryHydrationDao: VodCategoryHydrationDao,
    private val vodCatalogEntryDao: VodCatalogEntryDao,
    private val vodGroupIndexDao: VodGroupIndexDao,
    private val syncMetadataDao: SyncMetadataDao,
    private val transactionRunner: DatabaseTransactionRunner
) {
    suspend fun purge(providerId: Long, sections: Set<PurgedSection>) {
        if (providerId <= 0L || sections.isEmpty()) return
        // Live first: its channels are what programs and mappings point at.
        if (PurgedSection.LIVE in sections) purgeLive(providerId)
        else if (PurgedSection.GUIDE in sections) purgeGuide(providerId)
        if (PurgedSection.UNIFIED_VOD in sections) {
            purgeMovies(providerId, unified = true)
            purgeSeries(providerId, unified = true)
        } else {
            if (PurgedSection.MOVIES in sections) purgeMovies(providerId, unified = false)
            if (PurgedSection.SERIES in sections) purgeSeries(providerId, unified = false)
        }
        resetSyncMetadata(providerId, sections)
    }

    private suspend fun purgeLive(providerId: Long) {
        deleteInChunks { channelDao.deleteByProviderChunk(providerId, CHUNK_ROWS) }
        deletePrograms(providerId)
        transactionRunner.inTransaction {
            categoryDao.deleteByProviderAndType(providerId, ContentType.LIVE.name)
            // A channel's id dies with it, so even hand-set EPG mappings point at nothing now.
            channelEpgMappingDao.deleteByProvider(providerId)
            xtreamContentIndexDao.deleteByProviderAndType(providerId, ContentType.LIVE.name)
            stalkerLiveCategoryRetryDao.deleteForProvider(providerId)
            xtreamLiveOnboardingDao.delete(providerId)
            catalogSyncDao.clearProviderChannelStages(providerId)
            catalogSyncDao.clearProviderChannelCategoryStages(providerId)
            catalogSyncDao.clearProviderCategoryStagesOfType(providerId, ContentType.LIVE.name)
            // Channel preferences are user settings (aspect ratio, A/V offset) and are kept (D6).
        }
    }

    private suspend fun purgeGuide(providerId: Long) {
        deletePrograms(providerId)
        // Hand-set mappings are user configuration for channels that stay; keep them (like the
        // provider_epg_sources assignments) so turning the guide back on restores them.
        transactionRunner.inTransaction { channelEpgMappingDao.deleteAutomaticByProvider(providerId) }
    }

    private suspend fun deletePrograms(providerId: Long) {
        deleteInChunks { programDao.deleteByProviderChunk(providerId, CHUNK_ROWS) }
        // Staging rows of an interrupted guide import live under -providerId.
        deleteInChunks { programDao.deleteByProviderChunk(-providerId, CHUNK_ROWS) }
    }

    private suspend fun purgeMovies(providerId: Long, unified: Boolean) {
        deleteInChunks { movieDao.deleteByProviderChunk(providerId, CHUNK_ROWS) }
        transactionRunner.inTransaction {
            categoryDao.deleteByProviderAndType(providerId, ContentType.MOVIE.name)
            movieCategoryHydrationDao.deleteByProvider(providerId)
            xtreamContentIndexDao.deleteByProviderAndType(providerId, ContentType.MOVIE.name)
            vodGroupIndexDao.deleteMembers(providerId, ContentType.MOVIE.name)
            vodGroupIndexDao.deleteState(providerId, ContentType.MOVIE.name)
            catalogSyncDao.clearProviderMovieStages(providerId)
            catalogSyncDao.clearProviderCategoryStagesOfType(providerId, ContentType.MOVIE.name)
            if (unified) purgeUnifiedVodCatalog(providerId)
        }
    }

    private suspend fun purgeSeries(providerId: Long, unified: Boolean) {
        // Episodes go with their series (ON DELETE CASCADE).
        deleteInChunks { seriesDao.deleteByProviderChunk(providerId, CHUNK_ROWS) }
        transactionRunner.inTransaction {
            categoryDao.deleteByProviderAndType(providerId, ContentType.SERIES.name)
            seriesCategoryHydrationDao.deleteByProvider(providerId)
            xtreamContentIndexDao.deleteByProviderAndType(providerId, ContentType.SERIES.name)
            vodGroupIndexDao.deleteMembers(providerId, ContentType.SERIES.name)
            vodGroupIndexDao.deleteState(providerId, ContentType.SERIES.name)
            catalogSyncDao.clearProviderSeriesStages(providerId)
            catalogSyncDao.clearProviderCategoryStagesOfType(providerId, ContentType.SERIES.name)
            if (unified) purgeUnifiedVodCatalog(providerId)
        }
    }

    /** The unified catalogue keeps its own categories, page receipts and ordering rows. */
    private suspend fun purgeUnifiedVodCatalog(providerId: Long) {
        categoryDao.deleteByProviderAndType(providerId, ContentType.VOD.name)
        vodCategoryHydrationDao.deleteByProvider(providerId)
        vodCatalogEntryDao.deleteByProvider(providerId)
        catalogSyncDao.clearProviderCategoryStagesOfType(providerId, ContentType.VOD.name)
    }

    /** Zeroes the section's sync receipts so a later enable looks like a first sync and runs straight away. */
    private suspend fun resetSyncMetadata(providerId: Long, sections: Set<PurgedSection>) {
        transactionRunner.inTransaction {
            val current = syncMetadataDao.getSync(providerId) ?: return@inTransaction
            var updated = current
            if (PurgedSection.LIVE in sections) {
                updated = updated.copy(lastLiveSync = 0, lastLiveSuccess = 0, liveCount = 0)
            }
            if (PurgedSection.LIVE in sections || PurgedSection.GUIDE in sections) {
                updated = updated.copy(lastEpgSync = 0, lastEpgSuccess = 0, epgCount = 0)
            }
            if (PurgedSection.MOVIES in sections || PurgedSection.UNIFIED_VOD in sections) {
                updated = updated.copy(
                    lastMovieSync = 0,
                    lastMovieAttempt = 0,
                    lastMovieSuccess = 0,
                    lastMoviePartial = 0,
                    movieCount = 0,
                    movieSyncMode = "UNKNOWN",
                    movieWarningsCount = 0,
                    movieCatalogStale = false
                )
            }
            if (PurgedSection.SERIES in sections || PurgedSection.UNIFIED_VOD in sections) {
                updated = updated.copy(lastSeriesSync = 0, lastSeriesSuccess = 0, seriesCount = 0)
            }
            if (updated != current) syncMetadataDao.insertOrUpdate(updated)
        }
    }

    /** Runs [deleteChunk] in its own short transaction until a chunk comes back smaller than a full chunk. */
    private suspend fun deleteInChunks(deleteChunk: suspend () -> Int) {
        while (true) {
            val deleted = transactionRunner.inTransaction { deleteChunk() }
            if (deleted < CHUNK_ROWS) return
            yield()
        }
    }

    companion object {
        /** Same size as the provider delete in `ProviderRepositoryImpl`. */
        internal const val CHUNK_ROWS = 5_000
    }
}
