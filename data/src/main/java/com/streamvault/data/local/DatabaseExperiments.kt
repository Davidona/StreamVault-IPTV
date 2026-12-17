package com.streamvault.data.local

import android.util.Log
import com.streamvault.data.BuildConfig

/**
 * TEMPORARY, debug builds only (docs/startup-database-lock-plan.md, section 4). Lets one debug APK
 * run the "each fix alone" matrix: `adb shell setprop debug.sv.<name> 0|1`, then restart the app.
 * Release builds always use the default. Removed once the plan's final run is done.
 */
object DatabaseExperiments {
    private const val TAG = "DatabaseExperiments"

    /** Old behaviour: rebuild the whole search index inside every catalog commit. */
    val ftsRebuildOnRefresh: Boolean by lazy { flag("debug.sv.fts_rebuild", default = false) }

    /** Register an invalidation observer on the UI tables at app start. */
    val warmUpObservers: Boolean by lazy { flag("debug.sv.db_warmup", default = true) }

    /** Apply a refreshed catalog in short transactions instead of one. */
    val batchedApply: Boolean
        get() = batchedApplyOverride ?: batchedApplyFlag

    private val batchedApplyFlag: Boolean by lazy { flag("debug.sv.batch_apply", default = true) }

    /** Unit tests that verify the single-transaction statements on mocked DAOs pin this to false. */
    @Volatile
    internal var batchedApplyOverride: Boolean? = null

    private fun flag(name: String, default: Boolean): Boolean {
        if (!BuildConfig.DEBUG) return default
        val value = runCatching {
            ProcessBuilder("getprop", name).start().inputStream.bufferedReader().use { it.readText().trim() }
        }.getOrDefault("")
        val resolved = when (value) {
            "1", "true" -> true
            "0", "false" -> false
            else -> default
        }
        Log.i(TAG, "$name=$resolved (prop='$value')")
        return resolved
    }
}
