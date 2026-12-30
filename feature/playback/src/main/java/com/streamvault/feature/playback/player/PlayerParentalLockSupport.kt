package com.streamvault.feature.playback.player

import androidx.lifecycle.viewModelScope
import com.streamvault.domain.model.Category
import com.streamvault.domain.model.Channel
import com.streamvault.feature.playback.R
import kotlin.math.abs
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

private const val MILLIS_PER_MINUTE = 60_000L

/** What the player opens once the parental PIN is accepted. */
sealed interface PlayerParentalUnlockTarget {
    data class ChannelSelection(val channelId: Long, val closeOverlays: Boolean) : PlayerParentalUnlockTarget
    data class OverlayCategory(val category: Category) : PlayerParentalUnlockTarget
    data class LastVisitedCategory(val category: Category) : PlayerParentalUnlockTarget
    /** The channel a player restored after Android killed the app was showing. */
    data object RestoredChannel : PlayerParentalUnlockTarget
}

data class PlayerParentalPinPrompt(
    val target: PlayerParentalUnlockTarget,
    val error: String? = null
)

internal fun Category.isParentalProtected(): Boolean = isAdult || isUserProtected

/** Mirrors the Live home rule: protected categories are locked at levels 1 and 2 until unlocked. */
internal fun isPlayerCategoryLocked(
    category: Category,
    parentalControlLevel: Int,
    unlockedCategoryIds: Set<Long>
): Boolean = parentalControlLevel in 1..2 &&
    category.isParentalProtected() &&
    abs(category.id) !in unlockedCategoryIds

/**
 * Mirrors `isLiveHomeChannelLocked`: a channel is locked when it, its own category, or the
 * category being browsed is protected, unless one of those categories or the channel itself
 * was unlocked with the PIN.
 */
internal fun isPlayerChannelLocked(
    channel: Channel,
    categories: List<Category>,
    activeCategory: Category?,
    parentalControlLevel: Int,
    unlockedCategoryIds: Set<Long>,
    unlockedChannelIds: Set<Long>
): Boolean {
    if (parentalControlLevel !in 1..2) return false
    if (channel.id in unlockedChannelIds) return false
    val channelCategoryId = channel.categoryId
    val unlockedByChannelCategory = channelCategoryId != null && abs(channelCategoryId) in unlockedCategoryIds
    val unlockedByActiveCategory = activeCategory != null && abs(activeCategory.id) in unlockedCategoryIds
    if (unlockedByChannelCategory || unlockedByActiveCategory) return false
    val sourceCategory = channelCategoryId?.let { id -> categories.firstOrNull { it.id == id } }
    return channel.isAdult ||
        channel.isUserProtected ||
        activeCategory?.isParentalProtected() == true ||
        sourceCategory?.isParentalProtected() == true
}

/**
 * Next channel index in [direction] that is not locked, wrapping around the list. Zapping skips
 * locked channels instead of prompting for the PIN on every CH+/CH- press. Returns -1 when every
 * other channel is locked. A single-channel list returns the current index, as before.
 */
internal fun nextUnlockedChannelIndex(
    currentIndex: Int,
    channelCount: Int,
    direction: Int,
    isLocked: (Int) -> Boolean
): Int {
    if (currentIndex !in 0 until channelCount || direction == 0) return -1
    if (channelCount == 1) return currentIndex
    for (step in 1 until channelCount) {
        val index = ((currentIndex + direction * step) % channelCount + channelCount) % channelCount
        if (!isLocked(index)) return index
    }
    return -1
}

/**
 * Empties the player's own PIN unlocks every time the app relocks. What is already playing goes
 * on, but whatever is opened next asks for the PIN again.
 */
internal suspend fun dropUnlocksOnRelock(clearGeneration: Flow<Long>, vararg unlocks: MutableSet<Long>) {
    // The first value is the generation the player started in, not a relock.
    clearGeneration.drop(1).collect { unlocks.forEach { it.clear() } }
}

/** Whole minutes left in a PIN lockout, rounded up so the user never retries too early. */
internal fun parentalPinLockoutMinutes(remainingMs: Long): Int {
    if (remainingMs <= 0L) return 0
    return ((remainingMs + MILLIS_PER_MINUTE - 1) / MILLIS_PER_MINUTE).toInt()
}

