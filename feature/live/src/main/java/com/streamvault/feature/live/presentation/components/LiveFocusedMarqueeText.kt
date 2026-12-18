package com.streamvault.feature.live.presentation.components

import androidx.compose.foundation.basicMarquee
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Text

@Composable
fun LiveFocusedMarqueeText(
    text: String,
    isFocused: Boolean,
    modifier: Modifier = Modifier,
    style: TextStyle = TextStyle.Default,
    color: Color = Color.Unspecified,
    fontWeight: FontWeight? = null,
    maxLines: Int = 1,
) {
    val ambientLayoutDirection = LocalLayoutDirection.current
    val marqueeLayoutDirection = remember(text, ambientLayoutDirection) {
        marqueeDirectionFor(text, ambientLayoutDirection)
    }

    // Latin text in an RTL screen scrolls left to right but still sits on the row's start edge,
    // so it lines up with the Arabic sub-line, number and logo beside it.
    val alignToRtlStart = ambientLayoutDirection == LayoutDirection.Rtl && marqueeLayoutDirection == LayoutDirection.Ltr

    CompositionLocalProvider(LocalLayoutDirection provides marqueeLayoutDirection) {
        Text(
            text = text,
            style = style,
            color = color,
            fontWeight = fontWeight,
            maxLines = maxLines,
            textAlign = if (alignToRtlStart) TextAlign.Right else TextAlign.Unspecified,
            overflow = if (isFocused) TextOverflow.Clip else TextOverflow.Ellipsis,
            modifier = modifier.then(
                if (isFocused) {
                    Modifier.basicMarquee(
                        iterations = Int.MAX_VALUE,
                        initialDelayMillis = 1000,
                        repeatDelayMillis = 2000,
                        velocity = 24.dp,
                    )
                } else {
                    Modifier
                }
            ),
        )
    }
}

// Any Latin letter makes the string read left to right, so the marquee must scroll that way even
// inside an RTL screen, otherwise the reader sees the end of the name first.
private fun marqueeDirectionFor(text: String, ambient: LayoutDirection): LayoutDirection {
    var hasStrongRtl = false
    text.forEach { char ->
        when (Character.getDirectionality(char)) {
            Character.DIRECTIONALITY_LEFT_TO_RIGHT -> return LayoutDirection.Ltr
            Character.DIRECTIONALITY_RIGHT_TO_LEFT,
            Character.DIRECTIONALITY_RIGHT_TO_LEFT_ARABIC -> hasStrongRtl = true
        }
    }
    return if (hasStrongRtl) LayoutDirection.Rtl else ambient
}
