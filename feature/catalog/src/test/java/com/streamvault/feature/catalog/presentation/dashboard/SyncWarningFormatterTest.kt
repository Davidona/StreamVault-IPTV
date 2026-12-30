package com.streamvault.feature.catalog.presentation.dashboard

import android.content.Context
import android.content.res.Resources
import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.SyncState
import com.streamvault.domain.sync.SyncMessageCode
import com.streamvault.domain.sync.SyncMessages
import com.streamvault.feature.catalog.R
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.anyVararg
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever
import org.w3c.dom.Element

class SyncWarningFormatterTest {

    private val resources: Resources = mock()
    private val context: Context = mock<Context>().also { ctx ->
        whenever(ctx.resources).thenReturn(resources)
        whenever(ctx.getString(any())).thenAnswer { "str${it.arguments[0]}" }
        whenever(ctx.getString(any(), anyVararg<Any>())).thenAnswer { inv ->
            "str${inv.arguments[0]}:" + inv.arguments.drop(1).flatMap { a ->
                if (a is Array<*>) a.toList() else listOf(a)
            }.joinToString(",")
        }
        whenever(resources.getQuantityString(any(), any(), anyVararg<Any>())).thenAnswer { inv ->
            "plural${inv.arguments[0]}:" + inv.arguments.drop(2).flatMap { a ->
                if (a is Array<*>) a.toList() else listOf(a)
            }.joinToString(",")
        }
    }

    private val warnCodes = SyncMessageCode.entries.filter { it.name.startsWith("WARN_") }

    private fun encoded(code: SyncMessageCode): String {
        val placeholders = Regex("%([0-9]+)[$]s").findAll(code.english).map { it.groupValues[1].toInt() }.maxOrNull() ?: 0
        val args = (1..placeholders).map { "5" }.toTypedArray()
        return SyncMessages.encode(code, *args)
    }

    @Test
    fun `success notices are formatted and other idle states show nothing`() {
        val skipped = SyncMessages.encode(SyncMessageCode.WARN_M3U_SKIPPED_SERIES_EPISODES, 2)
        val lines = SyncWarningFormatter.formatState(context, SyncState.Success(notices = listOf(skipped)))
        assertThat(lines).hasSize(1)
        assertThat(lines.single()).startsWith("plural")
        assertThat(lines.single()).doesNotContain("[sm:")
        assertThat(SyncWarningFormatter.formatState(context, SyncState.Success())).isEmpty()
        assertThat(SyncWarningFormatter.formatState(context, SyncState.Idle)).isEmpty()
        assertThat(SyncWarningFormatter.formatState(context, null)).isEmpty()
        assertThat(SyncWarningFormatter.formatState(context, SyncState.Partial("p", listOf(skipped)))).hasSize(1)
    }

    @Test
    fun `every warning code is mapped to a resource`() {
        assertThat(SyncWarningFormatter.mappedCodes).containsAtLeastElementsIn(warnCodes)
        warnCodes.forEach { code ->
            val text = SyncWarningFormatter.format(context, encoded(code))
            assertThat(text).startsWith("str".takeIf { !code.name.contains("INSECURE") && !code.name.contains("SKIPPED_SERIES") && !code.name.contains("WINDOWED") } ?: "plural")
            assertThat(text).doesNotContain("[sm:")
        }
    }

    @Test
    fun `unknown codes and untranslated text become a general message`() {
        val warning = context.getString(R.string.sync_msg_sync_warning)
        val failed = context.getString(R.string.sync_msg_sync_failed)
        assertThat(SyncWarningFormatter.format(context, "[sm:NO_SUCH_CODE|a] Something odd")).isEqualTo(warning)
        assertThat(SyncWarningFormatter.format(context, "Legacy plain warning")).isEqualTo(warning)
        // A progress code has no dashboard string.
        val progress = SyncMessages.encode(SyncMessageCode.PROGRESS_STARTING)
        assertThat(SyncWarningFormatter.format(context, progress)).isEqualTo(warning)
        assertThat(SyncWarningFormatter.formatError(context, "[sm:NO_SUCH_CODE] Boom")).isEqualTo(failed)
        assertThat(
            SyncWarningFormatter.formatError(context, "GET http://host/get.php?username=a&password=b failed")
        ).isEqualTo(failed)
    }

    @Test
    fun `a non numeric count for a plural code becomes a general message`() {
        val raw = "[sm:WARN_M3U_INSECURE_STREAMS|many] Ignored many insecure playlist stream URL(s)."
        assertThat(SyncWarningFormatter.format(context, raw))
            .isEqualTo(context.getString(R.string.sync_msg_sync_warning))
    }

    @Test
    fun `sync_msg resources exist in every locale with identical placeholders`() {
        val resDir = File("src/main/res")
        val base = parse(File(resDir, "values/strings.xml"))
        assertThat(base.keys).isNotEmpty()
        val folders = resDir.listFiles { f -> f.isDirectory && f.name.startsWith("values-") && File(f, "strings.xml").exists() }!!
        assertThat(folders.size).isAtLeast(37)
        folders.forEach { folder ->
            val translated = parse(File(folder, "strings.xml"))
            base.forEach { (name, english) ->
                val local = translated[name]
                assertThat(local).isNotNull()
                assertThat(local!!).isNotEmpty()
                // Every plural/string variant carries the same placeholder set as the English text.
                val expected = placeholders(english.first())
                local.forEach { assertThat(placeholders(it)).isEqualTo(expected) }
                assertThat(local.none { it.isBlank() }).isTrue()
                assertThat(local.none { it.contains("[sm:") }).isTrue()
            }
        }
    }

    private fun placeholders(text: String): List<String> =
        Regex("%[0-9]+[$][sd]").findAll(text).map { it.value }.sorted().toList()

    /** name -> text variants (one entry for a string, one per quantity for plurals) for sync_msg_* resources. */
    private fun parse(file: File): Map<String, List<String>> {
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file)
        val result = linkedMapOf<String, List<String>>()
        val nodes = doc.documentElement.childNodes
        for (i in 0 until nodes.length) {
            val node = nodes.item(i) as? Element ?: continue
            val name = node.getAttribute("name")
            if (!name.startsWith("sync_msg_")) continue
            result[name] = when (node.tagName) {
                "string" -> listOf(node.textContent)
                else -> {
                    val items = node.getElementsByTagName("item")
                    (0 until items.length).map { items.item(it).textContent }
                }
            }
        }
        return result
    }
}
