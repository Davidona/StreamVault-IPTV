package com.streamvault.core.ui.interaction

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.tv.material3.Text
import com.google.common.truth.Truth.assertWithMessage
import com.streamvault.core.ui.components.dialogs.PremiumDialogActionButton
import com.streamvault.core.ui.components.dialogs.PremiumDialogCheckRow
import com.streamvault.core.ui.components.dialogs.PremiumDialogFooterButton
import com.streamvault.core.ui.design.BrowseVisualStyle
import com.streamvault.core.ui.layout.AppLayout
import com.streamvault.core.ui.layout.LocalAppLayout
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** A button's label sits in the vertical middle of the button, whatever the device, orientation, height or font size. */
@RunWith(AndroidJUnit4::class)
class ButtonLabelCenteringTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val buttons: Map<String, @Composable (Modifier, String) -> Unit> = mapOf(
        "TvButton" to { m, label -> TvButton(onClick = {}, modifier = m) { Text(label) } },
        "TvMaterialButton" to { m, label -> TvMaterialButton(onClick = {}, modifier = m) { Text(label) } },
        "TvPrimaryButton" to { m, label -> TvPrimaryButton(onClick = {}, modifier = m) { Text(label) } },
        "TvSecondaryButton" to { m, label -> TvSecondaryButton(onClick = {}, modifier = m) { Text(label) } },
        "TvTertiaryButton" to { m, label -> TvTertiaryButton(onClick = {}, modifier = m) { Text(label) } },
        "DialogAction" to { m, label -> PremiumDialogActionButton(label = label, onClick = {}, modifier = m) },
        "DialogCheckRow" to { m, label ->
            PremiumDialogCheckRow(label = label, checked = true, onToggle = {}, modifier = m)
        },
        "DialogFooter" to { m, label -> PremiumDialogFooterButton(label = label, onClick = {}, modifier = m) },
    )

    private val heights: Map<String, Modifier> = mapOf(
        "own" to Modifier,
        "min48" to Modifier.heightIn(min = 48.dp),
        "min64" to Modifier.heightIn(min = 64.dp),
        "fixed56" to Modifier.height(56.dp),
        "fullWidthMin48" to Modifier.fillMaxWidth().heightIn(min = 48.dp),
    )

    @Test
    fun labelIsCentredInEveryLayoutHeightAndFontSize() {
        var layout by mutableStateOf(AppLayout.Tv)
        var fontScale by mutableStateOf(1f)
        var height by mutableStateOf("own")
        composeRule.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(
                LocalAppLayout provides layout,
                LocalDensity provides Density(density.density, fontScale),
            ) {
                BrowseVisualStyle {
                    Column { buttons.forEach { (name, button) -> button(heights.getValue(height).testTag(name), name) } }
                }
            }
        }
        AppLayout.entries.forEach { nextLayout ->
            listOf(1f, 1.3f, 2f).forEach { nextScale ->
                heights.keys.forEach { nextHeight ->
                    composeRule.runOnIdle {
                        layout = nextLayout
                        fontScale = nextScale
                        height = nextHeight
                    }
                    buttons.keys.forEach { assertCentred(it, it, "$nextLayout font=$nextScale height=$nextHeight") }
                }
            }
        }
    }

    @Test
    fun labelFollowsAButtonThatIsResizedWhileShown() {
        var minHeight by mutableStateOf(48.dp)
        composeRule.setContent {
            CompositionLocalProvider(LocalAppLayout provides AppLayout.Tv) {
                TvButton(onClick = {}, modifier = Modifier.heightIn(min = minHeight).testTag("b")) { Text("b") }
            }
        }
        listOf(48.dp, 80.dp, 44.dp, 120.dp, 0.dp).forEach { next ->
            composeRule.runOnIdle { minHeight = next }
            assertCentred("b", "b", "resized to $next")
            assertHeight("b", maxOf(next, 40.dp))
        }
    }

    @Test
    fun buttonStretchedByItsRowIsCentredAndShrinksAgain() {
        var neighbour by mutableStateOf(90.dp)
        composeRule.setContent {
            CompositionLocalProvider(LocalAppLayout provides AppLayout.Tv) {
                Row(Modifier.height(IntrinsicSize.Min)) {
                    TvButton(onClick = {}, modifier = Modifier.fillMaxHeight().testTag("b")) { Text("b") }
                    androidx.compose.foundation.layout.Spacer(Modifier.size(10.dp, neighbour))
                }
            }
        }
        assertHeight("b", 90.dp)
        assertCentred("b", "b", "stretched")
        composeRule.runOnIdle { neighbour = 60.dp }
        assertHeight("b", 60.dp)
        assertCentred("b", "b", "shrunk")
    }

    /** Centring must not change how tall a button is: 48dp under a finger, the caller's height elsewhere. */
    @Test
    fun centringKeepsTheButtonHeight() {
        var layout by mutableStateOf(AppLayout.Tv)
        composeRule.setContent {
            CompositionLocalProvider(LocalAppLayout provides layout) {
                Column {
                    TvButton(onClick = {}, modifier = Modifier.testTag("plain")) { Text("plain") }
                    TvSecondaryButton(onClick = {}, modifier = Modifier.testTag("secondary")) { Text("secondary") }
                    TvButton(onClick = {}, modifier = Modifier.heightIn(min = 48.dp).testTag("tall")) { Text("tall") }
                }
            }
        }
        AppLayout.entries.forEach { next ->
            composeRule.runOnIdle { layout = next }
            assertHeight("plain", if (next.isPhone) 48.dp else 40.dp)
            assertHeight("secondary", if (next.isPhone) 48.dp else 44.dp)
            assertHeight("tall", 48.dp)
        }
    }

    private fun assertCentred(tag: String, label: String, case: String) {
        val button = composeRule.onNodeWithTag(tag, useUnmergedTree = true).getUnclippedBoundsInRoot()
        val text = composeRule.onNodeWithText(label, useUnmergedTree = true).getUnclippedBoundsInRoot()
        val offset = (text.top + text.bottom) / 2 - (button.top + button.bottom) / 2
        assertWithMessage("$tag, $case: label is ${offset.value}dp from the middle")
            .that(offset.value).isWithin(0.75f).of(0f)
    }

    private fun assertHeight(tag: String, expected: Dp) {
        val actual = composeRule.onNodeWithTag(tag, useUnmergedTree = true).getUnclippedBoundsInRoot().height
        assertWithMessage("height of $tag").that(actual.value).isWithin(0.75f).of(expected.value)
    }
}
