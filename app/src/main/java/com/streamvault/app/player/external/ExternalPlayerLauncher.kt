package com.streamvault.app.player.external

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.util.Log
import java.lang.RuntimeException

/**
 * Builds a ready-to-launch [Intent] for an external player.
 *
 * The helper is pure (no Android framework calls like `startActivity`) so it can
 * be unit-tested in isolation.  Callers are responsible for actually launching
 * the returned intent.
 *
 * Validation rules:
 * - Blank / empty URLs are rejected (returns `null`).
 * - Only externally playable schemes are accepted (non-whitelisted schemes return `null`).
 * - Valid URLs produce an [Intent] with:
 *   - action: `Intent.ACTION_VIEW`
 *   - data: the parsed [Uri]
 *   - type: MIME type inferred from the URL extension via [inferExternalPlayerMimeType]
 *   - no category: players need not declare `BROWSABLE`
 */
object ExternalPlayerLauncher {
    private val allowedExternalPlayerSchemes = setOf(
        "http",
        "https",
        "rtsp",
        "rtmp",
        "rtsps",
        "mms",
        "udp",
        "rtp",
        "content",
        "file",
    )

    fun isExternalPlayerLaunchUrl(url: String): Boolean {
        val trimmed = url.trim()
        if (trimmed.isBlank()) return false
        return Uri.parse(trimmed).scheme?.lowercase() in allowedExternalPlayerSchemes
    }

    /**
     * Build a view [Intent] for the given URL or return `null` when the URL is
     * invalid, blank, or uses a non-whitelisted scheme.
     *
     * @param url the stream URL to play in an external player
     * @param headers request headers, passed in the "headers" name/value array that MX Player and
     *   players following it read, plus a "User-Agent" extra
     * @param title   shown by players that read the "title" extra (VLC, MX Player, Just Player)
     * @return a configured [Intent] or `null` if the URL is not acceptable
     */
    fun buildExternalPlayerIntent(
        url: String,
        headers: Map<String, String> = emptyMap(),
        title: String? = null,
    ): Intent? {
        val trimmed = url.trim()

        // Reject blank / empty URLs
        if (trimmed.isBlank()) {
            return null
        }

        val parsed = Uri.parse(trimmed)
        if (parsed.scheme?.lowercase() !in allowedExternalPlayerSchemes) {
            return null
        }

        return Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(parsed, inferExternalPlayerMimeType(trimmed))
            // Downloads and recordings are content URIs the other app can't open without this.
            if (parsed.scheme.equals("content", ignoreCase = true)) {
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            if (!title.isNullOrBlank()) putExtra("title", title)
            if (headers.isNotEmpty()) {
                putExtra("headers", headers.flatMap { listOf(it.key, it.value) }.toTypedArray())
                headers.entries.firstOrNull { it.key.equals("User-Agent", ignoreCase = true) }
                    ?.let { putExtra("User-Agent", it.value) }
            }
        }
    }

    /**
     * Launch the given URL in an external player.
     *
     * Flow:
     * 1. Build the external player [Intent] via [buildExternalPlayerIntent].
     *    Returns [ExternalPlayerLaunchResult.InvalidUrl] when the URL is
     *    invalid or unparseable.
     * 2. Query the activities that can handle the intent and drop our own: StreamVault's "Open with"
     *    filter accepts the same intent.  Returns [ExternalPlayerLaunchResult.NoHandler] when no
     *    other app is left.
     * 3. Add [Intent.FLAG_ACTIVITY_NEW_TASK] when [context] is not an [Activity].
     * 4. Call [start] ([Context.startActivity] unless a result is wanted) wrapped in try/catch blocks:
     *    - [ActivityNotFoundException] → [ExternalPlayerLaunchResult.NoHandler]
     *    - Other [RuntimeException] → [ExternalPlayerLaunchResult.Failed]
     *
     * @param context the application or activity context used to launch the intent
     * @param url     the stream URL to play in an external player
     * @param resume  set to ask the player for its position, see [putResumeExtras]
     * @return the launch result indicating success or the specific failure mode
     */
    fun launch(
        context: Context,
        url: String,
        chooserTitle: String? = null,
        headers: Map<String, String> = emptyMap(),
        title: String? = null,
        resume: ExternalResumeRequest? = null,
        start: (Intent) -> Unit = context::startActivity,
    ): ExternalPlayerLaunchResult {
        val trimmed = url.trim()

        // 1. Build the intent; reject invalid URLs
        val intent = buildExternalPlayerIntent(trimmed, headers, title)
        if (intent == null) {
            return ExternalPlayerLaunchResult.InvalidUrl(
                rawUrl = url,
                reason = "Invalid or non-whitelisted URL scheme",
            )
        }

        // 2. Find the other apps that can handle this intent
        val packageManager: PackageManager = context.packageManager
        val handlers = packageManager.queryIntentActivities(intent, PackageManager.MATCH_DEFAULT_ONLY)
            .mapNotNull { info -> info.activityInfo?.let { ComponentName(it.packageName, it.name) } }
        val defaultHandler = packageManager.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY)
            ?.activityInfo?.let { ComponentName(it.packageName, it.name) }
        val route = planExternalPlayerRoute(
            handlers = handlers,
            defaultHandler = defaultHandler,
            ownPackage = context.packageName,
            chooserRequested = chooserTitle != null,
        ) ?: return ExternalPlayerLaunchResult.NoHandler(url = url)

