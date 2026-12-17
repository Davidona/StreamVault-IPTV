package com.streamvault.core.ui.components.shell

import androidx.compose.animation.core.animate
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import com.streamvault.core.ui.R
import com.streamvault.core.ui.components.phone.PhoneBarIconAction
import com.streamvault.core.ui.components.phone.PhoneTopBar
import com.streamvault.core.ui.design.BrowseColors
import com.streamvault.core.ui.design.LocalAppSpacing
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.CircleShape
import androidx.tv.material3.MaterialTheme
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * How far the app root keeps a phone or tablet screen clear of the system bars and a display cutout, in window
 * (not layout-direction) terms. The phone bar and rail draw their fill over these strips so they reach the screen
 * edge; everything else stays inside. Zero on a television, where nothing provides it.
 */
@Immutable
data class ShellEdgeInsets(
    val left: Dp = 0.dp,
    val top: Dp = 0.dp,
    val right: Dp = 0.dp,
    val bottom: Dp = 0.dp,
)

val LocalShellEdgeInsets = compositionLocalOf { ShellEdgeInsets() }

/**
 * The horizontal padding the phone shell puts around a screen's content. A row or hero that must reach the screen
 * edge grows by this much on each side. Zero where the phone shell is not in use.
 */
val LocalPhoneContentGutter = compositionLocalOf { 0.dp }

/**
 * Tells a screen that its own tab was tapped while it was already showing. Screens answer by going back to their
 * top. Only the phone shell provides one; with none, [OnTabReselected] does nothing.
 */
@Stable
class TabReselectSignal internal constructor() {
    private val events = MutableSharedFlow<Unit>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    internal fun fire() {
        events.tryEmit(Unit)
    }

    internal suspend fun collect(action: suspend () -> Unit) = events.collectLatest { action() }
}

val LocalTabReselectSignal = compositionLocalOf<TabReselectSignal?> { null }

/** Runs [action] each time the user taps the tab of the screen this is called from. Typically a scroll to the top. */
@Composable
fun OnTabReselected(action: suspend () -> Unit) {
    val signal = LocalTabReselectSignal.current ?: return
    val currentAction by rememberUpdatedState(action)
    LaunchedEffect(signal) { signal.collect { currentAction() } }
}

/** New bar offset after the content moved by [deltaY]: 0 is fully shown, `-height` fully hidden. */
internal fun collapsedBarOffset(current: Float, deltaY: Float, height: Float): Float =
    if (height <= 0f) 0f else (current + deltaY).coerceIn(-height, 0f)

/** Where a half-hidden bar comes to rest once scrolling stops: the nearer of shown and hidden. */
internal fun settledBarOffset(current: Float, height: Float): Float =
    if (height > 0f && current < -height / 2f) -height else 0f

/**
 * The top bar leaves with the content when it is scrolled up and returns as soon as it is scrolled down, from
 * anywhere in the list. Scroll distance goes to the bar first, so the content does not also move while the bar does.
 */
@Stable
internal class PhoneTopBarCollapse {
    var heightPx by mutableFloatStateOf(0f)
    var offsetPx by mutableFloatStateOf(0f)

    fun reset() {
        offsetPx = 0f
    }

    val connection = object : NestedScrollConnection {
        override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
            if (available.y == 0f || heightPx <= 0f) return Offset.Zero
            val previous = offsetPx
            offsetPx = collapsedBarOffset(previous, available.y, heightPx)
            return Offset(0f, offsetPx - previous)
        }

        override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
            val target = settledBarOffset(offsetPx, heightPx)
            if (target != offsetPx) {
                animate(initialValue = offsetPx, targetValue = target) { value, _ -> offsetPx = value }
            }
            return Velocity.Zero
        }
    }
}

/**
 * Screen frame for phones. Upright: a title bar that scrolls away, the content, and a bottom bar. On its side: a
 * rail on the start edge and the content, with no title strip, because height is the scarce dimension there.
 * A screen that passes [topBarVisible] false (it draws its own title row, or is in a mode that wants the room)
 * gets no title bar; the bottom bar and rail always stay.
 *
 * The app root has already padded the screen clear of the system bars and any cutout, so nothing here reads window
 * insets except for the keyboard: the content shrinks above it and the bottom bar stays under it.
 */
