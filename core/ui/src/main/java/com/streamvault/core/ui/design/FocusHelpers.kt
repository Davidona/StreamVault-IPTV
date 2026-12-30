package com.streamvault.core.ui.design

import android.util.Log
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.foundation.MutatePriority
import androidx.compose.runtime.withFrameNanos
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.animate
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.Stable
import kotlinx.coroutines.CoroutineScope
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.foundation.focusGroup
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner

private const val FOCUS_TAG = "FocusHelpers"

/**
 * Requests focus and reports whether it landed. False when the requester is not attached to a node (an item scrolled
 * out of a lazy list: Compose 1.8 logs "FocusRequester is not initialized" and returns false instead of throwing) or
 * the node refused focus. Key handlers must only consume the key on true, or an unattached target traps the user.
 */
fun FocusRequester.requestFocusSafely(tag: String = FOCUS_TAG, target: String = "Focus target"): Boolean {
    return try {
        requestFocus(FocusDirection.Enter)
    } catch (e: IllegalStateException) {
        Log.d(tag, "$target focus request failed: ${e.message}")
        false
    }
}

/**
 * Sends Down from anything inside this node to [target]. Compose weighs 2D focus moves by the distance between item
 * centers, so a narrow, start-aligned chip above a full-width field loses to a card that sits nearly under it and
 * Down skips the field. A null [target] leaves the default search.
 */
fun Modifier.focusDownTo(target: FocusRequester?): Modifier =
    if (target == null) this else onPreviewKeyEvent { event ->
        val isDown = event.key == Key.DirectionDown && event.type == KeyEventType.KeyDown
        isDown && target.requestFocusSafely(target = "Down target")
    }

/**
 * Entering this row (from any direction) lands on the active item, the app-wide focus landing rule. With no active
 * item ([active] null) it restores the last focused one, and only then the first. Not [focusRestorer] alone: with an
 * active item it would override this route with the last focused child. If the active item is not composed the
 * route steps aside for the default search, because a route to an unattached requester cancels the move.
 */
@OptIn(ExperimentalComposeUiApi::class)
fun Modifier.enterOnActiveItem(active: ActiveRowTarget?): Modifier =
    if (active == null) {
        focusRestorer()
    } else {
        focusProperties { enter = { if (active.isComposed()) active.requester else FocusRequester.Default } }
    }

/**
 * [enterOnActiveItem] for a group that holds more than its items (a search field above a list), where [focusRestorer]
 * restores the wrong child. [target] runs on each entry, so the caller can fall back from the active item to the last
 * focused one without recomposing; null leaves the default search.
 */
@OptIn(ExperimentalComposeUiApi::class)
fun Modifier.enterOnItem(target: () -> ActiveRowTarget?): Modifier =
    focusProperties {
        enter = { target()?.takeIf { it.isComposed() }?.requester ?: FocusRequester.Default }
    }

/** The active item of a lazy row, as a focus target for a neighbouring group that routes to it. */
class ActiveRowTarget(
    val requester: FocusRequester,
    private val activeIndex: Int,
    private val state: LazyListState
) {
    // A requester whose item is not composed cancels the move, so the route is off unless the item is on screen.
    fun isComposed(): Boolean =
        isActiveItemComposed(activeIndex, state.layoutInfo.visibleItemsInfo.map { it.index })
}

internal fun isActiveItemComposed(activeIndex: Int, visibleIndices: Iterable<Int>): Boolean =
    activeIndex >= 0 && visibleIndices.any { it == activeIndex }

/**
 * Leaving this group Down or Up lands on the active item of the row beyond it, not on the nearest item. Spatial search
 * alone skips a row that is not horizontally above the source, and a plain `down =` on a parent is ignored, so the
 * route is an `exit` on a focus group. A null target keeps the default search for that direction.
 */
@OptIn(ExperimentalComposeUiApi::class)
fun Modifier.exitToActiveRows(down: ActiveRowTarget?, up: ActiveRowTarget?): Modifier = this
    .focusProperties {
        exit = { direction ->
            when {
                direction == FocusDirection.Down && down?.isComposed() == true -> down.requester
                direction == FocusDirection.Up && up?.isComposed() == true -> up.requester
                else -> FocusRequester.Default
            }
        }
    }
    .focusGroup()

/**
 * Marks this node as the initial-focus target inside a lazy list. Focus is requested only after the node's first
 * placement: lazy items attach during layout, and a request before placement makes the enclosing list
 * scroll to a rect that is not final yet (the page jumped down on screen entry).
 */
