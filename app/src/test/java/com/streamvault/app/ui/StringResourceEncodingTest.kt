package com.streamvault.app.ui

import com.google.common.truth.Truth.assertThat
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import org.junit.Test

/**
 * A translation saved with the wrong encoding (UTF-8 read as Windows-1252) still builds and ships as unreadable
 * symbols. Such text turns back into valid UTF-8 when it is written as Windows-1252, which real text almost never does.
 */
class StringResourceEncodingTest {

    private val windows1252: Charset = Charset.forName("windows-1252")

    @Test
    fun noTranslationIsSavedWithTheWrongEncoding() {
        val sourceRoots = listOf("src", "../core", "../feature", "../player/src", "../data/src").map(::File)
        val files = sourceRoots
            .flatMap { root -> root.walkTopDown().onEnter { it.name != "build" }.toList() }
            .filter { it.extension == "xml" && it.parentFile.name.startsWith("values") }
            .filter { "/src/main/res/" in it.invariantSeparatorsPath }
        assertThat(files.size).isGreaterThan(100)

        val damaged = files.flatMap { file ->
            Regex("""<(?:string|item)\b[^>]*>(.*?)</(?:string|item)>""", RegexOption.DOT_MATCHES_ALL)
                .findAll(file.readText())
                .filter { isDamaged(it.groupValues[1]) }
                .map { "${file.invariantSeparatorsPath}: ${it.value}" }
        }

        assertThat(damaged).isEmpty()
    }

    @Test
    fun theCheckFindsDamagedTextAndAcceptsRealText() {
        val hebrew = "\u05EA\u05D6\u05DE\u05D5\u05DF"
        val damagedHebrew = buildString {
            hebrew.toByteArray().forEach { byte ->
                val text = String(byteArrayOf(byte), windows1252)
                append(if (text == "\uFFFD") (byte.toInt() and 0xFF).toChar() else text.single())
            }
        }

        assertThat(isDamaged(damagedHebrew)).isTrue()
        assertThat(isDamaged(hebrew)).isFalse()
        assertThat(isDamaged("Po\u010D\u00E1tek")).isFalse()
        assertThat(isDamaged("\u00C9n gang")).isFalse()
        assertThat(isDamaged("Plain text")).isFalse()
        assertThat(isDamaged("Sort \u00D6\u2013A")).isFalse()
    }

    private fun isDamaged(value: String): Boolean {
        // "Ö–A" (reverse alphabet in Finnish and Swedish) is real text that happens to pass as damaged.
        val text = value.replace("\u00D6\u2013A", "")
        if (text.all { it.code < 0x80 }) return false
        val bytes = ByteArrayOutputStream()
        val encoder = windows1252.newEncoder()
        text.forEach { char ->
            when {
                encoder.canEncode(char) -> bytes.write(char.toString().toByteArray(windows1252))
                // Five byte values have no character in Windows-1252 and are kept as they are.
                char.code < 0x100 -> bytes.write(char.code)
                else -> return false
            }
        }
        return try {
            Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes.toByteArray()))
            true
        } catch (_: CharacterCodingException) {
            false
        }
    }
}
