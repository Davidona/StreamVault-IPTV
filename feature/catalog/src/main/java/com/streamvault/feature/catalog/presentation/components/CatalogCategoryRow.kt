package com.streamvault.feature.catalog.presentation.components

import com.streamvault.core.ui.design.shellHorizontalInset
import androidx.compose.ui.unit.Dp
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import com.streamvault.core.ui.design.FocusSafeLazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.runtime.Composable
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.IntSize
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.streamvault.core.ui.design.BrowseShapes
import com.streamvault.core.ui.design.BrowseColors
import com.streamvault.core.ui.interaction.TvClickableSurface
import androidx.compose.ui.unit.dp
import androidx.compose.ui.res.stringResource
import com.streamvault.feature.catalog.R
import com.streamvault.core.ui.components.shell.AppSectionHeader
import com.streamvault.core.ui.design.LocalAppSpacing
import com.streamvault.core.ui.design.focusMemoryItem

// ׳³ג€™׳’ג‚¬ֲ׳’ג€ֲ¬׳³ג€™׳’ג‚¬ֲ׳’ג€ֲ¬ Netflix-style horizontal category row ׳³ג€™׳’ג‚¬ֲ׳’ג€ֲ¬׳³ג€™׳’ג‚¬ֲ׳’ג€ֲ¬׳³ג€™׳’ג‚¬ֲ׳’ג€ֲ¬׳³ג€™׳’ג‚¬ֲ׳’ג€ֲ¬׳³ג€™׳’ג‚¬ֲ׳’ג€ֲ¬׳³ג€™׳’ג‚¬ֲ׳’ג€ֲ¬׳³ג€™׳’ג‚¬ֲ׳’ג€ֲ¬׳³ג€™׳’ג‚¬ֲ׳’ג€ֲ¬׳³ג€™׳’ג‚¬ֲ׳’ג€ֲ¬׳³ג€™׳’ג‚¬ֲ׳’ג€ֲ¬׳³ג€™׳’ג‚¬ֲ׳’ג€ֲ¬׳³ג€™׳’ג‚¬ֲ׳’ג€ֲ¬׳³ג€™׳’ג‚¬ֲ׳’ג€ֲ¬׳³ג€™׳’ג‚¬ֲ׳’ג€ֲ¬׳³ג€™׳’ג‚¬ֲ׳’ג€ֲ¬׳³ג€™׳’ג‚¬ֲ׳’ג€ֲ¬׳³ג€™׳’ג‚¬ֲ׳’ג€ֲ¬׳³ג€™׳’ג‚¬ֲ׳’ג€ֲ¬׳³ג€™׳’ג‚¬ֲ׳’ג€ֲ¬׳³ג€™׳’ג‚¬ֲ׳’ג€ֲ¬׳³ג€™׳’ג‚¬ֲ׳’ג€ֲ¬׳³ג€™׳’ג‚¬ֲ׳’ג€ֲ¬׳³ג€™׳’ג‚¬ֲ׳’ג€ֲ¬׳³ג€™׳’ג‚¬ֲ׳’ג€ֲ¬׳³ג€™׳’ג‚¬ֲ׳’ג€ֲ¬