@Composable
fun Modifier.initialFocusTarget(
    key: Any?,
    enabled: Boolean = true,
    tag: String = FOCUS_TAG,
    target: String = "Initial focus target"
): Modifier {
    val focusRequester = remember { FocusRequester() }
    var placed by remember(key) { mutableStateOf(false) }
    LaunchedEffect(key, placed, enabled) {
        if (placed && enabled) {
            focusRequester.requestFocusSafely(tag = tag, target = target)
        }
    }
    return this
        .focusRequester(focusRequester)
        .onGloballyPositioned { placed = true }
}

/**
 * Leaves the list alone while the focused item sits inside a comfort zone (the middle of the viewport),
 * and scrolls just far enough to bring it back to the zone edge otherwise. Compose's default rule pulls
 * the focused item toward a pivot even when it is fully visible, which made the detail pages jump when
 * Play took initial focus. A strict "only if off screen" rule fixed that but left rows hugging the screen
 * edge while moving down, so the zone keeps a margin on both sides.
 */
@OptIn(ExperimentalFoundationApi::class)
internal object ComfortZoneBringIntoViewSpec : BringIntoViewSpec {
    private const val MARGIN_FRACTION = 0.2f

    override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float {
        val trailing = offset + size
        val zoneStart = containerSize * MARGIN_FRACTION
        val zoneEnd = containerSize - zoneStart
        val fitsInZone = size <= zoneEnd - zoneStart
        return when {
            // Taller than the zone: show its leading edge unless it already fills the viewport.
            !fitsInZone -> if (offset < 0f && trailing > containerSize) 0f else offset - zoneStart
            offset < zoneStart -> offset - zoneStart
            trailing > zoneEnd -> trailing - zoneEnd
            else -> 0f
        }
    }
}

/** Scrolls a focused item into a comfort zone instead of the nearest edge; see [ComfortZoneBringIntoViewSpec]. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ComfortZoneScrollOnFocus(content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalBringIntoViewSpec provides ComfortZoneBringIntoViewSpec, content = content)
}

/**
 * Scrolls [state] back to its first item whenever focus enters this node. The comfort zone leaves a focused item
 * alone while it is inside the viewport, so the top CTA of a detail page can sit in view with the title above it
 * clipped, and nothing focusable above it to pull the list further up.
 */
@Composable
fun Modifier.scrollListToTopOnFocus(state: LazyListState): Modifier {
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val minPxPerMs = remember(density) { with(density) { GRID_TO_TOP_MIN_SPEED.toPx() } }
    val unseenItemPx = remember(density) { with(density) { GRID_TO_TOP_UNSEEN_ITEM.toPx() } }
    return onFocusChanged { focus ->
        if (focus.hasFocus && state.canScrollBackward) scope.launch { state.animateToTop(minPxPerMs, unseenItemPx) }
    }
}

/**
 * Scrolls a grid back to its start with an animation, so the non-focusable title above its focusable rows is not
 * left half cut off. One instance serves every item of a grid, so per-item modifiers share one coroutine scope.
 */
@Stable
class GridToTopScroller internal constructor(
    private val state: LazyGridState,
    private val scope: CoroutineScope,
    private val minPxPerMs: Float,
    private val unseenItemPx: Float
) {
    fun scrollToTop() {
        if (state.canScrollBackward) scope.launch { state.animateToTop(minPxPerMs, unseenItemPx) }
    }

    /**
     * Scrolls to the top only when the item is in the first row of the consecutive items that follow the header.
     * That row starts at position 0 in column 0, so an item sits in it exactly when its column equals its position.
     * The column count is unknown to the caller because adaptive grids derive it from the width.
     */
    fun scrollToTopFromFirstRow(itemKey: Any, positionInItems: Int) {
        val column = state.layoutInfo.visibleItemsInfo.firstOrNull { it.key == itemKey }?.column ?: return
        if (column == positionInItems) scrollToTop()
    }
}

@Composable
fun rememberGridToTopScroller(state: LazyGridState): GridToTopScroller {
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    return remember(state, scope, density) {
        with(density) { GridToTopScroller(state, scope, GRID_TO_TOP_MIN_SPEED.toPx(), GRID_TO_TOP_UNSEEN_ITEM.toPx()) }
    }
}

/**
 * Grid counterpart of [scrollListToTopOnFocus]: when focus enters the first focusable row of a grid, scrolls the grid
 * back to its start with an animation, so the non-focusable title above that row is not left half cut off.
 */
@Composable
fun Modifier.scrollGridToTopOnFocus(state: LazyGridState): Modifier {
    val scroller = rememberGridToTopScroller(state)
    return onFocusChanged { focus -> if (focus.hasFocus) scroller.scrollToTop() }
}

/**
 * For the items that follow a header block with focusable rows (chips, search): the comfort zone leaves the first item
 * row alone while it is in view, so the header above it stays cut off. Restores the top when focus enters that row.
 * See [GridToTopScroller.scrollToTopFromFirstRow] for the position contract.
 */
