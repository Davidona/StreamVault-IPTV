package com.streamvault.core.ui.design

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The painted edge fade of [FocusSafeLazyColumn] covers its rows and not what lies beside the list. White rows and a
 * white surround, with a black fade: any dark pixel beside the list is the fade bleeding out.
 */
@RunWith(AndroidJUnit4::class)
class PaintedFadeBoundsTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val sidePadding = 40.dp

    @Test
    fun theFadeStopsAtTheRows() {
        setList(edgeBleed = 0.dp)

        listOf(1.dp, 199.dp).forEach { y ->
            assertThat(redAt(sidePadding - 2.dp, y)).isEqualTo(1f)
            assertThat(redAt(300.dp - sidePadding + 2.dp, y)).isEqualTo(1f)
            assertThat(redAt(sidePadding + 2.dp, y)).isLessThan(0.2f)
            assertThat(redAt(300.dp - sidePadding - 2.dp, y)).isLessThan(0.2f)
        }
    }

    @Test
    fun aListWithEdgeBleedFadesAcrossItsWholeWidth() {
        setList(edgeBleed = sidePadding - FocusOverflowPadding)

        listOf(1.dp, 199.dp).forEach { y ->
            assertThat(redAt(2.dp, y)).isLessThan(0.2f)
            assertThat(redAt(298.dp, y)).isLessThan(0.2f)
        }
    }

    private fun setList(edgeBleed: Dp) {
        composeRule.setContent {
            Box(Modifier.size(300.dp, 200.dp).background(Color.White).testTag("screen").padding(horizontal = sidePadding)) {
                FocusSafeLazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    // Rows are hidden past both edges, so both fades show.
                    state = rememberLazyListState(initialFirstVisibleItemIndex = 5),
                    edgeBleed = edgeBleed,
                    fadeBackdropAt = { Color.Black }
                ) {
                    items(20) { Box(Modifier.fillMaxWidth().height(60.dp).background(Color.White)) }
                }
            }
        }
        composeRule.waitForIdle()
    }

    private fun redAt(x: Dp, y: Dp): Float {
        val bitmap = composeRule.onNodeWithTag("screen").captureToImage().asAndroidBitmap()
        val pixel = with(composeRule.density) { bitmap.getPixel(x.roundToPx(), y.roundToPx()) }
        return android.graphics.Color.red(pixel) / 255f
    }
}
