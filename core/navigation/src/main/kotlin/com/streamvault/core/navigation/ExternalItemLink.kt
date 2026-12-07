package com.streamvault.core.navigation

import java.io.Serializable

/** Local catalogue identity. Provider stream IDs and TMDB IDs are different namespaces. */
data class ExternalItemLink(
    val type: ExternalItemType,
    val id: Long,
    val providerId: Long,
    val action: ExternalItemAction
) : Serializable {
    init {
        require(id > 0 && providerId > 0)
        require(when (type) {
            ExternalItemType.LIVE -> action == ExternalItemAction.PLAY
            ExternalItemType.SERIES -> action in setOf(ExternalItemAction.DETAILS, ExternalItemAction.RESUME)
            ExternalItemType.EPISODE -> action != ExternalItemAction.DETAILS
            ExternalItemType.MOVIE -> true
        })
    }
}

enum class ExternalItemType(val path: String) {
    MOVIE("movie"), SERIES("series"), EPISODE("episode"), LIVE("live")
}

enum class ExternalItemAction(val parameter: String) {
    DETAILS("details"), PLAY("play"), RESUME("resume"), START_OVER("start_over")
}

/**
 * The public `streamvault://` URI contract for [ExternalItemLink]. Pure string building so that
 * modules without Android URI types (and the app codec) share one definition. Ids are validated
 * positive numbers, so no escaping is required.
 */
object ExternalItemLinkUri {
    const val SCHEME = "streamvault"
    const val PARAM_PROVIDER = "provider"
    const val PARAM_ACTION = "action"

    fun build(link: ExternalItemLink): String =
        "$SCHEME://${link.type.path}/${link.id}?$PARAM_PROVIDER=${link.providerId}&$PARAM_ACTION=${link.action.parameter}"
}

/** PROMPT preserves the normal in-app resume dialog. External resume uses saved progress directly. */
enum class PlaybackStartMode { PROMPT, RESUME, START_OVER }
