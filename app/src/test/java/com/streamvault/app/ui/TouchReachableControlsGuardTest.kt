package com.streamvault.app.ui

import com.google.common.truth.Truth.assertThat
import java.io.File
import org.junit.Test

/**
 * A TV Material `Button`, `IconButton` or clickable `Surface` has no touch handling of its own: it reacts to the
 * D-pad and ignores a finger completely (measured on a phone: tap, double tap, long press and tap-while-focused all
 * did nothing). `Modifier.mouseClickable` is what makes one tappable, and the `Tv…` wrappers in
 * `core/ui/interaction/TvComponents.kt` add it. This test fails when a screen calls one of the raw components
 * without it, so a control that works on TV cannot ship dead on phones.
 *
 * A call passes when `mouseClickable` appears inside its argument list. A call that gets the modifier from a
 * variable is listed in [modifierBuiltElsewhere] with the exact count, so adding a new one still fails.
 */
class TouchReachableControlsGuardTest {

    // The wrappers themselves are the one place that calls the raw components.
    private val wrapperFiles = setOf("TvComponents.kt")

    private val rawComponents = listOf("Button", "IconButton", "OutlinedButton", "OutlinedIconButton", "WideButton", "Surface")

    @Test
    fun everyRawTvMaterialControlIsTouchReachable() {
        val sourceRoots = listOf("src", "../core/ui/src", "../feature").map(::File)
        val offenders = sourceRoots
            // Build output is not source, and walking it takes minutes.
            .flatMap { root -> root.walkTopDown().onEnter { it.name != "build" }.toList() }
            .filter { it.extension == "kt" && "/src/main/" in it.invariantSeparatorsPath }
            .filter { it.name !in wrapperFiles }
            .associate { it.name to untouchableCalls(it.readText()) }
            .filterValues { it.isNotEmpty() }
            .mapValues { (_, calls) -> calls.size }

        assertThat(offenders).isEqualTo(modifierBuiltElsewhere)
    }

    @Test
    fun theScannerFindsADeadButtonAndAcceptsAWiredOne() {
        val dead = """
            import androidx.tv.material3.Button
            fun a() { Button(onClick = { go() }, modifier = Modifier.fillMaxWidth()) { Text("x") } }
        """.trimIndent()
        val wired = """
            import androidx.tv.material3.Button
            fun a() { Button(onClick = go, modifier = Modifier.mouseClickable(onClick = go)) { Text("x") } }
        """.trimIndent()
        val plainContainer = """
            import androidx.tv.material3.Surface
            fun a() { Surface(shape = shape, colors = colors) { Text("x") } }
        """.trimIndent()
        val otherLibrary = """
            import androidx.compose.material3.Button
            fun a() { Button(onClick = go) { Text("x") } }
        """.trimIndent()
        val wildcard = """
            import androidx.tv.material3.*
            fun a() { Surface(onClick = go, modifier = Modifier) { Text("x") } }
        """.trimIndent()

        assertThat(untouchableCalls(dead)).hasSize(1)
        assertThat(untouchableCalls(wired)).isEmpty()
        assertThat(untouchableCalls(plainContainer)).isEmpty()
        assertThat(untouchableCalls(otherLibrary)).isEmpty()
        assertThat(untouchableCalls(wildcard)).hasSize(1)
    }

    /** Line numbers of raw TV Material controls in [source] that a finger cannot activate. */
    private fun untouchableCalls(source: String): List<Int> {
        val tvImports = Regex("""^import androidx\.tv\.material3\.(\w+)\s*$""", RegexOption.MULTILINE)
            .findAll(source).map { it.groupValues[1] }.toSet()
        val tvWildcard = Regex("""^import androidx\.tv\.material3\.\*\s*$""", RegexOption.MULTILINE)
            .containsMatchIn(source)
        val otherImports = Regex("""^import (?!androidx\.tv\.material3\.)[\w.]+\.(\w+)\s*$""", RegexOption.MULTILINE)
            .findAll(source).map { it.groupValues[1] }.toSet()

        return rawComponents
            .filter { name -> name in tvImports || (tvWildcard && name !in otherImports) }
            .flatMap { name ->
                Regex("""(?<![\w.])$name\s*\(""").findAll(source).mapNotNull { match ->
                    val declaration = source.substring(maxOf(0, match.range.first - 4), match.range.first) == "fun "
                    val arguments = argumentsAt(source, match.range.last + 1)
                    val interactive = name != "Surface" || Regex("""\bonClick\s*=""").containsMatchIn(arguments)
                    when {
                        declaration || !interactive -> null
                        "mouseClickable" in arguments -> null
                        else -> source.substring(0, match.range.first).count { it == '\n' } + 1
                    }
                }.toList()
            }
    }

    /** The text between the parenthesis opened just before [start] and its match. */
    private fun argumentsAt(source: String, start: Int): String {
        var depth = 1
        var index = start
        while (index < source.length && depth > 0) {
            when (source[index]) {
                '(' -> depth++
                ')' -> depth--
            }
            index++
        }
        return source.substring(start, maxOf(start, index - 1))
    }

    private companion object {
        // File name to the number of raw calls whose modifier is built in a variable above the call and already
        // contains mouseClickable.
        val modifierBuiltElsewhere = mapOf(
            "CenteredButton.kt" to 1, // The Tv… wrappers that call it pass a modifier with mouseClickable
            "SearchScreen.kt" to 1, // SearchActionButton: baseModifier ends in .mouseClickable(onClick = onClick)
        )
    }
}
