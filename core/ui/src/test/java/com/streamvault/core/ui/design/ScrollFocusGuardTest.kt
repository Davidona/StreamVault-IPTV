package com.streamvault.core.ui.design

import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Lists, rows and grids between two focus stops on each side, with keys slower and faster than the scroll. */
@OptIn(ExperimentalFoundationApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w960dp-h540dp-land-xhdpi")
class ScrollFocusGuardTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val requesters = mutableMapOf<Int, FocusRequester>()
    private val listState = LazyListState()
    private val gridState = LazyGridState()
    private var focused = NOWHERE

    @Test
    fun `a list visits every row up to the search field and down to the last row`() {
        setVerticalContent { List(rowHeight = 52.dp) }
        assertVisitsAllAtAnySpeed(UP, (START downTo 0) + BEFORE)
        assertVisitsAllAtAnySpeed(DOWN, (START until COUNT) + AFTER)
    }

    @Test
    fun `a dense spaced list visits every row`() {
        setVerticalContent { List(rowHeight = 40.dp, spacing = 8.dp) }
        assertVisitsAllAtAnySpeed(UP, (START downTo 0) + BEFORE)
        assertVisitsAllAtAnySpeed(DOWN, (START until COUNT) + AFTER)
    }

    @Test
    fun `a list without a fade visits every row`() {
        setVerticalContent { List(rowHeight = 52.dp, fadeHeight = 0.dp) }
        assertVisitsAllAtAnySpeed(UP, (START downTo 0) + BEFORE)
        assertVisitsAllAtAnySpeed(DOWN, (START until COUNT) + AFTER)
    }

    @Test
    fun `a plain lazy column with the TV pivot scroll visits every row`() {
        setVerticalContent {
            CompositionLocalProvider(LocalBringIntoViewSpec provides PivotSpec) {
                LazyColumn(Modifier.fillMaxSize().holdFocusUntilScrolled(listState, Orientation.Vertical), listState) {
                    items(COUNT, key = { it }) { Stop(it, Modifier.fillMaxWidth().height(52.dp)) }
                }
            }
        }
        assertVisitsAllAtAnySpeed(UP, (START downTo 0) + BEFORE)
        assertVisitsAllAtAnySpeed(DOWN, (START until COUNT) + AFTER)
        assertSlowPressMovesOne(UP, from = 10)
        assertSlowPressMovesOne(DOWN, from = COUNT - 11)
    }

    @Test
    fun `turning around at speed visits every row`() {
        setVerticalContent { List(rowHeight = 52.dp) }
        for ((there, back, step) in listOf(Triple(DOWN, UP, 1), Triple(UP, DOWN, -1))) {
            CADENCES.forEach { cadence ->
                focus(START) { listState.scrollToItem(START - 2) }
                val path = press(there, cadence, until = START + 20 * step) + press(back, cadence, until = START)
                val expected = (0..20).map { START + it * step } + (20 downTo 0).map { START + it * step }
                assertWithMessage("$cadence").that(path).isEqualTo(expected)
            }
        }
    }

    @Test
    fun `a grid keeps its column up to the search field and down to the last row`() {
        setVerticalContent { Grid() }
        val cell = START / COLUMNS * COLUMNS + 2
        assertVisitsAllAtAnySpeed(UP, (cell downTo 0 step COLUMNS) + BEFORE, cell)
        assertVisitsAllAtAnySpeed(DOWN, (cell until COUNT step COLUMNS) + AFTER, cell)
    }

    @Test
    fun `a page of rows visits every row and stays in its column`() {
        setVerticalContent { RowsInColumn() }
        assertVisitsAllAtAnySpeed(UP, (START downTo 0) + BEFORE)
        assertVisitsAllAtAnySpeed(DOWN, (START until COUNT) + AFTER)
    }

    @Test
    fun `a row inside a page visits every card and leaves the page alone`() {
        setVerticalContent { RowInColumn() }
        assertVisitsAllAtAnySpeed(LEFT, (START downTo 0).toList())
        assertVisitsAllAtAnySpeed(RIGHT, (START until COUNT).toList())
    }

    @Test
    fun `a row visits every card and then what sits beside it`() {
        setRowContent(LayoutDirection.Ltr)
        assertVisitsAllAtAnySpeed(LEFT, (START downTo 0) + BEFORE)
        assertVisitsAllAtAnySpeed(RIGHT, (START until COUNT) + AFTER)
    }

    @Test
    fun `a right to left row visits every card and then what sits beside it`() {
        setRowContent(LayoutDirection.Rtl)
        assertVisitsAllAtAnySpeed(RIGHT, (START downTo 0) + BEFORE)
        assertVisitsAllAtAnySpeed(LEFT, (START until COUNT) + AFTER)
    }

    @Test
    fun `headers without focus above the first row are no dead end and no way past the search field`() {
        setVerticalContent { List(rowHeight = 52.dp, headers = 3) }
        assertVisitsAllAtAnySpeed(UP, (START downTo 0) + BEFORE)
    }

    @Test
    fun `items that fit the viewport but not between the fades are no dead end`() {
        setVerticalContent { List(rowHeight = 300.dp) }
        assertSlowPressMovesOne(DOWN)
        assertSlowPressMovesOne(UP)
        assertVisitsAllAtAnySpeed(UP, (START downTo 0) + BEFORE)
        assertVisitsAllAtAnySpeed(DOWN, (START until COUNT) + AFTER)
    }

    @Test
    fun `items taller than the viewport take one slow press each`() {
        setVerticalContent { List(rowHeight = 600.dp) }
        assertSlowPressMovesOne(DOWN)
        assertSlowPressMovesOne(UP)
        assertSlowPressMovesOne(DOWN, from = COUNT - 4, times = 3)
        assertSlowPressMovesOne(UP, from = 3, times = 3)
        press(UP)
        assertThat(focused).isEqualTo(BEFORE)
    }

    @Test
    fun `a slow press moves one row`() {
        setVerticalContent { List(rowHeight = 52.dp) }
        assertSlowPressMovesOne(DOWN)
        assertSlowPressMovesOne(UP)
    }

    @Test
    fun `two presses in one frame both count while the target is in view`() {
        setVerticalContent { RowsInColumn() }
        focus(0) { listState.scrollToItem(0) }
        press(DOWN)
        assertThat(focused).isEqualTo(1)
        rule.mainClock.advanceTimeBy(SETTLE_MS)
        press(UP)
        press(UP)
        assertThat(focused).isEqualTo(BEFORE)
    }

    @Test
    fun `an item scrolled away without focus is brought back and the next press works`() {
        setVerticalContent { List(rowHeight = 52.dp) }
        for (awayTo in listOf(START + 40, START - 50)) {
            for ((key, step) in listOf(UP to -1, DOWN to 1)) {
                focus(START) { listState.scrollToItem(START - 2) }
                scroll { listState.scrollToItem(awayTo) }
                press(key)
                assertThat(focused).isEqualTo(START)
                rule.mainClock.advanceTimeBy(SETTLE_MS)
                press(key)
                assertWithMessage("away to $awayTo, key $key").that(focused).isEqualTo(START + step)
            }
        }
    }

    @Test
    fun `a card scrolled away in a right to left row is brought back`() {
        setRowContent(LayoutDirection.Rtl)
        focus(START) { listState.scrollToItem(START - 2) }
        scroll { listState.scrollToItem(START + 40) }
        press(RIGHT)
        rule.mainClock.advanceTimeBy(SETTLE_MS)
        press(RIGHT)
        assertThat(focused).isEqualTo(START - 1)
    }

    @Test
    fun `a list scrolled thousands of rows away takes keys again within a few frames`() {
        setVerticalContent { List(rowHeight = 52.dp, count = LARGE_COUNT) }
        assertKeysWorkSoonAfterLargeJump(DOWN, step = 1) { listState.scrollToItem(it) }
    }

    @Test
    fun `a grid scrolled thousands of cells away takes keys again within a few frames`() {
        setVerticalContent { Grid(count = LARGE_COUNT) }
        assertKeysWorkSoonAfterLargeJump(DOWN, step = COLUMNS) { gridState.scrollToItem(it) }
    }

    @Test
    fun `a right to left row scrolled thousands of cards away takes keys again within a few frames`() {
        setRowContent(LayoutDirection.Rtl, count = LARGE_COUNT)
        assertKeysWorkSoonAfterLargeJump(LEFT, step = 1) { listState.scrollToItem(it) }
    }

    @Test
    fun `an item that moved in the list while it was off screen is still found`() {
        var added by mutableIntStateOf(0)
        setVerticalContent { List(rowHeight = 52.dp, headers = added) }
        for (awayTo in listOf(0, COUNT - 1)) {
            added = 0
            focus(START) { listState.scrollToItem(START) }
            scroll { listState.scrollToItem(awayTo) }
            added = 30
            rule.mainClock.advanceTimeBy(SETTLE_MS)
            press(DOWN)
            rule.mainClock.advanceTimeBy(SETTLE_MS)
            press(DOWN)
            assertWithMessage("away to $awayTo").that(focused).isEqualTo(START + 1)
        }
    }

    @Test
    fun `a key handled by an item reaches it while the guard holds`() {
        var handled = 0
        setVerticalContent { List(rowHeight = 52.dp, item = Modifier.onKeyEvent { handled++; true }) }
        focus(START) { listState.scrollToItem(START - 2) }
        scroll { listState.scrollToItem(START + 40) }
        press(UP)
        assertThat(handled).isEqualTo(2) // key down and key up
    }

    private fun assertVisitsAllAtAnySpeed(key: Int, expected: List<Int>, from: Int = START) = CADENCES.forEach { cadence ->
        focus(from) { scrollTo(from) }
        assertWithMessage("$cadence").that(press(key, cadence, until = expected.last())).isEqualTo(expected)
    }

    /** From an item in the middle, with the list then scrolled to either end, a key pressed on every frame. */
    private fun assertKeysWorkSoonAfterLargeJump(key: Int, step: Int, scrollTo: suspend (Int) -> Unit) {
        val item = LARGE_COUNT / 2 + 2
        for (awayTo in listOf(0, LARGE_COUNT - 1)) {
            focus(item) { scrollTo(item) }
            scroll { scrollTo(awayTo) }
            var frames = 0
            while (focused == item && frames < 2000) {
                press(key)
                rule.mainClock.advanceTimeByFrame()
                frames++
            }
            assertWithMessage("away to $awayTo").that(focused).isEqualTo(item + step)
            assertWithMessage("frames, away to $awayTo").that(frames).isAtMost(MAX_RECOVERY_FRAMES)
        }
    }

    private fun assertSlowPressMovesOne(key: Int, from: Int = START, times: Int = 10) {
        focus(from) { listState.scrollToItem(from) }
        repeat(times) { count ->
            press(key)
            rule.mainClock.advanceTimeBy(SETTLE_MS)
            assertThat(focused).isEqualTo(from + (count + 1) * if (key == DOWN) 1 else -1)
        }
    }

    private fun setVerticalContent(list: @Composable () -> Unit) = rule.setContent {
        Column(Modifier.fillMaxSize()) {
            Stop(PAST_BEFORE, Modifier.fillMaxWidth().height(56.dp))
            Spacer(Modifier.height(20.dp))
            Stop(BEFORE, Modifier.fillMaxWidth().height(40.dp))
            Box(Modifier.weight(1f)) { list() }
            Stop(AFTER, Modifier.fillMaxWidth().height(32.dp))
            Stop(PAST_AFTER, Modifier.fillMaxWidth().height(56.dp))
        }
    }

    private fun setRowContent(direction: LayoutDirection, count: Int = COUNT) = rule.setContent {
        CompositionLocalProvider(LocalLayoutDirection provides direction) {
            Row(Modifier.height(140.dp)) {
                Stop(PAST_BEFORE, Modifier.width(60.dp).fillMaxHeight())
                Stop(BEFORE, Modifier.width(40.dp).fillMaxHeight())
                FocusSafeLazyRow(Modifier.weight(1f), listState, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    items(count, key = { it }) { Stop(it, Modifier.size(140.dp)) }
                }
                Stop(AFTER, Modifier.width(40.dp).fillMaxHeight())
                Stop(PAST_AFTER, Modifier.width(60.dp).fillMaxHeight())
            }
        }
    }

    @Composable
    private fun List(
        rowHeight: Dp,
        spacing: Dp = 0.dp,
        fadeHeight: Dp = MoreContentFadeHeight,
        headers: Int = 0,
        count: Int = COUNT,
        item: Modifier = Modifier
    ) = FocusSafeLazyColumn(
        Modifier.fillMaxSize(),
        listState,
        verticalArrangement = Arrangement.spacedBy(spacing),
        fadeHeight = fadeHeight
    ) {
        items(headers, key = { "header $it" }) { Spacer(Modifier.height(60.dp)) }
        items(count, key = { it }) { Stop(it, item.fillMaxWidth().height(rowHeight)) }
    }

    @Composable
    private fun Grid(count: Int = COUNT) = FocusSafeLazyVerticalGrid(
        columns = GridCells.Fixed(COLUMNS),
        modifier = Modifier.fillMaxSize(),
        state = gridState,
        contentPadding = PaddingValues(FocusOverflowPadding),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        items(count, key = { it }) { Stop(it, Modifier.fillMaxWidth().height(190.dp)) }
    }

    @Composable
    private fun RowsInColumn() = FocusSafeLazyColumn(Modifier.fillMaxSize(), listState) {
        items(COUNT, key = { it }) { row ->
            Column {
                Spacer(Modifier.height(24.dp))
                FocusSafeLazyRow {
                    items(10, key = { it }) { card -> Stop(if (card == 0) row else ELSEWHERE, Modifier.size(140.dp)) }
                }
            }
        }
    }

    @Composable
    private fun RowInColumn() = FocusSafeLazyColumn(Modifier.fillMaxSize()) {
        items(5, key = { it }) { row ->
            FocusSafeLazyRow(state = if (row == 0) listState else LazyListState()) {
                items(COUNT, key = { it }) { card -> Stop(if (row == 0) card else ELSEWHERE, Modifier.size(140.dp)) }
            }
        }
    }

    @Composable
    private fun Stop(id: Int, modifier: Modifier) = Box(
        modifier
            .then(if (id == ELSEWHERE) Modifier else Modifier.focusRequester(requesters.getOrPut(id) { FocusRequester() }))
            .onFocusChanged { if (it.isFocused) focused = id }
            .focusable()
    )

    private suspend fun scrollTo(item: Int) {
        // Scrolling a state that no layout uses waits for one forever.
        if (gridState.layoutInfo.totalItemsCount > 0) gridState.scrollToItem(item) else listState.scrollToItem(item)
    }

    private fun focus(item: Int, scrollThere: suspend () -> Unit) {
        scroll(scrollThere)
        rule.mainClock.autoAdvance = true
        rule.runOnIdle { requesters.getValue(item).requestFocus() }
        rule.waitForIdle()
        rule.mainClock.autoAdvance = false
        assertThat(focused).isEqualTo(item)
    }

    private fun scroll(block: suspend () -> Unit) {
        rule.mainClock.autoAdvance = true
        rule.runOnIdle { runBlocking { block() } }
        rule.waitForIdle()
        rule.mainClock.autoAdvance = false
    }

    /** Every distinct place focus went until it reached [until], left the list, or the press budget ran out. */
    private fun press(key: Int, cadence: Cadence, until: Int): List<Int> {
        val path = mutableListOf(focused)
        repeat(MAX_ROUNDS) {
            repeat(cadence.keys) {
                if (focused == until || focused < 0) return path
                press(key)
                if (focused != path.last()) path += focused
            }
            repeat(cadence.frames) { rule.mainClock.advanceTimeByFrame() }
        }
        return path
    }

    private fun press(key: Int) = rule.runOnUiThread {
        rule.activity.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, key))
        rule.activity.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, key))
    }

    /** What Compose uses on a device with the leanback feature: the focused item rests at 30% of the viewport. */
    private object PivotSpec : BringIntoViewSpec {
        override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float) = offset - 0.3f * containerSize
    }

    private data class Cadence(val keys: Int, val frames: Int) {
        override fun toString() = "$keys keys per $frames frames"
    }

    private companion object {
        val CADENCES = listOf(1 to 6, 1 to 3, 1 to 2, 1 to 1, 2 to 1, 3 to 1, 6 to 1).map { (k, f) -> Cadence(k, f) }
        const val UP = KeyEvent.KEYCODE_DPAD_UP
        const val DOWN = KeyEvent.KEYCODE_DPAD_DOWN
        const val LEFT = KeyEvent.KEYCODE_DPAD_LEFT
        const val RIGHT = KeyEvent.KEYCODE_DPAD_RIGHT
        const val COLUMNS = 5
        const val COUNT = 120
        const val START = 60
        const val LARGE_COUNT = 5000
        const val MAX_RECOVERY_FRAMES = 10
        const val MAX_ROUNDS = 1200
        const val SETTLE_MS = 1000L
        const val NOWHERE = -1
        const val BEFORE = -2
        const val PAST_BEFORE = -3
        const val AFTER = -4
        const val PAST_AFTER = -5
        const val ELSEWHERE = -6
    }
}
