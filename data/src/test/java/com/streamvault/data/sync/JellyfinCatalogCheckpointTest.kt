package com.streamvault.data.sync

import com.google.common.truth.Truth.assertThat
import com.streamvault.data.remote.jellyfin.JellyfinCatalogLimitException
import com.streamvault.data.remote.jellyfin.JellyfinPaginationException
import org.junit.Test

class JellyfinCatalogCheckpointTest {

    @Test
    fun `checkpoint round trip preserves process death continuation`() {
        val beforeProcessDeath = JellyfinCatalogCheckpoint(
            movieSessionId = 101,
            seriesSessionId = 202,
            phase = JellyfinCatalogPhase.SERIES,
            movieStartIndex = 250,
            movieTotal = 250,
            seriesStartIndex = 100,
            seriesTotal = 275
        )

        val restored = JellyfinCatalogCheckpoint.decode(beforeProcessDeath.encode())

        assertThat(restored).isEqualTo(beforeProcessDeath)
        assertThat(restored!!.isConsistent(movieStageCount = 250, seriesStageCount = 100)).isTrue()
        assertThat(restored.seriesStartIndex).isEqualTo(100)
    }

    @Test
    fun `torn staged page invalidates checkpoint instead of skipping data`() {
        val checkpoint = JellyfinCatalogCheckpoint(
            movieSessionId = 101,
            seriesSessionId = 202,
            phase = JellyfinCatalogPhase.MOVIES,
            movieStartIndex = 200,
            movieTotal = 350
        )

        assertThat(checkpoint.isConsistent(movieStageCount = 199, seriesStageCount = 0)).isFalse()
        assertThat(checkpoint.isConsistent(movieStageCount = 201, seriesStageCount = 0)).isFalse()
    }

    @Test
    fun `ready checkpoint requires both complete staged catalogs`() {
        val ready = JellyfinCatalogCheckpoint(
            movieSessionId = 101,
            seriesSessionId = 202,
            phase = JellyfinCatalogPhase.READY,
            movieStartIndex = 2,
            movieTotal = 2,
            seriesStartIndex = 3,
            seriesTotal = 3
        )

        assertThat(ready.isConsistent(2, 3)).isTrue()
        assertThat(ready.copy(seriesStartIndex = 2).isConsistent(2, 2)).isFalse()
    }

    @Test
    fun `malformed or unsafe checkpoint is rejected`() {
        assertThat(JellyfinCatalogCheckpoint.decode(null)).isNull()
        assertThat(JellyfinCatalogCheckpoint.decode("wrong|1|2|MOVIES|0|-1|0|-1")).isNull()
        assertThat(JellyfinCatalogCheckpoint.decode("jellyfin-v1|-1|2|MOVIES|0|-1|0|-1")).isNull()
        assertThat(JellyfinCatalogCheckpoint.decode("jellyfin-v1|1|2|MOVIES|-1|-1|0|-1")).isNull()
    }

    @Test
    fun `server truncation advances through every explicit continuation`() {
        var checkpoint = JellyfinCatalogCheckpoint(101, 202, JellyfinCatalogPhase.MOVIES)

        checkpoint = checkpoint.afterMoviePage(reportedTotal = 150, pageItemCount = 40, stagedCount = 40)
        checkpoint = checkpoint.afterMoviePage(reportedTotal = 150, pageItemCount = 40, stagedCount = 80)
        checkpoint = checkpoint.afterMoviePage(reportedTotal = 150, pageItemCount = 40, stagedCount = 120)
        checkpoint = checkpoint.afterMoviePage(reportedTotal = 150, pageItemCount = 30, stagedCount = 150)

        assertThat(checkpoint.movieStartIndex).isEqualTo(150)
        assertThat(checkpoint.movieTotal).isEqualTo(150)
    }

