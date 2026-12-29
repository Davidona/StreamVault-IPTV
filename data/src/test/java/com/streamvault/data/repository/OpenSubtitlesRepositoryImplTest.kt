package com.streamvault.data.repository

import android.content.Context
import com.google.common.truth.Truth.assertThat
import com.streamvault.data.R
import com.streamvault.data.remote.subtitle.OpenSubtitlesApi
import com.streamvault.data.remote.subtitle.OpenSubtitlesApiException
import com.streamvault.domain.model.ExternalSubtitle
import com.streamvault.domain.model.ExternalSubtitleSource
import com.streamvault.data.remote.subtitle.OpenSubtitlesSessionStore
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import com.streamvault.data.remote.subtitle.OpenSubtitlesFileDto
import com.streamvault.data.remote.subtitle.OpenSubtitlesSubtitleAttributesDto
import com.streamvault.data.remote.subtitle.OpenSubtitlesSubtitleDto
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.Result
import kotlinx.coroutines.CancellationException
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.doSuspendableAnswer
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class OpenSubtitlesRepositoryImplTest {
    private lateinit var context: Context
    private lateinit var repository: OpenSubtitlesRepositoryImpl
    private lateinit var api: OpenSubtitlesApi
    private lateinit var durableDirectory: File
    private lateinit var legacyDirectory: File

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        api = mock<OpenSubtitlesApi>()
        repository = OpenSubtitlesRepositoryImpl(
            context = context,
            api = api,
            sessionStore = mock<OpenSubtitlesSessionStore>(),
        )
        durableDirectory = File(context.filesDir, "subtitles/opensubtitles").apply { mkdirs() }
        legacyDirectory = File(context.cacheDir, "subtitles/opensubtitles").apply { mkdirs() }
    }

    @After
    fun tearDown() {
        durableDirectory.deleteRecursively()
        legacyDirectory.deleteRecursively()
    }

    @Test
    fun `legacy cache file is moved to durable storage and removed`() = runBlocking {
        val legacy = File(legacyDirectory, "123.srt").apply { writeText("subtitle") }

        val cached = repository.cachedSubtitleFile("123")

        assertThat(cached).isNotNull()
        assertThat(cached!!.readText()).isEqualTo("subtitle")
        assertThat(cached.parentFile).isEqualTo(durableDirectory)
        assertThat(legacy.exists()).isFalse()
    }

    @Test
    fun `delete removes both durable and legacy cached files`() = runBlocking {
        val durable = File(durableDirectory, "456.srt").apply { writeText("subtitle") }
        val legacy = File(legacyDirectory, "456.srt").apply { writeText("subtitle") }

        repository.deleteCachedSubtitle("456")

        assertThat(durable.exists()).isFalse()
        assertThat(legacy.exists()).isFalse()
    }

    @Test
    fun `a used up download allowance is explained`() = runBlocking {
        whenever(api.downloadLink(any(), anyOrNull(), any(), any())).thenReturn(
            Result.error("HTTP 406", OpenSubtitlesApiException("HTTP 406", statusCode = 406))
        )

        val result = repository.downloadToCache(
            ExternalSubtitle(
                id = "789", language = "en", displayLanguage = "English", releaseName = "",
                source = ExternalSubtitleSource.OPENSUBTITLES,
            )
        )

        assertThat((result as Result.Error).message)
            .isEqualTo(context.getString(R.string.opensubtitles_download_quota_used))
    }

    private fun subtitleDto() = OpenSubtitlesSubtitleDto(
        id = "1",
        attributes = OpenSubtitlesSubtitleAttributesDto(
            language = "en",
            files = listOf(OpenSubtitlesFileDto(fileId = 99L)),
        ),
    )

    private suspend fun searchMovie() = repository.search(
        contentType = ContentType.MOVIE,
        title = "Some Movie",
        year = 2020,
        tmdbId = 42L,
        parentTmdbId = null,
        seasonNumber = null,
        episodeNumber = null,
        language = "en",
    )

    @Test
    fun `failed tmdb query falls through to title query`() = runBlocking {
        whenever(api.search(any(), anyOrNull(), any())).doSuspendableAnswer { inv ->
            val query = inv.getArgument<OpenSubtitlesApi.SearchQuery>(0)
            if (query.tmdbId != null) Result.error("tmdb down") else Result.success(listOf(subtitleDto()))
        }

        val result = searchMovie()

        assertThat(result).isInstanceOf(Result.Success::class.java)
        assertThat((result as Result.Success).data).hasSize(1)
    }

    @Test
    fun `all queries failing returns the first error`() = runBlocking {
        var call = 0
        whenever(api.search(any(), anyOrNull(), any())).doSuspendableAnswer {
            call++
            Result.error("failure $call")
        }

        val result = searchMovie()

        assertThat(result).isInstanceOf(Result.Error::class.java)
        assertThat((result as Result.Error).message).isEqualTo("failure 1")
        assertThat(call).isEqualTo(3)
    }

    @Test
    fun `error then empty results is an empty success`() = runBlocking {
        whenever(api.search(any(), anyOrNull(), any())).doSuspendableAnswer { inv ->
            val query = inv.getArgument<OpenSubtitlesApi.SearchQuery>(0)
            if (query.tmdbId != null) Result.error("tmdb down") else Result.success(emptyList())
        }

        val result = searchMovie()

        assertThat(result).isEqualTo(Result.success(emptyList<Any>()))
    }

    @Test
    fun `success with results returns early without more queries`() = runBlocking {
        var call = 0
        whenever(api.search(any(), anyOrNull(), any())).doSuspendableAnswer {
            call++
            Result.success(listOf(subtitleDto()))
        }

        searchMovie()

        assertThat(call).isEqualTo(1)
    }

    @Test
    fun `cancellation is rethrown and not treated as a query error`() {
        var call = 0
        runBlocking {
            whenever(api.search(any(), anyOrNull(), any())).doSuspendableAnswer {
                call++
                throw CancellationException("cancelled")
            }
        }

        val thrown = runCatching { runBlocking { searchMovie() } }.exceptionOrNull()

        assertThat(thrown).isInstanceOf(CancellationException::class.java)
        assertThat(call).isEqualTo(1)
    }
}
