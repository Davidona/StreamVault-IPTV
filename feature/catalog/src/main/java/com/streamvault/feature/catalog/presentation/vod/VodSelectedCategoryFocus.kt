package com.streamvault.feature.catalog.presentation.vod

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.focus.FocusRequester
import com.streamvault.core.ui.design.requestFocusSafely
import kotlinx.coroutines.delay

/** Restore focus once after entering a category, without interrupting later search or paging. */
@Composable
internal fun VodSelectedCategoryFocus(
    category: VodCategoryKey?,
    contentReady: Boolean,
    focusRequester: FocusRequester
) {
    // Saved, so coming back from a detail page leaves the focus on the title that was opened.
    var focusApplied by rememberSaveable(category) { mutableStateOf(false) }
    LaunchedEffect(category, contentReady) {
        if (category == null || !contentReady || focusApplied) return@LaunchedEffect
        delay(100)
        focusRequester.requestFocusSafely(
            tag = "VodSelectedCategoryFocus",
            target = "Selected category content"
        )
        // Also when it did not land: a card refuses focus after a touch, and trying again on return would take it
        // from the title that was opened.
        focusApplied = true
    }
}
