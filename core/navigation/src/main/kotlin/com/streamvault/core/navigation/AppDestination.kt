package com.streamvault.core.navigation

import java.io.Serializable

sealed interface AppDestination : Serializable {
    data object Welcome : AppDestination
    data object Home : AppDestination
    data class LiveTv(val categoryId: Long? = null) : AppDestination
    data object Sports : AppDestination
    data object Movies : AppDestination
    data object Series : AppDestination
    data object Vod : AppDestination
    data object Downloads : AppDestination
    data class Guide(
        val categoryId: Long? = null,
        val anchorTimeMs: Long? = null,
        val favoritesOnly: Boolean = false,
        /** Opens the guide on this channel, with the details of its programme at [anchorTimeMs]. */
        val channelId: Long? = null
    ) : AppDestination
    data class Settings(
        val backupUri: String? = null,
        val openOpenSubtitlesSignIn: Boolean = false,
        val openTrakt: Boolean = false,
    ) : AppDestination
    data object Plugins : AppDestination
    data object Addons : AppDestination
    data class Search(val query: String? = null) : AppDestination
    data class ProviderSetup(
        val providerId: Long? = null,
        val importUri: String? = null,
        /** An M3U playlist URL to prefill in the form (a link that turned out to be a provider's list). */
        val m3uUrl: String? = null
    ) : AppDestination
    data class MovieDetail(
        val movieId: Long,
        val returnDestination: AppDestination? = null
    ) : AppDestination {
        init {
            require(movieId > 0L) { "movieId must be positive" }
        }
    }
    data class SeriesDetail(
        val seriesId: Long,
        val returnDestination: AppDestination? = null
    ) : AppDestination {
        init {
            require(seriesId > 0L) { "seriesId must be positive" }
        }
    }
    data class ParentalControlGroups(val providerId: Long) : AppDestination {
        init {
            require(providerId > 0L) { "providerId must be positive" }
        }
    }
    /** The Single stream dialog: play a stream URL, or save it to a hand-made playlist. */
    data class SingleStream(val prefillUrl: String? = null) : AppDestination
    data object Player : AppDestination
    data object MultiView : AppDestination
}
