package com.streamvault.app.update

import com.streamvault.app.BuildConfig
import java.time.Instant
import kotlin.math.max

enum class AppUpdateActionState {
    None,
    DownloadLatest,
    Downloading,
    InstallLatest,
    InstallPermissionRequired
}

fun isRemoteVersionNewer(
    remoteVersionCode: Int?,
    remoteVersionName: String,
    remotePublishedAt: String? = null
): Boolean {
    return isRemoteVersionNewerForBuild(
        remoteVersionCode = remoteVersionCode,
        remoteVersionName = remoteVersionName,
        remotePublishedAt = remotePublishedAt,
        currentVersionCode = BuildConfig.VERSION_CODE,
        currentVersionName = BuildConfig.VERSION_NAME,
        currentBuildTimestampUtc = BuildConfig.BUILD_TIMESTAMP_UTC,
        currentChannel = AppUpdateChannel.fromCurrentBuild(),
        currentBetaSequence = BuildConfig.BETA_SEQUENCE
    )
}

fun isRemoteVersionNewerForBuild(
    remoteVersionCode: Int?,
    remoteVersionName: String,
    remotePublishedAt: String?,
    currentVersionCode: Int,
    currentVersionName: String,
    currentBuildTimestampUtc: Long,
    currentChannel: AppUpdateChannel,
    currentBetaSequence: String = ""
): Boolean {
    val remoteDescriptor = parseAppVersionDescriptor(remoteVersionName)
    if (remoteDescriptor.channel != currentChannel) {
        return false
    }

    // Both codes known: the code alone decides. Android rejects a lower versionCode as a
    // downgrade, so a lower code with a higher-sorting name must not be offered.
    if (remoteVersionCode != null) {
        if (remoteVersionCode != currentVersionCode) return remoteVersionCode > currentVersionCode
        // Equal codes: only a later beta of the same version can still be newer.
        if (currentChannel != AppUpdateChannel.Beta) return false
        return isLaterBeta(remoteVersionName, currentBetaSequence, remotePublishedAt, currentBuildTimestampUtc)
    }

    val versionComparison = compareVersionNamesStatic(
        remoteDescriptor.baseVersionName,
        parseAppVersionDescriptor(currentVersionName).baseVersionName
    )
    if (versionComparison != 0) {
        return versionComparison > 0
    }

    if (currentChannel == AppUpdateChannel.Beta) {
        return isLaterBeta(remoteVersionName, currentBetaSequence, remotePublishedAt, currentBuildTimestampUtc)
    }

    return false
}

/**
 * Compares two betas of the same version by their build sequence. A release is published after its
 * own APK was built, so publish time is only the fallback for a build or tag without a sequence.
 */
private fun isLaterBeta(
    remoteVersionName: String,
    currentBetaSequence: String,
    remotePublishedAt: String?,
    currentBuildTimestampUtc: Long
): Boolean {
    val remoteSequence = parseBetaSequence(remoteVersionName.substringAfter("-beta.", ""))
    val currentSequence = parseBetaSequence(currentBetaSequence)
    if (remoteSequence != null && currentSequence != null) {
        return compareValuesBy(remoteSequence, currentSequence, { it.first }, { it.second }) > 0
    }
    val remotePublishedAtMillis = remotePublishedAt.toEpochMillisOrNull() ?: return false
    return remotePublishedAtMillis > currentBuildTimestampUtc
}

/** "000123.01" (workflow run number and attempt) as (123, 1), or null when it is not in that form. */
private fun parseBetaSequence(sequence: String): Pair<Long, Long>? {
    val parts = sequence.trim().split('.')
    if (parts.size != 2) return null
    val run = parts[0].toLongOrNull() ?: return null
    val attempt = parts[1].toLongOrNull() ?: return null
    return run to attempt
}

fun compareVersionNamesStatic(left: String, right: String): Int {
    val leftParts = left.removePrefix("v").split('.')
    val rightParts = right.removePrefix("v").split('.')
    val length = max(leftParts.size, rightParts.size)
    // Leading digits only, so a suffix such as "7-debug" still reads as 7 (not 0, which made a
    // 1.2.7-debug build offer 1.2.6 as an update).
    fun part(parts: List<String>, index: Int): Int =
        parts.getOrNull(index)?.trim()?.takeWhile(Char::isDigit)?.toIntOrNull() ?: 0
    for (index in 0 until length) {
        val leftValue = part(leftParts, index)
        val rightValue = part(rightParts, index)
        if (leftValue != rightValue) {
            return leftValue.compareTo(rightValue)
        }
    }
    return 0
}

/**
 * A downloaded update APK is stale once the running build is at least as new: an older
 * versionCode, or the same versionCode downloaded before the current install (it was the
 * APK that was just installed). Unreadable APKs are left to the normal install path.
 */
fun isDownloadedApkStale(
    apkVersionCode: Long?,
    apkModifiedAtMs: Long,
    currentVersionCode: Long,
    currentInstalledAtMs: Long
): Boolean {
    if (apkVersionCode == null) return false
    if (apkVersionCode < currentVersionCode) return true
    return apkVersionCode == currentVersionCode && apkModifiedAtMs <= currentInstalledAtMs
}

fun isLatestAppUpdateDownloaded(
    latestVersionName: String?,
    downloadState: AppUpdateDownloadState
): Boolean {
    return !latestVersionName.isNullOrBlank() &&
        downloadState.status == AppUpdateDownloadStatus.Downloaded &&
        downloadState.versionName == latestVersionName
}

fun latestAppUpdateAction(
    latestVersionName: String?,
    downloadUrl: String?,
    isUpdateAvailable: Boolean,
    downloadState: AppUpdateDownloadState
): AppUpdateActionState {
    if (latestVersionName.isNullOrBlank()) {
        return AppUpdateActionState.None
    }

    val latestDownloaded = isLatestAppUpdateDownloaded(latestVersionName, downloadState)
    // A downloaded APK of the version already running must not be offered for install again.
    if (latestDownloaded && isUpdateAvailable) {
        return if (downloadState.installPermissionRequired) {
            AppUpdateActionState.InstallPermissionRequired
        } else {
            AppUpdateActionState.InstallLatest
        }
    }

    if (downloadState.status == AppUpdateDownloadStatus.Downloading &&
        downloadState.versionName == latestVersionName
    ) {
        return AppUpdateActionState.Downloading
    }

    return if (isUpdateAvailable && !downloadUrl.isNullOrBlank()) {
        AppUpdateActionState.DownloadLatest
    } else {
        AppUpdateActionState.None
    }
}

private data class ParsedAppVersionDescriptor(
    val baseVersionName: String,
    val channel: AppUpdateChannel
)

private fun parseAppVersionDescriptor(versionName: String): ParsedAppVersionDescriptor {
    val normalized = versionName.removePrefix("v").trim()
    val betaIndex = normalized.indexOf("-beta", ignoreCase = true)
    return if (betaIndex >= 0) {
        ParsedAppVersionDescriptor(
            baseVersionName = normalized.substring(0, betaIndex),
            channel = AppUpdateChannel.Beta
        )
    } else {
        ParsedAppVersionDescriptor(
            baseVersionName = normalized,
            channel = AppUpdateChannel.Stable
        )
    }
}

private fun String?.toEpochMillisOrNull(): Long? {
    val value = this?.trim().orEmpty()
    if (value.isEmpty()) return null
    return runCatching { Instant.parse(value).toEpochMilli() }.getOrNull()
}