fun Modifier.scrollGridToTopOnFirstRowFocus(
    scroller: GridToTopScroller,
    itemKey: Any,
    positionInItems: Int
): Modifier = onFocusChanged { focus ->
    if (focus.hasFocus) scroller.scrollToTopFromFirstRow(itemKey, positionInItems)
}

// Floor on the scroll speed, in dp per millisecond, so the tail of the ease-out does not crawl.
private val GRID_TO_TOP_MIN_SPEED = 0.3.dp

// Height of an item scrolled out of composition is unknown, so it is estimated; the scroll clamps at the start.
private val GRID_TO_TOP_UNSEEN_ITEM = 56.dp

private const val GRID_TO_TOP_TAU_MS = 90f

// Eases out by elapsed time, not per frame, so a slow frame rate does not stretch it. Runs at UserInput priority for
// the same reason as the list version: the bring-into-view that follows the focus change would cancel a
// default-priority animation.
private suspend fun LazyGridState.animateToTop(minPxPerMs: Float, unseenItemPx: Float) {
    scroll(MutatePriority.UserInput) {
        var lastNanos = withFrameNanos { it }
        while (firstVisibleItemIndex > 0 || firstVisibleItemScrollOffset > 0) {
            val nowNanos = withFrameNanos { it }
            val elapsedMs = (nowNanos - lastNanos) / 1_000_000f
            lastNanos = nowNanos
            val remaining = firstVisibleItemScrollOffset + firstVisibleItemIndex * unseenItemPx
            val eased = remaining * (1f - kotlin.math.exp(-elapsedMs / GRID_TO_TOP_TAU_MS))
            if (scrollBy(-maxOf(eased, minPxPerMs * elapsedMs)) == 0f) break
        }
    }
}

private const val SCROLL_TO_TOP_MILLIS = 350

// A list item scrolled out of composition has no measured height, so the distance back to the top is unknown. While
// the first item is composed (index 0) the distance is its scroll offset, a tween can be sized to it. Farther away
// the distance is estimated, one [GRID_TO_TOP_UNSEEN_ITEM] per unseen item, and covered by the same time-based
// ease-out the grid uses, until the first item is back in composition.
internal fun isFirstItemOffscreen(firstVisibleItemIndex: Int): Boolean = firstVisibleItemIndex > 0

// UserInput priority: the focus-driven bring-into-view that follows the focus change takes the same scroll lock at
// default priority and would cancel a default-priority animation after its first frame. A scrollToItem call would
// take that lock at default priority too, from inside this block it is refused, so the whole way is animated.
private suspend fun LazyListState.animateToTop(minPxPerMs: Float, unseenItemPx: Float) {
    scroll(MutatePriority.UserInput) {
        if (isFirstItemOffscreen(firstVisibleItemIndex)) {
            var lastNanos = withFrameNanos { it }
            while (isFirstItemOffscreen(firstVisibleItemIndex)) {
                val nowNanos = withFrameNanos { it }
                val elapsedMs = (nowNanos - lastNanos) / 1_000_000f
                lastNanos = nowNanos
                val remaining = firstVisibleItemScrollOffset + firstVisibleItemIndex * unseenItemPx
                val eased = remaining * (1f - kotlin.math.exp(-elapsedMs / GRID_TO_TOP_TAU_MS))
                if (scrollBy(-maxOf(eased, minPxPerMs * elapsedMs)) == 0f) break
            }
        }
        var previous = 0f
        animate(0f, -firstVisibleItemScrollOffset.toFloat(), animationSpec = tween(SCROLL_TO_TOP_MILLIS)) { value, _ ->
            scrollBy(value - previous)
            previous = value
        }
    }
}

@Composable
fun TvInitialFocus(
    focusRequester: FocusRequester,
    enabled: Boolean = true
) {
    LaunchedEffect(focusRequester, enabled) {
        if (enabled) {
            focusRequester.requestFocusSafely(target = "Initial TV focus")
        }
    }
}

/**
 * Retries [attempt] every [intervalMs] until it reports focus landed, [aborted] says the user took over, or
 * [maxAttempts] ran out. A requester whose node is not composed yet (a poster in a row still being laid out after a
 * fast Back) reports false until it attaches, so one try is not enough.
 */
internal suspend fun retryUntilFocused(
    maxAttempts: Int,
    intervalMs: Long,
    aborted: () -> Boolean,
    attempt: () -> Boolean
): Boolean {
    repeat(maxAttempts) {
        if (aborted()) return false
        if (attempt()) return true
        delay(intervalMs)
    }
    return false
}

private const val RESTORE_RETRY_INTERVAL_MS = 50L
private const val RESTORE_MAX_ATTEMPTS = 30 // about 1.5 s

/**
 * Remembers which item of a screen was opened (selected) so returning to the screen focuses that item again, not the
 * screen's default target. Items register a requester while composed ([Modifier.focusMemoryItem]); the screen's
 * [FocusRestoreHost] focuses the committed item on return. The key survives the screen leaving composition.
 */
