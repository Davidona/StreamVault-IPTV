package com.streamvault.data.manager

import com.google.common.truth.Truth.assertThat
import com.google.gson.Gson
import com.google.gson.JsonParser
import org.junit.Test

class BackupUnknownEnumTest {
    private enum class Kind { A, B }

    private data class Dto(val name: String = "", val kind: Kind = Kind.A)

    private val gson = Gson()

    private fun parse(json: String): Pair<Dto, com.google.gson.JsonElement> {
        val element = JsonParser.parseString(json)
        return gson.fromJson(element, Dto::class.java) to element
    }

    @Test
    fun removedEnumConstantIsDetected() {
        val (dto, element) = parse("""{"name":"x","kind":"GONE"}""")
        assertThat(hasUnknownEnumValue(dto, element)).isTrue()
    }

    @Test
    fun knownOrAbsentEnumIsNotFlagged() {
        val (known, knownElement) = parse("""{"name":"x","kind":"B"}""")
        assertThat(hasUnknownEnumValue(known, knownElement)).isFalse()
        val (absent, absentElement) = parse("""{"name":"x"}""")
        assertThat(hasUnknownEnumValue(absent, absentElement)).isFalse()
    }
}
