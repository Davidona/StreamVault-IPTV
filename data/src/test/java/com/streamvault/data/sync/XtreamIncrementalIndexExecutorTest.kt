package com.streamvault.data.sync

import com.google.common.truth.Truth.assertThat
import com.streamvault.data.local.entity.CategoryEntity
import com.streamvault.data.local.entity.XtreamIndexJobEntity
import com.streamvault.data.remote.dto.XtreamCategory
import com.streamvault.data.remote.xtream.XtreamProvider
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.LegacyProvider as Provider
import com.streamvault.domain.model.Movie
import com.streamvault.domain.model.Result
import com.streamvault.domain.model.Series
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.mockito.kotlin.mock

class XtreamIncrementalIndexExecutorTest {
    @Test
    fun `action forbidden preserves failed category and resumes after recovery`() = runTest {
        val categories = listOf(category(1L), category(2L), category(3L))
        val checkpoint = XtreamIndexJobEntity(
            providerId = 1L, section = "MOVIE", state = "QUEUED",
            nextCategoryIndex = 1, completedCategories = 1, indexedRows = 10
        )
        val forbidden = com.streamvault.data.remote.xtream.XtreamRequestException(403, "HTTP 403")
        val blocked = FakeOperations(categories, job = checkpoint, failureCategoryId = 2L, categoryFailure = forbidden)
        val failure = runCatching {
            XtreamIncrementalIndexExecutor(blocked).processSummary(
                provider(), mock(), ContentType.MOVIE, 3, onProgress = null
            )
        }.exceptionOrNull()

        assertThat(failure).isInstanceOf(IOException::class.java)
        assertThat(failure?.cause).isSameInstanceAs(forbidden)
        assertThat(blocked.fetchedCategoryIds).containsExactly(2L)
        val saved = blocked.updates.last()
        assertThat(saved.state).isEqualTo("PARTIAL")
        assertThat(saved.nextCategoryIndex).isEqualTo(1)
        assertThat(blocked.scheduled).isEmpty()

        val restored = FakeOperations(categories, job = checkpoint.copy(
            state = saved.state,
            nextCategoryIndex = requireNotNull(saved.nextCategoryIndex),
            completedCategories = requireNotNull(saved.completedCategories),
            failedCategories = requireNotNull(saved.failedCategories),
            indexedRows = requireNotNull(saved.indexedRows)
        ))
        XtreamIncrementalIndexExecutor(restored).processSummary(
            provider(), mock(), ContentType.MOVIE, 3, onProgress = null
        )
        assertThat(restored.fetchedCategoryIds).containsExactly(2L, 3L).inOrder()
        assertThat(restored.updates.last().state).isEqualTo("SUCCESS")
    }

    @Test
    fun `repeated category rate limits request retry and resume from saved cursor`() = runTest {
        val categories = listOf(category(1L), category(2L), category(3L))
        var checkpoint = XtreamIndexJobEntity(
            providerId = 1L, section = "MOVIE", state = "QUEUED",
            nextCategoryIndex = 1, completedCategories = 1, indexedRows = 10
        )
        repeat(4) {
            val operations = FakeOperations(
                categories, job = checkpoint, failureCategoryId = 2L,
                categoryFailure = com.streamvault.data.remote.xtream.XtreamNetworkException(
                    "HTTP 429", statusCode = 429, retryAfterMs = 60_000L
                )
            )
            val failure = runCatching {
                XtreamIncrementalIndexExecutor(operations).processSummary(
                    provider(), mock(), ContentType.MOVIE, 3, onProgress = null
                )
            }.exceptionOrNull()
            assertThat(failure).isInstanceOf(IOException::class.java)
            assertThat(failure?.cause).isInstanceOf(com.streamvault.data.remote.xtream.XtreamNetworkException::class.java)
            val saved = operations.updates.last()
            assertThat(saved.state).isEqualTo("PARTIAL")
            assertThat(saved.nextCategoryIndex).isEqualTo(1)
            assertThat(operations.fetchedCategoryIds).containsExactly(2L)
            assertThat(operations.scheduled).isEmpty()
            checkpoint = checkpoint.copy(
                state = saved.state,
                nextCategoryIndex = requireNotNull(saved.nextCategoryIndex),
                completedCategories = requireNotNull(saved.completedCategories),
                failedCategories = requireNotNull(saved.failedCategories),
                indexedRows = requireNotNull(saved.indexedRows)
            )
        }

        val restored = FakeOperations(categories, job = checkpoint)
        XtreamIncrementalIndexExecutor(restored).processSummary(
            provider(), mock(), ContentType.MOVIE, 3, onProgress = null
        )
        assertThat(restored.fetchedCategoryIds).containsExactly(2L, 3L).inOrder()
        assertThat(restored.updates.last().state).isEqualTo("SUCCESS")
        assertThat(restored.updates.last().nextCategoryIndex).isEqualTo(3)
    }