@Stable
class FocusMemory internal constructor(committed: String?) {
    internal var committedKey: String? = committed
    private val requesters = HashMap<String, FocusRequester>()

    internal fun register(id: String, requester: FocusRequester) {
        requesters[id] = requester
    }

    internal fun unregister(id: String, requester: FocusRequester) {
        if (requesters[id] === requester) requesters.remove(id)
    }

    internal fun commit(id: String) {
        committedKey = id
    }

    internal fun forget() {
        committedKey = null
    }

    /**
     * Focuses the committed item once it attaches. False means use the default, and the key is dropped. A key that
     * landed stays until the user presses one: a return restores twice, when the screen composes and again when the
     * transition ends, and the second must not move on to the default.
     */
    internal suspend fun restoreCommitted(aborted: () -> Boolean): Boolean {
        val key = committedKey ?: return false
        val landed = retryUntilFocused(RESTORE_MAX_ATTEMPTS, RESTORE_RETRY_INTERVAL_MS, aborted) {
            requesters[key]?.requestFocusSafely(target = "Remembered item") == true
        }
        if (landed && !aborted()) {
            // Entering a row runs its focusRestorer, which after a return has forgotten its last child and sends the
            // first request to the row's first item. Once focus is inside the row a second request is not redirected.
            kotlinx.coroutines.delay(RESTORE_RETRY_INTERVAL_MS)
            if (!aborted()) requesters[key]?.requestFocusSafely(target = "Remembered item")
        }
        if (!landed && !aborted()) committedKey = null
        return landed
    }

    internal companion object {
        val Saver = androidx.compose.runtime.saveable.Saver<FocusMemory, String>(
            save = { it.committedKey },
            restore = { FocusMemory(it) }
        )
    }
}

val LocalFocusMemory = androidx.compose.runtime.staticCompositionLocalOf<FocusMemory?> { null }

private fun isSelectKeyDown(event: androidx.compose.ui.input.key.KeyEvent): Boolean =
    event.type == KeyEventType.KeyDown &&
        (event.key == Key.DirectionCenter || event.key == Key.Enter || event.key == Key.NumPadEnter)

/**
 * Marks this item as restorable under [id] (unique within the screen): pressing Select on it commits it as the item to
 * focus when the screen comes back, and it hands out its requester while composed. A no-op outside a
 * [FocusRestoreHost]. Apply it to the item's wrapper, which also covers focus inside the card.
 */
@Composable
fun Modifier.focusMemoryItem(id: String): Modifier {
    val memory = LocalFocusMemory.current ?: return this
    val requester = remember(memory, id) { FocusRequester() }
    DisposableEffect(memory, id, requester) {
        memory.register(id, requester)
        onDispose { memory.unregister(id, requester) }
    }
    return this
        .focusRequester(requester)
        .onPreviewKeyEvent { event ->
            if (isSelectKeyDown(event)) memory.commit(id)
            false
        }
}

/**
 * Wraps a browse screen so focus is put back when it is shown again. [restoreRequester] is the screen's default target
 * (its hero or first item); the host retries it for about 1.5 s until it attaches, because after a quick Back the
 * target may not be composed yet and focus would otherwise fall to the top bar. The retry stops as soon as the user
 * presses a key. An item committed through [focusMemoryItem] takes precedence, so Back lands on the opened poster.
 * [onRestore] is the older single-shot hook, used when no [restoreRequester] is given and after both have failed.
 */
@Composable
fun FocusRestoreHost(
    enabled: Boolean = true,
    restoreRequester: FocusRequester? = null,
    onRestore: suspend () -> Unit = {},
    content: @Composable () -> Unit
) {
    val lifecycleOwner = LocalLifecycleOwner.current
    val latestOnRestore by rememberUpdatedState(onRestore)
    var restoreTick by remember { mutableIntStateOf(0) }
    var hasComposed by remember { mutableStateOf(false) }
    val memory = rememberSaveable(saver = FocusMemory.Saver) { FocusMemory(null) }
    // Plain holder, not state: the key handler runs on every key and must not recompose anything.
    val userMoved = remember { booleanArrayOf(false) }

    DisposableEffect(lifecycleOwner, enabled) {
        if (!enabled) {
            onDispose { }
        } else {
            val observer = LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_RESUME && hasComposed) {
                    restoreTick++
                }
            }
            lifecycleOwner.lifecycle.addObserver(observer)
            onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
        }
    }

    LaunchedEffect(enabled) {
        if (enabled) {
            hasComposed = true
            restoreTick++
        }
    }

    LaunchedEffect(enabled, restoreTick) {
        if (!enabled) return@LaunchedEffect
        userMoved[0] = false
        val aborted = { userMoved[0] }
        if (memory.restoreCommitted(aborted)) return@LaunchedEffect
        if (aborted()) return@LaunchedEffect
        if (restoreRequester != null) {
            val landed = retryUntilFocused(RESTORE_MAX_ATTEMPTS, RESTORE_RETRY_INTERVAL_MS, aborted) {
                restoreRequester.requestFocusSafely(target = "Restore target")
            }
            if (!landed && !aborted()) latestOnRestore()
        } else {
            latestOnRestore()
        }
    }

    CompositionLocalProvider(LocalFocusMemory provides memory) {
        Box(
            modifier = Modifier.onPreviewKeyEvent { event ->
                if (event.type == KeyEventType.KeyDown) {
                    userMoved[0] = true
                    memory.forget()
                }
                false
            }
        ) {
            content()
        }
    }
}

