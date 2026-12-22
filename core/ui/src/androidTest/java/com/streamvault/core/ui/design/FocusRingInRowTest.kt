package com.streamvault.core.ui.design

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.tv.material3.ClickableSurfaceDefaults
import com.google.common.truth.Truth.assertThat
import com.streamvault.core.ui.interaction.TvClickableSurface
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The focus ring of a tall card in a scrolling [FocusSafeLazyRow] is as thick at the top and bottom as at the side. */
@RunWith(AndroidJUnit4::class)
class FocusRingInRowTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun theRowDoesNotCutTheRingOfATallCard() {
        val focus = FocusRequester()
        composeRule.setContent {
            BrowseVisualStyle {
                Box(Modifier.size(500.dp, 300.dp).background(Color.Black).testTag("screen").padding(30.dp)) {
                    FocusSafeLazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        items(8) { index ->
                            TvClickableSurface(
                                onClick = {},
                                modifier = Modifier.size(120.dp, 224.dp)
                                    .then(if (index == 0) Modifier.focusRequester(focus) else Modifier),
                                shape = ClickableSurfaceDefaults.shape(BrowseShapes.Panel)
                            ) { Box(Modifier.fillMaxSize().background(Color.Red)) }
                        }
                    }
                }
            }
        }
        composeRule.runOnIdle { focus.requestFocus() }
        composeRule.waitForIdle()

        val image = composeRule.onNodeWithTag("screen").captureToImage().asAndroidBitmap().copy(Bitmap.Config.ARGB_8888, false)
        val px = { dp: Int -> with(composeRule.density) { dp.dp.roundToPx() } }
        val ring = BrowseColors.Focus.toArgb()
        val column = (0 until image.height).map { image.getPixel(px(90), it) == ring }
        // Up to the card's middle, so this counts the left side of the ring only.
        val row = (0 until px(90)).map { image.getPixel(it, px(142)) == ring }
        val top = column.take(image.height / 2).count { it }
        val bottom = column.drop(image.height / 2).count { it }
        val side = row.count { it }

        assertThat(side).isGreaterThan(0)
        assertThat(top).isAtLeast(side - 1)
        assertThat(bottom).isAtLeast(side - 1)
    }
}