    @Test
    fun `authentication rejected full summary does not fetch categories or schedule continuation`() = runTest {
        val rejection = com.streamvault.data.remote.xtream.XtreamAuthenticationException(401, "Rejected")
        val operations = FakeOperations(listOf(category(1L)), streamMovieResult = Result.error("Rejected", rejection))
        try {
            XtreamIncrementalIndexExecutor(operations).processSummary(provider(), mock(), ContentType.MOVIE, 2, onProgress = null)
            error("Expected authentication rejection")
        } catch (error: com.streamvault.data.remote.xtream.XtreamAuthenticationException) {
            assertThat(error).isSameInstanceAs(rejection)
        }
        assertThat(operations.fetchedCategoryIds).isEmpty()
        assertThat(operations.scheduled).isEmpty()
        assertThat(operations.updates.none { it.state == "QUEUED" }).isTrue()
    }

    @Test
    fun `authentication rejected category stops cursor and does not schedule continuation`() = runTest {
        val rejection = com.streamvault.data.remote.xtream.XtreamAuthenticationException(401, "Rejected")
        val operations = FakeOperations(listOf(category(1L), category(2L)),
            streamMovieResult = Result.error("Unavailable"), failureCategoryId = 1L, categoryFailure = rejection)
        try {
            XtreamIncrementalIndexExecutor(operations).processSummary(provider(), mock(), ContentType.MOVIE, 2, onProgress = null)
            error("Expected authentication rejection")
        } catch (error: com.streamvault.data.remote.xtream.XtreamAuthenticationException) {
            assertThat(error).isSameInstanceAs(rejection)
        }
        assertThat(operations.fetchedCategoryIds).containsExactly(1L)
        assertThat(operations.scheduled).isEmpty()
        assertThat(operations.updates.none { (it.nextCategoryIndex ?: 0) > 0 }).isTrue()
    }
    @Test
    fun `successful full stream completes section and publishes metadata`() = runTest {
        val operations = FakeOperations(
            categories = listOf(category(1L)),
            streamMovieResult = Result.success(7)
        )
        val executor = XtreamIncrementalIndexExecutor(operations)

        executor.processSummary(
            provider = provider(),
            api = mock(),
            contentType = ContentType.MOVIE,
            maxCategories = null,
            onProgress = null
        )

        assertThat(operations.updates.last().state).isEqualTo("SUCCESS")
        assertThat(operations.updates.last().indexedRows).isEqualTo(7)
        assertThat(operations.metadataUpdates).containsExactly(ContentType.MOVIE, 7, "SUCCESS")
        assertThat(operations.scheduled).isEmpty()
    }

    @Test
    fun `failed full stream falls back to priority and cursor category slices`() = runTest {
        val operations = FakeOperations(
            categories = listOf(category(1L), category(2L)),
            job = XtreamIndexJobEntity(
                providerId = 1L,
                section = ContentType.MOVIE.name,
                state = "QUEUED",
                priorityCategoryId = 2L
            ),
            streamMovieResult = Result.error("stream unavailable")
        )
        val executor = XtreamIncrementalIndexExecutor(operations)

        executor.processSummary(
            provider = provider(),
            api = mock(),
            contentType = ContentType.MOVIE,
            maxCategories = 2,
            onProgress = null
        )

        val finalUpdate = operations.updates.last()
        assertThat(finalUpdate.state).isEqualTo("QUEUED")
        assertThat(finalUpdate.completedCategories).isEqualTo(1)
        assertThat(finalUpdate.nextCategoryIndex).isEqualTo(1)
        assertThat(operations.fetchedCategoryIds).containsExactly(2L, 1L).inOrder()
        assertThat(operations.scheduled).containsExactly(ContentType.MOVIE)
    }

