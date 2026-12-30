package com.streamvault.feature.catalog.presentation

import com.streamvault.domain.trakt.TraktHistorySync
import com.streamvault.domain.trakt.TraktHistorySyncResult

internal class NoopTraktHistorySync : TraktHistorySync {
    override suspend fun sync(): TraktHistorySyncResult = TraktHistorySyncResult.Success(0, 0, 0, 0)
}
