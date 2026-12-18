package com.streamvault.feature.provider.setup

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.streamvault.core.ui.design.browse.AccentAmber
import com.streamvault.core.ui.design.browse.OnBackground
import com.streamvault.domain.model.StalkerCompatibilityRegistry
import com.streamvault.domain.model.StalkerCompatibilityProfileIds
import com.streamvault.domain.model.StalkerProfileVerification
import com.streamvault.domain.model.StalkerProtocolFamily
import com.streamvault.feature.provider.R

@Composable
internal fun StalkerCompatibilitySelector(
    profileId: String,
    onProfileSelected: (String) -> Unit
) {
    var showProfiles by rememberSaveable { mutableStateOf(false) }
    val selectedProfile = StalkerCompatibilityRegistry.find(profileId)
    val automaticLabel = stringResource(R.string.setup_stalker_profile_automatic)
    val customLabel = stringResource(R.string.setup_stalker_profile_custom)

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.setup_stalker_selector_title), style = MaterialTheme.typography.titleSmall, color = OnBackground)
        SmallActionButton(
            text = stringResource(R.string.setup_stalker_model_label, selectedProfile?.displayName ?: automaticLabel),
            onClick = { showProfiles = !showProfiles }
        )
        AnimatedVisibility(showProfiles) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                SmallActionButton(
                    text = automaticLabel,
                    selected = profileId == StalkerCompatibilityProfileIds.AUTO,
                    onClick = {
                        onProfileSelected(StalkerCompatibilityProfileIds.AUTO)
                        showProfiles = false
                    }
                )
                // Setup only offers classic MAG models; Ministra API v3 is not reachable from here.
                StalkerCompatibilityRegistry.profiles
                    .filter { it.protocolFamily == StalkerProtocolFamily.CLASSIC_MAG }
                    .groupBy { it.generation }
                    .forEach { (generation, profiles) ->
                        Text(generation, style = MaterialTheme.typography.labelMedium, color = OnBackground.copy(alpha = 0.72f))
                        profiles.forEach { option ->
                            val experimental = option.verification == StalkerProfileVerification.EXPERIMENTAL
                            val optionLabel = if (experimental) {
                                stringResource(R.string.setup_stalker_profile_experimental_suffix, option.displayName)
                            } else {
                                option.displayName
                            }
                            SmallActionButton(
                                text = optionLabel,
                                selected = option.id == profileId,
                                onClick = {
                                    onProfileSelected(option.id)
                                    showProfiles = false
                                }
                            )
                        }
                    }
                Text(
                    stringResource(R.string.setup_stalker_experimental_helper),
                    style = MaterialTheme.typography.bodySmall,
                    color = AccentAmber
                )
                SmallActionButton(
                    text = customLabel,
                    selected = profileId == StalkerCompatibilityProfileIds.CUSTOM,
                    onClick = {
                        onProfileSelected(StalkerCompatibilityProfileIds.CUSTOM)
                        showProfiles = false
                    }
                )
            }
        }
    }
}