/**
 * Room a focused item needs outside its own bounds: the 3dp focus ring is drawn outside the item and the focus
 * scale (1.035) grows it further. A scrolling row clips along its scroll axis, so the first and last item lose
 * that overflow unless the row has padding for it.
 */
val FocusOverflowPadding = 8.dp

/** Width of the fade that tells the viewer a row continues past the screen edge. */
val MoreContentFadeWidth = 56.dp

/**
 * A [LazyRow] whose first and last item can show their focus ring and scale without being clipped, with no visible
 * change in layout: the overflow room is added inside the row and the row bleeds out by the same amount, so items
 * still line up with [contentPadding] as if the row had no extra room. Use it for every row of focusable items.
 *
 * A row inside a padded screen would clip its cards at the padding, a visible cut well short of the screen edge.
 * Pass the screen's padding as [edgeGutterStart] and [edgeGutterEnd] and the row grows into it: cards slide off the
 * screen edge, the first card still lines up with the padding. Leave a side at 0 when the row starts inside a
 * column (for example next to a poster) and must not bleed on that side.
 *
 * While more items exist past a side, the row fades out over [fadeWidth] at that edge, so a cut-off card reads as
 * "keep scrolling" and not as a layout bug. The fade is an offscreen mask, used only while the row can scroll.
 * Pass a [fadeWidth] of 0 to skip it entirely, with no modifier and no offscreen layer: use that for rows drawn over
 * video, where a new offscreen layer needs a measured TV GPU frame time first.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun FocusSafeLazyRow(
    modifier: Modifier = Modifier,
    state: LazyListState = rememberLazyListState(),
    contentPadding: PaddingValues = PaddingValues(0.dp),
    horizontalArrangement: Arrangement.Horizontal = Arrangement.Start,
    verticalAlignment: Alignment.Vertical = Alignment.Top,
    edgeGutterStart: Dp = 0.dp,
    edgeGutterEnd: Dp = 0.dp,
    fadeWidth: Dp = MoreContentFadeWidth,
    content: LazyListScope.() -> Unit
) {
    val direction = LocalLayoutDirection.current
    val bleedStart = FocusOverflowPadding + edgeGutterStart
    val bleedEnd = FocusOverflowPadding + edgeGutterEnd
    val startPadding = contentPadding.calculateStart(direction) + bleedStart
    val endPadding = contentPadding.calculateEnd(direction) + bleedEnd
    // A focused card stays where the row rests: scrolled to the viewport edge, the first card would lose its focus
    // ring to the clip of the row, because the overflow room only exists beside the resting position.
    val density = LocalDensity.current
    // The zone a focused card is scrolled clear of must also cover the fade, or a row with little padding (a search
    // rail that lines up with the tabs above) leaves the focused card half faded at the edge it scrolls toward.
    val fadeClearPx = with(density) { if (fadeWidth > 0.dp) (FocusOverflowPadding + fadeWidth).toPx() else 0f }
    val leftRoomPx = with(density) { (if (direction == LayoutDirection.Ltr) startPadding else endPadding).toPx() }
        .coerceAtLeast(fadeClearPx)
    val rightRoomPx = with(density) { (if (direction == LayoutDirection.Ltr) endPadding else startPadding).toPx() }
        .coerceAtLeast(fadeClearPx)
    val bringIntoViewSpec = remember(leftRoomPx, rightRoomPx) { ClearOfFadeBringIntoViewSpec(leftRoomPx, rightRoomPx) }
    CompositionLocalProvider(LocalBringIntoViewSpec provides bringIntoViewSpec) {
        LazyRow(
            modifier = modifier
                .bleed(start = bleedStart, end = bleedEnd, vertical = FocusOverflowPadding)
                .then(
                    if (fadeWidth > 0.dp) Modifier.fadeWhenMoreContent(state, edgeInset = FocusOverflowPadding, fadeWidth = fadeWidth)
                    else Modifier
                )
                .holdFocusUntilScrolled(state, Orientation.Horizontal),
            state = state,
            contentPadding = PaddingValues(
                start = startPadding,
                top = contentPadding.calculateTopPadding() + FocusOverflowPadding,
                end = endPadding,
                bottom = contentPadding.calculateBottomPadding() + FocusOverflowPadding
            ),
            horizontalArrangement = horizontalArrangement,
            verticalAlignment = verticalAlignment,
            content = content
        )
    }
}

/** Height of the fade that tells the viewer a column continues past the top or bottom edge. */
val MoreContentFadeHeight = 32.dp

