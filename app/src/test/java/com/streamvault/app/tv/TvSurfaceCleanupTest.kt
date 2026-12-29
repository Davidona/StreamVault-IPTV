package com.streamvault.app.tv

import android.content.Context
import android.content.pm.PackageManager
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.inOrder
import org.mockito.kotlin.mock
import org.mockito.kotlin.times
import org.mockito.kotlin.verify
import org.mockito.kotlin.verifyNoInteractions
import org.mockito.kotlin.whenever
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf

@RunWith(RobolectricTestRunner::class)
class TvSurfaceCleanupTest {
    private val context: Context = RuntimeEnvironment.getApplication()
    private var tvInputRefreshes = 0
    private val launcherRows = mock<LauncherRecommendationsManager>()
    private val watchNext = mock<WatchNextManager>()

    private fun cleanup(television: Boolean = true): TvSurfaceCleanup {
        shadowOf(context.packageManager).setSystemFeature(PackageManager.FEATURE_LEANBACK, television)
        return TvSurfaceCleanup(context, launcherRows, watchNext) { tvInputRefreshes++ }
    }

    private fun storedVersion() = context.getSharedPreferences(TvSurfaceCleanup.PREFERENCES, Context.MODE_PRIVATE)
        .getInt(TvSurfaceCleanup.KEY_FILTER_VERSION, 0)

    @Test
    fun `old cards are removed before new ones are written and only once`() = runTest {
        val cleanup = cleanup()

        cleanup.runIfFilterChanged()
        cleanup.runIfFilterChanged()

        inOrder(launcherRows, watchNext) {
            verify(launcherRows).clearPublishedPrograms()
            verify(launcherRows).refreshRecommendations(force = true)
            verify(watchNext).refreshWatchNext()
        }
        verify(launcherRows, times(1)).clearPublishedPrograms()
        assertThat(tvInputRefreshes).isEqualTo(1)
        assertThat(storedVersion()).isEqualTo(TvSurfaceCleanup.FILTER_VERSION)
    }

    @Test
    fun `a failed clean-up is repeated at the next start`() = runTest {
        whenever(launcherRows.clearPublishedPrograms()).thenThrow(IllegalStateException("provider busy"))

        runCatching { cleanup().runIfFilterChanged() }

        assertThat(storedVersion()).isEqualTo(0)
    }

    @Test
    fun `nothing happens on a phone`() = runTest {
        cleanup(television = false).runIfFilterChanged()

        verifyNoInteractions(launcherRows, watchNext)
    }
}
