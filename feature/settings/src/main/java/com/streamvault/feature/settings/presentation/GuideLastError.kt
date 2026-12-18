package com.streamvault.feature.settings.presentation

import com.streamvault.domain.settings.SettingsXtreamIndexJob

private val GUIDE_PROBLEM_STATES = setOf("FAILED", "FAILED_RETRYABLE", "FAILED_PERMANENT", "PARTIAL", "TRUNCATED")
internal const val MAX_GUIDE_LAST_ERROR_CHARS = 400

/**
 * Last guide failure reason per provider, taken from the EPG job. A running or successful job
 * hides it, because the data layer clears or replaces the reason when a new attempt starts.
 */
internal fun guideLastErrorsByProvider(
    jobs: List<SettingsXtreamIndexJob>,
    providerIds: Set<Long>
): Map<Long, String> = jobs
    .asSequence()
    .filter { it.providerId in providerIds && it.section.equals("EPG", ignoreCase = true) }
    .filter { it.state.uppercase() in GUIDE_PROBLEM_STATES }
    .mapNotNull { job ->
        val reason = job.lastError?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
        job.providerId to reason.take(MAX_GUIDE_LAST_ERROR_CHARS)
    }
    .toMap()