    @Test
    fun `failed category keeps cursor on failed work and does not skip later categories`() = runTest {
        val operations = FakeOperations(
            categories = listOf(category(1L), category(2L), category(3L)),
            job = XtreamIndexJobEntity(
                providerId = 1L,
                section = ContentType.MOVIE.name,
                state = "QUEUED"
            ),
            streamMovieResult = Result.error("stream unavailable"),
            failureCategoryId = 2L
        )

        val failure = runCatching {
            XtreamIncrementalIndexExecutor(operations).processSummary(
                provider = provider(),
                api = mock(),
                contentType = ContentType.MOVIE,
                maxCategories = 3,
                onProgress = null
            )
        }.exceptionOrNull()
        assertThat(failure).isInstanceOf(IOException::class.java)

        assertThat(operations.fetchedCategoryIds).containsExactly(1L, 2L).inOrder()
        assertThat(operations.updates.last().nextCategoryIndex).isEqualTo(1)
        assertThat(operations.updates.last().state).isEqualTo("PARTIAL")
        assertThat(operations.scheduled).isEmpty()
    }

    @Test
    fun `persistently failing category is skipped after three consecutive failures and later categories are indexed`() = runTest {
        val checkpoint = XtreamIndexJobEntity(
            providerId = 1L, section = "MOVIE", state = "PARTIAL",
            totalCategories = 4, nextCategoryIndex = 1, completedCategories = 1, failedCategories = 1, indexedRows = 5
        )
        val operations = FakeOperations(
            categories = listOf(category(1L), category(2L), category(3L), category(4L)),
            job = checkpoint,
            failureCategoryId = 2L
        )
        val executor = XtreamIncrementalIndexExecutor(operations)
        suspend fun runSlice() = runCatching {
            executor.processSummary(provider(), mock(), ContentType.MOVIE, null, onProgress = null)
        }.exceptionOrNull()

        // First two failures keep the cursor on the failing category and stop the slice.
        assertThat(runSlice()).isInstanceOf(IOException::class.java)
        assertThat(runSlice()).isInstanceOf(IOException::class.java)
        assertThat(operations.fetchedCategoryIds).containsExactly(2L, 2L).inOrder()
        assertThat(operations.updates.last().nextCategoryIndex).isEqualTo(1)

        // Third consecutive failure skips it and the slice continues with the remaining categories.
        assertThat(runSlice()).isInstanceOf(IOException::class.java)
        assertThat(operations.fetchedCategoryIds).containsExactly(2L, 2L, 2L, 3L, 4L).inOrder()
        val last = operations.updates.last()
        assertThat(last.nextCategoryIndex).isEqualTo(4)
        assertThat(last.state).isEqualTo("PARTIAL")
        // The checkpoint already carried one failure; the skip adds to it, never resets it.
        assertThat(last.failedCategories).isGreaterThan(0)
        assertThat(operations.snapshots).doesNotContain("finish")
    }

    @Test
    fun `later slice without failures does not finish the snapshot while a category was skipped`() = runTest {
        // Category 2 was skipped by an earlier slice; this slice only sees healthy categories.
        val operations = FakeOperations(
            categories = listOf(category(1L), category(2L), category(3L), category(4L)),
            job = XtreamIndexJobEntity(
                providerId = 1L, section = "MOVIE", state = "PARTIAL",
                totalCategories = 4, nextCategoryIndex = 2, completedCategories = 1, failedCategories = 1, indexedRows = 5
            )
        )
        val executor = XtreamIncrementalIndexExecutor(operations)

        val failure = runCatching {
            executor.processSummary(provider(), mock(), ContentType.MOVIE, null, onProgress = null)
        }.exceptionOrNull()

        assertThat(operations.fetchedCategoryIds).containsExactly(3L, 4L).inOrder()
        assertThat(operations.snapshots).doesNotContain("finish")
        assertThat(operations.updates.last().state).isEqualTo("PARTIAL")
        assertThat(operations.updates.last().failedCategories).isEqualTo(1)
        // Cursor is at the end: the worker must see the partial result so it re-runs the sweep.
        assertThat(failure).isInstanceOf(IOException::class.java)
    }

