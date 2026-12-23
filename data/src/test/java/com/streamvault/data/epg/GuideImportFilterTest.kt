package com.streamvault.data.epg

import com.google.common.truth.Truth.assertThat
import com.streamvault.data.parser.XmltvIngestionLimits
import com.streamvault.data.parser.XmltvParser
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class GuideImportFilterTest {

    @Test
    fun `channels in use come through whole when the rest of a large guide is cut`() = runTest {
        fun programme(channel: String) =
            "<programme channel=\"$channel\" start=\"20260101100000 +0000\" stop=\"20260101110000 +0000\"><title>$channel</title></programme>"
        val xml = "<tv>" +
            listOf("other", "BY.ID", "named", "pinned").joinToString("") {
                "<channel id=\"$it\"><display-name>${if (it == "named") "My Channel" else it}</display-name></channel>"
            } +
            listOf("other", "other", "other", "by.id", "BY.ID", "named", "pinned").joinToString("") { programme(it) } +
            "</tv>"
        val filter = GuideImportFilter(
            channelEpgIds = listOf("by.id"),
            channelNames = listOf("my channel"),
            pinnedXmltvIds = listOf("pinned"),
            unwantedBudget = 1
        )
        val kept = mutableListOf<String>()

        XmltvParser().parseStreamingWithChannels(
            inputStream = xml.byteInputStream(),
            onChannel = { filter.onChannel(it.id, it.displayName) },
            onProgramme = { kept += it.channelId },
            limits = XmltvIngestionLimits(maxProgrammes = 5),
            keepProgramme = filter::keep
        )

        assertThat(kept).containsExactly("other", "by.id", "BY.ID", "named", "pinned")
        assertThat(filter.dropped).isTrue()
    }

    @Test
    fun `a guide within the budget is stored whole`() {
        val filter = GuideImportFilter(emptyList(), listOf("Mine"), emptyList())

        assertThat(filter.keep("somebody.else")).isTrue()
        assertThat(filter.dropped).isFalse()
    }

    @Test
    fun `a guide channel wanted under another display name is kept`() {
        val filter = GuideImportFilter(emptyList(), listOf("BBC One"), emptyList(), unwantedBudget = 0)
        filter.onChannel("bbc.london", "BBC One London", listOf("BBC One London", "BBC One"))

        assertThat(filter.keep("bbc.london")).isTrue()
        assertThat(filter.keep("other")).isFalse()
    }
}
