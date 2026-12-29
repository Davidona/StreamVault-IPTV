package com.streamvault.app.tv

import android.content.ContentProvider
import android.content.ContentUris
import android.content.ContentValues
import android.content.pm.PackageManager
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import com.google.common.truth.Truth.assertThat
import com.streamvault.data.preferences.PreferencesRepository
import com.streamvault.domain.model.Category
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.LegacyProvider
import com.streamvault.domain.model.Movie
import com.streamvault.domain.model.ProviderType
import com.streamvault.domain.model.Series
import com.streamvault.domain.repository.CategoryRepository
import com.streamvault.domain.repository.CombinedM3uRepository
import com.streamvault.domain.repository.MovieRepository
import com.streamvault.domain.repository.PlaybackHistoryRepository
import com.streamvault.domain.repository.ProviderRepository
import com.streamvault.domain.repository.SeriesRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.any
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf

/** Runs the real filter and the real writes against an in-memory copy of the TV's home screen tables. */
@RunWith(RobolectricTestRunner::class)
class LauncherRecommendationsManagerTest {
    private val context = RuntimeEnvironment.getApplication()
    private val movies = mock<MovieRepository>()
    private val series = mock<SeriesRepository>()
    private val history = mock<PlaybackHistoryRepository>()
    private val providers = mock<ProviderRepository>()
    private val combined = mock<CombinedM3uRepository>()
    private val preferences = mock<PreferencesRepository>()
    private val categories = mock<CategoryRepository>()
    private lateinit var tv: FakeTvProvider
    private lateinit var manager: LauncherRecommendationsManager

    private val catalogue = listOf(
        Movie(id = 1L, name = "Family film", providerId = PROVIDER, categoryId = 10L),
        Movie(id = 2L, name = "Flagged", providerId = PROVIDER, categoryId = 10L, isAdult = true),
        Movie(id = 3L, name = "Unflagged", providerId = PROVIDER, categoryId = 11L)
    )

    @Before
    fun setUp() {
        shadowOf(context.packageManager).setSystemFeature(PackageManager.FEATURE_LEANBACK, true)
        tv = Robolectric.setupContentProvider(FakeTvProvider::class.java, "android.media.tv")
        whenever(providers.getActiveProvider())
            .thenReturn(flowOf(LegacyProvider(PROVIDER, "Fixture", ProviderType.M3U, "")))
        whenever(combined.getActiveLiveSource()).thenReturn(flowOf(null))
        whenever(preferences.tvHomeRecommendations).thenReturn(flowOf(true))
        whenever(preferences.parentalControlLevel).thenReturn(flowOf(1))
        whenever(preferences.getHiddenChannelIds(any())).thenReturn(flowOf(emptySet()))
        whenever(preferences.getHiddenCategoryIds(any(), any())).thenReturn(flowOf(emptySet()))
        whenever(categories.getCategories(any())).thenReturn(flowOf(listOf(
            Category(id = 10L, name = "Films", type = ContentType.MOVIE),
            Category(id = 11L, name = "Cum Swapping", type = ContentType.MOVIE)
        )))
        whenever(history.getContinueWatchingCandidates(any(), any())).thenReturn(flowOf(emptyList()))
        whenever(series.getFreshPreview(any(), any())).thenReturn(flowOf(emptyList<Series>()))
        runBlocking {
            whenever(movies.getMovie(any())).thenAnswer { call -> catalogue.firstOrNull { it.id == call.getArgument<Long>(0) } }
        }
        givenRecommendations(flowOf(catalogue))
        val favorites = mock<LauncherFavoritesSource>()
        whenever(favorites.observe()).thenReturn(flowOf(LauncherFavoritesSnapshot(PROVIDER, emptyList())))
        manager = LauncherRecommendationsManager(
            context, providers, combined, history, movies, series, { favorites },
            TvSurfaceParentalGate(preferences, categories, mock(), movies, series), preferences
        )
    }

    private fun givenRecommendations(result: Flow<List<Movie>>) {
        whenever(movies.getRecommendations(any(), any())).thenReturn(result)
    }