/**
 * A [LazyColumn] for lists of focusable rows, with the two fixes a vertical list needs on TV:
 *  - The first and last row keep their focus ring: [FocusOverflowPadding] is added around the rows (bled out of the layout), because a
 *    scrolling list clips along its scroll axis.
 *  - While more rows exist past an edge, the list fades out over [fadeHeight] at that edge instead of cutting a row
 *    in half. The focused row is scrolled clear of the fade zone, so the fade never covers the row being acted on.
 *
 * The fade is an offscreen mask, used only while the list can scroll. Pass a [fadeHeight] of 0 to skip it, with no
 * modifier and no offscreen layer. Pass [fadeBackdropAt] to paint the fade as backdrop-coloured strips instead (see
 * [fadeToBackdropVertically]): no offscreen layer, but only right where the backdrop behind the list is opaque. A
 * full-height list on a TV re-renders the whole screen each frame with the mask.
 *
 * A list that scrolls under a floating bar passes the bar's height as [topClearance]: a focused row is then kept
 * below the bar and not only below the fade.
 *
 * [edgeBleed] widens the list (and its clip) by that much on each side while the rows keep their width and position,
 * so an item can draw edge to edge across a parent that pads its content.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun FocusSafeLazyColumn(
    modifier: Modifier = Modifier,
    state: LazyListState = rememberLazyListState(),
    contentPadding: PaddingValues = PaddingValues(0.dp),
    verticalArrangement: Arrangement.Vertical = Arrangement.Top,
    fadeHeight: Dp = MoreContentFadeHeight,
    topClearance: Dp = 0.dp,
    edgeBleed: Dp = 0.dp,
    fadeBackdropAt: ((edgeY: Float) -> Color)? = null,
    content: LazyListScope.() -> Unit
) {
    val direction = LocalLayoutDirection.current
    val density = LocalDensity.current
    val fadePx = with(density) { fadeHeight.toPx() }
    val topClearancePx = with(density) { topClearance.toPx() }
    val bringIntoViewSpec = remember(fadePx, topClearancePx) {
        ClearOfFadeBringIntoViewSpec(startInsetPx = maxOf(fadePx, topClearancePx), endInsetPx = fadePx)
    }
    // The ring room beside the rows lies over whatever is next to the list (in Live TV, the category panel), so the
    // painted strips stop at the rows. With an edgeBleed the items themselves reach into that room and must fade there.
    val fadeSideInset = if (edgeBleed > 0.dp) 0.dp else FocusOverflowPadding
    CompositionLocalProvider(LocalBringIntoViewSpec provides bringIntoViewSpec) {
        LazyColumn(
            // The ring room beside the rows is bled out of the layout, so the rows keep their width and position.
            modifier = modifier.bleed(start = FocusOverflowPadding + edgeBleed, end = FocusOverflowPadding + edgeBleed, vertical = 0.dp).then(
                when {
                    fadeHeight <= 0.dp -> Modifier
                    fadeBackdropAt != null -> Modifier.fadeToBackdropVertically(state, fadeHeight, fadeBackdropAt, fadeSideInset)
                    else -> Modifier.fadeWhenMoreContentVertically(state, fadeHeight)
                }
            ).holdFocusUntilScrolled(state, Orientation.Vertical),
            state = state,
            contentPadding = contentPadding.withFocusOverflow(direction, horizontal = FocusOverflowPadding + edgeBleed),
            verticalArrangement = verticalArrangement,
            content = content
        )
    }
}

/**
 * A [LazyVerticalGrid] that fades out over [fadeHeight] at each edge with more rows behind it, and scrolls a focused
 * card clear of that zone so the fade never covers the card being acted on. Unlike [FocusSafeLazyColumn] it adds no
 * ring room of its own: the caller's [contentPadding] already leaves it, so the grid's layout does not move.
 *
 * The fade is an offscreen mask, used only while the grid can scroll. Pass a [fadeHeight] of 0 to skip it.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun FocusSafeLazyVerticalGrid(
    columns: GridCells,
    modifier: Modifier = Modifier,
    state: LazyGridState = rememberLazyGridState(),
    contentPadding: PaddingValues = PaddingValues(0.dp),
    horizontalArrangement: Arrangement.Horizontal = Arrangement.Start,
    verticalArrangement: Arrangement.Vertical = Arrangement.Top,
    fadeHeight: Dp = MoreContentFadeHeight,
    content: LazyGridScope.() -> Unit
) {
    ProvideClearOfFadeBringIntoView(fadeHeight) {
        LazyVerticalGrid(
            columns = columns,
            modifier = modifier.then(
                if (fadeHeight > 0.dp) Modifier.fadeWhenMoreContentVertically(state, fadeHeight) else Modifier
            ).holdFocusUntilScrolled(state),
            state = state,
            contentPadding = contentPadding,
            horizontalArrangement = horizontalArrangement,
            verticalArrangement = verticalArrangement,
            content = content
        )
    }
}

/**
 * Scrolls only when the focused item enters the zone [startInsetPx] / [endInsetPx] from the viewport edges, and then
 * just far enough to leave it. At the very start or end of the list there is nothing to scroll, and no fade is drawn
 * there either. Insets are physical (left and right for a row), whatever the layout direction.
 */
