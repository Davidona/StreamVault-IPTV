package com.streamvault.feature.live.sports

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.streamvault.feature.live.R

/** The localized label of a session; provider-supplied text is shown as the provider wrote it. */
@Composable
internal fun SportsSession.localizedLabel(): String = when (this) {
    is SportsSession.ProviderText -> text
    is SportsSession.Parsed -> {
        val resource = labelResource()
        if (number == null) stringResource(resource) else stringResource(resource, number)
    }
}

/** A format string taking the number as `%1$d` when [SportsSession.Parsed.number] is set. */
@StringRes
internal fun SportsSession.Parsed.labelResource(): Int = when (kind) {
    SportsSessionKind.SPRINT_QUALIFYING -> R.string.live_sports_session_sprint_qualifying
    SportsSessionKind.PRACTICE ->
        if (number == null) R.string.live_sports_session_practice else R.string.live_sports_session_practice_numbered
    SportsSessionKind.SPRINT -> R.string.live_sports_session_sprint
    SportsSessionKind.QUALIFYING -> R.string.live_sports_session_qualifying
    SportsSessionKind.RACE -> R.string.live_sports_session_race
    SportsSessionKind.FINAL_ROUND -> R.string.live_sports_session_final_round
    SportsSessionKind.ROUND -> R.string.live_sports_session_round
    SportsSessionKind.DAY -> R.string.live_sports_session_day
    SportsSessionKind.FINAL_DAY -> R.string.live_sports_session_final_day
    SportsSessionKind.ROUND_OF -> R.string.live_sports_session_round_of
    SportsSessionKind.QUARTERFINAL_NUMBERED -> R.string.live_sports_session_quarterfinal_numbered
    SportsSessionKind.QUARTERFINALS -> R.string.live_sports_session_quarterfinals
    SportsSessionKind.SEMIFINALS -> R.string.live_sports_session_semifinals
    SportsSessionKind.FINAL -> R.string.live_sports_session_final
    SportsSessionKind.EARLY_PRELIMS -> R.string.live_sports_session_early_prelims
    SportsSessionKind.MAIN_CARD -> R.string.live_sports_session_main_card
    SportsSessionKind.PRELIMS -> R.string.live_sports_session_prelims
    SportsSessionKind.ETAPA, SportsSessionKind.STAGE -> R.string.live_sports_session_stage
    SportsSessionKind.GROUP_STAGE -> R.string.live_sports_session_group_stage
}
