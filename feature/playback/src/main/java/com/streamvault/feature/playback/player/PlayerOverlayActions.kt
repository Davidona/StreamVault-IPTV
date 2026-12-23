package com.streamvault.feature.playback.player

import android.content.Context
import android.os.Build
import android.view.accessibility.AccessibilityManager
import androidx.lifecycle.viewModelScope
import com.streamvault.domain.model.Category
import com.streamvault.domain.model.Channel
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.VirtualCategoryIds
import com.streamvault.domain.repository.ChannelRepository
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private const val DIAGNOSTICS_EXTRA_VISIBLE_MS = 10_000L

private fun Context.accessibilityManager(): AccessibilityManager? =
    getSystemService(Context.ACCESSIBILITY_SERVICE) as? AccessibilityManager

/**
 * How long controls stay before they hide themselves. Null means they stay: with a screen reader exploring by
 * touch there is no telling when the viewer is done. Otherwise the system's "time to take action" setting
 * can stretch [timeoutMs].
 */
internal fun autoHideDelayMs(manager: AccessibilityManager?, timeoutMs: Long): Long? {
    if (manager == null) return timeoutMs
    if (manager.isTouchExplorationEnabled) return null
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return timeoutMs
    return manager.getRecommendedTimeoutMillis(
        timeoutMs.toInt(),
        AccessibilityManager.FLAG_CONTENT_CONTROLS or
            AccessibilityManager.FLAG_CONTENT_ICONS or
            AccessibilityManager.FLAG_CONTENT_TEXT
    ).toLong()
}

fun PlayerViewModel.openChannelListOverlay(preserveCategoryBrowse: Boolean = false) {
    if (isSingleStreamFlow.value) return
    clearNumericChannelInput()
    if (!preserveCategoryBrowse) endOverlayCategoryBrowse()
    showChannelListOverlayFlow.value = true
    showCategoryListOverlayFlow.value = false
    showEpgOverlayFlow.value = false
    showFullGuideOverlayFlow.value = false
    showChannelInfoOverlayFlow.value = false
    showControlsFlow.value = false
    scheduleLiveOverlayAutoHide()
}

fun PlayerViewModel.openCategoryListOverlay() {
    if (isSingleStreamFlow.value) return
    if (currentProviderId <= 0 || availableCategoriesFlow.value.isEmpty()) return
    showCategoryListOverlayFlow.value = true
    showChannelListOverlayFlow.value = false
    showFullGuideOverlayFlow.value = false
    scheduleLiveOverlayAutoHide()
}

fun PlayerViewModel.selectCategoryFromOverlay(category: Category) {
    if (isCategoryParentalLocked(category)) {
        requestParentalUnlock(PlayerParentalUnlockTarget.OverlayCategory(category))
        return
    }
    showCategoryListOverlayFlow.value = false
    // Browsing only: the zapping list changes when a channel from this category is picked.
    browseOverlayCategory(categoryId = category.id, isVirtual = category.isVirtual)
    openChannelListOverlay(preserveCategoryBrowse = true)
}

fun PlayerViewModel.openEpgOverlay() {
    if (isSingleStreamFlow.value) return
    clearNumericChannelInput()
    showEpgOverlayFlow.value = true
    showChannelListOverlayFlow.value = false
    showCategoryListOverlayFlow.value = false
    showFullGuideOverlayFlow.value = false
    showChannelInfoOverlayFlow.value = false
    showControlsFlow.value = false
    scheduleLiveOverlayAutoHide()
}

fun PlayerViewModel.openFullGuideOverlay() {
    if (isSingleStreamFlow.value) return
    if (currentContentType != ContentType.LIVE) return
    clearNumericChannelInput()
    showFullGuideOverlayFlow.value = true
    showChannelListOverlayFlow.value = false
    showCategoryListOverlayFlow.value = false
    showEpgOverlayFlow.value = false
    showChannelInfoOverlayFlow.value = false
    showDiagnosticsFlow.value = false
    showControlsFlow.value = false
    channelInfoHideJob?.cancel()
    clearLiveOverlayAutoHide()
    clearDiagnosticsAutoHide()
}

