package com.streamvault.core.ui.components.reorder

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.streamvault.core.ui.accessibility.LocalReducedEffects
import com.streamvault.core.ui.design.AppColors
import kotlinx.coroutines.flow.collectLatest
import com.streamvault.core.ui.design.FocusSafeLazyColumn

/** Touch target of the drag handle (rule 20: 48dp x 48dp or more). */
private val DragHandleTarget = 48.dp

/** The finger this close to the top or bottom of the viewport scrolls the list. */
private val AutoScrollEdgeZone = 64.dp

/** Scroll speed, per second, with the finger on the very edge of the viewport. */
private val AutoScrollMaxSpeed = 800.dp

/** The picked-up row grows slightly, so "being dragged" is not conveyed by its container colour alone. */
private const val DraggingScale = 1.02f

/**
 * Returns a copy of this list with the item at [from] moved to [to] (the index it will have in the result).
 *
 * An out-of-range [from] or [to] is rejected: the list is returned unchanged rather than throwing or clamping,
 * because a stale index from a gesture racing a list update must never move a different item. [from] == [to] also
 * returns an equal list.
 *
 * Callers that want accessibility or non-drag alternatives ("Move to top", "Move to bottom", "Move to position...")
 * in an overflow menu can use this helper directly: it is the same operation [ReorderableColumn] reports through
 * `onMove`.
 */
fun <T> List<T>.moved(from: Int, to: Int): List<T> {
    if (from !in indices || to !in indices || from == to) return this
    val result = toMutableList()
    result.add(to, result.removeAt(from))
    return result
}

/**
 * Decides where the dragged item should go.
 *
 * [itemBounds] are the top..bottom bounds (in one shared coordinate space, as laid out now, not including the
 * dragged item's own drag offset) of consecutive items starting at list index [firstIndex]. [draggedCenter] is the
 * dragged item's centre in the same space.
 *
 * The item moves past a neighbour once its centre passes the neighbour's centre, and past as many neighbours as its
 * centre has passed. A strict comparison is used, so a centre exactly on a neighbour's centre does not move.
 * This does not oscillate for items of different heights: after the swap the neighbour sits where the dragged
 * item's own edge was, and the dragged centre is by then beyond that neighbour's new centre.
 *
 * Returns [draggedIndex] when nothing should move, or when the dragged item is not in the given window.
 */
internal fun reorderTargetIndex(
    draggedIndex: Int,
    draggedCenter: Float,
    itemBounds: List<ClosedFloatingPointRange<Float>>,
    firstIndex: Int = 0,
): Int {
    val local = draggedIndex - firstIndex
    if (local !in itemBounds.indices) return draggedIndex
    fun centerOf(i: Int) = (itemBounds[i].start + itemBounds[i].endInclusive) / 2f
    var below = local
    for (i in local + 1 until itemBounds.size) {
        if (draggedCenter > centerOf(i)) below = i else break
    }
    if (below != local) return below + firstIndex
    var above = local
    for (i in local - 1 downTo 0) {
        if (draggedCenter < centerOf(i)) above = i else break
    }
    return above + firstIndex
}

/**
 * Scroll speed for a pointer at [pointerY]: negative (up) inside the top [edgeZone] of the viewport, positive
 * (down) inside the bottom one, 0 elsewhere. Proportional to how deep into the zone the pointer is, reaching
 * [maxSpeed] at the viewport edge (and staying there beyond it).
 */
internal fun autoScrollSpeed(
    pointerY: Float,
    viewportStart: Float,
    viewportEnd: Float,
    edgeZone: Float,
    maxSpeed: Float,
): Float {
    if (edgeZone <= 0f || maxSpeed <= 0f) return 0f
    val topDepth = ((viewportStart + edgeZone - pointerY) / edgeZone).coerceIn(0f, 1f)
    val bottomDepth = ((pointerY - (viewportEnd - edgeZone)) / edgeZone).coerceIn(0f, 1f)
    return maxSpeed * (bottomDepth - topDepth)
}

