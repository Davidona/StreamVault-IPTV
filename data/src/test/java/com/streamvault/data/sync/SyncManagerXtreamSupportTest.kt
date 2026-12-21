package com.streamvault.data.sync

import com.google.common.truth.Truth.assertThat
import com.streamvault.data.remote.dto.XtreamCategory
import com.streamvault.data.parser.XmltvLimitExceeded
import com.streamvault.data.parser.XmltvLimitKind
import com.streamvault.data.remote.xtream.XtreamAuthenticationException
import com.streamvault.data.remote.xtream.XtreamNetworkException
import com.streamvault.domain.model.LegacyProvider as Provider
import com.streamvault.domain.model.ProviderType
import java.io.IOException
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import org.junit.Test

class SyncManagerXtreamSupportTest {

    private val provider = Provider(id = 7, name = "Test Xtream", type = ProviderType.XTREAM_CODES,
        serverUrl = "https://example.test")

    private fun failure(id: String, error: Exception): TimedCategoryOutcome<String> {
        val category = XtreamCategory(id, "Category $id")
        return TimedCategoryOutcome(category, CategoryFetchOutcome.Failure(category.categoryName, error), 0)
    }

    private val adaptiveSyncPolicy = XtreamAdaptiveSyncPolicy()

    private val support = SyncManagerXtreamSupport(
        adaptiveSyncPolicy = adaptiveSyncPolicy,
        shouldRememberSequentialPreference = { false },
        sanitizeThrowableMessage = { it?.message.orEmpty() },
        progress = { _, _, _ -> },
        movieRequestTimeoutMillis = 60_000L,
        seriesRequestTimeoutMillis = 60_000L
    )

    @Test
    fun `executeXtreamRequest converts timeout cancellations into io failures`() = runTest {
        val providerId = 7L

        val failure = runCatching {
            support.executeXtreamRequest(providerId, XtreamAdaptiveSyncPolicy.Stage.CATEGORY) {
                withTimeout(1) {
                    delay(10)
                }
            }
        }.exceptionOrNull()

        assertThat(failure).isInstanceOf(IOException::class.java)
        assertThat(failure).hasMessageThat().contains("35 seconds")
        assertThat(
            adaptiveSyncPolicy.concurrencyFor(
                providerId = providerId,
                workloadSize = 10,
                preferSequential = false,
                stage = XtreamAdaptiveSyncPolicy.Stage.CATEGORY
            )
        ).isEqualTo(1)
    }

    @Test
    fun `continueFailedCategoryOutcomes reports sequential retry progress`() = runTest {
        val provider = Provider(
            id = 7L,
            name = "Test Xtream",
            type = ProviderType.XTREAM_CODES,
            serverUrl = "https://example.test"
        )
        val failedCategory = XtreamCategory(categoryId = "13", categoryName = "Sports")
        val progress = mutableListOf<String>()

        val retried = support.continueFailedCategoryOutcomes(
            provider = provider,
            timedOutcomes = listOf(
                TimedCategoryOutcome(
                    category = XtreamCategory(categoryId = "12", categoryName = "News"),
                    outcome = CategoryFetchOutcome.Success("News", emptyList()),
                    elapsedMs = 25L
                ),
                TimedCategoryOutcome(
                    category = failedCategory,
                    outcome = CategoryFetchOutcome.Failure("Sports", IOException("boom")),
                    elapsedMs = 50L
                )
            ),
            fetchSequentially = { category ->
                TimedCategoryOutcome(
                    category = category,
                    outcome = CategoryFetchOutcome.Success(category.categoryName, emptyList()),
                    elapsedMs = 30L
                )
            },
            onCategoryRetried = { completed, total, currentLabel ->
                progress += "$completed/$total:$currentLabel"
            }
        )

        assertThat(progress).containsExactly("1/1:Sports")
        assertThat(retried.last().outcome).isInstanceOf(CategoryFetchOutcome.Success::class.java)
    }

    @Test
    fun `authentication in mixed outcomes prevents all continuation requests`() = runTest {
        val original = listOf(failure("1", IOException("timeout")),
            failure("2", XtreamAuthenticationException(401, "authentication")))
        var requests = 0
        var progress = 0
        val result = support.continueFailedCategoryOutcomes(provider, original, fetchSequentially = { category ->
            requests++
            TimedCategoryOutcome(category, CategoryFetchOutcome.Empty(category.categoryName), 0)
        }, onCategoryRetried = { _, _, _ -> progress++ })
        assertThat(requests).isEqualTo(0)
        assertThat(progress).isEqualTo(0)
        assertThat(result).isSameInstanceAs(original)
    }

