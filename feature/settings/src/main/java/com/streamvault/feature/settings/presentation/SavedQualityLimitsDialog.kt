package com.streamvault.feature.settings.presentation

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.streamvault.domain.settings.PlaybackQualityPreferenceScopeType
import com.streamvault.domain.settings.QualityLimitOverride
import com.streamvault.domain.settings.SavedPlaybackQualityLimit
import com.streamvault.domain.settings.ScopedPlaybackQualityPreference
import com.streamvault.feature.settings.R

/** Every limit saved for a provider, channel, movie or series. Selecting one removes it. */
@Composable
internal fun SavedQualityLimitsDialog(
    limits: List<SavedPlaybackQualityLimit>,
    onRemove: (SavedPlaybackQualityLimit) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    PremiumSelectionDialog(
        title = stringResource(R.string.settings_quality_saved_limits_title),
        subtitle = stringResource(R.string.settings_quality_saved_limits_hint),
        onDismiss = onDismiss
    ) {
        limits.forEachIndexed { index, limit ->
            LevelOption(
                level = index,
                text = savedLimitName(context, limit) + " · " + savedLimitValue(context, limit.preference),
                subtitle = limit.providerName,
                currentLevel = -1,
                onSelect = { onRemove(limit) }
            )
        }
    }
}

internal fun savedLimitName(context: Context, limit: SavedPlaybackQualityLimit): String {
    if (limit.scope.type == PlaybackQualityPreferenceScopeType.PROVIDER_DEFAULT) {
        return context.getString(R.string.settings_quality_saved_limit_provider)
    }
    val name = limit.contentName?.takeIf(String::isNotBlank)
        ?: return context.getString(R.string.settings_quality_saved_limit_unknown)
    return if (limit.scope.type == PlaybackQualityPreferenceScopeType.LIVE_CHANNEL_GROUP) {
        context.getString(R.string.settings_quality_saved_limit_all_versions, name)
    } else {
        name
    }
}

internal fun savedLimitValue(context: Context, preference: ScopedPlaybackQualityPreference): String =
    listOfNotNull(
        (preference.maxVideoHeight as? QualityLimitOverride.Maximum)?.let {
            formatQualityCapLabel(it.value, "")
        },
        (preference.maxVideoBitrateBps as? QualityLimitOverride.Maximum)?.let {
            context.getString(R.string.settings_quality_cap_mbps, (it.value / 1_000_000L).toInt().coerceAtLeast(1))
        }
    ).joinToString().ifEmpty { context.getString(R.string.settings_quality_cap_no_limit) }