    @Test
    fun `mid-sweep slice with carried skipped category still schedules its continuation`() = runTest {
        val operations = FakeOperations(
            categories = listOf(category(1L), category(2L), category(3L), category(4L)),
            job = XtreamIndexJobEntity(
                providerId = 1L, section = "MOVIE", state = "PARTIAL",
                totalCategories = 4, nextCategoryIndex = 2, completedCategories = 1, failedCategories = 1, indexedRows = 5
            )
        )

        XtreamIncrementalIndexExecutor(operations).processSummary(
            provider(), mock(), ContentType.MOVIE, maxCategories = 1, onProgress = null
        )

        assertThat(operations.fetchedCategoryIds).containsExactly(3L)
        assertThat(operations.scheduled).isNotEmpty()
        assertThat(operations.snapshots).doesNotContain("finish")
        assertThat(operations.updates.last().failedCategories).isEqualTo(1)
    }

    @Test
    fun `successful retry resets consecutive failure count`() = runTest {
        val checkpoint = XtreamIndexJobEntity(
            providerId = 1L, section = "MOVIE", state = "QUEUED",
            totalCategories = 3, nextCategoryIndex = 1, completedCategories = 1
        )
        val operations = FakeOperations(
            listOf(category(1L), category(2L), category(3L)), job = checkpoint, failureCategoryId = 2L
        )
        val executor = XtreamIncrementalIndexExecutor(operations)
        suspend fun runSlice() = runCatching {
            executor.processSummary(provider(), mock(), ContentType.MOVIE, null, onProgress = null)
        }
        runSlice()
        runSlice()
        operations.failureCategoryId = null
        assertThat(runSlice().exceptionOrNull()).isNull()
        operations.failureCategoryId = 2L
        // Count restarted after the success, so one more failure stops the slice instead of skipping.
        operations.fetchedCategoryIds.clear()
        assertThat(runSlice().exceptionOrNull()).isInstanceOf(IOException::class.java)
        assertThat(operations.fetchedCategoryIds).containsExactly(2L)
    }

    @Test
    fun `cursor restarts at zero when category count changed since cursor was written`() = runTest {
        val operations = FakeOperations(
            categories = listOf(category(10L), category(11L), category(1L), category(2L)),
            job = XtreamIndexJobEntity(
                providerId = 1L, section = "MOVIE", state = "QUEUED",
                totalCategories = 2, nextCategoryIndex = 1, completedCategories = 1, indexedRows = 4
            )
        )

        XtreamIncrementalIndexExecutor(operations).processSummary(
            provider(), mock(), ContentType.MOVIE, null, onProgress = null
        )

        assertThat(operations.fetchedCategoryIds).containsExactly(10L, 11L, 1L, 2L).inOrder()
        assertThat(operations.updates.last().completedCategories).isEqualTo(4)
        assertThat(operations.updates.last().state).isEqualTo("SUCCESS")
    }

    @Test
    fun `cursor restarts at zero when same-size category list was reordered between slices`() = runTest {
        val job = XtreamIndexJobEntity(
            providerId = 1L, section = "MOVIE", state = "QUEUED",
            totalCategories = 3, nextCategoryIndex = 1, completedCategories = 1
        )
        val operations = FakeOperations(listOf(category(1L), category(2L), category(3L)), job = job)
        val executor = XtreamIncrementalIndexExecutor(operations)
        executor.processSummary(provider(), mock(), ContentType.MOVIE, 1, onProgress = null)
        assertThat(operations.fetchedCategoryIds).containsExactly(2L)

        operations.categories = listOf(category(3L), category(1L), category(2L))
        operations.fetchedCategoryIds.clear()
        executor.processSummary(provider(), mock(), ContentType.MOVIE, 1, onProgress = null)
        assertThat(operations.fetchedCategoryIds).containsExactly(3L)
    }

    @Test
    fun `cancellation after first category persists only completed cursor`() = runTest {
        val operations = FakeOperations(
            categories = listOf(category(1L), category(2L), category(3L)),
            job = XtreamIndexJobEntity(
                providerId = 1L,
                section = ContentType.MOVIE.name,
                state = "QUEUED"
            ),
            streamMovieResult = Result.error("stream unavailable"),
            cancelCategoryId = 2L
        )

        var cancelled = false
        try {
            XtreamIncrementalIndexExecutor(operations).processSummary(
                provider = provider(),
                api = mock(),
                contentType = ContentType.MOVIE,
                maxCategories = 3,
                onProgress = null
            )
        } catch (_: CancellationException) {
            cancelled = true
        }

        assertThat(cancelled).isTrue()
        assertThat(operations.updates.last().nextCategoryIndex).isEqualTo(1)
    }

