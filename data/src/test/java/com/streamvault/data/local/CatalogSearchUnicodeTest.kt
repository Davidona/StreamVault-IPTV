package com.streamvault.data.local

import androidx.room.Room
import com.google.common.truth.Truth.assertWithMessage
import com.streamvault.data.local.entity.ProviderEntity
import com.streamvault.data.local.entity.SeriesEntity
import com.streamvault.data.util.toFtsPrefixQuery
import com.streamvault.domain.model.ProviderType
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.SQLiteMode

/** Runs typed search terms against the real FTS index, which stores titles as the provider sent them. */
@RunWith(RobolectricTestRunner::class)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class CatalogSearchUnicodeTest {

    private lateinit var database: StreamVaultDatabase

    @Before
    fun setUp() {
        database = Room.inMemoryDatabaseBuilder(
            RuntimeEnvironment.getApplication(),
            StreamVaultDatabase::class.java
        )
            .allowMainThreadQueries()
            .build()
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun `typed words find titles whose letters have a canonical decomposition`() = runTest {
        assertEachWordFindsItsTitle(
            "أرض الخوف" to "أرض",
            "أرض الخوف" to "الخوف",
            "الإختيار" to "الإختيار",
            "آخر الليل" to "آخر",
            "رئيس" to "رئيس",
            "مؤامرة" to "مؤامرة",
            "Война и мир" to "Война",
            "Ёлки" to "ёлки",
            "오징어 게임" to "오징어",
            "ガンダム" to "ガンダム",
            "Έρωτας" to "Έρωτας",
            "Một thời" to "Một"
        )
    }

    @Test
    fun `latin searches stay case and accent insensitive`() = runTest {
        assertEachWordFindsItsTitle(
            "Amélie" to "amelie",
            "Amelie" to "AMÉLIE",
            "İstanbul" to "istanbul",
            "OR Live" to "OR"
        )
    }

    @Test
    fun `punctuated titles are found by their typed form`() = runTest {
        assertEachWordFindsItsTitle(
            "Spider-Man" to "Spider-Man",
            "Spider-Man" to "spider man",
            "X-Men" to "x-men",
            "9-1-1" to "9-1-1",
            "L'Équipe" to "l'équipe",
            "AC/DC" to "AC/DC",
            "S.W.A.T." to "S.W.A.T.",
            "Vitamin C" to "vitamin c",
            "Plan 9 from Space" to "plan 9",
            "Foo OR Bar" to "foo OR bar",
            "Quoted Title" to "\"quoted\" *title"
        )
    }

    private suspend fun assertEachWordFindsItsTitle(vararg cases: Pair<String, String>) {
        database.providerDao().insert(
            ProviderEntity(id = PROVIDER_ID, name = "Provider", type = ProviderType.M3U)
        )
        val titles = cases.map { it.first }.distinct()
        titles.forEachIndexed { index, title ->
            database.seriesDao().insert(
                SeriesEntity(seriesId = index + 1L, name = title, providerId = PROVIDER_ID)
            )
        }

        val missed = cases.filterNot { (title, typed) ->
            val query = checkNotNull(typed.toFtsPrefixQuery())
            database.seriesDao().search(PROVIDER_ID, query, 50).first().any { it.name == title }
        }

        assertWithMessage("title to typed word pairs that found nothing").that(missed).isEmpty()
    }

    private companion object {
        const val PROVIDER_ID = 1L
    }
}