    @Test
    fun `authentication during continuation stops admissions and keeps completed and untouched outcomes`() = runTest {
        val completed = TimedCategoryOutcome(XtreamCategory("0", "Completed"),
            CategoryFetchOutcome.Success("Completed", listOf("retained")), 0)
        val original = listOf(completed, failure("1", IOException("timeout")),
            failure("2", IOException("timeout")), failure("3", IOException("timeout")))
        val requests = mutableListOf<String>()
        val progress = mutableListOf<Int>()
        val authentication = XtreamAuthenticationException(401, "authentication")
        val result = support.continueFailedCategoryOutcomes(provider, original, fetchSequentially = { category ->
            requests += category.categoryId
            if (category.categoryId == "1") {
                TimedCategoryOutcome(category, CategoryFetchOutcome.Success(category.categoryName, listOf("retried")), 0)
            } else failure(category.categoryId, authentication)
        }, onCategoryRetried = { current, _, _ -> progress += current })
        assertThat(requests).containsExactly("1", "2").inOrder()
        assertThat(progress).containsExactly(1, 2).inOrder()
        assertThat(result[0]).isSameInstanceAs(completed)
        assertThat(result[1].outcome).isInstanceOf(CategoryFetchOutcome.Success::class.java)
        assertThat((result[2].outcome as CategoryFetchOutcome.Failure).error).isSameInstanceAs(authentication)
        assertThat(result[3]).isSameInstanceAs(original[3])
    }

    @Test
    fun `transient retry looks through guide result wrappers to the transport failure`() {
        val wrapped503 = IllegalStateException(
            "Failed to download EPG: HTTP 503",
            XtreamNetworkException("Failed to download EPG: HTTP 503", statusCode = 503)
        )
        val wrappedReset = IllegalStateException("Failed to refresh EPG", IOException("unexpected end of stream"))

        assertThat(support.isTransientRetryable(wrapped503)).isTrue()
        assertThat(support.isTransientRetryable(wrappedReset)).isTrue()
    }

    @Test
    fun `transient retry leaves permanent and server-paced guide failures to the worker`() {
        val limit = IllegalStateException("EPG programmes exceeded safety limit",
            XmltvLimitExceeded(XmltvLimitKind.PROGRAMMES, 10))
        val auth = IllegalStateException("Failed", XtreamAuthenticationException(401, "HTTP 401"))
        val paced = IllegalStateException("Failed to download EPG: HTTP 429",
            XtreamNetworkException("HTTP 429", statusCode = 429, retryAfterMs = 600_000L))
        val emptyGuide = IllegalStateException("EPG contained no programmes; kept the existing guide")

        assertThat(support.isTransientRetryable(limit)).isFalse()
        assertThat(support.isTransientRetryable(auth)).isFalse()
        assertThat(support.isTransientRetryable(paced)).isFalse()
        assertThat(support.isTransientRetryable(emptyGuide)).isFalse()
    }

    @Test
    fun `transient retry is decided by exception type not message text`() {
        assertThat(support.isTransientRetryable(java.net.ConnectException("refused"))).isTrue()
        assertThat(support.isTransientRetryable(java.net.SocketTimeoutException("slow"))).isTrue()
        assertThat(support.isTransientRetryable(java.net.UnknownHostException("host"))).isTrue()
        assertThat(support.isTransientRetryable(javax.net.ssl.SSLHandshakeException("handshake"))).isTrue()
        assertThat(support.isTransientRetryable(IllegalStateException("wrapped", java.net.ConnectException()))).isTrue()
        assertThat(support.isTransientRetryable(IllegalStateException("client disconnected"))).isFalse()
        assertThat(support.isTransientRetryable(IllegalStateException("network on main thread"))).isFalse()
        assertThat(support.isTransientRetryable(IllegalStateException("Connection pool shut down"))).isFalse()
        assertThat(support.isTransientRetryable(RuntimeException("request timed out"))).isFalse()
    }
}
