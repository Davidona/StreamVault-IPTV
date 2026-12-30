package com.streamvault.feature.catalog.presentation.components

import android.text.format.DateUtils
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.res.stringResource
import com.streamvault.core.ui.time.LocalUiTimeFormat
import com.streamvault.domain.model.Channel
import com.streamvault.domain.model.Program
import com.streamvault.feature.catalog.R
import com.streamvault.feature.catalog.presentation.time.createCatalogTimeFormat
import java.util.Date

/** The programme line of a channel card. An [isUpcoming] one shows its start time, no progress and no LIVE badge. */
internal data class ChannelCardProgram(val program: Program, val isUpcoming: Boolean)

/** A guide search shows the programme it matched, which can start later; otherwise the card shows what is on air. */
internal fun Channel.cardProgram(guideMatch: Program?, nowMs: Long): ChannelCardProgram? = when {
    guideMatch != null && guideMatch.endTime > nowMs ->
        ChannelCardProgram(guideMatch, isUpcoming = guideMatch.startTime > nowMs)
    else -> currentProgram?.let { ChannelCardProgram(it, isUpcoming = false) }
}

@Composable
internal fun ChannelCardProgram.label(): String {
    if (!isUpcoming) return program.title
    val timeFormat = LocalUiTimeFormat.current
    val startsAt = remember(program.startTime, timeFormat) {
        timeFormat.createCatalogTimeFormat().format(Date(program.startTime))
    }
    // A guide search looks a day ahead, so what does not start today starts tomorrow.
    val dayAndTime = if (DateUtils.isToday(program.startTime)) startsAt else {
        stringResource(R.string.search_guide_day_time, stringResource(R.string.search_guide_tomorrow), startsAt)
    }
    return stringResource(R.string.search_guide_upcoming, dayAndTime, program.title)
}

/** Spoken after the channel name: "Now playing ..." or the start time and title; null without a title. */
@Composable
internal fun ChannelCardProgram.spokenLabel(): String? = when {
    program.title.isBlank() -> null
    isUpcoming -> label()
    else -> stringResource(R.string.a11y_now_playing, program.title)
}