@OptIn(ExperimentalFoundationApi::class)
internal class ClearOfFadeBringIntoViewSpec(
    private val startInsetPx: Float,
    private val endInsetPx: Float = startInsetPx
) : BringIntoViewSpec {
    override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float {
        val zoneStart = startInsetPx
        val zoneEnd = containerSize - endInsetPx
        return when {
            size > zoneEnd - zoneStart -> offset - zoneStart
            offset < zoneStart -> offset - zoneStart
            offset + size > zoneEnd -> offset + size - zoneEnd
            else -> 0f
        }
    }
}

/**
 * Makes scrollables below scroll a focused child clear of a [fadeWhenMoreContentVertically] zone of [fadeHeight],
 * so the focused row is never drawn under the fade. [FocusSafeLazyColumn] does this itself.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ProvideClearOfFadeBringIntoView(fadeHeight: Dp, content: @Composable () -> Unit) {
    val fadePx = with(LocalDensity.current) { fadeHeight.toPx() }
    val bringIntoViewSpec = remember(fadePx) { ClearOfFadeBringIntoViewSpec(fadePx) }
    CompositionLocalProvider(LocalBringIntoViewSpec provides bringIntoViewSpec, content = content)
}

/**
 * Edge fade for a scroller that sits on a known backdrop: paints [fadeHeight] strips from the backdrop colour to
 * transparent over the scrolled content, on the edges that have more content behind them. [backdropAt] gets the
 * strip's outer edge as a y offset inside this node and returns the colour behind it. [sideInset] keeps the strips
 * that far from the node's left and right edges, for a node that is wider than the backdrop it scrolls on.
 *
 * [fadeWhenMoreContentVertically] masks the content in an offscreen layer instead, which re-renders the whole
 * scroller each frame; in a dialog list that cost about 2 to 5 ms of GPU p50 on the TV (13.2 ms before the redesign,
 * 15.4 without the fade, 17.6 to 20.0 with it, a focus move per frame). A strip is a few thousand pixels and needs no layer, but only works where the backdrop is opaque.
 */
fun Modifier.fadeToBackdropVertically(
    state: ScrollableState,
    fadeHeight: Dp,
    backdropAt: (edgeY: Float) -> Color,
    sideInset: Dp = 0.dp,
): Modifier = drawWithContent {
    drawContent()
    val inset = sideInset.toPx()
    val stripWidth = (size.width - inset * 2f).coerceAtLeast(0f)
    val fade = fadeHeight.toPx().coerceAtMost(size.height / 2f)
    if (state.canScrollBackward) {
        val color = backdropAt(0f)
        drawRect(
            brush = Brush.verticalGradient(listOf(color, color.copy(alpha = 0f)), startY = 0f, endY = fade),
            topLeft = Offset(inset, 0f),
            size = Size(stripWidth, fade),
        )
    }
    if (state.canScrollForward) {
        val color = backdropAt(size.height)
        drawRect(
            brush = Brush.verticalGradient(listOf(color.copy(alpha = 0f), color), startY = size.height - fade, endY = size.height),
            topLeft = Offset(inset, size.height - fade),
            size = Size(stripWidth, fade),
        )
    }
}

/**
 * Masks the column to transparent over [fadeHeight] at each edge that has more items behind it. State is read in
 * the draw phase, so scrolling never recomposes. Without more content nothing is masked and the layer is not
 * offscreen.
 */