        // The app that will open, when that is already settled.
        val target = when (route) {
            ExternalPlayerRoute.AsIs -> defaultHandler?.takeIf { it in handlers }
            is ExternalPlayerRoute.Direct -> route.component
            is ExternalPlayerRoute.Chooser -> null
        }
        if (resume != null) {
            intent.putResumeExtras(resume.startPositionMs, target?.packageName)
            mxPlayerResultComponent(target?.packageName)
                ?.takeIf { packageManager.isExported(Intent(intent).setComponent(it)) }
                ?.let { intent.component = it }
        }

        // 3. Wrap in the system app chooser when requested (ask-every-time mode) or needed
        val launchIntent = when (route) {
            ExternalPlayerRoute.AsIs -> intent
            is ExternalPlayerRoute.Direct ->
                if (intent.component == null) intent.setComponent(route.component) else intent
            is ExternalPlayerRoute.Chooser -> Intent.createChooser(intent, chooserTitle).apply {
                if (resume != null) putChooserReplacementExtras(resume.startPositionMs)
                if (route.excluded.isNotEmpty()) {
                    putExtra(Intent.EXTRA_EXCLUDE_COMPONENTS, route.excluded.toTypedArray())
                }
            }
        }

        // 4. Add FLAG_ACTIVITY_NEW_TASK when context is not an Activity
        if (context !is Activity) {
            launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }

        // 5. Launch the intent with error handling
        return try {
            start(launchIntent)
            val mimeType = inferExternalPlayerMimeType(trimmed)
            ExternalPlayerLaunchResult.Success(url = url, mimeType = mimeType)
        } catch (e: ActivityNotFoundException) {
            Log.w(
                "ExternalPlayerLauncher",
                "No activity found to handle the external player intent",
            )
            ExternalPlayerLaunchResult.NoHandler(url = url)
        } catch (e: RuntimeException) {
            Log.e(
                "ExternalPlayerLauncher",
                "Failed to launch external player: ${e.javaClass.simpleName}",
            )
            ExternalPlayerLaunchResult.Failed(url = url, errorMessage = e.message ?: "Unknown runtime error")
        }
    }
}

private fun PackageManager.isExported(intent: Intent): Boolean =
    resolveActivity(intent, 0)?.activityInfo?.exported == true

/** A position is wanted back; [startPositionMs] is where to start, see [putResumeExtras]. */
data class ExternalResumeRequest(val startPositionMs: Long?)

/** How to start an external player without ever starting StreamVault itself. */
internal sealed interface ExternalPlayerRoute {
    /** The system picks an app as usual; our own cannot be among them. */
    data object AsIs : ExternalPlayerRoute

    /** Only one other app can play it. */
    data class Direct(val component: ComponentName) : ExternalPlayerRoute

    data class Chooser(val excluded: List<ComponentName>) : ExternalPlayerRoute
}

/** Returns `null` when no app other than our own can handle the stream. */
internal fun planExternalPlayerRoute(
    handlers: List<ComponentName>,
    defaultHandler: ComponentName?,
    ownPackage: String,
    chooserRequested: Boolean,
): ExternalPlayerRoute? {
    val (own, others) = handlers.partition { it.packageName == ownPackage }
    return when {
        others.isEmpty() -> null
        chooserRequested -> ExternalPlayerRoute.Chooser(own)
        // The user's default player, or a system picker that cannot offer us.
        own.isEmpty() || defaultHandler in others -> ExternalPlayerRoute.AsIs
        others.size == 1 -> ExternalPlayerRoute.Direct(others.single())
        else -> ExternalPlayerRoute.Chooser(own)
    }
}