    @Test
    fun `changing totals empty pages and repeated items are rejected`() {
        val checkpoint = JellyfinCatalogCheckpoint(
            movieSessionId = 101,
            seriesSessionId = 202,
            phase = JellyfinCatalogPhase.MOVIES,
            movieStartIndex = 100,
            movieTotal = 200
        )

        val changedTotal = runCatching { checkpoint.afterMoviePage(201, 100, 200) }.exceptionOrNull()
        val emptyPage = runCatching { checkpoint.afterMoviePage(200, 0, 100) }.exceptionOrNull()
        val repeatedItems = runCatching { checkpoint.afterMoviePage(200, 100, 150) }.exceptionOrNull()

        assertThat(changedTotal).isInstanceOf(JellyfinPaginationException::class.java)
        assertThat(emptyPage).isInstanceOf(JellyfinPaginationException::class.java)
        assertThat(repeatedItems).isInstanceOf(JellyfinPaginationException::class.java)
    }

    @Test
    fun `movie and series catalog ceilings are enforced before continuation`() {
        val movies = JellyfinCatalogCheckpoint(101, 202, JellyfinCatalogPhase.MOVIES)
        val series = movies.copy(phase = JellyfinCatalogPhase.SERIES, movieTotal = 0)

        val movieFailure = runCatching { movies.afterMoviePage(200_001, 100, 100) }.exceptionOrNull()
        val seriesFailure = runCatching { series.afterSeriesPage(100_001, 100, 100) }.exceptionOrNull()

        assertThat(movieFailure).isInstanceOf(JellyfinCatalogLimitException::class.java)
        assertThat(seriesFailure).isInstanceOf(JellyfinCatalogLimitException::class.java)
    }

    @Test
    fun `cursor advances by raw rows while staged count tracks only accepted rows`() {
        var checkpoint = JellyfinCatalogCheckpoint(101, 202, JellyfinCatalogPhase.MOVIES)

        // 10 raw rows, one without an Id: 9 staged.
        checkpoint = checkpoint.afterMoviePage(reportedTotal = 20, pageItemCount = 10, stagedCount = 9, acceptedCount = 9)
        // A page holding only Id-less rows still advances the cursor.
        checkpoint = checkpoint.afterMoviePage(reportedTotal = 20, pageItemCount = 5, stagedCount = 9, acceptedCount = 0)
        checkpoint = checkpoint.afterMoviePage(reportedTotal = 20, pageItemCount = 5, stagedCount = 14, acceptedCount = 5)

        assertThat(checkpoint.movieStartIndex).isEqualTo(20)
        assertThat(checkpoint.movieStagedCount).isEqualTo(14)
        assertThat(checkpoint.isConsistent(movieStageCount = 14, seriesStageCount = 0)).isTrue()
    }

    @Test
    fun `filtered pages round trip and a repeated page is still detected`() {
        val checkpoint = JellyfinCatalogCheckpoint(101, 202, JellyfinCatalogPhase.MOVIES)
            .afterMoviePage(reportedTotal = 20, pageItemCount = 10, stagedCount = 9, acceptedCount = 9)

        val restored = JellyfinCatalogCheckpoint.decode(checkpoint.encode())

        assertThat(restored).isEqualTo(checkpoint)
        assertThat(restored!!.isConsistent(movieStageCount = 9, seriesStageCount = 0)).isTrue()
        assertThat(restored.isConsistent(movieStageCount = 10, seriesStageCount = 0)).isFalse()
        // The next page claims 10 accepted rows but staging grew by 5: rows repeated or omitted.
        val failure = runCatching {
            restored.afterMoviePage(reportedTotal = 20, pageItemCount = 10, stagedCount = 14, acceptedCount = 10)
        }.exceptionOrNull()
        assertThat(failure).isInstanceOf(JellyfinPaginationException::class.java)
    }

    @Test
    fun `version 1 checkpoints still decode with the cursor as staged count`() {
        val restored = JellyfinCatalogCheckpoint.decode("jellyfin-v1|101|202|MOVIES|40|100|0|-1")

        assertThat(restored!!.movieStagedCount).isEqualTo(40)
        assertThat(restored.isConsistent(movieStageCount = 40, seriesStageCount = 0)).isTrue()
    }
}
