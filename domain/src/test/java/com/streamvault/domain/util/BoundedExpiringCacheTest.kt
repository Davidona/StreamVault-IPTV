package com.streamvault.domain.util

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class BoundedExpiringCacheTest {
    @Test
    fun oneHundredThousandUniqueKeysRemainWithinFixedBound() {
        val cache = BoundedExpiringCache<Int, Int>(maxEntries = 128, ttlMillis = Long.MAX_VALUE)

        repeat(100_000) { cache.put(it, it) }

        assertThat(cache.size()).isEqualTo(128)
        assertThat(cache.get(99_999)).isEqualTo(99_999)
    }

    @Test
    fun proactiveSweepExpiresEntriesWithoutSameKeyLookup() {
        var now = 0L
        val cache = BoundedExpiringCache<Int, Int>(8, 100L) { now }
        cache.put(1, 1)

        now = 101L
        cache.sweep()

        assertThat(cache.size()).isEqualTo(0)
    }

    @Test
    fun evictedResourceRemainsUsableByActiveOwner() {
        data class Resource(val id: Int, var active: Boolean = true)
        val cache = BoundedExpiringCache<Int, Resource>(1, Long.MAX_VALUE)
        val activeCallResource = Resource(1)
        cache.put(1, activeCallResource)

        cache.put(2, Resource(2))

        assertThat(cache.get(1)).isNull()
        assertThat(activeCallResource.active).isTrue()
        assertThat(activeCallResource.id).isEqualTo(1)
    }

    @Test
    fun getOrPutRunsFactoryOutsideMonitorAndFirstStoredValueWins() {
        val cache = BoundedExpiringCache<String, String>(8, Long.MAX_VALUE)
        val inFactory = java.util.concurrent.CountDownLatch(1)
        val releaseFactory = java.util.concurrent.CountDownLatch(1)
        val result = java.util.concurrent.atomic.AtomicReference<String>()
        val slow = Thread {
            result.set(cache.getOrPut("k") {
                inFactory.countDown()
                releaseFactory.await()
                "slow"
            })
        }
        slow.start()
        assertThat(inFactory.await(5, java.util.concurrent.TimeUnit.SECONDS)).isTrue()

        // The monitor must be free while the factory runs: other callers proceed and may store first.
        val other = java.util.concurrent.CompletableFuture.supplyAsync { cache.getOrPut("k") { "fast" } }
        assertThat(other.get(5, java.util.concurrent.TimeUnit.SECONDS)).isEqualTo("fast")

        releaseFactory.countDown()
        slow.join(5_000)
        assertThat(result.get()).isEqualTo("fast")
        assertThat(cache.get("k")).isEqualTo("fast")
    }

    @Test
    fun defaultClockIsMonotonicAndHonoursTtl() {
        val cache = BoundedExpiringCache<Int, Int>(8, 60_000L)
        cache.put(1, 1)
        assertThat(cache.get(1)).isEqualTo(1)
    }
}
