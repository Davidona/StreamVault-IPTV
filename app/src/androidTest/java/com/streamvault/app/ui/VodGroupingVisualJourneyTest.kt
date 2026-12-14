package com.streamvault.app.ui

import android.app.Application
import android.content.Intent
import android.os.SystemClock
import android.view.KeyEvent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import com.streamvault.app.MainActivity
import com.streamvault.app.benchmark.XtreamSyncBenchmarkEntryPoint
import com.streamvault.core.navigation.AppDestination
import com.streamvault.data.local.entity.CategoryEntity
import com.streamvault.data.local.entity.EpisodeEntity
import com.streamvault.data.local.entity.MovieEntity
import com.streamvault.data.local.entity.SeriesEntity
import com.streamvault.domain.model.AppTheme
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.LegacyProvider
import com.streamvault.domain.model.ProviderEpgSyncMode
import com.streamvault.domain.model.ProviderType
import com.streamvault.domain.model.Result
import com.streamvault.domain.model.VodDuplicateHandlingMode
import dagger.hilt.android.EntryPointAccessors
import java.io.File
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Opt-in fixture screenshots for an isolated install. */
@RunWith(AndroidJUnit4::class)
class VodGroupingVisualJourneyTest {
    @Test
    fun groupedSearchAndDetailAcrossThemes() = runBlocking<Unit> {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        assumeTrue(InstrumentationRegistry.getArguments().getString("vodVisualFixture") == "true")
        val app = ApplicationProvider.getApplicationContext<Application>()
        check(app.packageName.endsWith(".syncbenchmark"))
        val graph = EntryPointAccessors.fromApplication(app, XtreamSyncBenchmarkEntryPoint::class.java)
        check(graph.providers().getProviders().first().isEmpty())
        val preferences = graph.preferences()
        val automaticSync = preferences.automaticSyncConfiguration.first().defaults
        val originalTheme = preferences.appTheme.first()
        val originalGrouping = preferences.vodDuplicateHandlingMode.first()
        val directory = File(app.getExternalFilesDir(null), "vod-grouping").apply { mkdirs() }
        val device = UiDevice.getInstance(instrumentation)
        var providerId: Long? = null
        try {
            preferences.setAutomaticSyncSettings(null, automaticSync.copy(enabled = false))
            preferences.setVodDuplicateHandlingMode(VodDuplicateHandlingMode.GROUPED)
            val provider = graph.providers().addProvider(LegacyProvider(
                name = "VOD grouping fixture",
                type = ProviderType.XTREAM_CODES,
                serverUrl = "http://127.0.0.1:1",
                username = "fixture", password = "fixture",
                isActive = true, epgSyncMode = ProviderEpgSyncMode.BACKGROUND, guideSourcePolicy = com.streamvault.domain.model.GuideSourcePolicy.EXTERNAL_ONLY,
            ))
            check(provider is Result.Success)
            val id = provider.data
            providerId = id
            val db = graph.database()
            val hydratedAt = System.currentTimeMillis()
            // The Movies and Series home screens build their shelves from categories.
            db.categoryDao().insertAll(listOf(
                CategoryEntity(categoryId = MOVIE_CATEGORY, name = "Fixture movies", type = ContentType.MOVIE, providerId = id),
                CategoryEntity(categoryId = SERIES_CATEGORY, name = "Fixture series", type = ContentType.SERIES, providerId = id)
            ))
            val movies = listOf("EN - Temple Grandin (2010)", "AR-SUBS - Temple Grandin (2010)", "NF - Temple Grandin")
                .mapIndexed { i, name ->
                    db.movieDao().insert(MovieEntity(
                        name = name, streamId = i + 1L, providerId = id, tmdbId = 33602L, categoryId = MOVIE_CATEGORY,
                        containerExtension = "mp4", detailHydratedAt = hydratedAt,
                        // Newest first puts the fillers between the copies, so browse must group across them.
                        addedAt = if (i == 0) 250L else 2L - i
                    ))
                }
            db.movieDao().insertAll(List(FILLERS) { i ->
                MovieEntity(name = "Fixture film $i (2020)", streamId = 100L + i, providerId = id, categoryId = MOVIE_CATEGORY,
                    containerExtension = "mp4", detailHydratedAt = hydratedAt, addedAt = 100L + i)
            })
            val series = listOf("EN - Russian Doll (US)", "AR-SUBS - Russian Doll")
                .mapIndexed { i, name ->
                    db.seriesDao().insert(SeriesEntity(name = name, seriesId = i + 20L, providerId = id, categoryId = SERIES_CATEGORY,
                        releaseDate = "2019-02-01", tmdbId = 84977L, detailHydratedAt = hydratedAt,
                        lastModified = if (i == 0) 250L else 1L))
                        .also { seriesId ->
                            val numbers = if (i == 0) 1..10 else 3..15
                            db.episodeDao().insertAll(numbers.map { episode ->
                                EpisodeEntity(title = "Fixture episode " + episode, providerId = id, seriesId = seriesId,
                                    episodeId = 100L * i + episode, seasonNumber = 1, episodeNumber = episode)
                            })
                        }
                }
            db.seriesDao().insertAll(List(FILLERS) { i ->
                SeriesEntity(name = "Fixture show $i", seriesId = 200L + i, providerId = id, categoryId = SERIES_CATEGORY,
                    releaseDate = "2020-01-01", detailHydratedAt = hydratedAt, lastModified = 100L + i)
            })
            for (theme in listOf(AppTheme.CLASSIC_BLUE, AppTheme.LIGHT, AppTheme.AMOLED_BLACK)) {
                preferences.setAppTheme(theme)
                for ((screen, destination, readyText, openText) in listOf(
                    Screen("search", AppDestination.Search("Temple Grandin"), "Temple Grandin"),
                    Screen("movie_detail", AppDestination.MovieDetail(movies.first()), "Arabic subtitles"),
                    Screen("series_detail", AppDestination.SeriesDetail(series.first()), "Russian Doll"),
                    Screen("movies_browse", AppDestination.Movies, "Temple Grandin", "Browse Full Movie Library"),
                    Screen("series_browse", AppDestination.Series, "Russian Doll", "Browse Full Series Library"),
                )) {
                    val intent = Intent(app, MainActivity::class.java)
                        .putExtra(MainActivity.EXTRA_EXTERNAL_DESTINATION, destination)
                    ActivityScenario.launch<MainActivity>(intent).use {
                        if (openText != null) {
                            val entry = device.wait(Until.findObject(By.textContains(openText)), 20_000)
                            if (entry == null) {
                                device.dumpWindowHierarchy(File(directory, theme.storageValue + "_" + screen + "_missing_entry.xml"))
                                device.takeScreenshot(File(directory, theme.storageValue + "_" + screen + "_missing_entry.png"))
                            }
                            checkNotNull(entry) { "Missing " + openText + " on " + screen }
                            // A touch tap does not activate TV chips, and initial focus varies (a featured
                            // title may take it), so run the chip's click action through accessibility.
                            // Compose does not implement findAccessibilityNodeInfosByText, so walk the tree.
                            val automation = instrumentation.uiAutomation
                            fun nodes(root: AccessibilityNodeInfo): Sequence<AccessibilityNodeInfo> = sequence {
                                yield(root)
                                for (i in 0 until root.childCount) root.getChild(i)?.let { yieldAll(nodes(it)) }
                            }
                            val node = automation.windows.mapNotNull { it.root }.asSequence()
                                .flatMap(::nodes)
                                .firstOrNull { it.text?.contains(openText) == true }
                                ?.let { found -> generateSequence(found) { it.parent }.firstOrNull { it.isClickable } }
                            check(node?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true) {
                                "Could not activate " + openText + " on " + screen
                            }
                            val shelf = if (screen == "movies_browse") "Newest Movies" else "Recently Updated"
                            device.wait(Until.gone(By.text(shelf)), 10_000)
                            check(!device.hasObject(By.text(shelf))) { "Full library did not open on " + screen }
                        }
                        check(device.wait(Until.hasObject(By.textContains(readyText)), 20_000)) {
                            "Missing " + readyText + " on " + screen
                        }
                        val stem = theme.storageValue + "_" + screen
                        if (openText != null) {
                            device.waitForIdle()
                            SystemClock.sleep(1_500)
                            device.dumpWindowHierarchy(File(directory, stem + "_hierarchy.xml"))
                            // FILLERS is small enough that the first row holds every tile even if the copies
                            // were not grouped (the D-pad and touch sent by the test do not scroll the grid).
                            val fillerPrefix = if (screen == "movies_browse") "Fixture film" else "Fixture show"
                            val grouped = device.findObjects(By.textContains(readyText)).mapNotNullTo(mutableSetOf()) { it.text }
                            val fillers = device.findObjects(By.textContains(fillerPrefix)).mapNotNullTo(mutableSetOf()) { it.text }
                            File(directory, stem + "_counts.txt").writeText(
                                (grouped + fillers).sorted().joinToString("\n", postfix = "\n")
                            )
                            check(grouped.size == 1 && fillers.size == FILLERS) {
                                "Expected one " + readyText + " tile and " + FILLERS + " fillers on " + screen +
                                    ": " + grouped + " / " + fillers.size
                            }
                        }
                        if (screen == "series_detail") {
                            SystemClock.sleep(2_500)
                            check(device.wait(Until.hasObject(By.textContains("15 left to finish")), 8_000)) {
                                "Grouped episode count was not visible for " + screen
                            }
                            device.dumpWindowHierarchy(File(directory, stem + "_hierarchy.xml"))
                        }
                        device.waitForIdle()
                        check(device.takeScreenshot(File(directory, stem + "_default.png")))
                        val captured = mutableSetOf<String>()
                        repeat(18) { index ->
                            device.pressKeyCode(if (index % 3 == 0) KeyEvent.KEYCODE_DPAD_DOWN else KeyEvent.KEYCODE_DPAD_RIGHT)
                            device.waitForIdle(250)
                            val focused = device.findObject(By.focused(true))
                            val label = runCatching { focused?.text ?: focused?.contentDescription }.getOrNull()
                            if (!label.isNullOrBlank() && captured.add(label)) {
                                check(device.takeScreenshot(File(directory, stem + "_focus_" + (index + 1) + ".png")))
                            } else {
                                check(device.takeScreenshot(File(directory, stem + "_focus_" + (index + 1) + ".png")))
                            }
                        }
                        File(directory, stem + "_focus.txt").writeText(captured.joinToString("\n"))
                    }
                }
            }
        } finally {
            providerId?.let { graph.providers().deleteProvider(it) }
            preferences.setAppTheme(originalTheme)
            preferences.setVodDuplicateHandlingMode(originalGrouping)
            preferences.setAutomaticSyncSettings(null, automaticSync)
        }
    }

    private data class Screen(
        val name: String,
        val destination: AppDestination,
        val readyText: String,
        val openText: String? = null
    )

    private companion object {
        // Copies plus fillers must fit in one grid row (6 tiles at 1920x1080).
        const val FILLERS = 3
        const val MOVIE_CATEGORY = 9001L
        const val SERIES_CATEGORY = 9002L
    }
}
