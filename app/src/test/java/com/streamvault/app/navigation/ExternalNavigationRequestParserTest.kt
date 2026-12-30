package com.streamvault.app.navigation

import android.app.SearchManager
import android.content.ComponentName
import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import android.content.Intent
import android.net.Uri
import android.content.pm.PackageManager
import android.speech.RecognizerIntent
import com.google.common.truth.Truth.assertThat
import com.streamvault.app.MainActivity
import com.streamvault.core.navigation.AppDestination
import com.streamvault.core.navigation.ExternalNavigationRequest
import com.streamvault.core.navigation.PlayerNavigationRequest
import java.io.File
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class ExternalNavigationRequestParserTest {
    private val context = RuntimeEnvironment.getApplication()
    private val parser = ExternalNavigationRequestParser(context)

    @Test
    fun stremioWatchNextIntentPreservesExactRoute() {
        val route = "addons/item/7/series/series%3A1?name=Show&replayVideoId=series%3A1%3A2&replayRequiresOrigin=true"
        assertThat(parser.parse(Intent().putExtra("com.streamvault.app.extra.STREMIO_ITEM", route)))
            .isEqualTo(ExternalNavigationRequest.StremioItem(route))
    }

    @Test
    fun malformedStremioWatchNextIntentFallsBackHome() {
        listOf(
            "player/1",
            "addons/item/bad/series/id",
            "addons/item/0/series/id",
            "addons/item/7/series/",
            "addons/item/7/series/id",
            "addons/item/7/series/id?poster=x",
            "addons/item/7/series/id?name=Show&replayRequiresOrigin=maybe"
        ).forEach { route ->
            assertThat(parser.parse(Intent().putExtra("com.streamvault.app.extra.STREMIO_ITEM", route)))
                .isEqualTo(ExternalNavigationRequest.Destination(AppDestination.Home))
        }
    }

    @Test
    fun searchIntentBecomesTypedSearchRequest() {
        val intent = Intent(Intent.ACTION_SEARCH)
            .putExtra(SearchManager.QUERY, " sports ")

        assertThat(parser.parse(intent))
            .isEqualTo(ExternalNavigationRequest.Search("sports"))
    }

    @Test
    fun malformedLegacyRouteFallsBackHome() {
        val intent = Intent().putExtra(MainActivity.EXTRA_EXTERNAL_ROUTE, "bad/route")

        assertThat(parser.parse(intent)).isEqualTo(
            ExternalNavigationRequest.Destination(AppDestination.Home)
        )
    }

    @Test
    fun downloadsLegacyRouteOpensDownloads() {
        val intent = Intent().putExtra(MainActivity.EXTRA_EXTERNAL_ROUTE, "downloads")

        assertThat(parser.parse(intent)).isEqualTo(
            ExternalNavigationRequest.Destination(AppDestination.Downloads)
        )
    }

    @Test
    fun advertisedExternalRoutesAreAcceptedByTheLegacyParser() {
        @Suppress("DEPRECATION")
        val activityInfo = context.packageManager.getActivityInfo(
            ComponentName(context, MainActivity::class.java),
            PackageManager.GET_META_DATA
        )
        val routes = checkNotNull(activityInfo.metaData)
            .getString("com.streamvault.app.EXTERNAL_ROUTES")
            .orEmpty()
            .split(',')
            .map(String::trim)
            .filter(String::isNotEmpty)

        assertThat(routes).containsExactly("home", "plugins", "downloads").inOrder()
        routes.forEach { route ->
            assertThat(AppRouteCodec.decodeLegacyExternalRoute(route)).isNotNull()
        }
    }

    @Test
    fun playlistMimeWithContentUriBecomesImportRequest() {
        val uri = Uri.parse("content://example/playlist")
        val intent = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, "audio/x-mpegurl")

        assertThat(parser.parse(intent))
            .isEqualTo(ExternalNavigationRequest.ImportM3u(uri.toString()))
    }

    @Test
    fun playlistPathWithoutMimeBecomesImportRequest() {
        val uri = Uri.parse("file:///sdcard/playlist.m3u8")
        val intent = Intent(Intent.ACTION_VIEW).setData(uri)

        assertThat(parser.parse(intent))
            .isEqualTo(ExternalNavigationRequest.ImportM3u(uri.toString()))
    }

    @Test
    fun backupJsonStreamBecomesImportRequest() {
        val uri = Uri.parse("content://example/backup.json")
        val intent = Intent(Intent.ACTION_SEND)
            .setType("application/json")
            .putExtra(Intent.EXTRA_STREAM, uri)

        assertThat(parser.parse(intent))
            .isEqualTo(ExternalNavigationRequest.ImportBackup(uri.toString()))
    }

    @Test
    fun genericFileIsRoutedByNameAndContent() {
        Robolectric.setupContentProvider(FakeDocuments::class.java, FakeDocuments.AUTHORITY)
        fun open(document: String, type: String = "application/octet-stream"): ExternalNavigationRequest? {
            val uri = Uri.parse("content://${FakeDocuments.AUTHORITY}/$document")
            return parser.parse(Intent(Intent.ACTION_VIEW).setDataAndType(uri, type))
        }

        // The name says playlist although the URI does not.
        assertThat(open("named-playlist", "text/plain"))
            .isInstanceOf(ExternalNavigationRequest.ImportM3u::class.java)
        // No telling name: the first bytes decide.
        assertThat(open("opaque-playlist")).isInstanceOf(ExternalNavigationRequest.ImportM3u::class.java)
        assertThat(open("opaque-backup")).isInstanceOf(ExternalNavigationRequest.ImportBackup::class.java)
        assertThat(open("notes", "text/plain")).isEqualTo(ExternalNavigationRequest.UnsupportedFile)
    }

    @Test
    fun playerExtraTakesPrecedence() {
        val request = PlayerNavigationRequest(
            streamUrl = "https://example.com/live.m3u8",
            title = "News"
        )
        val intent = Intent(Intent.ACTION_VIEW)
            .putExtra(MainActivity.EXTRA_PLAYER_REQUEST, request)
            .putExtra(MainActivity.EXTRA_EXTERNAL_ROUTE, "home")

        assertThat(parser.parse(intent))
            .isEqualTo(ExternalNavigationRequest.Player(request))
    }

    @Test
    fun typedDestinationExtraBecomesDestinationRequest() {
        val intent = Intent()
            .putExtra(
                MainActivity.EXTRA_EXTERNAL_DESTINATION,
                AppDestination.Settings(backupUri = "content://example/backup.json")
            )

        assertThat(parser.parse(intent)).isEqualTo(
            ExternalNavigationRequest.Destination(
                AppDestination.Settings(backupUri = "content://example/backup.json")
            )
        )
    }

    @Test
    fun genericViewFallsBackHome() {
        val intent = Intent(Intent.ACTION_VIEW)
            .setData(Uri.parse("https://example.com/watch/42"))

        assertThat(parser.parse(intent)).isEqualTo(
            ExternalNavigationRequest.Destination(AppDestination.Home)
        )
    }

    @Test
    fun blankSearchAssistantAndVoiceQueriesProduceNoRequest() {
        assertThat(
            parser.parse(Intent(Intent.ACTION_SEARCH).putExtra(SearchManager.QUERY, "  "))
        ).isNull()
        assertThat(
            parser.parse(Intent(Intent.ACTION_ASSIST).putExtra(SearchManager.QUERY, ""))
        ).isNull()
        assertThat(
            parser.parse(
                Intent(RecognizerIntent.ACTION_VOICE_SEARCH_HANDS_FREE)
                    .putStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS, arrayListOf(" "))
            )
        ).isNull()
    }

    @Test
    fun malformedSerializableExtraFallsBackHomeInsteadOfThrowing() {
        val intent = object : Intent() {
            override fun getStringExtra(name: String?): String? =
                throw android.os.BadParcelableException("unknown class")
        }
        assertThat(parser.parse(intent))
            .isEqualTo(ExternalNavigationRequest.Destination(AppDestination.Home))
    }

    @Test
    fun launchIntentIsHandledOnlyForFreshInstancesNotFromRecents() {
        assertThat(shouldHandleLaunchIntent(isRestoredInstance = false, intentFlags = 0)).isTrue()
        assertThat(shouldHandleLaunchIntent(isRestoredInstance = true, intentFlags = 0)).isFalse()
        assertThat(
            shouldHandleLaunchIntent(
                isRestoredInstance = false,
                intentFlags = Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY or Intent.FLAG_ACTIVITY_NEW_TASK
            )
        ).isFalse()
    }
}

/** A document provider whose URIs carry no file name, like many file managers. */
class FakeDocuments : ContentProvider() {
    private val documents = mapOf(
        "named-playlist" to ("list.M3U" to "http://example.test/one.ts"),
        "opaque-playlist" to ("download" to "\uFEFF#EXTM3U\n"),
        "opaque-backup" to ("download" to "  {\"version\": 1}"),
        "notes" to ("notes.txt" to "milk, bread")
    )

    override fun onCreate() = true

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?
    ): Cursor = MatrixCursor(arrayOf(OpenableColumns.DISPLAY_NAME)).apply {
        addRow(arrayOf(documents.getValue(uri.lastPathSegment!!).first))
    }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        val file = File(context!!.cacheDir, uri.lastPathSegment!!)
        file.writeText(documents.getValue(uri.lastPathSegment!!).second)
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    }

    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) = 0

    companion object {
        const val AUTHORITY = "fake.documents"
    }
}
