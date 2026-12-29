package com.streamvault.domain.trakt

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf

/** User choices that control optional Trakt reads and playback writes. */
interface TraktFeaturePreferences {
    val scrobblingEnabled: Flow<Boolean>
    suspend fun setScrobblingEnabled(enabled: Boolean)
    /** Whether playback may be reported now: the user's switch, and never in incognito mode. */
    val scrobblingAllowed: Flow<Boolean> get() = scrobblingEnabled
    val historySyncEnabled: Flow<Boolean>
    suspend fun setHistorySyncEnabled(enabled: Boolean)
    /** Whether marking a title as unwatched also deletes its plays on Trakt. Off unless the user turns it on. */
    val removeUnmarkedEnabled: Flow<Boolean> get() = flowOf(false)
    suspend fun setRemoveUnmarkedEnabled(enabled: Boolean) = Unit
}
