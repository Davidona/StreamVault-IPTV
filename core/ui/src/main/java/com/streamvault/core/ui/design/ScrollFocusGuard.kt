package com.streamvault.core.ui.design

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.MutatePriority
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.onFocusedBoundsChanged
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.KeyInputModifierNode
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.node.CompositionLocalConsumerModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.currentValueOf
import androidx.compose.ui.node.requireDensity
import androidx.compose.ui.node.requireLayoutCoordinates
import androidx.compose.ui.node.requireLayoutDirection
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.unit.LayoutDirection
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * Holds a directional key along the scroll axis while the focus is ahead of the scroll. With keys arriving faster
 * than the list scrolls, Compose lays the focused off-screen item directly against the nearest visible one (a grid
 * also puts it in the first column), so the focus search starts from a wrong place: it flickers back an item, changes
 * column, or leaves the list for whatever sits beyond it (search, top bar).
 *
 * It sees the key after the items and before the focus search, so key handlers inside and around the list keep
 * priority. Everything is read at key time: nothing runs per frame and nothing recomposes. Goes directly on the lazy
 * layout, after any modifier that changes its size. [FocusSafeLazyColumn], [FocusSafeLazyRow] and
 * [FocusSafeLazyVerticalGrid] have it; only a plain lazy list needs to add it.
 */
@Composable
fun Modifier.holdFocusUntilScrolled(state: LazyListState, orientation: Orientation): Modifier {
    val focused = remember { FocusedChild() }
    val items = remember(state) { ListItems(state) }
    return onFocusedBoundsChanged(focused.onChanged).then(ScrollFocusGuardElement(items, orientation, focused))
}

/** [holdFocusUntilScrolled] for a vertical grid. */
@Composable
internal fun Modifier.holdFocusUntilScrolled(state: LazyGridState): Modifier {
    val focused = remember { FocusedChild() }
    val items = remember(state) { GridItems(state) }
    return onFocusedBoundsChanged(focused.onChanged).then(ScrollFocusGuardElement(items, Orientation.Vertical, focused))
}

/** The coordinates and item index of the focused child. Not snapshot state: it changes on every scrolled frame. */
private class FocusedChild {
    var coordinates: LayoutCoordinates? = null
        private set

    /** Index of the item that holds the focus, null until it has been seen on screen. */
    var index: Int? = null

    /** Finds [index]. It can only be told while the item is on screen: elsewhere its place is not its own. */
    var findIndex: () -> Int? = { null }
    val onChanged: (LayoutCoordinates?) -> Unit = {
        if (it !== coordinates) index = null
        coordinates = it
        if (it != null && index == null) index = findIndex()
    }
}

/** What the guard needs to know about the items on screen. */
private interface LazyItems {
    val scrollable: ScrollableState

    /** How many items are hidden before the visible ones (after them, when [forward]). */
    fun hiddenItems(forward: Boolean): Int

    /** The focus search can find the right neighbour of the item at [start]..[end] without it being on screen. */
    fun canSearchPast(start: Float, end: Float, forward: Boolean): Boolean

    /** The item on screen at [position] along the scroll axis, counted from the start of the list's viewport. */
    fun itemAt(position: Float): Int?

    suspend fun jumpTo(index: Int)
}

private class ListItems(private val state: LazyListState) : LazyItems {
    override val scrollable get() = state

    override fun hiddenItems(forward: Boolean): Int {
        val info = state.layoutInfo
        return if (forward) info.totalItemsCount - 1 - (info.visibleItemsInfo.lastOrNull()?.index ?: -1)
        else info.visibleItemsInfo.firstOrNull()?.index ?: 0
    }

    // The search composes the next item by itself.
    override fun canSearchPast(start: Float, end: Float, forward: Boolean) = true

    override fun itemAt(position: Float): Int? {
        val info = state.layoutInfo
        val offset = position + info.viewportStartOffset
        return info.visibleItemsInfo.firstOrNull { offset >= it.offset && offset < it.offset + it.size }?.index
    }

    override suspend fun jumpTo(index: Int) = state.scrollToItem(index)
}

