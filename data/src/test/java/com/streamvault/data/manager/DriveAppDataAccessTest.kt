package com.streamvault.data.manager

import android.accounts.Account
import android.content.Context
import android.os.Build
import com.google.android.gms.auth.api.signin.GoogleSignInAccount
import com.google.android.gms.common.api.Scope
import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.manager.BackupManager
import com.streamvault.domain.manager.DriveAuthState
import com.streamvault.domain.manager.DriveSyncError
import com.streamvault.domain.model.Result
import java.io.File
import java.io.IOException
import java.net.URLDecoder
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.O])
class DriveAppDataAccessTest {

    private lateinit var server: MockWebServer
    private lateinit var cacheDir: File
    private val context: Context = mock()
    private val backupManager: BackupManager = mock()

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        cacheDir = Files.createTempDirectory("drive-appdata-test").toFile()
        whenever(context.cacheDir).thenReturn(cacheDir)
    }

    @After
    fun tearDown() {
        server.shutdown()
        cacheDir.deleteRecursively()
    }

    @Test
    fun isSignedIn_trueWithFixedToken() {
        assertThat(manager().isSignedIn).isTrue()
    }

    @Test
    fun list_queriesAppDataFolderByPrefixAndFollowsPages() = runTest {
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """{"nextPageToken":"tok 2","files":[
                  {"id":"a","name":"streamvault_progress_a.json","modifiedTime":"2026-08-14T10:00:00.000Z","size":"12"}
                ]}""",
            ),
        )
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """{"files":[
                  {"id":"b","name":"streamvault_progress_b.json","modifiedTime":"2026-08-14T11:00:00Z","size":"34"},
                  {"id":"c","name":"other_streamvault_progress_c.json","size":"1"}
                ]}""",
            ),
        )

        val result = manager().withSession { it.list("streamvault_progress_") }

        assertThat(result).isInstanceOf(Result.Success::class.java)
        val files = (result as Result.Success).data
        assertThat(files.map { it.id }).containsExactly("a", "b").inOrder()
        assertThat(files[0].sizeBytes).isEqualTo(12L)
        assertThat(files[0].modifiedAtMs).isNotNull()
        val first = server.takeRequest()
        val firstPath = URLDecoder.decode(first.path!!, "UTF-8")
        assertThat(firstPath).contains("spaces=appDataFolder")
        assertThat(firstPath).contains("name contains 'streamvault_progress_'")
        assertThat(firstPath).contains("trashed = false")
        assertThat(firstPath).doesNotContain("pageToken")
        val second = server.takeRequest()
        assertThat(URLDecoder.decode(second.path!!, "UTF-8")).contains("pageToken=tok 2")
    }

    @Test
    fun list_escapesQuotesAndBackslashesInPrefix() = runTest {
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"files":[]}"""))

        manager().withSession { it.list("a'b\\c") }

        val path = URLDecoder.decode(server.takeRequest().path!!, "UTF-8")
        assertThat(path).contains("name contains 'a\\'b\\\\c'")
    }

    @Test
    fun download_returnsBytes() = runTest {
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"x":1}"""))

        val result = manager().withSession { it.download("file-1", 1024L) }

        assertThat((result as Result.Success).data.toString(Charsets.UTF_8)).isEqualTo("""{"x":1}""")
        val request = server.takeRequest()
        assertThat(request.method).isEqualTo("GET")
        assertThat(request.path).contains("/drive/v3/files/file-1?alt=media")
    }

    @Test
    fun download_overMaxBytesFails() = runTest {
        server.enqueue(MockResponse().setResponseCode(200).setBody("x".repeat(64)))

        val result = manager().withSession { it.download("file-1", 16L) }

        assertThat(result).isInstanceOf(Result.Error::class.java)
        assertThat((result as Result.Error).message).isEqualTo(DriveSyncError.PAYLOAD_TOO_LARGE)
    }

    @Test
    fun download_overMaxBytesThrowsIoExceptionInsideBlock() = runTest {
        server.enqueue(MockResponse().setResponseCode(200).setBody("x".repeat(64)))

        val result = manager().withSession {
            try {
                it.download("file-1", 16L)
                false
            } catch (io: IOException) {
                true
            }
        }

        assertThat((result as Result.Success).data).isTrue()
    }

    @Test
    fun upload_withoutExistingIdCreatesViaPostInAppDataFolder() = runTest {
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"id":"new-id"}"""))

        val result = manager().withSession {
            it.upload("streamvault_progress_a.json", null, """{"v":1}""".toByteArray())
        }

        assertThat((result as Result.Success).data).isEqualTo("new-id")
        val request = server.takeRequest()
        assertThat(request.method).isEqualTo("POST")
        assertThat(request.path).contains("/upload/drive/v3/files?uploadType=multipart")
        val body = request.body.readUtf8()
        assertThat(body).contains("\"name\":\"streamvault_progress_a.json\"")
        assertThat(body).contains("appDataFolder")
        assertThat(body).contains("""{"v":1}""")
        assertThat(server.requestCount).isEqualTo(1)
    }

    @Test
    fun upload_withExistingIdOverwritesViaPatch() = runTest {
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"id":"abc"}"""))

        val result = manager().withSession {
            it.upload("streamvault_progress_a.json", "abc", """{"v":2}""".toByteArray())
        }

        assertThat((result as Result.Success).data).isEqualTo("abc")
        val request = server.takeRequest()
        assertThat(request.method).isEqualTo("PATCH")
        assertThat(request.path).contains("/upload/drive/v3/files/abc?uploadType=multipart")
        val body = request.body.readUtf8()
        assertThat(body).doesNotContain("appDataFolder")
        assertThat(body).contains("""{"v":2}""")
    }

    @Test
    fun upload_createWithoutIdInResponseFails() = runTest {
        server.enqueue(MockResponse().setResponseCode(200).setBody("{}"))

        val result = manager().withSession { it.upload("n.json", null, "{}".toByteArray()) }

        assertThat(result).isInstanceOf(Result.Error::class.java)
        assertThat((result as Result.Error).message).isEqualTo(DriveSyncError.NETWORK)
    }

    @Test
    fun delete_sendsDeleteRequest() = runTest {
        server.enqueue(MockResponse().setResponseCode(204))

        val result = manager().withSession { it.delete("gone") }

        assertThat(result).isInstanceOf(Result.Success::class.java)
        val request = server.takeRequest()
        assertThat(request.method).isEqualTo("DELETE")
        assertThat(request.path).isEqualTo("/drive/v3/files/gone")
    }

    @Test
    fun serverError_isReportedAsNetworkAndNeverThrows() = runTest {
        server.enqueue(MockResponse().setResponseCode(500).setBody("{}"))

        val result = manager().withSession { it.list("p") }

        assertThat(result).isInstanceOf(Result.Error::class.java)
        assertThat((result as Result.Error).message).isEqualTo(DriveSyncError.NETWORK)
    }

    @Test
    fun fullDrive_isReportedAsStorageFull() = runTest {
        server.enqueue(
            MockResponse().setResponseCode(403).setBody("""{"error":{"errors":[{"reason":"storageQuotaExceeded"}]}}""")
        )

        val result = manager().withSession { it.list("p") }

        assertThat((result as Result.Error).message).isEqualTo(DriveSyncError.STORAGE_FULL)
    }

    @Test
    fun unauthorized_retriesOnceWithFreshToken() = runTest {
        server.enqueue(MockResponse().setResponseCode(401))
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"files":[]}"""))
        val tokens = FakeTokenClient(listOf("stale", "fresh"))
        val driveManager = authManager(tokens)

        val result = driveManager.withSession { it.list("p") }

        assertThat(result).isInstanceOf(Result.Success::class.java)
        assertThat(tokens.cleared).containsExactly("stale")
        assertThat(server.takeRequest().getHeader("Authorization")).isEqualTo("Bearer stale")
        assertThat(server.takeRequest().getHeader("Authorization")).isEqualTo("Bearer fresh")
        assertThat(driveManager.authState.value).isInstanceOf(DriveAuthState.SignedIn::class.java)
    }

    @Test
    fun persistentUnauthorized_setsNeedsConsent() = runTest {
        server.enqueue(MockResponse().setResponseCode(401))
        server.enqueue(MockResponse().setResponseCode(401))
        val driveManager = authManager(FakeTokenClient(listOf("t1", "t2")))

        val result = driveManager.withSession { it.list("p") }

        assertThat((result as Result.Error).message).isEqualTo(DriveSyncError.AUTH_FAILED)
        assertThat(server.requestCount).isEqualTo(2)
        assertThat(driveManager.authState.value).isInstanceOf(DriveAuthState.NeedsConsent::class.java)
    }

    @Test
    fun notSignedIn_returnsNotSignedInWithoutNetwork() = runTest {
        val driveManager = GoogleDriveBackupSyncManager(
            context = context,
            backupManager = backupManager,
            httpClient = okhttp3.OkHttpClient(),
            driveApiBaseUrl = server.url("/").toString(),
            fixedAccessToken = null,
            cachedAccountProvider = { null },
            tokenClient = FakeTokenClient(listOf("unused")),
        )

        assertThat(driveManager.isSignedIn).isFalse()
        val result = driveManager.withSession { it.list("p") }

        assertThat((result as Result.Error).message).isEqualTo(DriveSyncError.NOT_SIGNED_IN)
        assertThat(server.requestCount).isEqualTo(0)
    }

    @Test
    fun listBackups_neverReturnsProgressFiles() = runTest {
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """{"files":[
                  {"id":"p","name":"streamvault_progress_x.json","modifiedTime":"2026-08-14T12:00:00.000Z","size":"5"},
                  {"id":"b","name":"streamvault_backup_bundle_20260814_100000_000.json","modifiedTime":"2026-08-14T10:00:00.000Z","size":"9"}
                ]}""",
            ),
        )

        val result = manager().listBackups()

        val snapshots = (result as Result.Success).data
        assertThat(snapshots.map { it.id }).containsExactly("b")
        val query = URLDecoder.decode(server.takeRequest().path!!, "UTF-8")
        assertThat(query).doesNotContain("streamvault_progress_")
    }

    private class FakeTokenClient(private val tokens: List<String>) : DriveTokenClient {
        private var getCount = 0
        val cleared = CopyOnWriteArrayList<String>()
        override fun getToken(account: Account, scope: String): String =
            tokens[minOf(getCount++, tokens.size - 1)]

        override fun clearToken(token: String) {
            cleared += token
        }
    }

    private fun authManager(tokens: DriveTokenClient): GoogleDriveBackupSyncManager {
        val account = mock<GoogleSignInAccount>()
        whenever(account.account).thenReturn(Account("user@example.com", "com.google"))
        whenever(account.grantedScopes).thenReturn(setOf(Scope("https://www.googleapis.com/auth/drive.appdata")))
        return GoogleDriveBackupSyncManager(
            context = context,
            backupManager = backupManager,
            httpClient = okhttp3.OkHttpClient(),
            driveApiBaseUrl = server.url("/").toString(),
            fixedAccessToken = null,
            cachedAccountProvider = { account },
            tokenClient = tokens,
        )
    }

    private fun manager(): GoogleDriveBackupSyncManager = GoogleDriveBackupSyncManager(
        context = context,
        backupManager = backupManager,
        httpClient = okhttp3.OkHttpClient(),
        driveApiBaseUrl = server.url("/").toString(),
        fixedAccessToken = "test-token",
    )
}
