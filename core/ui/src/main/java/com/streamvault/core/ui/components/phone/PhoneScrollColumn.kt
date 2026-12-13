package com.streamvault.core.ui.components.phone

import com.streamvault.core.ui.design.MoreContentFadeHeight
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.streamvault.core.ui.design.FocusOverflowPadding
import com.streamvault.core.ui.design.FocusSafeLazyColumn

/**
 * A scrolling column for phone pages whose content is not a list: a form, a card, an empty state.
 *
 * It is the app's focus-safe list with the whole column as its one item, so these pages scroll, fade at an edge
 * with more content behind it and keep a focused field clear of that fade exactly like every other phone list
 * (and the scroller guard test has one kind of scroller to reason about). The list adds [FocusOverflowPadding]
 * above and below its content; that much is taken off [contentPadding] so the content stays where the padding
 * says, as far as the padding allows.
 *
 * With [centerWhenShort], content shorter than the viewport sits in its middle and scrolls once it is taller.
 * Pass a [fadeHeight] of 0 where the viewport can be only one field tall (a phone on its side with the keyboard
 * open): the fade zones would otherwise leave no room to bring the focused field fully into view.
 */
@Composable
fun PhoneScrollColumn(
    modifier: Modifier = Modifier,
    state: LazyListState = rememberLazyListState(),
    contentPadding: PaddingValues = PaddingValues(0.dp),
    verticalArrangement: Arrangement.Vertical = Arrangement.Top,
    horizontalAlignment: Alignment.Horizontal = Alignment.Start,
    centerWhenShort: Boolean = false,
    fadeHeight: Dp = MoreContentFadeHeight,
    content: @Composable ColumnScope.() -> Unit,
) {
    val direction = LocalLayoutDirection.current
    val top = (contentPadding.calculateTopPadding() - FocusOverflowPadding).coerceAtLeast(0.dp)
    val bottom = (contentPadding.calculateBottomPadding() - FocusOverflowPadding).coerceAtLeast(0.dp)
    val padding = PaddingValues(
        start = contentPadding.calculateStartPadding(direction),
        top = top,
        end = contentPadding.calculateEndPadding(direction),
        bottom = bottom,
    )
    if (!centerWhenShort) {
        FocusSafeLazyColumn(modifier = modifier, state = state, contentPadding = padding, fadeHeight = fadeHeight) {
            item {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = verticalArrangement,
                    horizontalAlignment = horizontalAlignment,
                    content = content,
                )
            }
        }
        return
    }
    BoxWithConstraints(modifier = modifier) {
        val viewport: Dp = if (constraints.hasBoundedHeight) {
            (maxHeight - top - bottom - FocusOverflowPadding * 2).coerceAtLeast(0.dp)
        } else {
            0.dp
        }
        FocusSafeLazyColumn(modifier = Modifier.fillMaxSize(), state = state, contentPadding = padding, fadeHeight = fadeHeight) {
            item {
                Box(
                    modifier = Modifier.fillMaxWidth().heightIn(min = viewport),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = verticalArrangement,
                        horizontalAlignment = horizontalAlignment,
                        content = content,
                    )
                }
            }
        }
    }
}
