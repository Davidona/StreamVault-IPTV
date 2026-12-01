package com.streamvault.data.webhook

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class PlaybackWebhookBackoffTest {
    @Test
    fun historyDeliverySpreadsAttemptsOverHours() {
        var total = 0L
        for (n in 1..maxWebhookAttempts(durable = true)) {
            total += webhookRetryDelayMs(durable = true, failures = n, retryAfterMs = null, random = Random(1))
        }
        assertTrue("total=$total", total > 6 * 3_600_000L)
        assertTrue(total < 24 * 3_600_000L)
        assertTrue(webhookRetryDelayMs(true, 1, null, Random(1)) >= 15_000L)
    }

    @Test
    fun immediateDeliveryKeepsShortBackoffAndFiveAttempts() {
        assertEquals(5, maxWebhookAttempts(durable = false))
        assertTrue(webhookRetryDelayMs(false, 1, null, Random(1)) < 5_000L)
        assertEquals(1_500L, webhookRetryDelayMs(false, 3, 1_500L, Random(1)))
    }
}
