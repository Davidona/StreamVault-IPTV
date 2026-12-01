package com.streamvault.feature.catalog.presentation.components

import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import com.streamvault.domain.model.VodVariantMetadata
import com.streamvault.feature.catalog.R
import java.util.Locale

@Composable
internal fun <T> vodVersionLabels(
    variants: List<T>,
    technicalLabel: (T) -> String,
    metadata: (T) -> VodVariantMetadata
): List<String> {
    val locale = LocalConfiguration.current.locales[0]
    val labels = variants.map { variant ->
        val info = metadata(variant)
        listOfNotNull(
            technicalLabel(variant).takeIf(String::isNotBlank),
            info.audioLanguage?.let {
                stringResource(R.string.vod_version_audio, Locale.forLanguageTag(it).getDisplayLanguage(locale))
            },
            info.subtitleLanguage?.let {
                stringResource(R.string.vod_version_subtitles, Locale.forLanguageTag(it).getDisplayLanguage(locale))
            },
            info.source,
            info.lowQualityTag
        ).joinToString(" · ")
    }
    val counts = labels.groupingBy { it }.eachCount()
    return labels.mapIndexed { index, label ->
        when {
            label.isBlank() -> stringResource(R.string.vod_version_number, index + 1)
            counts.getValue(label) > 1 -> listOf(label, stringResource(R.string.vod_version_number, index + 1))
                .joinToString(" · ")
            else -> label
        }
    }
}