/**
 * The row ends with one split card: "See all", then "Pin" or "Unpin" (only with [onPinToggle]). Both are reached with
 * plain Right, so vertical D-pad travel only crosses posters. The remote's Menu key is a shortcut to "See all" from
 * any poster. A pinned row shows a non-focusable pin beside its title.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun <T : Any> CategoryRow(
    title: String,
    items: List<T>,
    modifier: Modifier = Modifier,
    onSeeAll: (() -> Unit)? = null,
    onPinToggle: (() -> Unit)? = null,
    isPinned: Boolean = false,
    // True once the screen has moved this row to its new section after a pin toggle: the row focuses its Pin half again.
    focusPinOnEnter: Boolean = false,
    onPinFocused: () -> Unit = {},
    keySelector: (T) -> Any,
    contentTypeSelector: ((T) -> Any?)? = null,
    // Reported when focus lands on an item's wrapper, which also covers focus inside the card.
    onItemFocused: ((T) -> Unit)? = null,
    // Horizontal padding the shell puts around the screen; the row grows into it so cards slide off the screen edge.
    edgeGutter: Dp = LocalAppSpacing.current.shellHorizontalInset,
    // Start/end inset of the header and the cards. Screens whose rows must line up with controls above pass 0.
    contentInset: Dp = 20.dp,
    headerTopPadding: Dp = RowHeaderTopPadding,
    rowState: LazyListState = rememberLazyListState(),
    firstItemFocusRequester: FocusRequester = remember { FocusRequester() },
    itemContent: @Composable (T) -> Unit
) {
    val resolvedContentTypeSelector: (T) -> Any? = contentTypeSelector ?: { null }
    val pinFocusRequester = remember { FocusRequester() }
    var firstItemSize by remember { mutableStateOf<IntSize?>(null) }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .suppressParentVerticalScroll()
            .seeAllOnMenuKey(onSeeAll)
    ) {
        val headerPadding = Modifier
            .fillMaxWidth()
            .padding(start = contentInset, end = contentInset, top = headerTopPadding, bottom = 6.dp)
        if (isPinned) {
            Row(
                modifier = headerPadding,
                horizontalArrangement = Arrangement.spacedBy(LocalAppSpacing.current.xs),
                verticalAlignment = Alignment.CenterVertically
            ) {
                // fill = false keeps the pin right after the title, and a long title shrinks instead of pushing it out.
                AppSectionHeader(title = title, modifier = Modifier.weight(1f, fill = false))
                // Shape, not colour, says "pinned" (rule 10). Not focusable: Up and Down never stop on a header.
                Icon(
                    imageVector = Icons.Filled.PushPin,
                    contentDescription = stringResource(R.string.category_pinned),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp)
                )
            }
        } else {
            AppSectionHeader(title = title, modifier = headerPadding)
        }

        // Without a fallback, entering a row that has no remembered item picks the leftmost card, which is the last
        // one in RTL. The first item is the row start in both directions.
        if (focusPinOnEnter && onPinToggle != null) {
            LaunchedEffect(Unit) {
                // The end card is the last lazy item, so it only exists once the row has been scrolled to its end.
                rowState.scrollToItem(items.size)
                withFrameNanos { }
                pinFocusRequester.requestFocus()
                onPinFocused()
            }
        }
        FocusSafeLazyRow(
            state = rowState,
            modifier = Modifier.focusRestorer(firstItemFocusRequester),
            contentPadding = PaddingValues(horizontal = contentInset, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            edgeGutterStart = edgeGutter,
            edgeGutterEnd = edgeGutter
        ) {
            items(
                items = items,
                key = keySelector,
                contentType = resolvedContentTypeSelector
            ) { item ->
                val focusReport = if (onItemFocused == null) Modifier else Modifier.onFocusChanged {
                    if (it.hasFocus) onItemFocused(item)
                }
                val isFirst = item == items.first()
                val firstItemTarget = if (isFirst) {
                    Modifier
                        .focusRequester(firstItemFocusRequester)
                        .onSizeChanged { firstItemSize = it }
                } else {
                    Modifier
                }
                // Select commits this poster for the screen's return-focus restore. The row title joins the id because
                // one series can sit in several rows (Top Rated and Recently Updated); the id alone picks the wrong row.
                val memoryId = "$title|${keySelector(item)}"
                Box(modifier = focusReport.then(firstItemTarget).focusMemoryItem(memoryId)) { itemContent(item) }
            }
            if (onSeeAll != null) {
                item(key = SeeAllItemKey, contentType = SeeAllItemKey) {
                    RowEndCard(
                        onSeeAll = onSeeAll,
                        onPinToggle = onPinToggle,
                        pinFocusRequester = pinFocusRequester,
                        isPinned = isPinned,
                        matchSize = firstItemSize
                    )
                }
            }
        }
    }
}

/** Space above a shelf's header; every shelf on Home and the VOD screens starts its title this far below the row above. */
internal val RowHeaderTopPadding = 14.dp

/** Space between the hero and the row that follows it, whether a chip row or a shelf header. */
internal val HeroTrailingGap = 8.dp

private const val SeeAllItemKey = "see_all"
private val SeeAllFallbackSize = 120.dp

/** Handles the remote's Menu key from anywhere inside the row; the shortcut for the trailing [SeeAllCard]. */
internal fun Modifier.seeAllOnMenuKey(onSeeAll: (() -> Unit)?): Modifier =
    if (onSeeAll == null) this else onPreviewKeyEvent { event ->
        if (event.key != Key.Menu) return@onPreviewKeyEvent false
        // Act on key-up like the other remote shortcuts; consume both so the system never sees a stray Menu press.
        if (event.type == KeyEventType.KeyUp) onSeeAll()
        true
    }

/**
 * Last card of a row, sized like the row's first card so it reads as one of them. "See all" takes the larger half;
 * "Pin" or "Unpin" is a separate focus target beside it, shown only when [onPinToggle] is set.
 */