private class GridItems(private val state: LazyGridState) : LazyItems {
    override val scrollable get() = state

    override fun hiddenItems(forward: Boolean): Int {
        val info = state.layoutInfo
        return if (forward) info.totalItemsCount - 1 - (info.visibleItemsInfo.lastOrNull()?.index ?: -1)
        else info.visibleItemsInfo.firstOrNull()?.index ?: 0
    }

    // The search composes a hidden line one cell at a time and takes the first cell it gets, whatever its column. So
    // the next line must already be on screen.
    override fun canSearchPast(start: Float, end: Float, forward: Boolean): Boolean {
        if (hiddenItems(forward) == 0) return true
        val info = state.layoutInfo
        val origin = -info.viewportStartOffset
        return if (forward) {
            val last = info.visibleItemsInfo.lastOrNull() ?: return true
            origin + last.offset.y >= end
        } else {
            val first = info.visibleItemsInfo.firstOrNull() ?: return true
            origin + first.offset.y + first.size.height <= start
        }
    }

    // Any cell of the line will do: jumping to it brings the whole line in.
    override fun itemAt(position: Float): Int? {
        val info = state.layoutInfo
        val offset = position + info.viewportStartOffset
        return info.visibleItemsInfo.firstOrNull { offset >= it.offset.y && offset < it.offset.y + it.size.height }?.index
    }

    override suspend fun jumpTo(index: Int) = state.scrollToItem(index)
}

private data class ScrollFocusGuardElement(
    private val items: LazyItems,
    private val orientation: Orientation,
    private val focused: FocusedChild
) : ModifierNodeElement<ScrollFocusGuardNode>() {
    override fun create() = ScrollFocusGuardNode(items, orientation, focused)

    override fun update(node: ScrollFocusGuardNode) {
        node.items = items
        node.orientation = orientation
        node.focused = focused
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "holdFocusUntilScrolled"
    }
}

