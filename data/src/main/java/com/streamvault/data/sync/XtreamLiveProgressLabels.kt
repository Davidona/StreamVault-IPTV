package com.streamvault.data.sync

import com.streamvault.domain.sync.SyncMessageCode

/** Shared user-facing milestones for Add Provider, Settings, and background live sync. */
internal object XtreamLiveProgressLabels {
    val LOADING = syncMessage(SyncMessageCode.PROGRESS_LOADING_LIVE_TV)
    val SAVING = syncMessage(SyncMessageCode.PROGRESS_SAVING_LIVE_TV)
    val READY = syncMessage(SyncMessageCode.PROGRESS_LIVE_TV_READY)
}