fun Modifier.fadeWhenMoreContentVertically(state: ScrollableState, fadeHeight: Dp): Modifier = this
    .graphicsLayer {
        compositingStrategy =
            if (state.canScrollBackward || state.canScrollForward) CompositingStrategy.Offscreen
            else CompositingStrategy.Auto
    }
    .drawWithContent {
        drawContent()
        val height = fadeHeight.toPx()
        if (state.canScrollBackward) {
            drawRect(
                brush = Brush.verticalGradient(0f to Color.Transparent, 1f to Color.Black, startY = 0f, endY = height),
                size = Size(size.width, height),
                blendMode = BlendMode.DstIn
            )
        }
        if (state.canScrollForward) {
            drawRect(
                brush = Brush.verticalGradient(
                    0f to Color.Black, 1f to Color.Transparent,
                    startY = size.height - height, endY = size.height
                ),
                topLeft = Offset(0f, size.height - height),
                size = Size(size.width, height),
                blendMode = BlendMode.DstIn
            )
        }
    }

/**
 * Grows the node by [start], [end] and [vertical] on each side while reporting its original size, so the room
 * is only used for drawing. The vertical room also keeps the focus ring inside the offscreen layer of
 * [fadeWhenMoreContent], which clips to its bounds.
 */
private fun Modifier.bleed(start: Dp, end: Dp, vertical: Dp): Modifier = layout { measurable, constraints ->
    if (constraints.maxWidth == Constraints.Infinity) {
        val placeable = measurable.measure(constraints)
        return@layout layout(placeable.width, placeable.height) { placeable.place(0, 0) }
    }
    val extraStart = start.roundToPx()
    val extraEnd = end.roundToPx()
    val extraVertical = vertical.roundToPx()
    val placeable = measurable.measure(constraints.copy(maxWidth = constraints.maxWidth + extraStart + extraEnd))
    val height = (placeable.height - extraVertical * 2).coerceAtLeast(0)
    layout(constraints.maxWidth, height) { placeable.placeRelative(-extraStart, -extraVertical) }
}

/**
 * Masks the row to transparent over [fadeWidth] at each edge that has more items behind it. [edgeInset] is the
 * part of the row outside the screen (the bleed for ring overflow). State is read in the draw phase, so scrolling
 * never recomposes. Without more content nothing is masked and the layer is not offscreen.
 */
internal fun Modifier.fadeWhenMoreContent(state: ScrollableState, edgeInset: Dp, fadeWidth: Dp): Modifier = this
    .graphicsLayer {
        compositingStrategy =
            if (state.canScrollBackward || state.canScrollForward) CompositingStrategy.Offscreen
            else CompositingStrategy.Auto
    }
    .drawWithContent {
        drawContent()
        val isLtr = layoutDirection == LayoutDirection.Ltr
        val inset = edgeInset.toPx()
        val width = fadeWidth.toPx()
        val backward = state.backwardFadeStrength(width)
        val forward = if (state.canScrollForward) 1f else 0f
        val fadeLeft = if (isLtr) backward else forward
        val fadeRight = if (isLtr) forward else backward
        if (fadeLeft > 0f) {
            drawRect(
                brush = Brush.horizontalGradient(
                    0f to Color.Black.copy(alpha = 1f - fadeLeft), 1f to Color.Black,
                    startX = inset, endX = inset + width
                ),
                size = Size(inset + width, size.height),
                blendMode = BlendMode.DstIn
            )
        }
        if (fadeRight > 0f) {
            drawRect(
                brush = Brush.horizontalGradient(
                    0f to Color.Black, 1f to Color.Black.copy(alpha = 1f - fadeRight),
                    startX = size.width - inset - width, endX = size.width - inset
                ),
                topLeft = Offset(size.width - inset - width, 0f),
                size = Size(inset + width, size.height),
                blendMode = BlendMode.DstIn
            )
        }
    }

/**
 * 0 when nothing is hidden before the first item, 1 once a full [fadePx] is. A lazy list scrolled a few pixels off
 * its start has not cut anything off yet, so the first card must not fade the moment focus nudges the row.
 */
private fun ScrollableState.backwardFadeStrength(fadePx: Float): Float = when {
    !canScrollBackward -> 0f
    this is LazyListState && firstVisibleItemIndex == 0 -> (firstVisibleItemScrollOffset / fadePx).coerceIn(0f, 1f)
    else -> 1f
}

// PaddingValues(start, end) already follows the layout direction, so feed it start and end, not left and right.
internal fun PaddingValues.withFocusOverflow(direction: LayoutDirection, horizontal: Dp = 0.dp): PaddingValues = PaddingValues(
    start = calculateStart(direction) + horizontal,
    top = calculateTopPadding() + FocusOverflowPadding,
    end = calculateEnd(direction) + horizontal,
    bottom = calculateBottomPadding() + FocusOverflowPadding
)

private fun PaddingValues.calculateStart(direction: LayoutDirection): Dp =
    if (direction == LayoutDirection.Ltr) calculateLeftPadding(direction) else calculateRightPadding(direction)

private fun PaddingValues.calculateEnd(direction: LayoutDirection): Dp =
    if (direction == LayoutDirection.Ltr) calculateRightPadding(direction) else calculateLeftPadding(direction)
