package com.streamvault.app.tv

import android.content.ContentResolver
import android.content.ContentValues
import android.content.Intent
import android.content.Context
import android.content.pm.PackageManager
import android.database.Cursor
import android.net.Uri
import android.os.Build
import android.provider.BaseColumns
import com.google.common.truth.Truth.assertThat
import com.streamvault.app.R
import com.streamvault.app.navigation.ExternalItemLinkCodec
import com.streamvault.core.navigation.ExternalItemAction
import com.streamvault.core.navigation.ExternalItemType
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.PlaybackHistory
import com.streamvault.domain.repository.PlaybackHistoryRepository
import com.streamvault.domain.repository.ProviderRepository
import kotlinx.coroutines.test.runTest
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.argumentCaptor
import org.mockito.kotlin.doAnswer
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.times
import org.mockito.kotlin.verify
import org.mockito.kotlin.verifyNoInteractions
import org.mockito.kotlin.whenever
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.O])
class WatchNextManagerTest {

    @Test
    fun selectWatchNextHistoryEntries_keepsOnlyActiveProviderRows() {
        val rows = selectWatchNextHistoryEntries(
            activeProviderId = 1L,
            historyEntries = listOf(
                history(contentId = 10L, providerId = 1L, lastWatchedAt = 300L),
                history(contentId = 11L, providerId = 2L, lastWatchedAt = 400L),
                history(contentId = 12L, providerId = 1L, lastWatchedAt = 200L)
            )
        )

        assertThat(rows.map { it.providerId }).containsExactly(1L, 1L)
        assertThat(rows.map { it.contentId }).containsExactly(10L, 12L).inOrder()
    }

    @Test
    fun selectWatchNextHistoryEntries_returnsEmptyWithoutActiveProvider() {
        val rows = selectWatchNextHistoryEntries(
            activeProviderId = null,
            historyEntries = listOf(history(contentId = 10L, providerId = 1L, lastWatchedAt = 300L))
        )

        assertThat(rows).isEmpty()
    }

    @Test
    fun `incremental progress updates the matching platform row only`() = runTest {
        val context = mock<Context>()
        val resolver = mock<ContentResolver>()
        val packageManager = mock<PackageManager>()
        val cursor = mock<Cursor>()
        whenever(context.contentResolver).thenReturn(resolver)
        whenever(context.packageManager).thenReturn(packageManager)
        whenever(context.packageName).thenReturn("com.streamvault.app")
        whenever(context.getString(R.string.saved_preset_watch_next)).thenReturn("Continue watching")
        whenever(packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK)).thenReturn(true)
        whenever(resolver.query(any(), any(), anyOrNull(), anyOrNull(), anyOrNull())).thenReturn(cursor)
        whenever(cursor.getColumnIndexOrThrow(BaseColumns._ID)).thenReturn(0)
        whenever(cursor.getColumnIndexOrThrow("internal_provider_id")).thenReturn(1)
        whenever(cursor.getColumnIndex("last_engagement_time_utc_millis")).thenReturn(2)
        whenever(cursor.moveToNext()).thenReturn(true, false)
        whenever(cursor.getString(1)).thenReturn("5:SERIES_EPISODE:10")
        whenever(cursor.getLong(0)).thenReturn(101L)
        whenever(cursor.getLong(2)).thenReturn(1_000L)

        val manager = WatchNextManager(
            context = context,
            playbackHistoryRepository = mock<PlaybackHistoryRepository>(),
            providerRepository = activeProvider(5L),
            stremioHistory = mock { whenever(it.observeHistory()).thenReturn(kotlinx.coroutines.flow.flowOf(emptyList())) },
            stremioAddons = mock { whenever(it.observeAddons()).thenReturn(kotlinx.coroutines.flow.flowOf(emptyList())) },
            preferences = mock { whenever(it.hideStremioAddons).thenReturn(kotlinx.coroutines.flow.flowOf(false)) },
            parental = com.streamvault.feature.stremio.presentation.NoopStremioCatalogParentalAccess,
            parentalGate = allowAllGate()
        )
        val history = history(contentId = 10L, providerId = 5L, lastWatchedAt = 2_000L)

        manager.updateWatchNextProgress(history)

