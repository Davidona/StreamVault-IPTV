package com.streamvault.data.webhook

import com.google.common.truth.Truth.assertThat
import kotlin.random.Random
import org.junit.Test

class PlaybackWebhookBackoffEdgeCasesTest {

    private val seeds = (1..50)

    @Test
    fun `durable delay grows by four times per failure with at most a quarter jitter`() {
        val bases = listOf(15_000L, 60_000L, 240_000L, 960_000L, 3_840_000L, 7_200_000L)

        bases.forEachIndexed { index, base ->
            seeds.forEach { seed ->
                val delay = webhookRetryDelayMs(durable = true, failures = index + 1, retryAfterMs = null, random = Random(seed))
                assertThat(delay).isAtLeast(base)
                assertThat(delay).isAtMost(base + base / 4)
            }
        }
    }

    @Test
    fun `durable delay is capped at two hours plus jitter however many failures`() {
        listOf(7, 9, 12, 100, Int.MAX_VALUE).forEach { failures ->
            seeds.forEach { seed ->
                val delay = webhookRetryDelayMs(true, failures, null, Random(seed))
                assertThat(delay).isAtLeast(7_200_000L)
                assertThat(delay).isAtMost(9_000_000L)
            }
        }
    }

    @Test
    fun `zero or negative failure counts behave like the first failure`() {
        listOf(0, -1, -100).forEach { failures ->
            assertThat(webhookRetryDelayMs(true, failures, null, Random(7)))
                .isEqualTo(webhookRetryDelayMs(true, 1, null, Random(7)))
            assertThat(webhookRetryDelayMs(false, failures, null, Random(7)))
                .isEqualTo(webhookRetryDelayMs(false, 1, null, Random(7)))
        }
    }

    @Test
    fun `durable delivery waits at least as long as Retry-After asks`() {
        assertThat(webhookRetryDelayMs(true, 1, retryAfterMs = 3_600_000L, random = Random(1)))
            .isEqualTo(3_600_000L)
        // A short Retry-After never shortens the back-off.
        assertThat(webhookRetryDelayMs(true, 3, retryAfterMs = 1L, random = Random(1)))
            .isAtLeast(240_000L)
        assertThat(webhookRetryDelayMs(true, 1, retryAfterMs = 0L, random = Random(1)))
            .isAtLeast(15_000L)
    }

    @Test
    fun `immediate delivery uses Retry-After exactly even when it is shorter than the back-off`() {
        assertThat(webhookRetryDelayMs(false, 4, retryAfterMs = 10L, random = Random(1))).isEqualTo(10L)
        assertThat(webhookRetryDelayMs(false, 1, retryAfterMs = 120_000L, random = Random(1))).isEqualTo(120_000L)
    }

    @Test
    fun `immediate back-off doubles up to the fourth failure and then stays flat`() {
        seeds.forEach { seed ->
            val first = webhookRetryDelayMs(false, 1, null, Random(seed))
            val fourth = webhookRetryDelayMs(false, 4, null, Random(seed))
            val tenth = webhookRetryDelayMs(false, 10, null, Random(seed))

            assertThat(first).isAtLeast(2_000L)
            assertThat(first).isLessThan(4_000L)
            assertThat(fourth).isEqualTo(first * 8)
            assertThat(tenth).isEqualTo(fourth)
        }
    }

    @Test
    fun `attempt budgets`() {
        assertThat(maxWebhookAttempts(durable = true)).isEqualTo(12)
        assertThat(maxWebhookAttempts(durable = false)).isEqualTo(5)
    }

    @Test
    fun `a full durable schedule stays inside the twenty four hour budget`() {
        seeds.forEach { seed ->
            val random = Random(seed)
            val total = (1..maxWebhookAttempts(durable = true)).sumOf {
                webhookRetryDelayMs(durable = true, failures = it, retryAfterMs = null, random = random)
            }

            assertThat(total).isLessThan(24L * 3_600_000L)
        }
    }
}