    private fun givenCardsFromAnOlderVersion() {
        val row = tv.add("channel", "type" to "TYPE_PREVIEW", "internal_provider_id" to "streamvault_top_movies")
        catalogue.forEach { tv.add("preview_program", "channel_id" to row, "internal_provider_id" to "movie:${it.id}", "title" to it.name) }
    }

    private fun cards() = tv.rows("preview_program").map { it.getAsString("title") }

    @Test
    fun `only the ordinary film is written`() = runBlocking<Unit> {
        manager.refreshRecommendations(force = true)

        assertThat(cards()).containsExactly("Family film")
    }

    @Test
    fun `cards left by an older version go with a normal refresh`() = runBlocking<Unit> {
        givenCardsFromAnOlderVersion()

        manager.refreshRecommendations(force = true)

        assertThat(cards()).containsExactly("Family film")
    }

    @Test
    fun `without the setting the suggestion rows are not written`() = runBlocking<Unit> {
        whenever(preferences.tvHomeRecommendations).thenReturn(flowOf(false))

        manager.refreshRecommendations(force = true)

        assertThat(tv.rows("channel")).isEmpty()
        assertThat(cards()).isEmpty()
    }

    @Test
    fun `rows of an older version are removed when the setting is off`() = runBlocking<Unit> {
        givenCardsFromAnOlderVersion()
        whenever(preferences.tvHomeRecommendations).thenReturn(flowOf(false))

        manager.refreshRecommendations(force = true)

        assertThat(tv.rows("channel")).isEmpty()
    }

    @Test
    fun `turning the setting on brings the row back`() = runBlocking<Unit> {
        whenever(preferences.tvHomeRecommendations).thenReturn(flowOf(false))
        manager.refreshRecommendations(force = true)
        whenever(preferences.tvHomeRecommendations).thenReturn(flowOf(true))

        manager.refreshRecommendations(force = true)

        assertThat(cards()).containsExactly("Family film")
    }

    @Test
    fun `clearing empties the row and keeps it`() = runBlocking<Unit> {
        givenCardsFromAnOlderVersion()

        manager.clearPublishedPrograms()

        assertThat(cards()).isEmpty()
        assertThat(tv.rows("channel")).hasSize(1)
    }

    private companion object {
        const val PROVIDER = 7L
    }
}

class FakeTvProvider : ContentProvider() {
    private val tables = mutableMapOf<String, LinkedHashMap<Long, ContentValues>>()
    private var nextId = 1L

    fun rows(table: String): List<ContentValues> = tables[table]?.values?.toList().orEmpty()

    fun add(table: String, vararg values: Pair<String, Any>): Long {
        val row = ContentValues()
        values.forEach { (key, value) -> if (value is Long) row.put(key, value) else row.put(key, value.toString()) }
        tables.getOrPut(table) { linkedMapOf() }[nextId] = row
        return nextId++
    }

    override fun onCreate() = true
    override fun getType(uri: Uri): String? = null

    override fun query(uri: Uri, projection: Array<String>?, selection: String?, args: Array<String>?, order: String?): Cursor {
        val columns = requireNotNull(projection)
        val channel = uri.getQueryParameter("channel")?.toLong()
        return MatrixCursor(columns).apply {
            tables[uri.pathSegments[0]].orEmpty()
                .filterValues { channel == null || it.getAsLong("channel_id") == channel }
                .forEach { (id, row) -> addRow(columns.map { if (it == "_id") id else row.get(it) }) }
        }
    }

    override fun insert(uri: Uri, values: ContentValues?): Uri {
        val id = nextId++
        tables.getOrPut(uri.pathSegments[0]) { linkedMapOf() }[id] = ContentValues(values)
        return ContentUris.withAppendedId(uri, id)
    }

    override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<String>?): Int {
        tables[uri.pathSegments[0]]?.get(ContentUris.parseId(uri))?.putAll(values) ?: return 0
        return 1
    }

    override fun delete(uri: Uri, selection: String?, args: Array<String>?): Int =
        if (tables[uri.pathSegments[0]]?.remove(ContentUris.parseId(uri)) != null) 1 else 0
}
