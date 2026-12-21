package com.streamvault.data.manager

import com.google.common.truth.Truth.assertThat
import com.google.gson.Gson
import com.google.gson.JsonParser
import org.junit.Test

class BackupUnknownEnumTest {
    private enum class Kind { A, B }

    private data class Dto(val name: String = "", val kind: Kind = Kind.A)

    private data class Inner(val kind: Kind = Kind.A)

    private data class Outer(
        val inner: Inner? = null,
        val items: List<Inner> = emptyList(),
        val byName: Map<String, Inner> = emptyMap(),
        val kinds: List<Kind> = emptyList()
    )

    private val gson = Gson()

    private fun parseOuter(json: String): Pair<Outer, com.google.gson.JsonElement> {
        val element = JsonParser.parseString(json)
        return gson.fromJson(element, Outer::class.java) to element
    }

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

    @Test
    fun unknownEnumInNestedObjectIsDetected() {
        val (outer, element) = parseOuter("""{"inner":{"kind":"GONE"}}""")
        assertThat(outer.inner?.kind).isNull()
        assertThat(hasUnknownEnumValue(outer, element)).isTrue()
    }

    @Test
    fun unknownEnumInsideCollectionsAndMapsIsDetected() {
        val (inList, listElement) = parseOuter("""{"items":[{"kind":"A"},{"kind":"GONE"}]}""")
        assertThat(hasUnknownEnumValue(inList, listElement)).isTrue()
        val (inMap, mapElement) = parseOuter("""{"byName":{"x":{"kind":"GONE"}}}""")
        assertThat(hasUnknownEnumValue(inMap, mapElement)).isTrue()
        val (plainEnums, enumElement) = parseOuter("""{"kinds":["A","GONE"]}""")
        assertThat(hasUnknownEnumValue(plainEnums, enumElement)).isTrue()
    }

    @Test
    fun knownNestedEnumsAreNotFlagged() {
        val (outer, element) = parseOuter(
            """{"inner":{"kind":"B"},"items":[{"kind":"A"}],"byName":{"x":{"kind":"B"}},"kinds":["A","B"]}"""
        )
        assertThat(hasUnknownEnumValue(outer, element)).isFalse()
    }
}
