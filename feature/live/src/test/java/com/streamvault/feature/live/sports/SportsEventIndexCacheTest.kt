package com.streamvault.feature.live.sports

import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.Channel
import com.streamvault.domain.sports.provider.SportsEventSourcePreference
import com.streamvault.domain.sports.provider.SportsMetadataSourcePreference
import com.streamvault.domain.sports.provider.SportsScoreSourcePreference
import java.time.LocalDate
import org.junit.Test

class SportsEventIndexCacheTest {
    private var now = 1_000L
    private val cache = SportsEventIndexCache(clockMillis = { now })

    @Test
    fun `entry hits before ttl and expires after ttl`() {
        val key = key(providerId = 7L, range = SportsTimeRange.ON_NOW)
        cache.put(key, emptyList(), LoadedSportsProviderEvents(instanceId = "provider-7"))

        assertThat(cache.get(key, 30_000L)?.providerEvents?.instanceId).isEqualTo("provider-7")

        now += 30_000L
        assertThat(cache.get(key, 30_000L)).isNotNull()

        now += 1L
        assertThat(cache.get(key, 30_000L)).isNull()
        assertThat(cache.size()).isEqualTo(0)
    }

    @Test
    fun `longer ttl applies independently of shorter range ttl`() {
        val onNowKey = key(providerId = 7L, range = SportsTimeRange.ON_NOW)
        val todayKey = key(providerId = 7L, range = SportsTimeRange.TODAY)
        cache.put(onNowKey, emptyList(), LoadedSportsProviderEvents(instanceId = "on-now"))
        cache.put(todayKey, emptyList(), LoadedSportsProviderEvents(instanceId = "today"))

        now += 30_001L

        assertThat(cache.get(onNowKey, 30_000L)).isNull()
        assertThat(cache.get(todayKey, 5 * 60_000L)?.providerEvents?.instanceId).isEqualTo("today")
    }

    @Test
    fun `provider invalidation removes only affected provider entries`() {
        val affectedNow = key(providerId = 7L, range = SportsTimeRange.ON_NOW)
        val affectedToday = key(providerId = 7L, range = SportsTimeRange.TODAY)
        val unaffected = key(providerId = 8L, range = SportsTimeRange.ON_NOW)
        cache.put(affectedNow, emptyList(), LoadedSportsProviderEvents(instanceId = "affected-now"))
        cache.put(affectedToday, emptyList(), LoadedSportsProviderEvents(instanceId = "affected-today"))
        cache.put(unaffected, emptyList(), LoadedSportsProviderEvents(instanceId = "unaffected"))

        cache.invalidateProviders(setOf(7L))

        assertThat(cache.get(affectedNow, 60_000L)).isNull()
        assertThat(cache.get(affectedToday, 60_000L)).isNull()
        assertThat(cache.get(unaffected, 60_000L)?.providerEvents?.instanceId).isEqualTo("unaffected")
    }

    @Test
    fun `cache remains bounded and evicts oldest entries`() {
        val bounded = SportsEventIndexCache(maxEntries = 2, clockMillis = { now })
        val first = key(providerId = 1L, range = SportsTimeRange.ON_NOW)
        val second = key(providerId = 2L, range = SportsTimeRange.ON_NOW)
        val third = key(providerId = 3L, range = SportsTimeRange.ON_NOW)
        bounded.put(first, emptyList(), LoadedSportsProviderEvents(instanceId = "1"))
        bounded.put(second, emptyList(), LoadedSportsProviderEvents(instanceId = "2"))
        bounded.put(third, emptyList(), LoadedSportsProviderEvents(instanceId = "3"))

        assertThat(bounded.size()).isEqualTo(2)
        assertThat(bounded.get(first, 60_000L)).isNull()
        assertThat(bounded.get(second, 60_000L)).isNotNull()
        assertThat(bounded.get(third, 60_000L)).isNotNull()
    }

    private fun key(providerId: Long, range: SportsTimeRange): SportsIndexKey = SportsIndexKey(
        providers = listOf(
            SportsProviderContentKey(
                providerId = providerId,
                combinedProfileId = null,
                channels = listOf(Channel(id = 1L, providerId = providerId, name = "Sports One")),
            ),
        ),
        range = range,
        localDate = LocalDate.of(2026, 1, 1),
        eventSourcePreference = SportsEventSourcePreference.AUTOMATIC,
        scoreSourcePreference = SportsScoreSourcePreference.AUTOMATIC,
        metadataSourcePreference = SportsMetadataSourcePreference.AUTOMATIC,
        eventProviderScopes = emptyList(),
        guideRevision = SportsGuideRevision(emptyList(), emptyList(), emptyList()),
    )
}
