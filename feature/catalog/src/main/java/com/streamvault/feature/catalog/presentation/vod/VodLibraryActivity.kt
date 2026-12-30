package com.streamvault.feature.catalog.presentation.vod

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.flow.withIndex

/** A short trip away (details and back, a rotation) does not restart the library queries. */
internal const val VOD_HIDDEN_PAUSE_DELAY_MS = 5_000L

/**
 * Whether the library queries of a Movies or Series screen should run. They run while the screen shows and pause a
 * moment after it is hidden. A change of [access] (the source, or what may be shown) while hidden starts them
 * again, so that coming back never shows titles that have been hidden or locked in the meantime.
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal fun vodLibraryActive(screenVisible: Flow<Boolean>, access: Flow<Any?>): Flow<Boolean> =
    screenVisible.flatMapLatest { visible ->
        if (visible) {
            flowOf(true)
        } else {
            access.distinctUntilChanged().withIndex().transformLatest { (index, _) ->
                if (index == 0) delay(VOD_HIDDEN_PAUSE_DELAY_MS)
                emit(index > 0)
            }
        }
    }.distinctUntilChanged()

/** Collects this flow only while [active]; each return to active reads it afresh. */
@OptIn(ExperimentalCoroutinesApi::class)
internal fun <T> Flow<T>.whileActive(active: Flow<Boolean>): Flow<T> =
    active.flatMapLatest { if (it) this else emptyFlow() }
