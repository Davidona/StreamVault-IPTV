package com.streamvault.feature.live.presentation.epg

import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.Channel
import com.streamvault.domain.model.Program
import org.junit.Test

class LiveGuideFocusTest {
    @Test
    fun `focus resolution preserves the selected channel and matching program`() {
        val channel = Channel(id = 10L, name = "News", streamId = 10L)
        val program = Program(
            channelId = "10",
            title = "Headlines",
            startTime = 1_000L,
            endTime = 2_000L
        )

        val result = resolveLiveGuideFocus(
            channels = listOf(channel),
            programsByChannel = mapOf("0:10" to listOf(program)),
            focusedChannel = channel,
            focusedProgram = program,
            now = 1_500L
        )

        assertThat(result.channel).isEqualTo(channel)
        assertThat(result.program).isEqualTo(program)
    }

    @Test
    fun `focus resolution falls back to the first channel and current program`() {
        val channel = Channel(id = 10L, name = "News", streamId = 10L)
        val program = Program(
            channelId = "10",
            title = "Headlines",
            startTime = 1_000L,
            endTime = 2_000L
        )

        val result = resolveLiveGuideFocus(
            channels = listOf(channel),
            programsByChannel = mapOf("0:10" to listOf(program)),
            focusedChannel = null,
            focusedProgram = null,
            now = 1_500L
        )

        assertThat(result.channel).isEqualTo(channel)
        assertThat(result.program).isEqualTo(program)
    }

    @Test
    fun `focus resolution clears both values when channels are empty`() {
        val result = resolveLiveGuideFocus(
            channels = emptyList(),
            programsByChannel = emptyMap(),
            focusedChannel = Channel(id = 10L, name = "News"),
            focusedProgram = Program(
                channelId = "10",
                title = "Headlines",
                startTime = 1_000L,
                endTime = 2_000L
            ),
            now = 1_500L
        )

        assertThat(result.channel).isNull()
        assertThat(result.program).isNull()
    }

    @Test
    fun `overlay header keeps focused channel and program across list refresh`() {
        val a = Channel(id = 1L, name = "A")
        val b = Channel(id = 2L, name = "B")
        val program = Program(channelId = "2", title = "P", startTime = 1L, endTime = 2L)
        val result = resolveOverlayHeaderFocus(listOf(a, b.copy(name = "B2")), b, program, 1L)
        assertThat(result.channel?.id).isEqualTo(2L)
        assertThat(result.program).isEqualTo(program)
    }

    @Test
    fun `overlay header defaults to the playing channel with no program`() {
        val a = Channel(id = 1L, name = "A")
        val b = Channel(id = 2L, name = "B")
        val result = resolveOverlayHeaderFocus(listOf(a, b), null, null, 2L)
        assertThat(result.channel).isEqualTo(b)
        assertThat(result.program).isNull()
    }

    @Test
    fun `overlay header re-resolves and drops the program when the focused channel disappears`() {
        val a = Channel(id = 1L, name = "A")
        val gone = Channel(id = 9L, name = "Gone")
        val program = Program(channelId = "9", title = "P", startTime = 1L, endTime = 2L)
        val playing = resolveOverlayHeaderFocus(listOf(a), gone, program, 1L)
        assertThat(playing.channel).isEqualTo(a)
        assertThat(playing.program).isNull()
        val first = resolveOverlayHeaderFocus(listOf(a), gone, program, 77L)
        assertThat(first.channel).isEqualTo(a)
        assertThat(first.program).isNull()
    }

    @Test
    fun `overlay header is empty for no channels`() {
        val result = resolveOverlayHeaderFocus(emptyList(), Channel(id = 1L, name = "A"), null, 1L)
        assertThat(result.channel).isNull()
        assertThat(result.program).isNull()
    }
}
