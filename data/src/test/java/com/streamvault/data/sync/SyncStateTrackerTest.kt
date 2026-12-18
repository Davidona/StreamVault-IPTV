package com.streamvault.data.sync

import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.SyncState
import org.junit.Test

class SyncStateTrackerTest {
    @Test
    fun `stale session cannot publish over replacement run`() {
        val tracker = SyncStateTracker()
        val first = tracker.begin(7L)
        tracker.publish(first, SyncState.Syncing("first"))

        val replacement = tracker.begin(7L)
        tracker.publish(replacement, SyncState.Syncing("replacement"))

        assertThat(tracker.publish(first, SyncState.Error("stale completion"))).isFalse()
        assertThat(tracker.current(7L)).isEqualTo(SyncState.Syncing("replacement"))
    }

    @Test
    fun `terminal error can be replaced only by a new run`() {
        val tracker = SyncStateTracker()
        val first = tracker.begin(11L)
        tracker.publish(first, SyncState.Syncing("running"))
        tracker.publish(first, SyncState.Error("failed"))

        val replacement = tracker.begin(11L)
        assertThat(tracker.publish(replacement, SyncState.Syncing("retry"))).isTrue()
        assertThat(tracker.current(11L)).isEqualTo(SyncState.Syncing("retry"))
    }

    @Test
    fun `guide run finishing first does not replace catalog success`() {
        val tracker = SyncStateTracker()
        val catalog = tracker.begin(5L, SyncStateLane.CATALOG)
        tracker.publish(catalog, SyncState.Syncing("catalog"))
        val guide = tracker.begin(5L, SyncStateLane.GUIDE)
        tracker.publish(guide, SyncState.Syncing("guide"))

        assertThat(tracker.publish(guide, SyncState.Partial("guide warnings", listOf("w")))).isTrue()
        tracker.finish(guide)
        assertThat(tracker.publish(catalog, SyncState.Success(1L))).isTrue()
        tracker.finish(catalog)

        assertThat(tracker.current(5L)).isEqualTo(SyncState.Success(1L))
    }

    @Test
    fun `catalog finishing first keeps catalog result when guide ends in error`() {
        val tracker = SyncStateTracker()
        val catalog = tracker.begin(5L)
        val guide = tracker.begin(5L, SyncStateLane.GUIDE)
        tracker.publish(catalog, SyncState.Syncing("catalog"))
        tracker.publish(guide, SyncState.Syncing("guide"))
        tracker.publish(catalog, SyncState.Success(2L))
        assertThat(tracker.current(5L)).isInstanceOf(SyncState.Syncing::class.java)

        tracker.publish(guide, SyncState.Error("guide failed"))

        assertThat(tracker.current(5L)).isEqualTo(SyncState.Success(2L))
    }

    @Test
    fun `resetting one run leaves the other lane intact`() {
        val tracker = SyncStateTracker()
        val catalog = tracker.begin(5L)
        val guide = tracker.begin(5L, SyncStateLane.GUIDE)
        tracker.publish(catalog, SyncState.Syncing("catalog"))
        tracker.publish(guide, SyncState.Syncing("guide"))

        tracker.reset(guide)

        assertThat(tracker.current(5L)).isEqualTo(SyncState.Syncing("catalog"))
        assertThat(tracker.publish(catalog, SyncState.Success(3L))).isTrue()
        assertThat(tracker.current(5L)).isEqualTo(SyncState.Success(3L))
    }

    @Test
    fun `terminal partial to success in one run does not throw`() {
        val tracker = SyncStateTracker()
        val session = tracker.begin(6L)
        tracker.publish(session, SyncState.Partial("warn", emptyList()))

        assertThat(tracker.publish(session, SyncState.Success(4L))).isTrue()
        assertThat(tracker.current(6L)).isEqualTo(SyncState.Success(4L))
    }
}
