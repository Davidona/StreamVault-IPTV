package com.streamvault.feature.playback.player

import android.content.Context
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever

class UiMessageEdgeCasesTest {
    private val context: Context = mock()

    @Test
    fun `equal messages share a hash code`() {
        assertThat(UiMessage.of(4, "a", 1).hashCode()).isEqualTo(UiMessage.of(4, "a", 1).hashCode())
        assertThat(UiMessage.raw("x").hashCode()).isEqualTo(UiMessage.raw("x").hashCode())
    }

    @Test
    fun `nested messages compare by value`() {
        assertThat(UiMessage.of(1, UiMessage.of(2))).isEqualTo(UiMessage.of(1, UiMessage.of(2)))
        assertThat(UiMessage.of(1, UiMessage.of(2))).isNotEqualTo(UiMessage.of(1, UiMessage.of(3)))
    }

    @Test
    fun `raw message is never equal to a resource message with the same text`() {
        assertThat(UiMessage.raw("")).isNotEqualTo(UiMessage.of(0))
    }

    @Test
    fun `an empty raw text is returned as is`() {
        assertThat(UiMessage.raw("").resolve(context)).isEmpty()
    }

    @Test
    fun `toString exposes raw text but not a resource lookup`() {
        assertThat(UiMessage.raw("boom").toString()).isEqualTo("boom")
        assertThat(UiMessage.of(5, "x").toString()).contains("res=5")
    }

    @Test
    fun `provider text embedded as a raw argument is passed through untouched`() {
        whenever(context.getString(eq(9), any<Any>())).thenAnswer { invocation ->
            "Failed: ${invocation.getArgument<Any>(1)}"
        }

        val text = UiMessage.of(9, UiMessage.raw("100% sure {not a format}")).resolve(context)

        assertThat(text).isEqualTo("Failed: 100% sure {not a format}")
    }

    @Test
    fun `non message arguments are forwarded by reference`() {
        whenever(context.getString(eq(3), any<Any>(), any<Any>())).thenAnswer { invocation ->
            "${invocation.getArgument<Any>(1)}|${invocation.getArgument<Any>(2)}"
        }

        assertThat(UiMessage.of(3, 2, "x").resolve(context)).isEqualTo("2|x")
    }
}