    @Test
    fun `legacy partial job whose cursor passed failures restarts repair sweep`() = runTest {
        val operations = FakeOperations(
            categories = listOf(category(1L), category(2L), category(3L)),
            job = XtreamIndexJobEntity(
                providerId = 1L,
                section = ContentType.MOVIE.name,
                state = "PARTIAL",
                completedCategories = 2,
                nextCategoryIndex = 3,
                failedCategories = 1,
                indexedRows = 20
            ),
            streamMovieResult = Result.error("stream unavailable")
        )

        XtreamIncrementalIndexExecutor(operations).processSummary(
            provider = provider(),
            api = mock(),
            contentType = ContentType.MOVIE,
            maxCategories = 1,
            onProgress = null
        )

        assertThat(operations.fetchedCategoryIds).containsExactly(1L)
        assertThat(operations.updates.last().nextCategoryIndex).isEqualTo(1)
        assertThat(operations.updates.last().completedCategories).isEqualTo(1)
        assertThat(operations.updates.last().failedCategories).isEqualTo(0)
    }

    @Test
    fun `row budget stops after a committed category and resumes from its durable cursor`() = runTest {
        val operations = FakeOperations(
            categories = listOf(category(1L), category(2L), category(3L)),
            job = XtreamIndexJobEntity(
                providerId = 1L,
                section = ContentType.MOVIE.name,
                state = "QUEUED"
            ),
            streamMovieResult = Result.error("stream unavailable"),
            movieRowsByCategory = mapOf(1L to 3, 2L to 2)
        )

        XtreamIncrementalIndexExecutor(operations).processSummary(
            provider = provider(),
            api = mock(),
            contentType = ContentType.MOVIE,
            maxCategories = 10,
            maxRowsPerSlice = 4,
            onProgress = null
        )

        assertThat(operations.fetchedCategoryIds).containsExactly(1L, 2L).inOrder()
        assertThat(operations.updates.last().state).isEqualTo("QUEUED")
        assertThat(operations.updates.last().nextCategoryIndex).isEqualTo(2)
        assertThat(operations.updates.last().completedCategories).isEqualTo(2)
        assertThat(operations.updates.last().indexedRows).isEqualTo(5)
        assertThat(operations.scheduled).containsExactly(ContentType.MOVIE)
    }

    @Test
    fun `duration budget stops only after current category checkpoint is persisted`() = runTest {
        val operations = FakeOperations(
            categories = listOf(category(1L), category(2L)),
            job = XtreamIndexJobEntity(
                providerId = 1L,
                section = ContentType.MOVIE.name,
                state = "QUEUED"
            ),
            streamMovieResult = Result.error("stream unavailable"),
            movieRowsByCategory = mapOf(1L to 1, 2L to 1),
            categoryDurationMillis = 6_000L
        )

        XtreamIncrementalIndexExecutor(operations).processSummary(
            provider = provider(),
            api = mock(),
            contentType = ContentType.MOVIE,
            maxCategories = 10,
            maxDurationMillis = 5_000L,
            onProgress = null
        )

        assertThat(operations.fetchedCategoryIds).containsExactly(1L)
        assertThat(operations.updates.last().state).isEqualTo("QUEUED")
        assertThat(operations.updates.last().nextCategoryIndex).isEqualTo(1)
        assertThat(operations.updates.last().completedCategories).isEqualTo(1)
        assertThat(operations.scheduled).containsExactly(ContentType.MOVIE)
    }

    @Test fun `retryable checkpoint resumes category cursor instead of restarting bulk`() = runTest {
        val operations = FakeOperations(listOf(category(1L), category(2L), category(3L)),
            job = XtreamIndexJobEntity(providerId = 1L, section = "MOVIE", state = "FAILED_RETRYABLE",
                nextCategoryIndex = 2, completedCategories = 2, indexedRows = 20))
        XtreamIncrementalIndexExecutor(operations).processSummary(provider(), mock(), ContentType.MOVIE, 4, onProgress = null)
        assertThat(operations.fetchedCategoryIds).containsExactly(3L)
        assertThat(operations.updates.last().indexedRows).isEqualTo(20)
    }