@Composable
internal fun RowEndCard(
    onSeeAll: () -> Unit,
    onPinToggle: (() -> Unit)?,
    pinFocusRequester: FocusRequester = remember { FocusRequester() },
    isPinned: Boolean = false,
    matchSize: IntSize?,
    modifier: Modifier = Modifier
) {
    val density = LocalDensity.current
    val size = remember(matchSize, density) {
        matchSize?.let { with(density) { DpSize(it.width.toDp(), it.height.toDp()) } }
            ?: DpSize(SeeAllFallbackSize, SeeAllFallbackSize)
    }
    Row(
        modifier = modifier.size(size),
        horizontalArrangement = Arrangement.spacedBy(LocalAppSpacing.current.xxs)
    ) {
        EndCardHalf(
            label = stringResource(R.string.category_see_all),
            // The label names the action; the chevron only signals "go further" and mirrors in RTL.
            icon = Icons.AutoMirrored.Filled.KeyboardArrowRight,
            onClick = onSeeAll,
            modifier = Modifier.weight(if (onPinToggle != null) SeeAllWeight else 1f)
        )
        if (onPinToggle != null) {
            EndCardHalf(
                label = stringResource(if (isPinned) R.string.category_unpin else R.string.category_pin),
                icon = if (isPinned) Icons.Filled.PushPin else Icons.Outlined.PushPin,
                onClick = onPinToggle,
                modifier = Modifier.weight(PinWeight).focusRequester(pinFocusRequester)
            )
        }
    }
}

private const val SeeAllWeight = 3f
private const val PinWeight = 2f

@Composable
private fun EndCardHalf(label: String, icon: ImageVector, onClick: () -> Unit, modifier: Modifier = Modifier) {
    TvClickableSurface(
        onClick = onClick,
        modifier = modifier.fillMaxHeight(),
        shape = ClickableSurfaceDefaults.shape(BrowseShapes.Panel)
    ) {
        Column(
            modifier = Modifier.fillMaxSize().padding(LocalAppSpacing.current.xxs),
            verticalArrangement = Arrangement.spacedBy(LocalAppSpacing.current.xxs, Alignment.CenterVertically),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Icon(imageVector = icon, contentDescription = null, modifier = Modifier.size(24.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.titleSmall,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

/**
 * Pinning moves a row to the other section, which disposes it. This keeps the user on it: the screen calls [onToggled],
 * [ScrollToToggledRow] scrolls the list to the row's new position once the data has moved, and the row then focuses
 * its Pin half again (see `focusPinOnEnter` on [CategoryRow]).
 */
@Stable
class PinnedRowFocusKeeper {
    private var pendingKey by mutableStateOf<Any?>(null)
    private var pendingPinned = false
    private var armed by mutableStateOf(false)
    private var itemsSoFar = 0
    private var pinnedSectionStart = 0
    private var unpinnedSectionStart = 0

    fun onToggled(key: Any, nowPinned: Boolean) {
        pendingKey = key
        pendingPinned = nowPinned
        armed = false
    }

    fun shouldFocus(key: Any): Boolean = armed && pendingKey == key

    fun consume() {
        pendingKey = null
        armed = false
    }

    /** Call in the list builder right before the pinned rows are added. */
    fun markPinnedSectionStart() {
        pinnedSectionStart = itemsSoFar
    }

    /** Call in the list builder right before the unpinned rows are added. */
    fun markUnpinnedSectionStart() {
        unpinnedSectionStart = itemsSoFar
    }

    /** Wraps a list builder so [markPinnedSectionStart] and [markUnpinnedSectionStart] know the item index. */
    fun counting(content: LazyListScope.() -> Unit): LazyListScope.() -> Unit = {
        itemsSoFar = 0
        content(CountingLazyListScope(this, this@PinnedRowFocusKeeper))
    }

    @Composable
    fun ScrollToToggledRow(listState: LazyListState, pinnedKeys: List<Any>, unpinnedKeys: List<Any>) {
        LaunchedEffect(pendingKey, pinnedKeys, unpinnedKeys) {
            val key = pendingKey ?: return@LaunchedEffect
            val position = (if (pendingPinned) pinnedKeys else unpinnedKeys).indexOf(key)
            // Not in the destination section yet: the toggle has not reached the data.
            if (position < 0) return@LaunchedEffect
            // The section starts are recomputed while the list lays out after the data moved.
            withFrameNanos { }
            listState.scrollToItem((if (pendingPinned) pinnedSectionStart else unpinnedSectionStart) + position)
            armed = true
        }
    }

    internal fun itemAdded(count: Int) {
        itemsSoFar += count
    }
}

private class CountingLazyListScope(
    private val delegate: LazyListScope,
    private val keeper: PinnedRowFocusKeeper
) : LazyListScope by delegate {
    override fun item(key: Any?, contentType: Any?, content: @Composable LazyItemScope.() -> Unit) {
        keeper.itemAdded(1)
        delegate.item(key, contentType, content)
    }

    override fun items(
        count: Int,
        key: ((index: Int) -> Any)?,
        contentType: (index: Int) -> Any?,
        itemContent: @Composable LazyItemScope.(index: Int) -> Unit
    ) {
        keeper.itemAdded(count)
        delegate.items(count, key, contentType, itemContent)
    }
}
