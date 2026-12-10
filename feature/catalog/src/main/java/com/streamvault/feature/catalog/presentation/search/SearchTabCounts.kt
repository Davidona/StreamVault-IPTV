package com.streamvault.feature.catalog.presentation.search

/**
 * Most results the search keeps per section. A count that reaches it may have been cut off, so the tabs show it as
 * "120+" and never a higher number.
 */
const val MAX_SEARCH_RESULTS_PER_SECTION = 120

/**
 * Per-section limit of the search while a sort or filter is on, so they act on far more than the [MAX_SEARCH_RESULTS_PER_SECTION]
 * most relevant hits. Bounded because the hits are hydrated into memory on a TV; the refined lists are cut back to the
 * default cap before they are shown or counted.
 */
const val REFINED_SEARCH_RESULT_LIMIT = 1_000

/** The part of a search that [tab] shows. */
fun SearchResultSet.scopedTo(tab: SearchTab): SearchResultSet = when (tab) {
    SearchTab.ALL -> this
    SearchTab.LIVE -> SearchResultSet(channels = channels)
    SearchTab.MOVIES -> SearchResultSet(movies = movies)
    SearchTab.SERIES -> SearchResultSet(series = series)
}

/** What each tab would list for these results under its own sort and filters, so a chip never promises more than its page shows. */
fun SearchResultSet.tabCounts(refinementsFor: (SearchTab) -> SearchRefinements): Map<SearchTab, Int> =
    SearchTab.values().associateWith { tab -> scopedTo(tab).refined(refinementsFor(tab), MAX_SEARCH_RESULTS_PER_SECTION).total }
