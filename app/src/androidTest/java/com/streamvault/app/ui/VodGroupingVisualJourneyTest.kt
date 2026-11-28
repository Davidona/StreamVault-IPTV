package com.streamvault.app.ui

import android.app.Application
import android.content.Intent
import android.os.SystemClock
import android.view.KeyEvent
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
import com.streamvault.data.local.entity.EpisodeEntity
import com.streamvault.data.local.entity.MovieEntity
import com.streamvault.data.local.entity.SeriesEntity
import com.streamvault.domain.model.AppTheme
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
                isActive = true, epgSyncMode = ProviderEpgSyncMode.SKIP,
            ))
            check(provider is Result.Success)
            val id = provider.data
            providerId = id
            val db = graph.database()
            val hydratedAt = System.currentTimeMillis()
            val movies = listOf("EN - Temple Grandin (2010)", "AR-SUBS - Temple Grandin (2010)", "NF - Temple Grandin")
                .mapIndexed { i, name ->
                    db.movieDao().insert(MovieEntity(
                        name = name, streamId = i + 1L, providerId = id, tmdbId = 33602L,
                        containerExtension = "mp4", detailHydratedAt = hydratedAt, addedAt = 250L - i
                    ))
                }
            val series = listOf("EN - Russian Doll (US)", "AR-SUBS - Russian Doll")
                .mapIndexed { i, name ->
                    db.seriesDao().insert(SeriesEntity(name = name, seriesId = i + 20L, providerId = id,
                        releaseDate = "2019-02-01", tmdbId = 84977L, detailHydratedAt = hydratedAt))
                        .also { seriesId ->
                            val numbers = if (i == 0) 1..10 else 3..15
                            db.episodeDao().insertAll(numbers.map { episode ->
                                EpisodeEntity(title = "Fixture episode " + episode, providerId = id, seriesId = seriesId,
                                    episodeId = 100L * i + episode, seasonNumber = 1, episodeNumber = episode)
                            })
                        }
                }
            for (theme in listOf(AppTheme.CLASSIC_BLUE, AppTheme.LIGHT, AppTheme.AMOLED_BLACK)) {
                preferences.setAppTheme(theme)
                for ((screen, destination, readyText) in listOf(
                    Triple("search", AppDestination.Search("Temple Grandin"), "Temple Grandin"),
                    Triple("movie_detail", AppDestination.MovieDetail(movies.first()), "Arabic subtitles"),
                    Triple("series_detail", AppDestination.SeriesDetail(series.first()), "Russian Doll"),
                )) {
                    val intent = Intent(app, MainActivity::class.java)
                        .putExtra(MainActivity.EXTRA_EXTERNAL_DESTINATION, destination)
                    ActivityScenario.launch<MainActivity>(intent).use {
                        check(device.wait(Until.hasObject(By.textContains(readyText)), 20_000)) {
                            "Missing " + readyText + " on " + screen
                        }
                        val stem = theme.storageValue + "_" + screen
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
}
