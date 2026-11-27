package com.streamvault.data.manager.recording

import com.google.common.truth.Truth.assertThat
import java.io.File
import java.util.UUID
import org.junit.Test

class RecordingFileNameTest {

    private val pattern = "ChannelName_yyyy-MM-dd_HH-mm_ProgramTitle.ts"

    @Test
    fun `keeps non-Latin channel and programme names readable`() {
        val name = sanitizeRecordingFileName("قناة الجزيرة", "Новости дня", 0L, pattern)

        assertThat(name).startsWith("قناة الجزيرة_")
        assertThat(name).endsWith("_Новости дня.ts")
    }

    @Test
    fun `different non-Latin names of equal length do not collide`() {
        val first = sanitizeRecordingFileName("ערוץ 11", "חדשות", 0L, pattern)
        val second = sanitizeRecordingFileName("ערוץ 12", "חדשות", 0L, pattern)

        assertThat(first).isNotEqualTo(second)
    }

    @Test
    fun `replaces only characters that file systems reject`() {
        val part = sanitizeRecordingNamePart("  ..News: A/B * \"Live\" <1>|?\u0007.  ")

        assertThat(part).isEqualTo("News_ A_B _ _Live_ _1____")
    }

    @Test
    fun `caps a name part by UTF-8 bytes on a code point boundary`() {
        val part = sanitizeRecordingNamePart("长".repeat(200))

        assertThat(part.toByteArray(Charsets.UTF_8).size).isAtMost(MAX_RECORDING_NAME_PART_BYTES)
        assertThat(part).isEqualTo("长".repeat(MAX_RECORDING_NAME_PART_BYTES / 3))
    }

    @Test
    fun `local recordings with the same name get separate files`() {
        val directory = File("build/tmp/recording-file-name-tests/${UUID.randomUUID()}").apply { mkdirs() }

        val first = createUniqueRecordingFile(directory, "Channel_2026-01-01_20-00_Show.ts")
        val second = createUniqueRecordingFile(directory, "Channel_2026-01-01_20-00_Show.ts")

        assertThat(first.exists()).isTrue()
        assertThat(second.exists()).isTrue()
        assertThat(second.name).isEqualTo("Channel_2026-01-01_20-00_Show_1.ts")
    }
}