    @Test fun `failed bulk without categories cannot publish success or prune cached rows`() = runTest {
        val failure = IOException("timeout")
        val operations = FakeOperations(emptyList(), streamMovieResult = Result.error("timeout", failure))
        try {
            XtreamIncrementalIndexExecutor(operations).processSummary(provider(), mock(), ContentType.MOVIE, 4, onProgress = null)
            error("Expected failure")
        } catch (error: IOException) { assertThat(error).isSameInstanceAs(failure) }
        assertThat(operations.updates.none { it.state == "SUCCESS" }).isTrue()
        assertThat(operations.snapshots).doesNotContain("finish")
    }

    @Test fun `failed category preserves cache and does not schedule another failing pass`() = runTest {
        val operations = FakeOperations(listOf(category(1L), category(2L)),
            streamMovieResult = Result.error("unavailable"), failureCategoryId = 1L)
        val failure = runCatching {
            XtreamIncrementalIndexExecutor(operations).processSummary(provider(), mock(), ContentType.MOVIE, 4, onProgress = null)
        }.exceptionOrNull()
        assertThat(failure).isInstanceOf(IOException::class.java)
        assertThat(operations.updates.last().state).isEqualTo("PARTIAL")
        assertThat(operations.updates.last().nextCategoryIndex).isEqualTo(0)
        assertThat(operations.scheduled).isEmpty()
        assertThat(operations.snapshots).doesNotContain("finish")
    }

    @Test fun `successful bulk reconciles deleted rows before publishing success`() = runTest {
        val operations = FakeOperations(listOf(category(1L)), streamMovieResult = Result.success(7))
        XtreamIncrementalIndexExecutor(operations).processSummary(provider(), mock(), ContentType.MOVIE, 4, onProgress = null)
        assertThat(operations.snapshots).containsExactly("begin", "finish").inOrder()
        assertThat(operations.updates.last().state).isEqualTo("SUCCESS")
    }

    @Test fun `category sweep keeps items outside the listed categories before pruning`() = runTest {
        val operations = FakeOperations(
            listOf(category(1L)),
            streamMovieResult = Result.error("unreadable"),
            movieRowsByCategory = mapOf(1L to 3)
        )

        XtreamIncrementalIndexExecutor(operations).processSummary(provider(), mock(), ContentType.MOVIE, null, onProgress = null)

        assertThat(operations.snapshots.takeLast(2)).containsExactly("keep-unlisted", "finish").inOrder()
    }

    @Test fun `empty bulk answer keeps the stored library and leaves the section to be retried`() = runTest {
        val operations = FakeOperations(listOf(category(1L)), streamMovieResult = Result.success(0), storedItems = 100)

        XtreamIncrementalIndexExecutor(operations).processSummary(provider(), mock(), ContentType.MOVIE, 4, onProgress = null)

        assertThat(operations.snapshots).doesNotContain("finish")
        val saved = operations.updates.last()
        assertThat(saved.state).isEqualTo("PARTIAL")
        assertThat(saved.nextCategoryIndex).isEqualTo(0)
        assertThat(saved.lastSuccessAt).isNull()
        assertThat(operations.metadataUpdates).containsExactly(ContentType.MOVIE, 0, "PARTIAL")
    }

    @Test fun `every category answering empty keeps the stored library`() = runTest {
        val operations = FakeOperations(
            listOf(category(1L), category(2L)),
            streamMovieResult = Result.error("unreadable"),
            storedItems = 100
        )

        XtreamIncrementalIndexExecutor(operations).processSummary(provider(), mock(), ContentType.MOVIE, null, onProgress = null)

        assertThat(operations.fetchedCategoryIds).containsExactly(1L, 2L)
        assertThat(operations.snapshots).doesNotContain("finish")
        val saved = operations.updates.last()
        assertThat(saved.state).isEqualTo("PARTIAL")
        assertThat(saved.nextCategoryIndex).isEqualTo(0)
        assertThat(saved.completedCategories).isEqualTo(0)
    }

    @Test fun `empty answer for an empty library completes the section`() = runTest {
        val operations = FakeOperations(listOf(category(1L)), streamMovieResult = Result.success(0))

        XtreamIncrementalIndexExecutor(operations).processSummary(provider(), mock(), ContentType.MOVIE, 4, onProgress = null)

        assertThat(operations.snapshots).contains("finish")
        assertThat(operations.updates.last().state).isEqualTo("SUCCESS")
    }

