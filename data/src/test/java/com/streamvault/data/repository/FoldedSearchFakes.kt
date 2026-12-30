package com.streamvault.data.repository

import com.streamvault.data.local.dao.FoldedSearchDao
import com.streamvault.data.local.dao.SearchIndexFillDao
import com.streamvault.data.local.entity.SearchIndexFillEntity
import kotlinx.coroutines.flow.flowOf
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever
import kotlinx.coroutines.runBlocking

/** The state of an upgraded install whose index is still being filled: every search uses the old index. */
internal fun foldedSearchStillFilling(): FoldedCatalogSearch {
    val state = SearchIndexFillEntity(
        section = 0, lastId = 0, channelsMaxId = 1, moviesMaxId = 1, seriesMaxId = 1, rowsDone = 0, percent = 0
    )
    val fillDao = mock<SearchIndexFillDao> { on { observe() } doReturn flowOf(state) }
    runBlocking { whenever(fillDao.get()).thenReturn(state) }
    return FoldedCatalogSearch(mock<FoldedSearchDao>(), fillDao)
}

/** A finished index that answers from [dao]. */
internal fun foldedSearchReady(dao: FoldedSearchDao): FoldedCatalogSearch =
    FoldedCatalogSearch(dao, mock<SearchIndexFillDao> { on { observe() } doReturn flowOf(null) })
