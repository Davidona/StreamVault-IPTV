package com.streamvault.feature.provider.setup

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.*
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.streamvault.core.ui.design.requestFocusSafely
import com.streamvault.core.ui.interaction.HorizontalKeySide
import com.streamvault.core.ui.interaction.horizontalKeySide
import com.streamvault.core.ui.interaction.textCursorStep
import com.streamvault.feature.provider.R
import com.streamvault.core.ui.components.inputFieldColors
import com.streamvault.core.ui.device.rememberIsTelevisionDevice
import com.streamvault.core.ui.interaction.mouseClickable
import com.streamvault.core.ui.layout.currentAppLayout
import com.streamvault.core.ui.design.BrowseColors
import com.streamvault.core.ui.design.FocusSpec
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import com.streamvault.core.ui.design.browse.*

@Composable
internal fun ProviderTextField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    isPassword: Boolean = false,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
    // Phone-only extras (ignored on TV and wide windows): a Paste button on URL fields, and the autofill kind of a
    // username or password field.
    isUrlField: Boolean = false,
    autofill: ProviderFieldAutofill? = null
) {
    val isPhoneLayout = currentAppLayout().isPhone
    val isTelevisionDevice = rememberIsTelevisionDevice()
    var hasContainerFocus by remember { mutableStateOf(false) }
    var hasInputFocus by remember { mutableStateOf(false) }
    var acceptsInput by remember(isTelevisionDevice) { mutableStateOf(!isTelevisionDevice) }
    var pendingInputActivation by remember { mutableStateOf(false) }
    var editBaselineValue by remember { mutableStateOf(value) }
    var fieldValue by remember {
        mutableStateOf(TextFieldValue(text = value, selection = TextRange(value.length)))
    }
    var isPasswordVisible by rememberSaveable(isPassword) { mutableStateOf(false) }
    var revealedPasswordIndex by remember { mutableStateOf<Int?>(null) }
    var previousValue by remember { mutableStateOf(value) }
    val containerFocusRequester = remember { FocusRequester() }
    val inputFocusRequester = remember { FocusRequester() }
    val visibilityToggleFocusRequester = remember { FocusRequester() }
    val keyboardController = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val bringIntoViewRequester = remember { BringIntoViewRequester() }
    val coroutineScope = rememberCoroutineScope()
    val isFocused = hasContainerFocus || hasInputFocus
    val browsePalette = com.streamvault.core.ui.design.BrowseColors.current
    val colors = remember(browsePalette, isFocused) { inputFieldColors(browsePalette, isFocused) }
    val passwordVisibilityDescription = if (isPassword) {
        androidx.compose.ui.res.stringResource(
            if (isPasswordVisible) R.string.setup_hide_password else R.string.setup_show_password
        )
    } else {
        null
    }

    fun activateInput() {
        if (!acceptsInput) {
            editBaselineValue = value
        }
        if (!isTelevisionDevice) {
            acceptsInput = true
            inputFocusRequester.requestFocus()
            keyboardController?.show()
            coroutineScope.launch {
                runCatching { bringIntoViewRequester.bringIntoView() }
                delay(180)
                runCatching { bringIntoViewRequester.bringIntoView() }
            }
            return
        }
        acceptsInput = true
        pendingInputActivation = true
        coroutineScope.launch {
            runCatching { bringIntoViewRequester.bringIntoView() }
        }
    }

    // Keep the editor state in step with the owner's value in the same frame. This used to be a
    // LaunchedEffect(value): the effect body ran later, captured a stale `value`, and reset the field
    // to it, which dropped characters when the IME committed text quickly (e.g. `adb input text`).
    SideEffect {
        if (value != fieldValue.text) {
            val coercedSelectionStart = fieldValue.selection.start.coerceIn(0, value.length)
            val coercedSelectionEnd = fieldValue.selection.end.coerceIn(0, value.length)
            val coercedComposition = fieldValue.composition?.let { composition ->
                val compositionStart = composition.start.coerceIn(0, value.length)
                val compositionEnd = composition.end.coerceIn(0, value.length)
                if (compositionStart <= compositionEnd) {
                    TextRange(compositionStart, compositionEnd)
                } else {
                    null
                }
            }
            fieldValue = fieldValue.copy(
                text = value,
                selection = TextRange(coercedSelectionStart, coercedSelectionEnd),
                composition = coercedComposition
            )
        }
    }

    LaunchedEffect(acceptsInput, pendingInputActivation) {
        if (!isTelevisionDevice || !acceptsInput || !pendingInputActivation) {
            return@LaunchedEffect
        }
        inputFocusRequester.requestFocusSafely()
        keyboardController?.show()
        coroutineScope.launch {
            delay(120)
            runCatching { bringIntoViewRequester.bringIntoView() }
        }
        pendingInputActivation = false
    }

    LaunchedEffect(isPassword) {
        if (!isPassword) {
            isPasswordVisible = false
        }
    }

    // Show most-recently typed character briefly before masking
    LaunchedEffect(value, isPassword) {
        if (!isPassword) { previousValue = value; revealedPasswordIndex = null; return@LaunchedEffect }
        revealedPasswordIndex = when {
            value.length > previousValue.length && value.isNotEmpty() -> value.lastIndex
            value.isEmpty() -> null
            else -> revealedPasswordIndex?.takeIf { it < value.length }
        }
        previousValue = value
    }
    LaunchedEffect(revealedPasswordIndex, value, isPassword) {
        val idx = revealedPasswordIndex ?: return@LaunchedEffect
        if (!isPassword || idx >= value.length) return@LaunchedEffect
        delay(1500)
        if (revealedPasswordIndex == idx) revealedPasswordIndex = null
    }

    // Back leaves edit mode on a TV and restores the value from before the edit.
    BackHandler(enabled = isTelevisionDevice && acceptsInput && hasInputFocus) {
        fieldValue = TextFieldValue(
            text = editBaselineValue,
            selection = TextRange(editBaselineValue.length)
        )
        if (editBaselineValue != value) {
            onValueChange(editBaselineValue)
        }
        acceptsInput = false
        pendingInputActivation = false
        keyboardController?.hide()
        containerFocusRequester.requestFocus()
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .focusRequester(containerFocusRequester)
            .bringIntoViewRequester(bringIntoViewRequester)
            .onFocusEvent {
                hasContainerFocus = it.hasFocus
                if (!it.hasFocus && isTelevisionDevice) {
                    acceptsInput = false
                    keyboardController?.hide()
                }
            }
            // On phones/tablets mouseClickable's pointerInteropFilter consumes the whole touch
            // stream (returns true on ACTION_DOWN), which blocks the inner BasicTextField's
            // long-press selection / paste toolbar. Touch devices rely on clickable + the field's
            // own gestures; mouse-pointer handling is only needed on TV.
            .then(
                if (isTelevisionDevice) {
                    Modifier.mouseClickable(focusRequester = containerFocusRequester, onClick = ::activateInput)
                } else {
                    Modifier
                }
            )
            // No indication: its focus overlay lightens the fill, and the focus ring already marks focus.
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = ::activateInput
            )
            .focusable()
            .padding(0.dp)
    ) {
        androidx.compose.foundation.text.BasicTextField(
            value = fieldValue,
            onValueChange = { updatedValue ->
                fieldValue = updatedValue
                if (updatedValue.text != value) {
                    onValueChange(updatedValue.text)
                }
            },
            modifier = Modifier
                .fillMaxWidth()
                .focusRequester(inputFocusRequester)
                .focusProperties {
                    canFocus = !isTelevisionDevice || acceptsInput
                    if (isTelevisionDevice && acceptsInput) {
                        start = FocusRequester.Cancel
                        end = if (isPassword) visibilityToggleFocusRequester else FocusRequester.Cancel
                    }
                }
                .onPreviewKeyEvent { event ->
                    if (event.nativeKeyEvent.action == android.view.KeyEvent.ACTION_DOWN) {
                        // A single-line field has nowhere to go with UP/DOWN, and a remote has no TAB:
                        // move focus out of the field instead of swallowing the key.
                        val direction = when (event.nativeKeyEvent.keyCode) {
                            android.view.KeyEvent.KEYCODE_DPAD_DOWN -> FocusDirection.Down
                            android.view.KeyEvent.KEYCODE_DPAD_UP -> FocusDirection.Up
                            else -> null
                        }
                        if (direction != null) {
                            return@onPreviewKeyEvent focusManager.moveFocus(direction)
                        }
                    }
                    if (!isTelevisionDevice || !acceptsInput || event.nativeKeyEvent.action != android.view.KeyEvent.ACTION_DOWN) {
                        return@onPreviewKeyEvent false
                    }
                    val cursor = fieldValue.selection.end
                    when (event.nativeKeyEvent.keyCode) {
                        // Back only hides the keyboard on a TV, which leaves the field in edit mode with no way out
                        // for Up and Down. Leaving by direction keeps the typed text (it is already committed).
                        android.view.KeyEvent.KEYCODE_DPAD_UP -> focusManager.moveFocus(FocusDirection.Up)
                        android.view.KeyEvent.KEYCODE_DPAD_DOWN -> focusManager.moveFocus(FocusDirection.Down)
                        else -> {
                            val keyCode = event.nativeKeyEvent.keyCode
                            val shownText = if (isPassword && !isPasswordVisible) "" else fieldValue.text
                            val step = textCursorStep(keyCode, shownText, isRtl)
                                ?: return@onPreviewKeyEvent false
                            val nextCursor = cursor + step
                            if (nextCursor in 0..fieldValue.text.length) {
                                fieldValue = fieldValue.copy(selection = TextRange(nextCursor))
                            } else if (isPassword && horizontalKeySide(keyCode, isRtl) == HorizontalKeySide.END) {
                                // The show-password button sits at the end side of the field.
                                visibilityToggleFocusRequester.requestFocus()
                            }
                            true
                        }
                    }
                }
                .onFocusEvent {
                    hasInputFocus = it.hasFocus
                    if (it.hasFocus) {
                        coroutineScope.launch {
                            delay(120)
                            runCatching { bringIntoViewRequester.bringIntoView() }
                        }
                    } else if (isTelevisionDevice) {
                        keyboardController?.hide()
                    }
                }
                .providerAutofill(if (isPhoneLayout) autofill else null),
            singleLine = true,
            readOnly = isTelevisionDevice && !acceptsInput,
            keyboardOptions = keyboardOptions,
            keyboardActions = keyboardActions,
            textStyle = MaterialTheme.typography.bodyMedium.copy(color = colors.text),
            visualTransformation = when {
                !isPassword || isPasswordVisible -> VisualTransformation.None
                else -> RevealingPasswordVisualTransformation(revealedPasswordIndex)
            },
            cursorBrush = SolidColor(colors.cursor),
            decorationBox = { innerTextField ->
                Row(
                    modifier = Modifier
                        // Phone: a field is at least a 48dp touch target.
                        .then(if (isPhoneLayout) Modifier.heightIn(min = 48.dp) else Modifier)
                        .background(colors.container, RoundedCornerShape(10.dp))
                        .then(if (isFocused) Modifier.border(2.dp, FocusBorder, RoundedCornerShape(10.dp)) else Modifier)
                        // Phone: a trailing 48dp button (password toggle, Paste) brings its own height.
                        .then(
                            if (isPhoneLayout && (isPassword || isUrlField)) {
                                Modifier.padding(start = 16.dp, end = 4.dp)
                            } else {
                                Modifier.padding(horizontal = 16.dp, vertical = 14.dp)
                            }
                        ),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier.weight(1f),
                        contentAlignment = Alignment.CenterStart
                    ) {
                        if (fieldValue.text.isEmpty()) {
                            Text(text = placeholder, style = MaterialTheme.typography.bodyMedium, color = colors.placeholder)
                        }
                        innerTextField()
                    }

                    if (isPassword) {
                        Box(
                            modifier = Modifier
                                .padding(start = 12.dp)
                                .size(if (isPhoneLayout) 48.dp else 24.dp)
                                .focusRequester(visibilityToggleFocusRequester)
                                .focusProperties {
                                    canFocus = !isTelevisionDevice || acceptsInput
                                    start = inputFocusRequester
                                }
                                .onFocusEvent {
                                    if (it.hasFocus) {
                                        coroutineScope.launch {
                                            delay(120)
                                            runCatching { bringIntoViewRequester.bringIntoView() }
                                        }
                                    }
                                }
                                .semantics {
                                    contentDescription = passwordVisibilityDescription.orEmpty()
                                }
                                .clickable {
                                    isPasswordVisible = !isPasswordVisible
                                }
                                .mouseClickable(focusRequester = visibilityToggleFocusRequester) {
                                    isPasswordVisible = !isPasswordVisible
                                }
                                .focusable(enabled = !isTelevisionDevice || acceptsInput)
                        ) {
                            PasswordVisibilityGlyph(
                                isVisible = isPasswordVisible,
                                tint = colors.icon,
                                modifier = Modifier.align(Alignment.Center)
                            )
                        }
                    }

                    if (isPhoneLayout && isUrlField) {
                        ProviderPasteButton(onPaste = onValueChange)
                    }
                }
            }
        )
    }
}

// ??? Sync progress dialog ?????????????????????????????????????????????????????
