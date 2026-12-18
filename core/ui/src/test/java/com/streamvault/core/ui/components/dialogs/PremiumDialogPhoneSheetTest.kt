package com.streamvault.core.ui.components.dialogs

import androidx.compose.ui.unit.dp
import com.google.common.truth.Truth.assertThat
import org.junit.Test

class PremiumDialogPhoneSheetTest {

    @Test
    fun `side sheet takes 55 percent of a small landscape phone`() {
        assertThat(phoneSideSheetWidth(640.dp)).isEqualTo(352.dp)
    }

    @Test
    fun `side sheet never grows past 400dp`() {
        assertThat(phoneSideSheetWidth(900.dp)).isEqualTo(400.dp)
    }

    @Test
    fun `bottom sheet leaves a tenth of the screen visible`() {
        assertThat(phoneBottomSheetMaxHeight(800.dp)).isEqualTo(720.dp)
    }

    @Test
    fun `a short drag springs back`() {
        assertThat(shouldDismissSheet(dragPx = 100f, sheetHeightPx = 1000f, velocityPx = 0f, flingThresholdPx = 3000f)).isFalse()
    }

    @Test
    fun `a drag past a quarter of the sheet dismisses`() {
        assertThat(shouldDismissSheet(dragPx = 250f, sheetHeightPx = 1000f, velocityPx = 0f, flingThresholdPx = 3000f)).isTrue()
    }

    @Test
    fun `a downward fling dismisses after a short drag`() {
        assertThat(shouldDismissSheet(dragPx = 40f, sheetHeightPx = 1000f, velocityPx = 3200f, flingThresholdPx = 3000f)).isTrue()
    }

    @Test
    fun `an upward fling or no drag never dismisses`() {
        assertThat(shouldDismissSheet(dragPx = 0f, sheetHeightPx = 1000f, velocityPx = 5000f, flingThresholdPx = 3000f)).isFalse()
        assertThat(shouldDismissSheet(dragPx = 40f, sheetHeightPx = 1000f, velocityPx = -5000f, flingThresholdPx = 3000f)).isFalse()
    }

    @Test
    fun `an unmeasured sheet is not dismissed by distance`() {
        assertThat(shouldDismissSheet(dragPx = 10f, sheetHeightPx = 0f, velocityPx = 0f, flingThresholdPx = 3000f)).isFalse()
    }
}
