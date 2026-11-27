package com.streamvault.feature.live.sports

/**
 * The kind of session a sports broadcast covers ("Round 3", "Main Card"). The UI localizes it
 * through SportsSessionLabels; nothing here is shown to users.
 *
 * [identityLabel] is a frozen, non-localized code. It is the English label the parser emitted
 * before sessions were typed, so the normalized identity of every session, and therefore every
 * event id, saved channel choice and provider match built from it, stays exactly as before.
 * Never change an existing value; add a new kind instead.
 */
internal enum class SportsSessionKind(val identityLabel: String, val numbered: Boolean? = false) {
    SPRINT_QUALIFYING("Sprint Qualifying"),
    /** "Practice" or "Practice 2". */
    PRACTICE("Practice", numbered = null),
    SPRINT("Sprint"),
    QUALIFYING("Qualifying"),
    RACE("Race"),
    FINAL_ROUND("Final Round"),
    ROUND("Round", numbered = true),
    DAY("Day", numbered = true),
    FINAL_DAY("Final Day"),
    ROUND_OF("Round of", numbered = true),
    QUARTERFINAL_NUMBERED("Quarterfinal", numbered = true),
    QUARTERFINALS("Quarterfinals"),
    SEMIFINALS("Semifinals"),
    FINAL("Final"),
    EARLY_PRELIMS("Early Prelims"),
    MAIN_CARD("Main Card"),
    PRELIMS("Prelims"),
    /** Spanish/Portuguese "stage"; kept apart from [STAGE] because the identity code differs. */
    ETAPA("Etapa", numbered = true),
    STAGE("Stage", numbered = true),
    GROUP_STAGE("Group Stage"),
}

internal sealed interface SportsSession {
    /** Stable, non-localized identity: compare and key on this, never on a displayed label. */
    val identityCode: String

    /**
     * A session recognised in a programme title. [number] is required for numbered kinds,
     * optional when [SportsSessionKind.numbered] is null, and absent otherwise.
     */
    data class Parsed(val kind: SportsSessionKind, val number: Int? = null) : SportsSession {
        init {
            when (kind.numbered) {
                true -> require(number != null) { "$kind needs a number" }
                false -> require(number == null) { "$kind takes no number" }
                null -> Unit
            }
        }

        override val identityCode: String =
            SportsTextNormalizer.normalize(if (number == null) kind.identityLabel else "${kind.identityLabel} $number")
    }

    /** Session text supplied by a sports data provider; shown as the provider wrote it. */
    data class ProviderText(val text: String) : SportsSession {
        override val identityCode: String = SportsTextNormalizer.normalize(text)
    }

    companion object {
        fun fromProvider(text: String?): SportsSession? =
            text?.trim()?.takeIf(String::isNotEmpty)?.let(::ProviderText)
    }
}

/** True when either side is unknown, or both name the same session. */
internal fun SportsSession?.isCompatibleWith(other: SportsSession?): Boolean {
    val left = this?.identityCode?.takeIf(String::isNotBlank) ?: return true
    val right = other?.identityCode?.takeIf(String::isNotBlank) ?: return true
    return left == right
}
