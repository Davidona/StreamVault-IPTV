package com.streamvault.core.ui.components.dialogs

import android.graphics.Bitmap
import android.graphics.Color as AndroidColor
import android.os.ParcelFileDescriptor
import android.view.KeyEvent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import com.streamvault.core.ui.theme.StreamVaultTheme
import com.streamvault.core.ui.theme.SurfaceElevated
import com.streamvault.core.ui.theme.TextPrimary
import com.streamvault.core.ui.theme.TextSecondary
import java.io.File
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Scrim, fade, centering and Left/Right footer jump of the shared dialogs, on a white underlay so the dim is a pixel
 * reading: 60% black over white is 102. Keys are injected through the instrumentation, the path a remote takes.
 */
@RunWith(AndroidJUnit4::class)
@OptIn(ExperimentalTestApi::class, ExperimentalTvMaterial3Api::class)
class DialogChromeTest {
    @get:Rule val rule = createComposeRule()
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val theme = mutableStateOf("classic_blue")
    private val open = mutableStateOf(true)
    private val themes = listOf("classic_blue", "light", "amoled_black")

    private fun host(content: @androidx.compose.runtime.Composable () -> Unit) = rule.setContent {
        StreamVaultTheme(themeId = theme.value) {
            Box(Modifier.fillMaxSize().background(Color.White)) { if (open.value) content() }
        }
    }

    private fun key(code: Int) { inst.sendKeyDownUpSync(code); rule.waitForIdle() }
    private fun settle() { rule.waitForIdle(); Thread.sleep(500); rule.waitForIdle() }
    private fun shot() = inst.uiAutomation.takeScreenshot()
    private fun corner(bitmap: Bitmap) = AndroidColor.red(bitmap.getPixel(8, 8))
    private fun focus(tag: String) { rule.onNodeWithTag(tag).performSemanticsAction(SemanticsActions.RequestFocus); rule.waitForIdle() }

    private fun capture(name: String, bitmap: Bitmap = shot()) {
        val file = File(inst.targetContext.externalCacheDir, "dlg-$name.png")
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        ParcelFileDescriptor.AutoCloseInputStream(
            inst.uiAutomation.executeShellCommand("cp ${file.absolutePath} /sdcard/Download/dlg-$name.png")
        ).use { it.readBytes() }
    }

    private fun assertDimmed(bitmap: Bitmap, label: String) =
        assertTrue("$label: corner ${corner(bitmap)} should be about 102", corner(bitmap) in 94..110)

    @Test fun alert_dimsInEveryTheme_andClearsWhenDismissed() {
        host {
            AppAlertDialog(
                onDismissRequest = { open.value = false },
                title = { Text("Remove from history?", color = TextPrimary) },
                text = { Text("This only removes it from Continue Watching.", color = TextSecondary) },
                containerColor = SurfaceElevated, titleContentColor = TextPrimary, textContentColor = TextSecondary,
                confirmButton = { PremiumDialogFooterButton("Remove", onClick = {}) },
                dismissButton = { PremiumDialogFooterButton("Cancel", onClick = {}) },
            )
        }
        for (t in themes) {
            theme.value = t; settle()
            val bitmap = shot()
            assertDimmed(bitmap, "alert $t"); capture("alert-$t", bitmap)
        }
        open.value = false; settle()
        assertTrue("scrim gone after dismiss", corner(shot()) >= 250)
    }

    @Test fun premiumDialog_isAsTallAsItsContent() {
        host {
            PremiumDialog(
                title = "Discard draft?", subtitle = "Your changes will be lost.", onDismissRequest = {},
                content = { Text("Body", modifier = Modifier.testTag("body")) },
                footer = { PremiumDialogFooterButton("Cancel", onClick = {}, modifier = Modifier.testTag("cancel")) },
            )
        }
        settle()
        val title = rule.onNodeWithText("Discard draft?").fetchSemanticsNode().boundsInWindow
        val button = rule.onNodeWithTag("cancel").fetchSemanticsNode().boundsInWindow
        val screen = inst.targetContext.resources.displayMetrics.heightPixels
        assertTrue("title ${title.top} to button ${button.bottom} of $screen", button.bottom - title.top < screen * 0.5f)
        capture("short-premium")
    }

    @Test fun alert_buttonsMoveWithLeftRight_andActivate() {
        var confirmed = false
        host {
            AppAlertDialog(
                onDismissRequest = {},
                title = { Text("Title") }, text = { Text("Body") },
                confirmButton = { PremiumDialogFooterButton("Confirm", onClick = { confirmed = true }, modifier = Modifier.testTag("confirm")) },
                dismissButton = { PremiumDialogFooterButton("Dismiss", onClick = {}, modifier = Modifier.testTag("dismiss")) },
            )
        }
        settle(); focus("dismiss")
        key(KeyEvent.KEYCODE_DPAD_RIGHT); rule.onNodeWithTag("confirm").assertIsFocused()
        key(KeyEvent.KEYCODE_DPAD_CENTER); settle()
        assertTrue("confirm activated by OK", confirmed)
    }

