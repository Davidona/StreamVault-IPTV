package com.streamvault.data.util

import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.Series
import com.streamvault.domain.model.VodDuplicateConfidence
import com.streamvault.domain.model.VodDuplicateHandlingMode
import com.streamvault.domain.model.VodVariantPreferenceMode
import org.junit.Test

class VodSeriesDeduplicationTest {

    @Test
    fun `accented series title still groups with its ascii equivalent`() {
        val accented = series(id = 1L, name = "Café Society", releaseDate = "2024-01-01")
        val ascii = series(id = 2L, name = "Cafe Society", releaseDate = "2024-01-01")

        val presented = buildPresentedSeries(
            series = listOf(accented, ascii),
            settings = VodPresentationSettings(
                duplicateHandlingMode = VodDuplicateHandlingMode.SMART,
                preferenceMode = VodVariantPreferenceMode.BALANCED
            )
        )

        assertThat(presented).hasSize(1)
        assertThat(presented.single().duplicateConfidence).isEqualTo(VodDuplicateConfidence.STRONG)
    }

    @Test
    fun compatibleTmdbCopiesStayGroupedWhenOneTitleHasAConflictingIdentity() {
        val versions = listOf(
            "4K-NF - Russian Doll (US)", "EN - Russian Doll (US)",
            "AR-SUBS - Russian Doll", "Unrelated"
        ).mapIndexed { index, title ->
            series((index + 1).toLong(), title, "2019-02-01").copy(tmdbId = 84977L)
        }

        val grouped = buildPresentedSeries(
            versions, VodPresentationSettings(VodDuplicateHandlingMode.GROUPED, VodVariantPreferenceMode.BEST_QUALITY)
        )
        assertThat(grouped).hasSize(2)
        assertThat(grouped.first().variants.map { it.rawSeriesId }).containsExactly(1L, 2L, 3L)
        assertThat(grouped.last().id).isEqualTo(4L)
    }

    private fun series(id: Long, name: String, releaseDate: String): Series = Series(
        id = id,
        name = name,
        releaseDate = releaseDate,
        providerId = 7L,
        lastModified = id
    )
}
