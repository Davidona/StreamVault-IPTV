package com.streamvault.app.update

import com.streamvault.app.R
import android.app.DownloadManager
import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.Settings
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.core.content.pm.PackageInfoCompat
import com.streamvault.app.BuildConfig
import com.streamvault.data.preferences.PreferencesRepository
import com.streamvault.domain.model.Result
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.net.URI
import javax.inject.Inject
import javax.inject.Singleton

internal const val DOWNLOAD_POLL_FOREGROUND_MS = 1_500L
internal const val DOWNLOAD_POLL_BACKGROUND_MS = 60_000L

/** Fallback poll interval; the completion broadcast is the primary signal. */
internal fun downloadPollIntervalMs(appInForeground: Boolean): Long =
    if (appInForeground) DOWNLOAD_POLL_FOREGROUND_MS else DOWNLOAD_POLL_BACKGROUND_MS

data class AppUpdateDownloadState(
    val status: AppUpdateDownloadStatus = AppUpdateDownloadStatus.Idle,
    val versionName: String? = null,
    val downloadId: Long? = null,
    val installPermissionRequired: Boolean = false
)

enum class AppUpdateDownloadStatus {
    Idle,
    Downloading,
    Downloaded,
    Failed
}

@Singleton
class AppUpdateInstaller @Inject constructor(
    @ApplicationContext private val context: Context,
    private val preferencesRepository: PreferencesRepository
) {
    private val downloadManager = context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _downloadState = MutableStateFlow(AppUpdateDownloadState())
    private var downloadPollingJob: Job? = null
    private val downloadCompleteReceiver = object : BroadcastReceiver() {
        override fun onReceive(receiverContext: Context?, intent: Intent?) {
            if (intent?.action != DownloadManager.ACTION_DOWNLOAD_COMPLETE) return
            val completedDownloadId = intent.getLongExtra(DownloadManager.EXTRA_DOWNLOAD_ID, -1L)
            val trackedDownloadId = _downloadState.value.downloadId ?: return
            if (completedDownloadId != trackedDownloadId) return
            scope.launch {
                refreshState()
            }
        }
    }

    val downloadState: StateFlow<AppUpdateDownloadState> = _downloadState.asStateFlow()

    init {
        registerDownloadReceiver()
        scope.launch {
            refreshState()
        }
    }

    suspend fun refreshState(): AppUpdateDownloadState = withContext(Dispatchers.IO) {
        val downloadId = preferencesRepository.appUpdateDownloadId.first()
        val downloadingVersionName = preferencesRepository.appUpdateDownloadVersionName.first()
        val downloadedVersionName = preferencesRepository.downloadedAppUpdateVersionName.first()
        var apkFile = downloadedVersionName?.let(::apkFileForVersion)
        if (downloadId == null && apkFile?.exists() == true && isStaleDownloadedApk(apkFile)) {
            // The update was installed (or the running build is newer): drop the leftover APK.
            runCatching { apkFile.delete() }
            apkFile = null
        }

        if (downloadId == null) {
            preferencesRepository.setAppUpdateDownloadVersionName(null)
            val restoredState = if (downloadedVersionName != null && apkFile?.exists() == true) {
                downloadedState(downloadedVersionName)
            } else {
                if (downloadedVersionName != null) {
                    preferencesRepository.setDownloadedAppUpdateVersionName(null)
                }
                AppUpdateDownloadState()
            }
            _downloadState.value = restoredState
            return@withContext restoredState
        }

        val trackedVersionName = downloadingVersionName ?: downloadedVersionName
        val query = DownloadManager.Query().setFilterById(downloadId)
        downloadManager.query(query).use { cursor ->
            if (!cursor.moveToFirst()) {
                preferencesRepository.setAppUpdateDownloadId(null)
                preferencesRepository.setAppUpdateDownloadVersionName(null)
                val fallbackState = if (downloadedVersionName != null && apkFile?.exists() == true) {
                    downloadedState(downloadedVersionName)
                } else {
                    preferencesRepository.setDownloadedAppUpdateVersionName(null)
                    AppUpdateDownloadState(status = AppUpdateDownloadStatus.Failed)
                }
                _downloadState.value = fallbackState
                return@withContext fallbackState
            }

            val statusColumn = cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS)
            val status = cursor.getInt(statusColumn)
            val state = when (status) {
                DownloadManager.STATUS_PENDING,
                DownloadManager.STATUS_PAUSED,
                DownloadManager.STATUS_RUNNING -> AppUpdateDownloadState(
                    status = AppUpdateDownloadStatus.Downloading,
                    versionName = trackedVersionName,
                    downloadId = downloadId
                )

                DownloadManager.STATUS_SUCCESSFUL -> {
                    preferencesRepository.setAppUpdateDownloadId(null)
                    preferencesRepository.setAppUpdateDownloadVersionName(null)
                    val completedApkFile = trackedVersionName?.let(::apkFileForVersion)
                    if (trackedVersionName != null && completedApkFile?.exists() == true) {
                        preferencesRepository.setDownloadedAppUpdateVersionName(trackedVersionName)
                        downloadedState(trackedVersionName)
                    } else {
                        preferencesRepository.setDownloadedAppUpdateVersionName(null)
                        AppUpdateDownloadState(
                            status = AppUpdateDownloadStatus.Failed,
                            versionName = trackedVersionName,
                            downloadId = null
                        )
                    }
                }

                else -> {
                    preferencesRepository.setAppUpdateDownloadId(null)
                    preferencesRepository.setAppUpdateDownloadVersionName(null)
                    if (trackedVersionName == downloadedVersionName) {
                        preferencesRepository.setDownloadedAppUpdateVersionName(null)
                    }
                    AppUpdateDownloadState(
                        status = AppUpdateDownloadStatus.Failed,
                        versionName = trackedVersionName,
                        downloadId = null
                    )
                }
            }
            _downloadState.value = state
            syncPollingForState(state)
            return@withContext state
        }
    }

    suspend fun startDownload(releaseInfo: GitHubReleaseInfo): Result<Unit> = withContext(Dispatchers.IO) {
        val downloadUrl = releaseInfo.downloadUrl
            ?: return@withContext Result.error(context.getString(R.string.update_error_download_unavailable))
        if (!isHttpsUrl(downloadUrl)) {
            return@withContext Result.error(context.getString(R.string.update_error_download_unavailable))
        }

        try {
            val targetFile = apkFileForVersion(releaseInfo.versionName)
            targetFile.parentFile?.mkdirs()
            if (targetFile.exists()) {
                targetFile.delete()
            }

            val existingVersion = preferencesRepository.downloadedAppUpdateVersionName.first()
            if (existingVersion != null && existingVersion != releaseInfo.versionName) {
                apkFileForVersion(existingVersion).delete()
            }
            preferencesRepository.appUpdateDownloadId.first()?.let { oldDownloadId ->
                runCatching { downloadManager.remove(oldDownloadId) }
            }

            val request = DownloadManager.Request(Uri.parse(downloadUrl))
                .setTitle(context.getString(R.string.update_download_title, releaseInfo.versionName))
                .setDescription(context.getString(R.string.update_download_description))
                .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                .setMimeType("application/vnd.android.package-archive")
                .setAllowedOverMetered(true)
                .setAllowedOverRoaming(true)
                .setDestinationInExternalFilesDir(
                    context,
                    Environment.DIRECTORY_DOWNLOADS,
                    targetFile.name
                )

            val downloadId = downloadManager.enqueue(request)
            preferencesRepository.setAppUpdateDownloadId(downloadId)
            preferencesRepository.setAppUpdateDownloadVersionName(releaseInfo.versionName)
            preferencesRepository.setDownloadedAppUpdateVersionName(null)
            val state = AppUpdateDownloadState(
                status = AppUpdateDownloadStatus.Downloading,
                versionName = releaseInfo.versionName,
                downloadId = downloadId
            )
            _downloadState.value = state
            syncPollingForState(state)
            Result.success(Unit)
        } catch (error: IllegalArgumentException) {
            Result.error(context.getString(R.string.update_error_download_start_failed), error)
        } catch (error: SecurityException) {
            Result.error(context.getString(R.string.update_error_download_permission), error)
        }
    }

    suspend fun installDownloadedUpdate(expectedSha256: String? = null): Result<Unit> = withContext(Dispatchers.IO) {
        val currentState = refreshState()
        if (currentState.status != AppUpdateDownloadStatus.Downloaded || currentState.versionName.isNullOrBlank()) {
            return@withContext Result.error(context.getString(R.string.update_error_nothing_downloaded))
        }

        if (requiresInstallPermission()) {
            val settingsIntent = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES).apply {
                data = Uri.parse("package:${context.packageName}")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            val permissionRequiredState = currentState.copy(installPermissionRequired = true)
            _downloadState.value = permissionRequiredState
            return@withContext try {
                context.startActivity(settingsIntent)
                Result.error(context.getString(R.string.update_error_allow_installs))
            } catch (error: ActivityNotFoundException) {
                Result.error(context.getString(R.string.update_error_allow_installs_settings), error)
            } catch (error: SecurityException) {
                Result.error(context.getString(R.string.update_error_allow_installs_settings), error)
            }
        }

        val apkFile = apkFileForVersion(currentState.versionName)
        if (!apkFile.exists()) {
            preferencesRepository.setAppUpdateDownloadId(null)
            preferencesRepository.setAppUpdateDownloadVersionName(null)
            preferencesRepository.setDownloadedAppUpdateVersionName(null)
            return@withContext Result.error(context.getString(R.string.update_error_nothing_downloaded))
        }

        // SEC-L02: Verify SHA-256 integrity before handing the APK to the package manager.
        // This guards against a truncated download, a network MITM, or a tampered file in
        // the external storage directory (which is world-readable on unencrypted devices).
        if (!expectedSha256.isNullOrBlank()) {
            val actualHash = computeSha256Hex(apkFile)
            if (!actualHash.equals(expectedSha256.trim(), ignoreCase = true)) {
                android.util.Log.e(
                    "AppUpdateInstaller",
                    "APK SHA-256 mismatch for ${apkFile.name}: expected=${expectedSha256.trim()} actual=$actualHash"
                )
                apkFile.delete()
                preferencesRepository.setAppUpdateDownloadId(null)
                preferencesRepository.setAppUpdateDownloadVersionName(null)
                preferencesRepository.setDownloadedAppUpdateVersionName(null)
                return@withContext Result.error(
                    context.getString(R.string.update_error_integrity)
                )
            }
            android.util.Log.i("AppUpdateInstaller", "APK SHA-256 verified OK for ${apkFile.name}")
        }

        val apkUri = FileProvider.getUriForFile(
            context,
            "${BuildConfig.APPLICATION_ID}.fileprovider",
            apkFile
        )

        val installIntent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(apkUri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }

        try {
            context.startActivity(installIntent)
            Result.success(Unit)
        } catch (error: ActivityNotFoundException) {
            Result.error(context.getString(R.string.update_error_installer_unavailable), error)
        } catch (error: SecurityException) {
            Result.error(context.getString(R.string.update_error_installer_unavailable), error)
        }
    }

    private fun isHttpsUrl(url: String): Boolean {
        val normalized = url.trim()
        if (normalized.isBlank()) return false
        return runCatching {
            val parsed = URI(normalized)
            parsed.scheme.equals("https", ignoreCase = true) && !parsed.host.isNullOrBlank()
        }.getOrDefault(false)
    }

    private fun computeSha256Hex(file: File): String {
        val digest = java.security.MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered(DEFAULT_BUFFER_SIZE).use { stream ->
            val buffer = ByteArray(8192)
            var read: Int
            while (stream.read(buffer).also { read = it } != -1) {
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun apkFileForVersion(versionName: String): File {
        val sanitizedVersion = versionName.replace(Regex("[^A-Za-z0-9._-]"), "_")
        val downloadsDir = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
            ?: File(context.cacheDir, "downloads")
        return File(downloadsDir, "StreamVault-$sanitizedVersion.apk")
    }

    private fun isStaleDownloadedApk(apkFile: File): Boolean {
        val packageManager = context.packageManager
        val archiveInfo = runCatching {
            @Suppress("DEPRECATION")
            packageManager.getPackageArchiveInfo(apkFile.absolutePath, 0)
        }.getOrNull()
        val installedAtMs = runCatching {
            @Suppress("DEPRECATION")
            packageManager.getPackageInfo(context.packageName, 0).lastUpdateTime
        }.getOrDefault(0L)
        return isDownloadedApkStale(
            apkVersionCode = archiveInfo?.let(PackageInfoCompat::getLongVersionCode),
            apkModifiedAtMs = apkFile.lastModified(),
            currentVersionCode = BuildConfig.VERSION_CODE.toLong(),
            currentInstalledAtMs = installedAtMs
        )
    }

    private fun downloadedState(versionName: String): AppUpdateDownloadState {
        return AppUpdateDownloadState(
            status = AppUpdateDownloadStatus.Downloaded,
            versionName = versionName,
            downloadId = null,
            installPermissionRequired = requiresInstallPermission()
        )
    }

    private fun requiresInstallPermission(): Boolean {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            !context.packageManager.canRequestPackageInstalls()
    }

    private fun registerDownloadReceiver() {
        // ACTION_DOWNLOAD_COMPLETE is sent by the DownloadProvider (another UID). On API 33+ a
        // RECEIVER_NOT_EXPORTED receiver never gets it, so it must be exported. It is a protected
        // system broadcast (apps cannot spoof it), and onReceive only treats it as a hint: the
        // id is matched against the tracked download and state is re-read from DownloadManager.
        val filter = IntentFilter(DownloadManager.ACTION_DOWNLOAD_COMPLETE)
        ContextCompat.registerReceiver(
            context,
            downloadCompleteReceiver,
            filter,
            ContextCompat.RECEIVER_EXPORTED
        )
    }

    /**
     * Unregisters the [DownloadManager] broadcast receiver.
     * Must be called when this singleton is torn down (e.g. in instrumentation tests that
     * destroy and recreate the DI graph) to prevent duplicate receiver registrations.
     */
    fun unregister() {
        runCatching { context.unregisterReceiver(downloadCompleteReceiver) }
    }

    private fun syncPollingForState(state: AppUpdateDownloadState) {
        if (state.status != AppUpdateDownloadStatus.Downloading || state.downloadId == null) {
            downloadPollingJob?.cancel()
            downloadPollingJob = null
            return
        }

        if (downloadPollingJob?.isActive == true) return

        downloadPollingJob = scope.launch {
            while (isActive) {
                val foreground = runCatching {
                    ProcessLifecycleOwner.get().lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
                }.getOrDefault(true)
                delay(downloadPollIntervalMs(foreground))
                val refreshed = refreshState()
                if (refreshed.status != AppUpdateDownloadStatus.Downloading) {
                    break
                }
            }
        }
    }
}
