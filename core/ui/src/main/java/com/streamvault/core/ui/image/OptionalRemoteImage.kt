package com.streamvault.core.ui.image

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import coil3.compose.AsyncImage

/**
 * Remote artwork that occupies space only while it can be shown. A blank [url] renders nothing, and a
 * failed load collapses the slot again so callers never display a broken placeholder. Give [modifier] a
 * fixed size or aspect ratio so the layout does not jump while the image loads.
 *
 * [contentDescription] should be null when the artwork is decorative.
 */
@Composable
fun OptionalRemoteImage(
    url: String?,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    contentScale: ContentScale = ContentScale.Crop
) {
    val cleanUrl = url?.trim()?.takeIf { it.isNotEmpty() }
    var failed by remember(cleanUrl) { mutableStateOf(false) }
    if (cleanUrl == null || failed) return
    val model = rememberCrossfadeImageModel(cleanUrl)
    Box(modifier = modifier) {
        AsyncImage(
            model = model,
            contentDescription = contentDescription,
            contentScale = contentScale,
            onError = { failed = true },
            modifier = Modifier.matchParentSize()
        )
    }
}
