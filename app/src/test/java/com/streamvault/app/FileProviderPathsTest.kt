package com.streamvault.app

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.xmlpull.v1.XmlPullParser

@RunWith(RobolectricTestRunner::class)
class FileProviderPathsTest {

    @Test
    fun `fallback folders used without external storage can be shared`() {
        val shared = mutableSetOf<Pair<String, String?>>()
        RuntimeEnvironment.getApplication().resources.getXml(R.xml.file_paths).use { xml ->
            while (xml.next() != XmlPullParser.END_DOCUMENT) {
                if (xml.eventType == XmlPullParser.START_TAG) shared += xml.name to xml.getAttributeValue(null, "path")
            }
        }

        assertThat(shared).containsAtLeast(
            "files-path" to "StreamVault/",
            "cache-path" to "downloads/plugin-apks/"
        )
    }
}
