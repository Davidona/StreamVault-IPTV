package com.streamvault.player.playback

import android.content.Context
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.util.concurrent.Executor

@RunWith(RobolectricTestRunner::class)
class LiveHeavyChannelStoreTest {
    private val direct = Executor { it.run() }
    private var now = 1_000L
    private var prefsName = "live_heavy_test_${System.nanoTime()}"

    private fun store(max: Int = 3) = LiveHeavyChannelStore(
        preferencesProvider = {
            RuntimeEnvironment.getApplication().getSharedPreferences(prefsName, Context.MODE_PRIVATE)
        },
        executor = direct,
        clockMs = { now },
        maxEntries = max
    )

    @Test
    fun `unknown channel is not heavy and marks round trip through storage`() {
        val first = store()
        assertThat(first.isHeavy("a")).isFalse()

        first.markHeavy("a")
        assertThat(first.isHeavy("a")).isTrue()

        // A new instance (process restart) reads the persisted mark.
        assertThat(store().isHeavy("a")).isTrue()
    }

    @Test
    fun `clear removes the mark from memory and storage`() {
        val first = store()
        first.markHeavy("a")
        first.clearHeavy("a")

        assertThat(first.isHeavy("a")).isFalse()
        assertThat(store().isHeavy("a")).isFalse()
    }

    @Test
    fun `caps entries and evicts the least recently seen`() {
        val store = store(max = 3)
        listOf("a", "b", "c").forEach { now += 10; store.markHeavy(it) }
        now += 10
        store.markHeavy("a") // refresh a, so b is now the oldest
        now += 10
        store.markHeavy("d")

        assertThat(store.isHeavy("b")).isFalse()
        assertThat(listOf("a", "c", "d").all(store::isHeavy)).isTrue()
        val reloaded = store(max = 3)
        assertThat(reloaded.isHeavy("b")).isFalse()
        assertThat(listOf("a", "c", "d").all(reloaded::isHeavy)).isTrue()
    }

    @Test
    fun `an oversized stored set is trimmed on load`() {
        listOf("a", "b", "c", "d").forEach { now += 10; store(max = 10).markHeavy(it) }

        val trimmed = store(max = 2)

        assertThat(trimmed.isHeavy("a")).isFalse()
        assertThat(trimmed.isHeavy("b")).isFalse()
        assertThat(trimmed.isHeavy("c")).isTrue()
        assertThat(trimmed.isHeavy("d")).isTrue()
    }

    @Test
    fun `nothing is heavy until the background load runs`() {
        store().markHeavy("a")
        val queued = ArrayDeque<Runnable>()

        val lazy = LiveHeavyChannelStore(
            preferencesProvider = {
                RuntimeEnvironment.getApplication().getSharedPreferences(prefsName, Context.MODE_PRIVATE)
            },
            executor = Executor { queued.add(it) }
        )

        assertThat(lazy.isHeavy("a")).isFalse()
        queued.removeFirst().run()
        assertThat(lazy.isHeavy("a")).isTrue()
    }
}
