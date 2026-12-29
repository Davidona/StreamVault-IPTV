package com.streamvault.feature.playback.player

import android.os.Bundle
import androidx.lifecycle.viewModelScope
import com.streamvault.domain.model.ContentType
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

private const val KEY_PROCESS = "process"

/** Tells a state saved by this process from one saved before Android killed an earlier one. */
private val processToken = java.util.UUID.randomUUID().toString()

internal data class RestoredChannel(val channelId: Long, val providerId: Long, val categoryId: Long)

/** A live channel a restored player has not opened yet, because it may need the PIN again. */
internal class RestoredChannelGate(
    val channel: RestoredChannel,
    val snapshot: PlayerProcessRestoreSnapshot?,
    val open: () -> Unit
)

/**
 * Marks [snapshot] with the process that saves it. While the PIN is still being asked for, the mark
 * is left out, so a recreated activity asks again.
 */
internal fun processRestoreState(snapshot: Bundle?, unlockPending: Boolean): Bundle =
    (snapshot ?: Bundle()).apply { if (!unlockPending) putString(KEY_PROCESS, processToken) }

internal fun isSavedByEarlierProcess(saved: Bundle?): Boolean =
    saved != null && saved.getString(KEY_PROCESS) != processToken

/** The live channel a restore is about to open; null for anything the parental lock has no say in. */
internal fun restoredChannel(
    contentType: String,
    channelId: Long,
    providerId: Long,
    categoryId: Long
): RestoredChannel? = RestoredChannel(channelId, providerId, categoryId)
    .takeIf { contentType.equals(ContentType.LIVE.name, ignoreCase = true) && channelId > 0L }

/**
 * The screen that opened the player applied the parental lock, but the unlock ended with that
 * process. Opens the channel at once when it is not locked, and asks for the PIN otherwise.
 */
internal fun PlayerViewModel.openRestoredChannel(gate: RestoredChannelGate) {
    restoredChannelGate = gate
    viewModelScope.launch {
        val locked = isRestoredChannelLocked(gate.channel)
        if (restoredChannelGate !== gate) return@launch
        if (locked) {
            parentalPinPromptFlow.value = PlayerParentalPinPrompt(PlayerParentalUnlockTarget.RestoredChannel)
        } else {
            restoredChannelGate = null
            gate.open()
        }
    }
}

private suspend fun PlayerViewModel.isRestoredChannelLocked(restored: RestoredChannel): Boolean {
    val level = playerPreferencesCoordinator.parentalControlLevel.first()
    if (level !in 1..2) return false
    val channel = playerChannelCoordinator.getChannel(restored.channelId) ?: return false
    val categories = playerChannelCoordinator.getCategories(channel.providerId).first()
    return isPlayerChannelLocked(
        channel = channel,
        categories = categories,
        activeCategory = categories.firstOrNull { it.id == restored.categoryId },
        parentalControlLevel = level,
        unlockedCategoryIds = parentalUnlockedCategoryIds(),
        unlockedChannelIds = if (parentalControlManager.isChannelUnlocked(channel.providerId, channel.id)) {
            setOf(channel.id)
        } else {
            emptySet()
        }
    )
}

/** The PIN was accepted for the channel the restored player holds back. */
internal fun PlayerViewModel.openUnlockedRestoredChannel() {
    val gate = restoredChannelGate ?: return
    restoredChannelGate = null
    parentalControlManager.unlockChannel(gate.channel.providerId, gate.channel.channelId)
    gate.open()
}