    @Test fun defaultWidthDialog_keepsNaturalWidth_andIsCentered() {
        host {
            AppDialog(onDismissRequest = {}) {
                Surface(Modifier.testTag("panel")) {
                    Column(Modifier.padding(24.dp)) { Text("Discard changes?"); PremiumDialogFooterButton("Keep editing", onClick = {}) }
                }
            }
        }
        settle()
        val metrics = inst.targetContext.resources.displayMetrics
        val bounds = rule.onNodeWithTag("panel").fetchSemanticsNode().boundsInWindow
        assertTrue("width ${bounds.width} stays well under the screen ${metrics.widthPixels}", bounds.width < metrics.widthPixels * 0.5f)
        assertTrue("centered x", abs(bounds.center.x - metrics.widthPixels / 2f) < 6f)
        assertTrue("centered y", abs(bounds.center.y - metrics.heightPixels / 2f) < 6f)
        val bitmap = shot(); assertDimmed(bitmap, "default-width"); capture("default-width", bitmap)
    }

    @Test fun ownScrimDialog_withDimZero_isNotDimmedTwice() {
        host {
            AppDialog(onDismissRequest = {}, dimAmount = 0f) {
                Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.68f)))
            }
        }
        settle()
        val red = corner(shot())
        assertTrue("one 68% scrim over white is about 82, got $red", red in 74..90)
    }

    private fun premium(onFooter: () -> Unit = {}) = host {
        val first = remember { FocusRequester() }
        PremiumDialog(
            title = "Long list", subtitle = "Twelve rows", onDismissRequest = {},
            initialBodyFocusRequester = first,
            content = {
                repeat(12) { i ->
                    PremiumDialogActionButton(
                        label = "Row $i", onClick = {},
                        modifier = Modifier.testTag("row$i").then(if (i == 0) Modifier.focusRequester(first) else Modifier),
                    )
                }
            },
            footer = {
                PremiumDialogFooterButton("Cancel", onClick = {}, modifier = Modifier.testTag("cancel"))
                PremiumDialogFooterButton("Save", onClick = onFooter, modifier = Modifier.testTag("save"))
            },
        )
    }

    @Test fun premium_rightReachesPrimary_downStaysInBody_inEveryTheme() {
        premium(); settle()
        rule.onNodeWithTag("row0").assertIsFocused()
        key(KeyEvent.KEYCODE_DPAD_DOWN); rule.onNodeWithTag("row1").assertIsFocused()
        key(KeyEvent.KEYCODE_DPAD_RIGHT); rule.onNodeWithTag("save").assertIsFocused()
        key(KeyEvent.KEYCODE_DPAD_RIGHT); rule.onNodeWithTag("save").assertIsFocused()
        key(KeyEvent.KEYCODE_DPAD_LEFT); rule.onNodeWithTag("cancel").assertIsFocused()
        for (t in themes) {
            theme.value = t; settle()
            val bitmap = shot(); assertDimmed(bitmap, "premium $t"); capture("premium-$t", bitmap)
        }
    }

    @Test fun premium_leftReachesFirstFooterButton() {
        premium(); settle()
        key(KeyEvent.KEYCODE_DPAD_LEFT); rule.onNodeWithTag("cancel").assertIsFocused()
    }

    @Test fun premium_fromAnyBodyRow_rightReachesPrimaryAndLeftReachesFirst() {
        premium(); settle()
        focus("row3"); key(KeyEvent.KEYCODE_DPAD_RIGHT); rule.onNodeWithTag("save").assertIsFocused()
        focus("row3"); key(KeyEvent.KEYCODE_DPAD_LEFT); rule.onNodeWithTag("cancel").assertIsFocused()
    }

    @Test fun rowWithItsOwnHorizontalControls_keepsLeftRight_untilItsEdge() {
        host {
            val first = remember { FocusRequester() }
            PremiumDialog(
                title = "Order", onDismissRequest = {}, initialBodyFocusRequester = first,
                content = {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        PremiumDialogFooterButton("A", onClick = {}, modifier = Modifier.testTag("a").focusRequester(first))
                        PremiumDialogFooterButton("B", onClick = {}, modifier = Modifier.testTag("b"))
                    }
                },
                footer = { PremiumDialogFooterButton("Done", onClick = {}, modifier = Modifier.testTag("done")) },
            )
        }
        settle(); rule.onNodeWithTag("a").assertIsFocused()
        key(KeyEvent.KEYCODE_DPAD_RIGHT); rule.onNodeWithTag("b").assertIsFocused()
        key(KeyEvent.KEYCODE_DPAD_RIGHT); rule.onNodeWithTag("done").assertIsFocused()
    }

    @Test fun customDialog_footerMarkedWithDialogFooter_isReachedFromTheBody() {
        host {
            AppDialog(onDismissRequest = {}) {
                Surface {
                    Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        PremiumDialogActionButton("Field", onClick = {}, modifier = Modifier.testTag("field"))
                        Row(Modifier.dialogFooter(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            PremiumDialogFooterButton("Cancel", onClick = {}, modifier = Modifier.testTag("cancel"))
                            PremiumDialogFooterButton("Create", onClick = {}, modifier = Modifier.testTag("create"))
                        }
                    }
                }
            }
        }
        settle(); focus("field")
        key(KeyEvent.KEYCODE_DPAD_RIGHT)
        rule.onNodeWithTag("create").assertIsFocused()
        focus("field")
        key(KeyEvent.KEYCODE_DPAD_LEFT); rule.onNodeWithTag("cancel").assertIsFocused()
    }

    @Test fun tapOnAnEmptyPartOfThePanel_keepsTheDialogOpen() {
        var dismissed = 0
        host {
            AppAlertDialog(
                onDismissRequest = { dismissed++ },
                title = { Text("Heading") },
                confirmButton = { PremiumDialogFooterButton("Create", onClick = {}) },
            )
        }
        settle()
        rule.onNodeWithText("Heading").performTouchInput { click() }
        rule.waitForIdle()
        assertEquals(0, dismissed)
    }
}