/**
 * Touch drag-to-reorder list. The caller owns the list: [onMove] is called as the dragged item crosses neighbours
 * and the caller must re-supply [items] with the item moved (see [moved]). The dragged item is tracked by [key],
 * so it stays under the finger across those updates.
 *
 * Every row has a drag handle at its end that starts a drag at once; a long-press anywhere on the row does too.
 * [dragHandleLabel] is the localized content description of the handle. For non-drag alternatives (an overflow
 * menu with "Move to top / bottom / position") use [moved] and update the list the same way.
 *
 * If the caller declines a move (leaves [items] the same instance), no further move is requested until [items]
 * changes or a new drag starts.
 */
@Composable
fun <T> ReorderableColumn(
    items: List<T>,
    key: (T) -> Any,
    onMove: (from: Int, to: Int) -> Unit,
    dragHandleLabel: String,
    modifier: Modifier = Modifier,
    state: LazyListState = rememberLazyListState(),
    contentPadding: PaddingValues = PaddingValues(),
    onDragStarted: () -> Unit = {},
    onDragStopped: () -> Unit = {},
    itemContent: @Composable RowScope.(item: T, isDragging: Boolean) -> Unit,
) {
    val currentItems by rememberUpdatedState(items)
    val currentKey by rememberUpdatedState(key)
    val currentOnMove by rememberUpdatedState(onMove)
    val currentOnDragStarted by rememberUpdatedState(onDragStarted)
    val currentOnDragStopped by rememberUpdatedState(onDragStopped)
    val haptics = LocalHapticFeedback.current
    val reducedEffects = LocalReducedEffects.current
    val density = LocalDensity.current
    val edgeZonePx = with(density) { AutoScrollEdgeZone.toPx() }
    val maxSpeedPx = with(density) { AutoScrollMaxSpeed.toPx() }

    val controller = remember(state) {
        ReorderController(
            state = state,
            items = { currentItems },
            keyOf = { item -> currentKey(item) },
            onMove = { from, to -> currentOnMove(from, to) },
        )
    }

    LaunchedEffect(controller, edgeZonePx, maxSpeedPx) {
        snapshotFlow { controller.draggedKey != null }.collectLatest { active ->
            if (!active) return@collectLatest
            var last = androidx.compose.runtime.withFrameNanos { it }
            while (true) {
                val now = androidx.compose.runtime.withFrameNanos { it }
                val seconds = (now - last) / 1_000_000_000f
                last = now
                val speed = controller.autoScrollSpeedNow(edgeZonePx, maxSpeedPx)
                if (speed != 0f) {
                    state.scrollBy(speed * seconds)
                    controller.checkMove()
                }
            }
        }
    }

    FocusSafeLazyColumn(modifier = modifier, state = state, contentPadding = contentPadding) {
        items(items = items, key = { currentKey(it) }) { item ->
            val itemKey = currentKey(item)
            val dragging = controller.draggedKey == itemKey
            var handleTop by remember { mutableFloatStateOf(0f) }

            fun begin(localY: Float) {
                if (controller.begin(itemKey, localY)) {
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    currentOnDragStarted()
                }
            }

            fun finish() {
                if (controller.draggedKey == itemKey) {
                    controller.end()
                    // GestureEnd could not be verified for Compose UI 1.8 here, so LongPress is used on drop too.
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    currentOnDragStopped()
                }
            }

            DisposableEffect(itemKey) {
                onDispose {
                    if (controller.draggedKey == itemKey) {
                        controller.end()
                        currentOnDragStopped()
                    }
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    // Always present, with the placement animation switched off when it must not run, so the
                    // modifier chain (and the gesture below) is never rebuilt in the middle of a drag.
                    .animateItem(
                        fadeInSpec = null,
                        fadeOutSpec = null,
                        placementSpec = if (dragging || reducedEffects) {
                            null
                        } else {
                            spring(
                                stiffness = Spring.StiffnessMediumLow,
                                visibilityThreshold = IntOffset.VisibilityThreshold,
                            )
                        },
                    )
                    .zIndex(if (dragging) 1f else 0f)
                    .graphicsLayer {
                        if (dragging) {
                            val current = state.layoutInfo.visibleItemsInfo
                                .firstOrNull { it.key == itemKey }?.offset
                            translationY = if (current != null) {
                                controller.startOffset + controller.dragTotal - current
                            } else {
                                0f
                            }
                            scaleX = DraggingScale
                            scaleY = DraggingScale
                        }
                    }
                    .background(if (dragging) AppColors.SurfaceElevated else Color.Transparent)
                    .pointerInput(controller, itemKey) {
                        detectDragGesturesAfterLongPress(
                            onDragStart = { offset -> begin(offset.y) },
                            onDragEnd = { finish() },
                            onDragCancel = { finish() },
                            onDrag = { change, amount ->
                                change.consume()
                                controller.drag(amount.y)
                            },
                        )
                    },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    itemContent(item, dragging)
                }
                Box(
                    modifier = Modifier
                        .size(DragHandleTarget)
                        .onGloballyPositioned { handleTop = it.positionInParent().y }
                        .pointerInput(controller, itemKey) {
                            detectDragGestures(
                                onDragStart = { offset -> begin(handleTop + offset.y) },
                                onDragEnd = { finish() },
                                onDragCancel = { finish() },
                                onDrag = { change, amount ->
                                    change.consume()
                                    controller.drag(amount.y)
                                },
                            )
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Default.DragHandle,
                        contentDescription = dragHandleLabel,
                        tint = AppColors.TextSecondary,
                    )
                }
            }
        }
    }
}