@Composable
internal fun PhoneScaffold(
    landscape: Boolean,
    currentDestinationId: String,
    destinations: List<UiDestination>,
    onDestinationSelected: (String) -> Unit,
    title: String,
    subtitle: String?,
    topBarVisible: Boolean,
    showScreenHeader: Boolean,
    header: (@Composable ColumnScope.() -> Unit)?,
    topBarActions: (@Composable RowScope.() -> Unit)?,
    brand: (@Composable () -> Unit)?,
    topBarSearch: TopBarSearch?,
    contentPadding: PaddingValues,
    content: @Composable ColumnScope.() -> Unit,
) {
    val spacing = LocalAppSpacing.current
    val edge = LocalShellEdgeInsets.current
    // The rail is as tall as a phone is wide, so only the bottom bar gains slots on a tablet.
    val slots = if (landscape) PHONE_NAVIGATION_SLOTS else phoneBottomBarSlots(LocalConfiguration.current.screenWidthDp)
    val plan = remember(destinations, topBarSearch, currentDestinationId, slots) {
        phoneNavigationPlan(destinations, topBarSearch?.destinationId, currentDestinationId, slots)
    }
    val contentGutter = if (landscape) spacing.md else spacing.sm
    val reselect = remember { TabReselectSignal() }
    val collapse = remember { PhoneTopBarCollapse() }
    val scope = rememberCoroutineScope()
    var moreVisible by rememberSaveable { mutableStateOf(false) }
    val moreLabel = stringResource(R.string.navigation_more)

    val onDestinationClick: (UiDestination) -> Unit = { destination ->
        if (destination.id == plan.activeId) {
            // Already on this tab: go back to its top and bring the title bar back.
            scope.launch { animate(collapse.offsetPx, 0f) { value, _ -> collapse.offsetPx = value } }
            reselect.fire()
        } else {
            onDestinationSelected(destination.id)
        }
    }
    val onSearchClick: () -> Unit = {
        val search = topBarSearch
        if (search != null && !plan.onSearch) onDestinationSelected(search.destinationId)
    }

    CompositionLocalProvider(LocalTabReselectSignal provides reselect, LocalPhoneContentGutter provides contentGutter) {
        if (landscape) {
            Row(modifier = Modifier.fillMaxSize()) {
                PhoneNavigationRail(
                    plan = plan,
                    search = topBarSearch,
                    moreLabel = moreLabel,
                    edge = edge,
                    onDestinationClick = onDestinationClick,
                    onSearchClick = onSearchClick,
                    onMoreClick = { moreVisible = true },
                )
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .imePadding()
                        .padding(horizontal = contentGutter),
                ) {
                    if (showScreenHeader) {
                        Spacer(Modifier.height(spacing.xs))
                        AppScreenHeader(title = title, subtitle = subtitle, modifier = Modifier.fillMaxWidth(), compact = true)
                        Spacer(Modifier.height(spacing.xs))
                    }
                    header?.invoke(this)
                    Column(Modifier.weight(1f).fillMaxWidth().padding(contentPadding), content = content)
                }
            }
        } else {
            Column(modifier = Modifier.fillMaxSize()) {
                if (topBarVisible) Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        // The bar slides up out of this box; the clip keeps it from drawing over the status bar.
                        .clipToBounds()
                        .layout { measurable, constraints ->
                            val placeable = measurable.measure(constraints)
                            val offset = collapse.offsetPx.roundToInt()
                            layout(placeable.width, (placeable.height + offset).coerceAtLeast(0)) {
                                placeable.place(0, offset)
                            }
                        },
                ) {
                    PhoneTopBar(
                        title = title,
                        subtitle = subtitle.takeIf { showScreenHeader },
                        titleContent = brand,
                        modifier = Modifier.onSizeChanged { collapse.heightPx = it.height.toFloat() },
                    ) {
                        LocalTopBarStatus.current?.let { status ->
                            TopBarStatusPill(
                                status = status,
                                contentColor = BrowseColors.TextPrimary,
                                textStyle = MaterialTheme.typography.labelLarge,
                                modifier = Modifier.background(BrowseColors.SurfaceElevated, CircleShape)
                            )
                        }
                        if (topBarSearch != null && !plan.onSearch) {
                            PhoneBarIconAction(
                                icon = Icons.Default.Search,
                                label = topBarSearch.contentDescription,
                                onClick = onSearchClick,
                            )
                        }
                        topBarActions?.invoke(this)
                    }
                }
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .then(if (topBarVisible) Modifier.nestedScroll(collapse.connection) else Modifier)
                        // The keyboard covers the bottom bar, so the content gives up only the part above the bar.
                        .consumeWindowInsets(PaddingValues(bottom = PhoneBottomBarHeight))
                        .imePadding()
                        .padding(horizontal = contentGutter),
                ) {
                    header?.invoke(this)
                    Column(Modifier.weight(1f).fillMaxWidth().padding(contentPadding), content = content)
                }
                PhoneBottomBar(
                    plan = plan,
                    moreLabel = moreLabel,
                    edge = edge,
                    onDestinationClick = onDestinationClick,
                    onMoreClick = { moreVisible = true },
                )
            }
        }
    }

    if (moreVisible) {
        PhoneMoreSheet(
            title = moreLabel,
            plan = plan,
            onDestinationClick = { destination -> onDestinationSelected(destination.id) },
            onDismissRequest = { moreVisible = false },
        )
    }
}
