package com.streamvault.feature.playback.player

import android.content.res.Resources
import androidx.annotation.StringRes
import com.streamvault.domain.settings.QualityLimitOverride
import com.streamvault.domain.settings.ScopedPlaybackQualityPreference
import com.streamvault.feature.playback.R
import java.util.Locale

enum class PlayerQualityLimitTarget { CONTENT, PROVIDER, PLAYBACK }

sealed interface PlayerQualityLimitAction {
    data class SetHeight(val target: PlayerQualityLimitTarget, val height: Int) : PlayerQualityLimitAction
    data class SetBitrate(val target: PlayerQualityLimitTarget, val bitrateBps: Long) : PlayerQualityLimitAction
    data class Remove(val target: PlayerQualityLimitTarget) : PlayerQualityLimitAction

    /** Plays this item without any limit, whatever the provider and Settings say. */
    data object LiftForContent : PlayerQualityLimitAction
}

/** One limit row of the video quality menu. [value] is what the row sets or removes. */
data class PlayerQualityLimitItem(
    val action: PlayerQualityLimitAction,
    @StringRes val label: Int,
    val value: ScopedPlaybackQualityPreference? = null
)

internal val NO_QUALITY_LIMIT = ScopedPlaybackQualityPreference(
    maxVideoHeight = QualityLimitOverride.NoAdditionalLimit,
    maxVideoBitrateBps = QualityLimitOverride.NoAdditionalLimit
)

/** Rows that take a limit away come first; a limit that is already set is not offered again. */
internal fun buildPlayerQualityLimitItems(
    isLive: Boolean,
    canLimitContent: Boolean,
    canLimitProvider: Boolean,
    currentHeight: Int?,
    currentBitrateBps: Long?,
    contentPreference: ScopedPlaybackQualityPreference?,
    providerPreference: ScopedPlaybackQualityPreference?,
    temporaryPreference: ScopedPlaybackQualityPreference?,
    hasGeneralLimit: Boolean
): List<PlayerQualityLimitItem> = buildList {
    fun remove(target: PlayerQualityLimitTarget, @StringRes label: Int, saved: ScopedPlaybackQualityPreference?) {
        if (saved != null) add(PlayerQualityLimitItem(PlayerQualityLimitAction.Remove(target), label, saved))
    }

    fun set(
        target: PlayerQualityLimitTarget,
        @StringRes label: Int,
        saved: ScopedPlaybackQualityPreference?,
        bitrateBps: Long?
    ) {
        currentHeight?.let { height ->
            val value = ScopedPlaybackQualityPreference(maxVideoHeight = QualityLimitOverride.Maximum(height))
            if (saved?.maxVideoHeight != value.maxVideoHeight) {
                add(PlayerQualityLimitItem(PlayerQualityLimitAction.SetHeight(target, height), label, value))
            }
        }
        bitrateBps?.let { bitrate ->
            val value = ScopedPlaybackQualityPreference(maxVideoBitrateBps = QualityLimitOverride.Maximum(bitrate))
            if (saved?.maxVideoBitrateBps != value.maxVideoBitrateBps) {
                add(PlayerQualityLimitItem(PlayerQualityLimitAction.SetBitrate(target, bitrate), label, value))
            }
        }
    }

    if (canLimitContent) {
        remove(
            PlayerQualityLimitTarget.CONTENT,
            if (isLive) R.string.player_quality_remove_channel else R.string.player_quality_remove_title,
            contentPreference
        )
    }
    if (canLimitProvider) {
        remove(PlayerQualityLimitTarget.PROVIDER, R.string.player_quality_remove_provider, providerPreference)
    }
    remove(PlayerQualityLimitTarget.PLAYBACK, R.string.player_quality_remove_playback, temporaryPreference)
    if (canLimitContent) {
        val hasOtherLimit = hasGeneralLimit || providerPreference?.hasMaximum() == true
        if (hasOtherLimit && contentPreference != NO_QUALITY_LIMIT) {
            add(
                PlayerQualityLimitItem(
                    PlayerQualityLimitAction.LiftForContent,
                    if (isLive) R.string.player_quality_no_limit_channel else R.string.player_quality_no_limit_title
                )
            )
        }
        set(
            PlayerQualityLimitTarget.CONTENT,
            if (isLive) R.string.player_quality_limit_channel else R.string.player_quality_limit_title,
            contentPreference,
            currentBitrateBps
        )
    }
    if (canLimitProvider) {
        set(
            PlayerQualityLimitTarget.PROVIDER,
            R.string.player_quality_limit_provider,
            providerPreference,
            currentBitrateBps
        )
    }
    set(PlayerQualityLimitTarget.PLAYBACK, R.string.player_quality_limit_playback, temporaryPreference, null)
}

private fun ScopedPlaybackQualityPreference.hasMaximum(): Boolean =
    maxVideoHeight is QualityLimitOverride.Maximum || maxVideoBitrateBps is QualityLimitOverride.Maximum

internal fun PlayerQualityLimitItem.text(resources: Resources): String =
    value?.let { resources.getString(label, qualityLimitValueText(resources, it)) } ?: resources.getString(label)

private fun qualityLimitValueText(resources: Resources, preference: ScopedPlaybackQualityPreference): String =
    listOfNotNull(
        (preference.maxVideoHeight as? QualityLimitOverride.Maximum)?.let {
            resources.getString(R.string.player_quality_value_height, it.value)
        },
        (preference.maxVideoBitrateBps as? QualityLimitOverride.Maximum)?.let {
            resources.getString(R.string.player_quality_value_bitrate, qualityMbps(it.value))
        }
    ).joinToString().ifEmpty { resources.getString(R.string.player_quality_no_limit_value) }

internal fun qualityMbps(bitrateBps: Long): String =
    String.format(Locale.getDefault(), "%.1f", bitrateBps / 1_000_000.0)
