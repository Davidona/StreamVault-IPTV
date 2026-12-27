package com.streamvault.core.ui.components

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.TextFieldColors
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import com.streamvault.core.ui.design.requestFocusSafely
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.VisualTransformation
import com.streamvault.core.ui.design.AppPalette
import com.streamvault.core.ui.design.BrowseColors
import com.streamvault.core.ui.device.rememberIsTelevisionDevice
import com.streamvault.core.ui.interaction.mouseClickable

/**
 * An outlined field that stays in D-pad focus mode on TV until the user selects it.
 * This lets focus move through a form without opening the on-screen keyboard for
 * every text field it passes.
 */
@Composable
fun TvOutlinedTextField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    label: @Composable (() -> Unit)? = null,
    placeholder: @Composable (() -> Unit)? = null,
    enabled: Boolean = true,
    readOnly: Boolean = false,
    singleLine: Boolean = false,
    minLines: Int = 1,
    maxLines: Int = Int.MAX_VALUE,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
    supportingText: @Composable (() -> Unit)? = null,
    textStyle: TextStyle = LocalTextStyle.current,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    isError: Boolean = false,
    autoActivate: Boolean = false,
    colors: @Composable (containerFocused: Boolean) -> TextFieldColors,
) {
    val isTelevisionDevice = rememberIsTelevisionDevice()
    val keyboardController = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    val containerFocusRequester = remember { FocusRequester() }
    val inputFocusRequester = remember { FocusRequester() }
    var hasContainerFocus by remember { mutableStateOf(false) }
    var hasInputFocus by remember { mutableStateOf(false) }
    var acceptsInput by remember(isTelevisionDevice) { mutableStateOf(!isTelevisionDevice) }
    var pendingInputActivation by remember { mutableStateOf(false) }

    fun activateInput() {
        if (!enabled) return
        acceptsInput = true
        if (isTelevisionDevice) {
            pendingInputActivation = true
        } else {
            inputFocusRequester.requestFocus()
            keyboardController?.show()
        }
    }

    LaunchedEffect(enabled, pendingInputActivation) {
        if (!enabled || !pendingInputActivation) return@LaunchedEffect
        inputFocusRequester.requestFocusSafely()
        keyboardController?.show()
        pendingInputActivation = false
    }

    // Dialogs ask for the field to open ready to type: take input focus and show the keyboard once.
    LaunchedEffect(autoActivate) {
        if (autoActivate && enabled) {
            acceptsInput = true
            pendingInputActivation = true
        }
    }

    BackHandler(enabled = isTelevisionDevice && enabled && acceptsInput) {
        pendingInputActivation = false
        acceptsInput = false
        keyboardController?.hide()
        containerFocusRequester.requestFocus()
    }

    Box(
        modifier = modifier
            .focusRequester(containerFocusRequester)
            .onFocusChanged { hasContainerFocus = enabled && it.isFocused }
            .mouseClickable(enabled = enabled, focusRequester = containerFocusRequester) {
                activateInput()
            }
            .clickable(enabled = enabled, onClick = ::activateInput)
            .focusable(enabled = enabled),
    ) {
        OutlinedTextField(
            value = value,
            onValueChange = onValueChange,
            label = label,
            placeholder = placeholder,
            supportingText = supportingText,
            singleLine = singleLine,
            minLines = minLines,
            maxLines = maxLines,
            enabled = enabled,
            isError = isError,
            textStyle = textStyle,
            visualTransformation = visualTransformation,
            readOnly = readOnly || (isTelevisionDevice && !acceptsInput),
            keyboardOptions = keyboardOptions,
            keyboardActions = keyboardActions,
            modifier = Modifier
                .fillMaxWidth()
                .focusRequester(inputFocusRequester)
                // A single line has nowhere to move the caret with Up and Down, so they leave the field.
                .onPreviewKeyEvent { event ->
                    if (!isTelevisionDevice || !acceptsInput || !singleLine) return@onPreviewKeyEvent false
                    val direction = when (event.key) {
                        Key.DirectionUp -> FocusDirection.Up
                        Key.DirectionDown -> FocusDirection.Down
                        else -> return@onPreviewKeyEvent false
                    }
                    if (event.type == KeyEventType.KeyDown) focusManager.moveFocus(direction)
                    true
                }
                .focusProperties {
                    canFocus = enabled && (!isTelevisionDevice || acceptsInput)
                    if (isTelevisionDevice && acceptsInput) {
                        left = FocusRequester.Cancel
                        right = FocusRequester.Cancel
                    }
                }
                .onFocusChanged { focusState ->
                    val wasInputFocused = hasInputFocus
                    hasInputFocus = enabled && focusState.isFocused
                    if (!focusState.isFocused && wasInputFocused && isTelevisionDevice) {
                        acceptsInput = false
                        keyboardController?.hide()
                    }
                },
            colors = colors(hasContainerFocus || hasInputFocus),
        )
    }
}

/**
 * Colors for [TvOutlinedTextField] that follow the shared input rules: the fills are the ones the search inputs use
 * (rest fill holds 3:1 against the canvas and the dialog panels, raw controlContainer sits at 1.3 to 1.7:1 in every
 * theme; the focused fill is the tint-free selected container, used only while the user is typing); there is no
 * stroke at rest (rule 14); and the focus ring is drawn on the container too, because before Center opens the
 * keyboard the container is what holds D-pad focus and the field itself is not focused yet.
 */
@Composable
fun tvOutlinedFieldColors(containerFocused: Boolean, palette: AppPalette = BrowseColors.current): TextFieldColors {
    val rest = remember(palette) { inputFieldColors(palette, focused = false) }
    val focused = remember(palette) { inputFieldColors(palette, focused = true) }
    return OutlinedTextFieldDefaults.colors(
        focusedTextColor = focused.text,
        unfocusedTextColor = rest.text,
        disabledTextColor = rest.placeholder,
        focusedLabelColor = focused.placeholder,
        unfocusedLabelColor = rest.placeholder,
        focusedContainerColor = focused.container,
        unfocusedContainerColor = rest.container,
        disabledContainerColor = rest.container,
        errorContainerColor = rest.container,
        focusedBorderColor = palette.focus,
        unfocusedBorderColor = if (containerFocused) palette.focus else Color.Transparent,
        disabledBorderColor = Color.Transparent,
        errorBorderColor = palette.live,
        cursorColor = focused.cursor,
    )
}
