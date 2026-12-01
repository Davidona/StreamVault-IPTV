package com.streamvault.data.util

import com.streamvault.data.preferences.PreferencesRepository
import com.streamvault.domain.model.VodDuplicateHandlingMode
import com.streamvault.domain.model.VodVariantObservation
import com.streamvault.domain.model.VodVariantPreferenceMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine

data class VodPresentationSettings(
    val duplicateHandlingMode: VodDuplicateHandlingMode,
    val preferenceMode: VodVariantPreferenceMode,
    val preferredVariants: Map<String, Long> = emptyMap(),
    val observations: Map<Long, VodVariantObservation> = emptyMap(),
    val preferredAudioLanguage: String? = null
)

internal fun PreferencesRepository.observeVodPresentationSettings(): Flow<VodPresentationSettings> =
    combine(
        vodDuplicateHandlingMode,
        vodVariantPreferenceMode,
        vodVariantSelections,
        vodVariantObservations,
        preferredAudioLanguage
    ) { duplicateMode, preferenceMode, selections, observations, language ->
        VodPresentationSettings(duplicateMode, preferenceMode, selections, observations, language)
    }