/**
 * Categories unlocked in Live home (all providers, as Live home merges them for combined
 * profiles) plus categories unlocked with the PIN inside the player.
 */
internal fun PlayerViewModel.parentalUnlockedCategoryIds(): Set<Long> = buildSet {
    parentalControlManager.unlockedCategoriesByProvider.value.values.forEach { categoryIds ->
        categoryIds.forEach { add(abs(it)) }
    }
    parentalSessionUnlockedCategoryIds.forEach { add(abs(it)) }
}

internal fun PlayerViewModel.isChannelParentalLocked(
    channel: Channel,
    activeCategoryId: Long? = currentCategoryId
): Boolean {
    val level = parentalControlLevelFlow.value
    if (level !in 1..2) return false
    val categories = availableCategoriesFlow.value
    return isPlayerChannelLocked(
        channel = channel,
        categories = categories,
        activeCategory = activeCategoryId?.let { id -> categories.firstOrNull { it.id == id } },
        parentalControlLevel = level,
        unlockedCategoryIds = parentalUnlockedCategoryIds(),
        unlockedChannelIds = parentalSessionUnlockedChannelIds
    )
}

internal fun PlayerViewModel.isCategoryParentalLocked(category: Category): Boolean =
    isPlayerCategoryLocked(
        category = category,
        parentalControlLevel = parentalControlLevelFlow.value,
        unlockedCategoryIds = parentalUnlockedCategoryIds()
    )

/** Asks for the parental PIN, or explains that none exists yet so there is nothing to enter. */
internal fun PlayerViewModel.requestParentalUnlock(target: PlayerParentalUnlockTarget) {
    viewModelScope.launch {
        if (!playerPreferencesCoordinator.hasParentalPin.first()) {
            showPlayerNotice(appContext.getString(R.string.player_parental_pin_not_set))
            return@launch
        }
        parentalPinPromptFlow.value = PlayerParentalPinPrompt(target)
    }
}

fun PlayerViewModel.dismissParentalPinPrompt() {
    // Without the PIN a restored player has nothing to show: leave it.
    if (parentalPinPromptFlow.value?.target == PlayerParentalUnlockTarget.RestoredChannel) {
        _sleepTimerExitEvent.value += 1
    }
    parentalPinPromptFlow.value = null
}

fun PlayerViewModel.submitParentalPin(pin: String) {
    val prompt = parentalPinPromptFlow.value ?: return
    viewModelScope.launch {
        val accepted = playerPreferencesCoordinator.verifyParentalPin(pin)
        if (parentalPinPromptFlow.value?.target != prompt.target) return@launch
        if (!accepted) {
            parentalPinPromptFlow.value = prompt.copy(error = parentalPinRejectedMessage())
            return@launch
        }
        parentalPinPromptFlow.value = null
        applyParentalUnlock(prompt.target)
    }
}

private suspend fun PlayerViewModel.parentalPinRejectedMessage(): String {
    if (!playerPreferencesCoordinator.hasParentalPin.first()) {
        return appContext.getString(R.string.player_parental_pin_not_set)
    }
    val lockoutMinutes = parentalPinLockoutMinutes(playerPreferencesCoordinator.parentalPinLockoutRemainingMs())
    return if (lockoutMinutes > 0) {
        appContext.getString(R.string.player_parental_pin_locked_out, lockoutMinutes)
    } else {
        appContext.getString(R.string.home_incorrect_pin)
    }
}

private fun PlayerViewModel.applyParentalUnlock(target: PlayerParentalUnlockTarget) {
    when (target) {
        is PlayerParentalUnlockTarget.ChannelSelection -> {
            parentalSessionUnlockedChannelIds += target.channelId
            // closeOverlays marks a pick from the channel list overlay (browsed category or Recent row).
            switchToSelectedChannel(target.channelId, fromOverlay = target.closeOverlays)
        }
        is PlayerParentalUnlockTarget.OverlayCategory -> {
            parentalSessionUnlockedCategoryIds += abs(target.category.id)
            selectCategoryFromOverlay(target.category)
        }
        is PlayerParentalUnlockTarget.LastVisitedCategory -> {
            parentalSessionUnlockedCategoryIds += abs(target.category.id)
            openLastVisitedCategory()
        }
        PlayerParentalUnlockTarget.RestoredChannel -> openUnlockedRestoredChannel()
    }
}
