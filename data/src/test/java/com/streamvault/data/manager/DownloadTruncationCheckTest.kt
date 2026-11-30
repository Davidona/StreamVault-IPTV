package com.streamvault.data.manager

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DownloadTruncationCheckTest {
    @Test
    fun advertisedLengthLargerThanReceivedIsTruncated() {
        assertTrue(isTruncatedAgainstAdvertisedLength(advertisedLength = 10_000L, bytesWritten = 6_000L))
    }

    @Test
    fun unknownOrMatchingAdvertisedLengthIsAccepted() {
        assertFalse(isTruncatedAgainstAdvertisedLength(advertisedLength = null, bytesWritten = 6_000L))
        assertFalse(isTruncatedAgainstAdvertisedLength(advertisedLength = 6_000L, bytesWritten = 6_000L))
    }
}
