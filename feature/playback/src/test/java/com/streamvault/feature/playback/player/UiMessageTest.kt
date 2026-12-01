package com.streamvault.feature.playback.player

import android.content.Context
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.anyVararg
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.verifyNoInteractions
import org.mockito.kotlin.whenever

class UiMessageTest {
    private val context: Context = mock()

    @Test
    fun rawMessageResolvesWithoutTouchingResources() {
        assertThat(UiMessage.raw("Provider text").resolve(context)).isEqualTo("Provider text")
        verifyNoInteractions(context)
    }

    @Test
    fun messageWithoutArgumentsUsesThePlainResourceLookup() {
        whenever(context.getString(eq(7))).thenReturn("Plain")

        assertThat(UiMessage.of(7).resolve(context)).isEqualTo("Plain")
    }

    @Test
    fun nestedMessagesAreResolvedBeforeFormatting() {
        whenever(context.getString(eq(2))).thenReturn("stream")
        whenever(context.getString(eq(1), any<Any>(), any<Any>(), any<Any>())).thenAnswer { invocation ->
            "Retrying ${invocation.getArgument<Any>(1)} ${invocation.getArgument<Any>(2)}/${invocation.getArgument<Any>(3)}"
        }

        val text = UiMessage.of(1, UiMessage.of(2), 3, 10).resolve(context)

        assertThat(text).isEqualTo("Retrying stream 3/10")
    }

    @Test
    fun messagesWithTheSameResourceAndArgumentsAreEqual() {
        assertThat(UiMessage.of(4, "a", 1)).isEqualTo(UiMessage.of(4, "a", 1))
        assertThat(UiMessage.of(4, "a", 1)).isNotEqualTo(UiMessage.of(4, "b", 1))
        assertThat(UiMessage.raw("x")).isNotEqualTo(UiMessage.of(4))
    }
}