fun PlayerViewModel.closeFullGuideOverlay() {
    showFullGuideOverlayFlow.value = false
    playerEngine.setScrubbingMode(false)
}

fun PlayerViewModel.playChannelFromGuideOverlay(
    channel: Channel,
    selectedGuideCategoryId: Long,
    favoritesOnly: Boolean,
    combinedProfileId: Long?
) {
    if (currentContentType != ContentType.LIVE || channel.streamUrl.isBlank()) return
    val playbackCategoryId = when {
        favoritesOnly -> VirtualCategoryIds.FAVORITES
        selectedGuideCategoryId != ChannelRepository.ALL_CHANNELS_ID -> selectedGuideCategoryId
        else -> ChannelRepository.ALL_CHANNELS_ID
    }
    val categoryIsVirtual = playbackCategoryId == VirtualCategoryIds.FAVORITES || playbackCategoryId < 0L
    val currentListIndex = channelList.indexOfFirst { it.id == channel.id }

    clearNumericChannelInput()
    closeFullGuideOverlay()

    if (isPlayingLiveChannel(channel.id)) {
        // Restarting the playing channel would rebuffer it and drop the timeshift buffer.
        closeOverlays()
        return
    }

    if (currentListIndex != -1) {
        changeChannel(currentListIndex)
        closeOverlays()
        playerEngine.setScrubbingMode(false)
        return
    }

    val deferred = deferZapForConnectionCheck(channel) {
        playChannelFromGuideOverlay(channel, selectedGuideCategoryId, favoritesOnly, combinedProfileId)
    }
    if (deferred) return

    currentChannelFlow.value?.takeIf { it.id != channel.id }?.let { previousChannel = it }
    prepare(
        streamUrl = channel.streamUrl,
        epgChannelId = channel.epgChannelId,
        internalChannelId = channel.id,
        categoryId = playbackCategoryId,
        providerId = channel.providerId,
        isVirtual = categoryIsVirtual,
        combinedProfileId = combinedProfileId,
        contentType = ContentType.LIVE.name,
        title = channel.name,
        artworkUrl = channel.logoUrl,
        showResumePrompt = false
    )
    playerEngine.setScrubbingMode(false)
    closeOverlays()
}

/**
 * [mode] is [ChannelInfoOverlayMode.PASSIVE] when the overlay only reports a channel change and
 * [ChannelInfoOverlayMode.ACTIVE] when the viewer asked for it (OK, Info, a tap). A channel change
 * always ends passive, even from an active overlay.
 */
fun PlayerViewModel.openChannelInfoOverlay(mode: ChannelInfoOverlayMode) {
    clearNumericChannelInput()
    // Set the mode first: the screen must never see a visible overlay with the previous mode.
    channelInfoOverlayModeFlow.value = mode
    showChannelInfoOverlayFlow.value = true
    showChannelListOverlayFlow.value = false
    showCategoryListOverlayFlow.value = false
    showEpgOverlayFlow.value = false
    showFullGuideOverlayFlow.value = false
    showControlsFlow.value = false
    channelInfoHideJob?.cancel()
    scheduleLiveOverlayAutoHide()
}

fun PlayerViewModel.closeChannelInfoOverlay() {
    channelInfoHideJob?.cancel()
    showChannelInfoOverlayFlow.value = false
    liveOverlayAutoHidePaused = false
    if (!hasVisibleTransientLiveOverlay()) clearLiveOverlayAutoHide()
}

fun PlayerViewModel.closeOverlays() {
    clearNumericChannelInput()
    showChannelListOverlayFlow.value = false
    showCategoryListOverlayFlow.value = false
    showEpgOverlayFlow.value = false
    showFullGuideOverlayFlow.value = false
    showChannelInfoOverlayFlow.value = false
    showDiagnosticsFlow.value = false
    liveOverlayAutoHidePaused = false
    channelInfoHideJob?.cancel()
    clearLiveOverlayAutoHide()
    clearDiagnosticsAutoHide()
}