    @Test fun `index run locks titles of locked categories even when it ends partial`() = runTest {
        val complete = FakeOperations(listOf(category(1L)), streamMovieResult = Result.success(7))
        XtreamIncrementalIndexExecutor(complete).processSummary(provider(), mock(), ContentType.MOVIE, 4, onProgress = null)
        assertThat(complete.lockRepairs).containsExactly(ContentType.MOVIE)

        val partial = FakeOperations(listOf(category(1L)), streamMovieResult = Result.error("unavailable"), failureCategoryId = 1L)
        runCatching {
            XtreamIncrementalIndexExecutor(partial).processSummary(provider(), mock(), ContentType.MOVIE, 4, onProgress = null)
        }
        assertThat(partial.lockRepairs).containsExactly(ContentType.MOVIE)
    }

    @Test fun `a few unreadable bulk rows complete the section without pruning`() = runTest {
        val operations = FakeOperations(
            listOf(category(1L)),
            streamMovieResult = Result.success(99),
            storedItems = 100,
            streamSkippedRows = 1
        )

        XtreamIncrementalIndexExecutor(operations).processSummary(provider(), mock(), ContentType.MOVIE, 4, onProgress = null)

        assertThat(operations.snapshots).doesNotContain("finish")
        assertThat(operations.fetchedCategoryIds).isEmpty()
        assertThat(operations.updates.last().state).isEqualTo("SUCCESS")
        assertThat(operations.updates.last().skippedMalformedRows).isEqualTo(1)
    }

    @Test fun `a finished sweep stuck on unreadable rows starts over`() = runTest {
        val operations = FakeOperations(
            listOf(category(1L)),
            job = XtreamIndexJobEntity(
                providerId = 1L, section = "MOVIE", state = "PARTIAL",
                totalCategories = 1, completedCategories = 1, nextCategoryIndex = 1,
                failedCategories = 0, indexedRows = 99, skippedMalformedRows = 1
            ),
            streamMovieResult = Result.success(99),
            streamSkippedRows = 1
        )

        XtreamIncrementalIndexExecutor(operations).processSummary(provider(), mock(), ContentType.MOVIE, 4, onProgress = null)

        assertThat(operations.updates.last().state).isEqualTo("SUCCESS")
        assertThat(operations.updates.last().lastSuccessAt).isNotNull()
    }

