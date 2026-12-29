package com.streamvault.feature.catalog.presentation.components

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class OnTvTimeLeftTest {
    @Test
    fun `under an hour uses minutes`() {
        assertThat(onTvTimeLeft(1)).isEqualTo(OnTvTimeLeft.Minutes(1))
        assertThat(onTvTimeLeft(59)).isEqualTo(OnTvTimeLeft.Minutes(59))
    }

    @Test
    fun `whole hours use hours only`() {
        assertThat(onTvTimeLeft(60)).isEqualTo(OnTvTimeLeft.Hours(1))
        assertThat(onTvTimeLeft(120)).isEqualTo(OnTvTimeLeft.Hours(2))
    }

    @Test
    fun `hours and minutes keep both parts`() {
        assertThat(onTvTimeLeft(61)).isEqualTo(OnTvTimeLeft.HoursMinutes(1, 1))
        assertThat(onTvTimeLeft(95)).isEqualTo(OnTvTimeLeft.HoursMinutes(1, 35))
    }

    @Test
    fun `non-positive input clamps to one minute`() {
        assertThat(onTvTimeLeft(0)).isEqualTo(OnTvTimeLeft.Minutes(1))
        assertThat(onTvTimeLeft(-5)).isEqualTo(OnTvTimeLeft.Minutes(1))
    }
}
