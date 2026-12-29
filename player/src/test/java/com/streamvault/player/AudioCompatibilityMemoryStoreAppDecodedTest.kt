package com.streamvault.player

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class AudioCompatibilityMemoryStoreAppDecodedTest {

    private val store = AudioCompatibilityMemoryStore(RuntimeEnvironment.getApplication())

    @Test
    fun `the users choice is not counted or evicted when learned entries are trimmed`() {
        store.setAppDecodedFormat(AppDecodedAudioFormat.DTS, true)

        repeat(600) { store.rememberSoftwareAudioFallback("media-$it", "PROGRESSIVE", listOf("audio/ac3"), null) }

        assertThat(store.appDecodedFormats()).containsExactly(AppDecodedAudioFormat.DTS)
        // 512 learned entries and the choice.
        assertThat(store.sizeForTests()).isEqualTo(513)
    }

    @Test
    fun `clearing forgets the choice`() {
        store.setAppDecodedFormat(AppDecodedAudioFormat.MP2, true)

        store.clear()

        assertThat(store.appDecodedFormats()).isEmpty()
    }
}
