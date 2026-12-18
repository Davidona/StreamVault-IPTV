package com.streamvault.domain.sync

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class SyncMessagesTest {
    @Test
    fun `encode keeps the English text and a decodable token`() {
        val raw = SyncMessages.encode(SyncMessageCode.WARN_M3U_EPG_URL_TOO_LONG)

        assertThat(SyncMessages.english(raw)).isEqualTo("Ignored over-long EPG URL from playlist header.")
        assertThat(SyncMessages.decode(raw)?.code).isEqualTo(SyncMessageCode.WARN_M3U_EPG_URL_TOO_LONG)
    }

    @Test
    fun `arguments round trip and section tokens render as English labels`() {
        val raw = SyncMessages.encode(
            SyncMessageCode.PROGRESS_DOWNLOADING_BY_CATEGORY_COUNT,
            SyncMessages.section("Live TV"), 3, 12,
        )

        val decoded = SyncMessages.decode(raw)!!
        assertThat(decoded.args).containsExactly(SyncMessages.SECTION_LIVE, "3", "12").inOrder()
        assertThat(decoded.english).isEqualTo("Downloading Live TV by category 3/12...")
        assertThat(SyncMessages.english(raw)).isEqualTo("Downloading Live TV by category 3/12...")
    }

    @Test
    fun `separators in arguments cannot break the token`() {
        val raw = SyncMessages.encode(SyncMessageCode.WARN_CATEGORY_FAILED, "Movies", "a|b]c", "boom")

        val decoded = SyncMessages.decode(raw)!!
        assertThat(decoded.args).hasSize(3)
        assertThat(decoded.args[2]).isEqualTo("boom")
    }

    @Test
    fun `untokenized or unknown text decodes to null and is returned unchanged`() {
        assertThat(SyncMessages.decode("Ignored unsupported EPG URL from playlist header.")).isNull()
        assertThat(SyncMessages.decode("[sm:NOT_A_CODE] text")).isNull()
        assertThat(SyncMessages.decode(null)).isNull()
        assertThat(SyncMessages.english("old row text")).isEqualTo("old row text")
    }

    @Test
    fun `every code renders without leftover placeholders when given enough arguments`() {
        SyncMessageCode.entries.forEach { code ->
            val raw = SyncMessages.encode(code, "Movies", "2", "3")
            val english = SyncMessages.english(raw)
            assertThat(english).doesNotContain("%")
            assertThat(SyncMessages.decode(raw)?.code).isEqualTo(code)
        }
    }

    @Test
    fun `section helper maps pipeline labels`() {
        assertThat(SyncMessages.section("Live TV")).isEqualTo(SyncMessages.SECTION_LIVE)
        assertThat(SyncMessages.section("Movies")).isEqualTo(SyncMessages.SECTION_MOVIES)
        assertThat(SyncMessages.section("Series")).isEqualTo(SyncMessages.SECTION_SERIES)
        assertThat(SyncMessages.section("EPG")).isEqualTo(SyncMessages.SECTION_EPG)
        assertThat(SyncMessages.section("Other")).isEqualTo("Other")
    }
}
