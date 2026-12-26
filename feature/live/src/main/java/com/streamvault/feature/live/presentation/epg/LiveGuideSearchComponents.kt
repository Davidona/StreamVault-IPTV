package com.streamvault.feature.live.presentation.epg

import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import com.streamvault.core.ui.design.requestFocusSafely
import com.streamvault.core.ui.design.selectableFocusBorder
import com.streamvault.core.ui.design.BrowseShapes
import com.streamvault.core.ui.design.BrowseColors
import android.view.inputmethod.InputMethodManager
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.streamvault.core.ui.device.rememberIsTelevisionDevice
import com.streamvault.core.ui.components.handleTvSearchKey
import com.streamvault.core.ui.interaction.TvClickableSurface
import com.streamvault.core.ui.design.browse.OnSurfaceDim
import com.streamvault.core.ui.design.browse.Primary
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private const val MAX_TRACKED_SENT_QUERIES = 8

/**
 * Decides whether a query arriving from the view model should replace the text in the field.
 * Echoes of values the field itself sent (possibly trimmed or delayed) are ignored; anything
 * else (external clear, reset, category change) is adopted.
 */
internal fun shouldAdoptExternalGuideSearchQuery(
    incoming: String,
    localQuery: String,
    sentQueries: Collection<String>
): Boolean = incoming != localQuery && incoming.trim() !in sentQueries