fun PlayerViewModel.toggleDiagnostics() {
    showDiagnosticsFlow.value = !showDiagnosticsFlow.value
    if (showDiagnosticsFlow.value) {
        scheduleDiagnosticsAutoHide()
    } else {
        clearDiagnosticsAutoHide()
    }
}

/** Holds the live overlay open while a side sheet is showing; closing the sheet restarts the idle countdown. */
fun PlayerViewModel.setLiveOverlayAutoHidePaused(paused: Boolean) {
    if (liveOverlayAutoHidePaused == paused) return
    liveOverlayAutoHidePaused = paused
    if (paused) {
        clearLiveOverlayAutoHide()
    } else if (hasVisibleTransientLiveOverlay()) {
        scheduleLiveOverlayAutoHide()
    }
}

fun PlayerViewModel.onLiveOverlayInteraction() {
    if (hasVisibleTransientLiveOverlay()) {
        scheduleLiveOverlayAutoHide()
    }
    if (showDiagnosticsFlow.value) {
        scheduleDiagnosticsAutoHide()
    }
}

fun PlayerViewModel.hideControlsAfterDelay() {
    controlsHideJob?.cancel()
    if (controlsHeldForScrub) return
    val delayMs = autoHideDelayMs(appContext.accessibilityManager(), playerControlsTimeoutMs) ?: return
    controlsHideJob = viewModelScope.launch {
        delay(delayMs)
        showControlsFlow.value = false
    }
}

fun PlayerViewModel.refreshControlsAutoHide() {
    if (showControlsFlow.value) {
        hideControlsAfterDelay()
    }
}

fun PlayerViewModel.cancelControlsAutoHide() {
    controlsHideJob?.cancel()
    controlsHideJob = null
}

internal fun PlayerViewModel.hideZapOverlayAfterDelay() {
    zapOverlayJob?.cancel()
    zapOverlayJob = viewModelScope.launch {
        delay(liveOverlayTimeoutMs)
        showZapOverlayFlow.value = false
    }
}

internal fun PlayerViewModel.hasVisibleTransientLiveOverlay(): Boolean =
    showChannelInfoOverlayFlow.value ||
        showChannelListOverlayFlow.value ||
        showCategoryListOverlayFlow.value ||
        showEpgOverlayFlow.value

internal fun PlayerViewModel.clearLiveOverlayAutoHide() {
    liveOverlayHideJob?.cancel()
    liveOverlayHideJob = null
}

internal fun PlayerViewModel.clearDiagnosticsAutoHide() {
    diagnosticsHideJob?.cancel()
    diagnosticsHideJob = null
}

internal fun PlayerViewModel.scheduleLiveOverlayAutoHide() {
    if (currentContentType != ContentType.LIVE) {
        clearLiveOverlayAutoHide()
        return
    }
    liveOverlayHideJob?.cancel()
    liveOverlayHideJob = null
    if (liveOverlayAutoHidePaused) return
    // The banner that only reports a channel change has nothing to move through, so it always leaves.
    val passiveBannerOnly = showChannelInfoOverlayFlow.value &&
        channelInfoOverlayModeFlow.value == ChannelInfoOverlayMode.PASSIVE &&
        !showChannelListOverlayFlow.value && !showCategoryListOverlayFlow.value && !showEpgOverlayFlow.value
    val delayMs = if (passiveBannerOnly) {
        liveOverlayTimeoutMs
    } else {
        autoHideDelayMs(appContext.accessibilityManager(), liveOverlayTimeoutMs) ?: return
    }
    liveOverlayHideJob = viewModelScope.launch {
        delay(delayMs)
        showChannelInfoOverlayFlow.value = false
        showChannelListOverlayFlow.value = false
        showCategoryListOverlayFlow.value = false
        showEpgOverlayFlow.value = false
    }
}

internal fun PlayerViewModel.scheduleDiagnosticsAutoHide() {
    if (currentContentType != ContentType.LIVE) {
        clearDiagnosticsAutoHide()
        return
    }
    diagnosticsHideJob?.cancel()
    diagnosticsHideJob = viewModelScope.launch {
        delay(diagnosticsTimeoutMs + DIAGNOSTICS_EXTRA_VISIBLE_MS)
        showDiagnosticsFlow.value = false
    }
}