        val uriCaptor = argumentCaptor<Uri>()
        val valuesCaptor = argumentCaptor<ContentValues>()
        verify(resolver).update(
            uriCaptor.capture(),
            valuesCaptor.capture(),
            anyOrNull(),
            anyOrNull()
        )
        assertThat(uriCaptor.firstValue.lastPathSegment).isEqualTo("101")
        val publishedUri = valuesCaptor.firstValue.getAsString("intent_uri")
        val restoredIntent = Intent.parseUri(publishedUri, Intent.URI_INTENT_SCHEME)
        val link = ExternalItemLinkCodec.decode(requireNotNull(restoredIntent.data))
        assertThat(link?.type).isEqualTo(ExternalItemType.EPISODE)
        assertThat(link?.id).isEqualTo(10L)
        assertThat(link?.providerId).isEqualTo(5L)
        assertThat(link?.action).isEqualTo(ExternalItemAction.RESUME)
        assertThat(publishedUri).doesNotContain(history.streamUrl)
    }

    @Test
    fun `a stop at the start of a watched title leaves the launcher alone`() = runTest {
        val context = mock<Context>()
        val resolver = mock<ContentResolver>()
        val packageManager = mock<PackageManager>()
        whenever(context.contentResolver).thenReturn(resolver)
        whenever(context.packageManager).thenReturn(packageManager)
        whenever(packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK)).thenReturn(true)
        val stored = history(contentId = 10L, providerId = 5L, lastWatchedAt = 1_000L)
            .copy(watchedStatus = com.streamvault.domain.model.PlaybackWatchedStatus.COMPLETED_AUTO)
        val repository = mock<PlaybackHistoryRepository>()
        whenever(repository.getPlaybackHistory(10L, ContentType.SERIES_EPISODE, 5L)).thenReturn(stored)
        val manager = WatchNextManager(
            context = context,
            playbackHistoryRepository = repository,
            providerRepository = activeProvider(5L),
            stremioHistory = mock { whenever(it.observeHistory()).thenReturn(kotlinx.coroutines.flow.flowOf(emptyList())) },
            stremioAddons = mock { whenever(it.observeAddons()).thenReturn(kotlinx.coroutines.flow.flowOf(emptyList())) },
            preferences = mock { whenever(it.hideStremioAddons).thenReturn(kotlinx.coroutines.flow.flowOf(false)) },
            parental = com.streamvault.feature.stremio.presentation.NoopStremioCatalogParentalAccess,
            parentalGate = allowAllGate()
        )

        manager.updateWatchNextProgress(history(contentId = 10L, providerId = 5L, lastWatchedAt = 2_000L))

        verifyNoInteractions(resolver)
    }

    @Test
    fun `two hours of thirty second progress stays within one row update per window`() = runTest {
        val context = mock<Context>()
        val resolver = mock<ContentResolver>()
        val packageManager = mock<PackageManager>()
        val cursor = mock<Cursor>()
        var cursorRowsRead = 0
        whenever(context.contentResolver).thenReturn(resolver)
        whenever(context.packageManager).thenReturn(packageManager)
        whenever(context.packageName).thenReturn("com.streamvault.app")
        whenever(context.getString(R.string.saved_preset_watch_next)).thenReturn("Continue watching")
        whenever(packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK)).thenReturn(true)
        whenever(resolver.query(any(), any(), anyOrNull(), anyOrNull(), anyOrNull())).thenAnswer {
            cursorRowsRead = 0
            cursor
        }
        whenever(cursor.getColumnIndexOrThrow(BaseColumns._ID)).thenReturn(0)
        whenever(cursor.getColumnIndexOrThrow("internal_provider_id")).thenReturn(1)
        whenever(cursor.getColumnIndex("last_engagement_time_utc_millis")).thenReturn(2)
        whenever(cursor.moveToNext()).thenAnswer { cursorRowsRead++ == 0 }
        whenever(cursor.getString(1)).thenReturn("5:SERIES_EPISODE:10")
        whenever(cursor.getLong(0)).thenReturn(101L)
        whenever(cursor.getLong(2)).thenReturn(1_000L)

        val manager = WatchNextManager(
            context = context,
            playbackHistoryRepository = mock<PlaybackHistoryRepository>(),
            providerRepository = activeProvider(5L),
            stremioHistory = mock { whenever(it.observeHistory()).thenReturn(kotlinx.coroutines.flow.flowOf(emptyList())) },
            stremioAddons = mock { whenever(it.observeAddons()).thenReturn(kotlinx.coroutines.flow.flowOf(emptyList())) },
            preferences = mock { whenever(it.hideStremioAddons).thenReturn(kotlinx.coroutines.flow.flowOf(false)) },
            parental = com.streamvault.feature.stremio.presentation.NoopStremioCatalogParentalAccess,
            parentalGate = allowAllGate()
        )

        repeat(240) { index ->
            manager.updateWatchNextProgress(
                history(
                    contentId = 10L,
                    providerId = 5L,
                    lastWatchedAt = 2_000L + index * 30_000L
                )
            )
        }

        verify(resolver, times(240)).query(any(), any(), anyOrNull(), anyOrNull(), anyOrNull())
        verify(resolver, times(240)).update(any(), any(), anyOrNull(), anyOrNull())
        verify(resolver, never()).insert(any(), any())
    }

    @Test
    fun `progress for a protected title removes its row instead of publishing it`() = runTest {
        val context = mock<Context>()
        val resolver = mock<ContentResolver>()
        val packageManager = mock<PackageManager>()
        val cursor = mock<Cursor>()
        whenever(context.contentResolver).thenReturn(resolver)
        whenever(context.packageManager).thenReturn(packageManager)
        whenever(context.packageName).thenReturn("com.streamvault.app")
        whenever(packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK)).thenReturn(true)
        whenever(resolver.query(any(), any(), anyOrNull(), anyOrNull(), anyOrNull())).thenReturn(cursor)
        whenever(cursor.getColumnIndexOrThrow(BaseColumns._ID)).thenReturn(0)
        whenever(cursor.getColumnIndexOrThrow("internal_provider_id")).thenReturn(1)
        whenever(cursor.getColumnIndex("last_engagement_time_utc_millis")).thenReturn(2)
        whenever(cursor.moveToNext()).thenReturn(true, false)
        whenever(cursor.getString(1)).thenReturn("5:SERIES_EPISODE:10")
        whenever(cursor.getLong(0)).thenReturn(101L)
        whenever(cursor.getLong(2)).thenReturn(1_000L)
        val gate = mock<TvSurfaceParentalGate> { onBlocking { allowsHistory(any()) } doReturn false }

        val manager = WatchNextManager(
            context = context,
            playbackHistoryRepository = mock<PlaybackHistoryRepository>(),
            providerRepository = activeProvider(5L),
            stremioHistory = mock { whenever(it.observeHistory()).thenReturn(kotlinx.coroutines.flow.flowOf(emptyList())) },
            stremioAddons = mock { whenever(it.observeAddons()).thenReturn(kotlinx.coroutines.flow.flowOf(emptyList())) },
            preferences = mock { whenever(it.hideStremioAddons).thenReturn(kotlinx.coroutines.flow.flowOf(false)) },
            parental = com.streamvault.feature.stremio.presentation.NoopStremioCatalogParentalAccess,
            parentalGate = gate
        )

        manager.updateWatchNextProgress(history(contentId = 10L, providerId = 5L, lastWatchedAt = 2_000L))

        verify(resolver).delete(any(), anyOrNull(), anyOrNull())
        verify(resolver, never()).update(any(), any(), anyOrNull(), anyOrNull())
        verify(resolver, never()).insert(any(), any())
    }

    private fun activeProvider(id: Long?): ProviderRepository = mock {
        whenever(it.getActiveProvider()).thenReturn(
            kotlinx.coroutines.flow.flowOf(id?.let { providerId ->
                com.streamvault.domain.model.LegacyProvider(
                    providerId, "TV", com.streamvault.domain.model.ProviderType.XTREAM_CODES, "https://provider.example"
                )
            })
        )
    }

    @Test
    fun `progress for a non-active provider is not published`() = runTest {
        val context = mock<Context>()
        val resolver = mock<ContentResolver>()
        val packageManager = mock<PackageManager>()
        val cursor = mock<Cursor>()
        whenever(context.contentResolver).thenReturn(resolver)
        whenever(context.packageManager).thenReturn(packageManager)
        whenever(context.packageName).thenReturn("com.streamvault.app")
        whenever(packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK)).thenReturn(true)
        whenever(resolver.query(any(), any(), anyOrNull(), anyOrNull(), anyOrNull())).thenReturn(cursor)

        val manager = WatchNextManager(
            context = context,
            playbackHistoryRepository = mock<PlaybackHistoryRepository>(),
            providerRepository = activeProvider(9L),
            stremioHistory = mock { whenever(it.observeHistory()).thenReturn(kotlinx.coroutines.flow.flowOf(emptyList())) },
            stremioAddons = mock { whenever(it.observeAddons()).thenReturn(kotlinx.coroutines.flow.flowOf(emptyList())) },
            preferences = mock { whenever(it.hideStremioAddons).thenReturn(kotlinx.coroutines.flow.flowOf(false)) },
            parental = com.streamvault.feature.stremio.presentation.NoopStremioCatalogParentalAccess,
            parentalGate = allowAllGate()
        )

        manager.updateWatchNextProgress(history(contentId = 10L, providerId = 5L, lastWatchedAt = 2_000L))

        verify(resolver, never()).insert(any(), any())
        verify(resolver, never()).update(any(), any(), anyOrNull(), anyOrNull())
    }

    @Test
    fun `a series gets one card from its latest episode and none once that one is finished`() = runTest {
        val older = history(contentId = 2L, providerId = 5L, lastWatchedAt = 100L).copy(seriesId = 7L)
        val latest = history(contentId = 3L, providerId = 5L, lastWatchedAt = 200L).copy(seriesId = 7L)
        val repository = mock<PlaybackHistoryRepository>()
        val gate = mock<TvSurfaceParentalGate> {
            onBlocking { filterHistory(any(), any()) } doAnswer { it.getArgument(1) }
        }
        val manager = WatchNextManager(
            context = mock(),
            playbackHistoryRepository = repository,
            providerRepository = activeProvider(5L),
            stremioHistory = mock(),
            stremioAddons = mock(),
            preferences = mock(),
            parental = com.streamvault.feature.stremio.presentation.NoopStremioCatalogParentalAccess,
            parentalGate = gate
        )
        whenever(repository.getContinueWatchingCandidates(any(), any()))
            .thenReturn(kotlinx.coroutines.flow.flowOf(listOf(latest, older)))

        assertThat(manager.loadWatchNextHistory(5L).map { it.contentId }).containsExactly(3L)

        whenever(repository.getContinueWatchingCandidates(any(), any()))
            .thenReturn(kotlinx.coroutines.flow.flowOf(listOf(latest.copy(resumePositionMs = 10_000L), older)))
        assertThat(manager.loadWatchNextHistory(5L)).isEmpty()
    }

    @Test
    fun `a card the viewer removed is deleted and returns only after newer playback`() = runTest {
        val real = org.robolectric.RuntimeEnvironment.getApplication()
        val context = mock<Context>()
        val resolver = mock<ContentResolver>()
        val packageManager = mock<PackageManager>()
        val cursor = mock<Cursor>()
        var rowsRead = 0
        var rowExists = true
        whenever(context.contentResolver).thenReturn(resolver)
        whenever(context.packageManager).thenReturn(packageManager)
        whenever(context.packageName).thenReturn("com.streamvault.app")
        whenever(context.getString(R.string.saved_preset_watch_next)).thenReturn("Continue watching")
        whenever(context.getSharedPreferences(any(), any()))
            .thenReturn(real.getSharedPreferences("dismissed-test", Context.MODE_PRIVATE))
        whenever(packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK)).thenReturn(true)
        whenever(resolver.query(any(), any(), anyOrNull(), anyOrNull(), anyOrNull())).thenAnswer {
            rowsRead = 0
            cursor
        }
        whenever(cursor.getColumnIndexOrThrow(BaseColumns._ID)).thenReturn(0)
        whenever(cursor.getColumnIndexOrThrow("internal_provider_id")).thenReturn(1)
        whenever(cursor.getColumnIndex("browsable")).thenReturn(3)
        whenever(cursor.moveToNext()).thenAnswer { rowExists && rowsRead++ == 0 }
        whenever(cursor.getString(1)).thenReturn("5:SERIES_EPISODE:10")
        whenever(cursor.getString(3)).thenReturn("0")
        whenever(cursor.getLong(0)).thenReturn(101L)
        val manager = WatchNextManager(
            context = context,
            playbackHistoryRepository = mock<PlaybackHistoryRepository>(),
            providerRepository = activeProvider(5L),
            stremioHistory = mock(),
            stremioAddons = mock(),
            preferences = mock(),
            parental = com.streamvault.feature.stremio.presentation.NoopStremioCatalogParentalAccess,
            parentalGate = allowAllGate()
        )

        manager.updateWatchNextProgress(history(contentId = 10L, providerId = 5L, lastWatchedAt = 2_000L))

        verify(resolver).delete(any(), anyOrNull(), anyOrNull())
        verify(resolver, never()).update(any(), any(), anyOrNull(), anyOrNull())
        verify(resolver, never()).insert(any(), any())

        rowExists = false
        manager.updateWatchNextProgress(
            history(contentId = 10L, providerId = 5L, lastWatchedAt = System.currentTimeMillis() + 60_000L)
        )

        verify(resolver).insert(any(), any())
    }

    private fun allowAllGate(): TvSurfaceParentalGate = mock {
        onBlocking { allowsHistory(any()) } doReturn true
    }

    private fun history(contentId: Long, providerId: Long, lastWatchedAt: Long): PlaybackHistory = PlaybackHistory(
        contentId = contentId,
        contentType = ContentType.SERIES_EPISODE,
        providerId = providerId,
        title = "Episode $contentId",
        streamUrl = "https://example.com/$contentId.m3u8",
        resumePositionMs = 1_000L,
        totalDurationMs = 10_000L,
        lastWatchedAt = lastWatchedAt
    )
}