@Composable
fun LiveGuideProgramSearchRow(
    query: String,
    onQueryChange: (String) -> Unit,
    onClear: () -> Unit,
    searchLabel: String,
    searchPlaceholder: String,
    clearLabel: String,
    onSearch: ((String) -> Unit)? = null,
    focusRequester: FocusRequester? = null,
    autoRequestFocus: Boolean = false,
    contentPadding: PaddingValues = PaddingValues(horizontal = 24.dp, vertical = 12.dp),
    showLabel: Boolean = true,
    onSearchFieldActivated: (() -> Unit)? = null
) {
    val resolvedFocusRequester = focusRequester ?: remember { FocusRequester() }
    var localQuery by rememberSaveable { mutableStateOf(query) }
    var refocusToken by rememberSaveable { mutableStateOf(0) }

    // Values this field pushed to the view model. The view model echoes them back (trimmed, and
    // late), so an echo must never overwrite text typed in the meantime.
    val sentQueries = remember { ArrayDeque<String>() }

    fun recordSent(sent: String) {
        val key = sent.trim()
        if (key.isEmpty()) sentQueries.clear() else sentQueries.remove("")
        sentQueries.remove(key)
        sentQueries.addLast(key)
        while (sentQueries.size > MAX_TRACKED_SENT_QUERIES) sentQueries.removeFirst()
    }

    LaunchedEffect(query) {
        if (shouldAdoptExternalGuideSearchQuery(query, localQuery, sentQueries)) {
            sentQueries.clear()
            localQuery = query
        }
    }

    LaunchedEffect(localQuery) {
        if (localQuery == query) return@LaunchedEffect
        if (localQuery.isBlank()) {
            recordSent("")
            onQueryChange("")
            return@LaunchedEffect
        }
        delay(250)
        if (localQuery != query) {
            recordSent(localQuery)
            onQueryChange(localQuery)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(contentPadding)
    ) {
        if (showLabel) {
            Text(
                text = searchLabel,
                style = MaterialTheme.typography.labelMedium,
                color = BrowseColors.TextSecondary
            )
            Spacer(modifier = Modifier.height(8.dp))
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            LiveGuideSearchField(
                value = localQuery,
                onValueChange = { localQuery = it },
                placeholder = searchPlaceholder,
                modifier = Modifier.weight(1f),
                focusRequester = resolvedFocusRequester,
                autoRequestFocus = autoRequestFocus,
                refocusToken = refocusToken,
                onSearch = { onSearch?.invoke(localQuery.trim()) },
                onActivated = onSearchFieldActivated
            )
            Box(modifier = Modifier.widthIn(min = 104.dp), contentAlignment = Alignment.CenterEnd) {
                if (localQuery.isNotBlank()) {
                    LiveGuideShortcutChip(
                        label = clearLabel,
                        onClick = {
                            localQuery = ""
                            onClear()
                            refocusToken += 1
                        }
                    )
                }
            }
        }
    }
}

@Composable
fun LiveGuideSearchField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    focusRequester: FocusRequester = remember { FocusRequester() },
    autoRequestFocus: Boolean = false,
    refocusToken: Int = 0,
    onSearch: ((String) -> Unit)? = null,
    onActivated: (() -> Unit)? = null
) {
    val isTelevisionDevice = rememberIsTelevisionDevice()
    var hasContainerFocus by remember { mutableStateOf(false) }
    var hasInputFocus by remember { mutableStateOf(false) }
    var acceptsInput by remember(isTelevisionDevice) { mutableStateOf(!isTelevisionDevice) }
    var textFieldValue by remember {
        mutableStateOf(TextFieldValue(text = value, selection = TextRange(value.length)))
    }
    val focusManager = LocalFocusManager.current
    val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val keyboardController = LocalSoftwareKeyboardController.current
    val view = LocalView.current
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    val inputFocusRequester = remember { FocusRequester() }
    val bringIntoViewRequester = remember { BringIntoViewRequester() }
    var pendingKeyboardRequest by remember { mutableStateOf(0) }
    val inputMethodManager = remember(context) {
        context.getSystemService(InputMethodManager::class.java)
    }
    val isFocused = hasContainerFocus || hasInputFocus

    fun requestBringIntoView(delayMillis: Long = 0L) {
        coroutineScope.launch {
            if (delayMillis > 0) {
                delay(delayMillis)
            }
            runCatching { bringIntoViewRequester.bringIntoView() }
        }
    }

    fun requestKeyboard() {
        if (!isTelevisionDevice) {
            acceptsInput = true
            inputFocusRequester.requestFocus()
            view.post {
                val focusedView = view.findFocus() ?: view
                focusedView.requestFocus()
                keyboardController?.show()
                inputMethodManager?.showSoftInput(focusedView, InputMethodManager.SHOW_IMPLICIT)
            }
            onActivated?.invoke()
            requestBringIntoView()
            requestBringIntoView(180)
            return
        }
        acceptsInput = true
        pendingKeyboardRequest += 1
        onActivated?.invoke()
        requestBringIntoView()
    }

    LaunchedEffect(autoRequestFocus) {
        if (autoRequestFocus) {
            focusRequester.requestFocusSafely()
        }
    }

    LaunchedEffect(refocusToken) {
        if (refocusToken > 0) {
            focusRequester.requestFocus()
        }
    }

    LaunchedEffect(pendingKeyboardRequest) {
        if (!isTelevisionDevice || pendingKeyboardRequest <= 0) return@LaunchedEffect
        inputFocusRequester.requestFocusSafely()
        delay(80)
        view.post {
            val focusedView = view.findFocus() ?: view
            focusedView.requestFocus()
            keyboardController?.show()
            inputMethodManager?.showSoftInput(focusedView, InputMethodManager.SHOW_IMPLICIT)
        }
        requestBringIntoView(120)
    }

    LaunchedEffect(value) {
        if (value != textFieldValue.text) {
            val coercedSelectionStart = textFieldValue.selection.start.coerceIn(0, value.length)
            val coercedSelectionEnd = textFieldValue.selection.end.coerceIn(0, value.length)
            val coercedComposition = textFieldValue.composition?.let { composition ->
                val compositionStart = composition.start.coerceIn(0, value.length)
                val compositionEnd = composition.end.coerceIn(0, value.length)
                if (compositionStart <= compositionEnd) {
                    TextRange(compositionStart, compositionEnd)
                } else {
                    null
                }
            }
            textFieldValue = textFieldValue.copy(
                text = value,
                selection = TextRange(coercedSelectionStart, coercedSelectionEnd),
                composition = coercedComposition
            )
        }
    }

    TvClickableSurface(
        onClick = { requestKeyboard() },
        modifier = modifier
            .height(48.dp)
            .focusRequester(focusRequester)
            .bringIntoViewRequester(bringIntoViewRequester)
            .onFocusChanged { hasContainerFocus = it.isFocused },
        colors = ClickableSurfaceDefaults.colors(
            containerColor = BrowseColors.SurfaceElevated,
            focusedContainerColor = BrowseColors.SurfaceAccent,
            contentColor = BrowseColors.TextPrimary,
            focusedContentColor = BrowseColors.TextPrimary
        ),
        shape = ClickableSurfaceDefaults.shape(BrowseShapes.Control),
        border = selectableFocusBorder(BrowseShapes.Control)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            androidx.tv.material3.Icon(
                imageVector = Icons.Default.Search,
                contentDescription = null,
                tint = BrowseColors.TextSecondary
            )
            Box(
                modifier = Modifier.weight(1f),
                contentAlignment = Alignment.CenterStart
            ) {
                if (value.isBlank()) {
                    Text(
                        text = placeholder,
                        style = MaterialTheme.typography.bodySmall,
                        color = BrowseColors.TextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                BasicTextField(
                    value = textFieldValue,
                    onValueChange = { updatedValue ->
                        textFieldValue = updatedValue
                        if (updatedValue.text != value) {
                            onValueChange(updatedValue.text)
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .focusRequester(inputFocusRequester)
                        .focusProperties {
                            canFocus = !isTelevisionDevice || acceptsInput
                        }
                        .onPreviewKeyEvent { event ->
                            if (!isTelevisionDevice || !acceptsInput) {
                                return@onPreviewKeyEvent false
                            }
                            handleTvSearchKey(event, textFieldValue, isRtl, { textFieldValue = it },
                                focusManager::moveFocus) {
                                acceptsInput = false
                                keyboardController?.hide()
                            }
                        }
                        .onFocusChanged {
                            if (it.isFocused) {
                                hasInputFocus = true
                                requestBringIntoView(120)
                            } else {
                                hasInputFocus = false
                                if (isTelevisionDevice) {
                                    acceptsInput = false
                                }
                                keyboardController?.hide()
                            }
                        },
                    textStyle = MaterialTheme.typography.bodySmall.copy(color = BrowseColors.TextPrimary),
                    singleLine = true,
                    cursorBrush = SolidColor(BrowseColors.Focus),
                    readOnly = isTelevisionDevice && !acceptsInput,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = {
                        focusManager.clearFocus(force = true)
                        acceptsInput = false
                        keyboardController?.hide()
                        onSearch?.invoke(textFieldValue.text.trim())
                    })
                )
            }
        }
    }
}