/**
 * Drag bookkeeping. [startOffset] is the dragged row's layout offset at pick-up and [dragTotal] the finger's travel
 * since, so the row's wanted top is `startOffset + dragTotal` in viewport coordinates, which does not change while
 * the list auto-scrolls under a still finger. The row's translation is that minus its current layout offset, looked
 * up by key each time, which also corrects it after a move changes its slot.
 */
private class ReorderController<T>(
    private val state: LazyListState,
    private val items: () -> List<T>,
    private val keyOf: (T) -> Any,
    private val onMove: (Int, Int) -> Unit,
) {
    var draggedKey by mutableStateOf<Any?>(null)
        private set
    var dragTotal by mutableFloatStateOf(0f)
        private set
    var startOffset = 0f
        private set
    private var grabY = 0f
    private var pendingItems: List<T>? = null

    /** Starts dragging [key], grabbed [localY] px below the row's top. False if a drag is running or the row is gone. */
    fun begin(key: Any, localY: Float): Boolean {
        if (draggedKey != null) return false
        val info = state.layoutInfo.visibleItemsInfo.firstOrNull { it.key == key } ?: return false
        startOffset = info.offset.toFloat()
        grabY = localY
        pendingItems = null
        dragTotal = 0f
        draggedKey = key
        return true
    }

    fun drag(deltaY: Float) {
        if (draggedKey == null) return
        dragTotal += deltaY
        checkMove()
    }

    fun end() {
        draggedKey = null
        dragTotal = 0f
        pendingItems = null
    }

    fun autoScrollSpeedNow(edgeZone: Float, maxSpeed: Float): Float {
        if (draggedKey == null) return 0f
        val layout = state.layoutInfo
        return autoScrollSpeed(
            pointerY = startOffset + dragTotal + grabY,
            viewportStart = layout.viewportStartOffset.toFloat(),
            viewportEnd = layout.viewportEndOffset.toFloat(),
            edgeZone = edgeZone,
            maxSpeed = maxSpeed,
        )
    }

    fun checkMove() {
        val key = draggedKey ?: return
        val info = state.layoutInfo.visibleItemsInfo
        val dragged = info.firstOrNull { it.key == key } ?: return
        val list = items()
        // The layout still shows the previous order: wait for it before judging again, or one crossing moves twice.
        if (list.indexOfFirst { keyOf(it) == key } != dragged.index) return
        // A move is already asked for on this very list and the caller has not answered it yet.
        if (pendingItems === list) return
        val center = startOffset + dragTotal + dragged.size / 2f
        val bounds = info.map { it.offset.toFloat()..(it.offset + it.size).toFloat() }
        val target = reorderTargetIndex(dragged.index, center, bounds, firstIndex = info.first().index)
        if (target == dragged.index) return
        val first = state.firstVisibleItemIndex
        if (dragged.index == first || target == first) {
            // Without this the list follows the moved item and jumps.
            state.requestScrollToItem(first, state.firstVisibleItemScrollOffset)
        }
        pendingItems = list
        onMove(dragged.index, target)
    }
}