@OptIn(ExperimentalFoundationApi::class)
private class ScrollFocusGuardNode(
    var items: LazyItems,
    var orientation: Orientation,
    focused: FocusedChild
) : Modifier.Node(), KeyInputModifierNode, CompositionLocalConsumerModifierNode {
    private var recovery: Job? = null
    private val findIndex: () -> Int? = { focusedIndex() }

    var focused: FocusedChild = focused
        set(value) {
            field = value
            value.findIndex = findIndex
        }

    override fun onAttach() {
        focused.findIndex = findIndex
    }

    override fun onPreKeyEvent(event: KeyEvent): Boolean = false

    override fun onKeyEvent(event: KeyEvent): Boolean {
        if (event.type != KeyEventType.KeyDown) return false
        val towardEnd = when (event.key) {
            Key.DirectionUp -> if (orientation == Orientation.Vertical) false else return false
            Key.DirectionDown -> if (orientation == Orientation.Vertical) true else return false
            Key.DirectionLeft -> if (orientation == Orientation.Horizontal) false else return false
            Key.DirectionRight -> if (orientation == Orientation.Horizontal) true else return false
            else -> return false
        }
        // Items may have been added or removed before it since it was first seen.
        focusedIndex()?.let { focused.index = it }
        val hold = isFocusAheadOfScroll(towardEnd)
        if (hold && !items.scrollable.isScrollInProgress && recovery?.isActive != true) {
            recovery = coroutineScope.launch { bringBackIfNothingScrolls(towardEnd) }
        }
        return hold
    }

    /** [towardEnd] is physical: down, or right in either layout direction. */
    private fun isFocusAheadOfScroll(towardEnd: Boolean): Boolean {
        val place = focusedPlace() ?: return false
        val hiddenTowardEnd = if (place.isOutside) place.start >= place.viewport else towardEnd
        if (!willScroll(place, hiddenTowardEnd)) return false
        if (place.isOutside) return true
        val tolerance = tolerancePx()
        val isClipped = if (towardEnd) place.end > place.viewport + tolerance else place.start < -tolerance
        val forward = isForward(towardEnd)
        // With nothing focusable left in the list the search looks beyond it, and from a clipped item it would skip what
        // sits there. Holding every clipped item would be simpler, but halves the speed of a held key on tall rows.
        return (isClipped && items.hiddenItems(forward) <= MAX_UNFOCUSABLE_EDGE_ITEMS) || !items.canSearchPast(place.start, place.end, forward)
    }

    /** A settled item, such as one taller than the viewport, never holds a key: no scroll would come to release it. */
    private fun willScroll(place: FocusedPlace, towardEnd: Boolean): Boolean {
        val scrollable = items.scrollable
        val canScroll = if (isForward(towardEnd)) scrollable.canScrollForward else scrollable.canScrollBackward
        val distance = distanceToRest(place)
        return canScroll && if (towardEnd) distance > tolerancePx() else distance < -tolerancePx()
    }

    /** An item scrolled away without the focus has no scroll coming that would show it, and would hold the key for good. */
    private suspend fun bringBackIfNothingScrolls(towardEnd: Boolean) {
        // The scroll of the last focus move may only start with the next frame.
        withFrameNanos { }
        val scrollable = items.scrollable
        if (scrollable.isScrollInProgress || !isFocusAheadOfScroll(towardEnd)) return
        // Straight to the item, however far it is. The steps below then settle it, or look for it if items were added
        // or removed before it since it was last on screen.
        if (focusedPlace()?.isOutside == true) focused.index?.let { items.jumpTo(it) }
        scrollable.scroll(MutatePriority.Default) {
            while (true) {
                val place = focusedPlace() ?: break
                // The place of an item outside the viewport says on which side it is, not how far.
                val step = when {
                    !place.isOutside -> distanceToRest(place)
                    place.start >= place.viewport -> place.stepIntoView
                    else -> -place.stepIntoView
                }
                if (abs(step) < 1f || scrollBy(if (isMirrored()) -step else step) == 0f) break
                withFrameNanos { }
            }
        }
    }

    private fun distanceToRest(place: FocusedPlace): Float =
        currentValueOf(LocalBringIntoViewSpec).calculateScrollDistance(place.start, place.end - place.start, place.viewport)

    /** Runs in a layout callback, so it must not subscribe that layout to the list's scroll position. */
    private fun focusedIndex(): Int? = Snapshot.withoutReadObservation {
        val place = focusedPlace()?.takeUnless { it.isOutside } ?: return@withoutReadObservation null
        val middle = (place.start.coerceAtLeast(0f) + place.end.coerceAtMost(place.viewport)) / 2
        items.itemAt(if (isMirrored()) place.viewport - middle else middle)
    }

    private fun focusedPlace(): FocusedPlace? {
        if (!isAttached) return null
        val child = focused.coordinates?.takeIf { it.isAttached } ?: return null
        val container = requireLayoutCoordinates()
        val bounds = container.localBoundingBoxOf(child, clipBounds = false)
        return if (orientation == Orientation.Vertical) FocusedPlace(bounds.top, bounds.bottom, container.size.height.toFloat())
        else FocusedPlace(bounds.left, bounds.right, container.size.width.toFloat())
    }

    /** The focus scale makes a settled item reach a little past its place. */
    private fun tolerancePx(): Float = with(requireDensity()) { FocusOverflowPadding.toPx() }

    private fun isForward(towardEnd: Boolean) = towardEnd != isMirrored()

    private fun isMirrored() = orientation == Orientation.Horizontal && requireLayoutDirection() == LayoutDirection.Rtl
}

/** Titles, notes and spacers a list may have before its first focusable item, or after the last one. */
private const val MAX_UNFOCUSABLE_EDGE_ITEMS = 3

/** Where the focused item is along the scroll axis, in physical pixels from the start of the viewport. */
private class FocusedPlace(val start: Float, val end: Float, val viewport: Float) {
    val isOutside: Boolean get() = end <= 0f || start >= viewport

    /** As far as one step can go without pushing an item that is just outside through to the other side. */
    val stepIntoView: Float get() = (viewport - (end - start)).coerceAtLeast(viewport / 2)
}
