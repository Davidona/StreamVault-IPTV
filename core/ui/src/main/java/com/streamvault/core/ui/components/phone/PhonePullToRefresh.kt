package com.streamvault.core.ui.components.phone

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import com.streamvault.core.ui.design.AppPalette
import com.streamvault.core.ui.design.BrowseColors

/** Fill of the pull-to-refresh indicator disc. */
internal fun phoneRefreshIndicatorContainer(palette: AppPalette): Color = palette.surfaceElevated

/** Colour of the spinner and arrow, drawn on [phoneRefreshIndicatorContainer]. */
internal fun phoneRefreshIndicatorInk(palette: AppPalette): Color = palette.brand

/**
 * Pull-down-to-refresh around scrolling [content], themed with the palette (`surfaceElevated` disc, `brand` spinner).
 * [isRefreshing] is owned by the caller; [onRefresh] is called once the pull passes the threshold. When [enabled] is
 * false the content is placed in a plain box and no pull gesture is installed.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PhonePullToRefresh(
    isRefreshing: Boolean,
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    content: @Composable BoxScope.() -> Unit,
) {
    if (!enabled) {
        Box(modifier = modifier, content = content)
        return
    }
    val state = rememberPullToRefreshState()
    val palette = BrowseColors.current
    PullToRefreshBox(
        isRefreshing = isRefreshing,
        onRefresh = onRefresh,
        modifier = modifier,
        state = state,
        indicator = {
            PullToRefreshDefaults.Indicator(
                state = state,
                isRefreshing = isRefreshing,
                modifier = Modifier.align(Alignment.TopCenter),
                containerColor = phoneRefreshIndicatorContainer(palette),
                color = phoneRefreshIndicatorInk(palette),
            )
        },
        content = content,
    )
}