    private class FakeOperations(
        var categories: List<CategoryEntity>,
        private val job: XtreamIndexJobEntity? = null,
        private val streamMovieResult: Result<Int> = Result.success(0),
        var failureCategoryId: Long? = null,
        private val categoryFailure: Throwable = IOException("category failed"),
        private val cancelCategoryId: Long? = null,
        private val movieRowsByCategory: Map<Long, Int> = emptyMap(),
        private val categoryDurationMillis: Long = 1L,
        private val storedItems: Int = 0,
        private val streamSkippedRows: Int = 0
    ) : XtreamIncrementalIndexOperations {
        val updates = mutableListOf<CatalogIndexJobUpdate>()
        val fetchedCategoryIds = mutableListOf<Long>()
        val metadataUpdates = mutableListOf<Any>()
        val scheduled = mutableListOf<ContentType>()
        val snapshots = mutableListOf<String>()
        val lockRepairs = mutableListOf<ContentType>()
        override suspend fun protectLockedCategoryItems(providerId: Long, contentType: ContentType) {
            lockRepairs += contentType
        }
        override suspend fun beginSnapshot(providerId: Long, contentType: ContentType) { snapshots += "begin" }
        override suspend fun finishSnapshot(providerId: Long, contentType: ContentType) { snapshots += "finish" }
        override suspend fun keepUnlistedItems(providerId: Long, contentType: ContentType) { snapshots += "keep-unlisted" }
        override suspend fun countStoredItems(providerId: Long, contentType: ContentType) = storedItems
        private var elapsedRealtimeMillis = 0L

        override fun monotonicTimeMillis() = elapsedRealtimeMillis

        override suspend fun getCategories(providerId: Long, contentType: ContentType) = categories

        override suspend fun ensureCategoryShell(
            provider: Provider,
            api: XtreamProvider,
            contentType: ContentType,
            now: Long,
            onProgress: ((String) -> Unit)?
        ) = Unit

        override suspend fun getJob(providerId: Long, contentType: ContentType) = job

        override fun shouldRunSummary(job: XtreamIndexJobEntity?) = true

        override suspend fun fetchMovieCategory(
            provider: Provider,
            api: XtreamProvider,
            category: CategoryEntity
        ): TimedCategoryOutcome<Movie> {
            fetchedCategoryIds += category.categoryId
            if (category.categoryId == cancelCategoryId) {
                throw CancellationException("cancelled while fetching category")
            }
            if (category.categoryId == failureCategoryId) {
                return TimedCategoryOutcome(
                    category = category.asXtreamCategory(),
                    outcome = CategoryFetchOutcome.Failure(category.name, categoryFailure),
                    elapsedMs = 1L
                )
            }
            val rowCount = movieRowsByCategory[category.categoryId] ?: 0
            elapsedRealtimeMillis += categoryDurationMillis
            if (rowCount > 0) {
                val items = List(rowCount) { index ->
                    val streamId = category.categoryId * 1_000L + index + 1L
                    Movie(
                        id = streamId,
                        name = "Movie $streamId",
                        streamId = streamId,
                        providerId = 1L,
                        categoryId = category.categoryId
                    )
                }
                return TimedCategoryOutcome(
                    category = category.asXtreamCategory(),
                    outcome = CategoryFetchOutcome.Success(category.name, items, rowCount),
                    elapsedMs = categoryDurationMillis
                )
            }
            return TimedCategoryOutcome(
                category = category.asXtreamCategory(),
                outcome = CategoryFetchOutcome.Empty(category.name),
                elapsedMs = 1L
            )
        }

        override suspend fun fetchSeriesCategory(
            provider: Provider,
            api: XtreamProvider,
            category: CategoryEntity
        ): TimedCategoryOutcome<Series> = error("series not used")

        override suspend fun upsertMovieSummaryBatch(
            providerId: Long,
            movies: List<Movie>,
            indexedAt: Long
        ) = movies.size

        override suspend fun upsertSeriesSummaryBatch(
            providerId: Long,
            series: List<Series>,
            indexedAt: Long
        ) = series.size

        override suspend fun streamMovies(
            provider: Provider,
            api: XtreamProvider,
            adultCategoryIds: Set<Long>,
            onSkippedRows: (Int) -> Unit,
            onBatch: suspend (List<Movie>) -> Unit
        ): Result<Int> {
            if (streamSkippedRows > 0) onSkippedRows(streamSkippedRows)
            return streamMovieResult
        }

        override suspend fun streamSeries(
            provider: Provider,
            api: XtreamProvider,
            adultCategoryIds: Set<Long>,
            onSkippedRows: (Int) -> Unit,
            onBatch: suspend (List<Series>) -> Unit
        ): Result<Int> = Result.error("series not used")

        override suspend fun upsertJob(update: CatalogIndexJobUpdate) {
            updates += update
        }

        override suspend fun updateSummaryMetadata(
            providerId: Long,
            contentType: ContentType,
            indexedRows: Int,
            state: String,
            now: Long
        ) {
            metadataUpdates += contentType
            metadataUpdates += indexedRows
            metadataUpdates += state
        }

        override fun scheduleIndex(providerId: Long, contentType: ContentType) {
            scheduled += contentType
        }

        override fun progress(providerId: Long, callback: ((String) -> Unit)?, message: String) = Unit

        override suspend fun restoreMovieWatchProgress(providerId: Long) = Unit

        override fun sanitize(error: Throwable?) = error?.message.orEmpty()

        override fun log(message: String) = Unit

        private fun CategoryEntity.asXtreamCategory() = XtreamCategory(
            categoryId = categoryId.toString(),
            categoryName = name,
            parentId = parentId?.toInt() ?: 0,
            isAdult = isAdult
        )
    }

    private fun category(id: Long) = CategoryEntity(
        providerId = 1L,
        categoryId = id,
        name = "Category $id",
        type = ContentType.MOVIE
    )

    private fun provider() = Provider(
        id = 1L,
        name = "Xtream",
        type = com.streamvault.domain.model.ProviderType.XTREAM_CODES,
        serverUrl = "https://example.com",
        username = "user",
        password = "password"
    )
}
