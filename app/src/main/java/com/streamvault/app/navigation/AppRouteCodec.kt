package com.streamvault.app.navigation

import com.streamvault.feature.provider.navigation.ProviderRoutePatterns

import android.net.Uri
import com.streamvault.core.navigation.AppDestination
import com.streamvault.feature.playback.navigation.PlaybackRoutePatterns
import com.streamvault.feature.live.navigation.LiveRoutePatterns
import com.streamvault.feature.catalog.navigation.CatalogRoutePatterns
import com.streamvault.feature.system.navigation.SystemRoutePatterns
import com.streamvault.feature.stremio.navigation.StremioRoutePatterns
import androidx.navigation.NavBackStackEntry
import java.net.URLDecoder
import java.net.URLEncoder

internal object AppRoutePatterns {
    const val WELCOME = SystemRoutePatterns.WELCOME
    const val HOME = CatalogRoutePatterns.HOME
    const val LIVE_TV = LiveRoutePatterns.LIVE_TV
    const val LIVE_TV_DESTINATION = LiveRoutePatterns.LIVE_TV_DESTINATION
    const val SPORTS = LiveRoutePatterns.SPORTS
    const val MOVIES = CatalogRoutePatterns.MOVIES
    const val SERIES = CatalogRoutePatterns.SERIES
    const val VOD = CatalogRoutePatterns.VOD
    const val DOWNLOADS = SystemRoutePatterns.DOWNLOADS
    const val EPG = LiveRoutePatterns.EPG
    const val EPG_DESTINATION = LiveRoutePatterns.EPG_DESTINATION
    const val SETTINGS = "settings"
    const val SETTINGS_DESTINATION = "settings?backupUri={backupUri}&openOpenSubtitlesSignIn={openOpenSubtitlesSignIn}&openTrakt={openTrakt}"
    const val PLUGINS = SystemRoutePatterns.PLUGINS
    const val ADDONS = StremioRoutePatterns.ADDONS
    const val PLAYER = PlaybackRoutePatterns.PLAYER
    const val SEARCH = CatalogRoutePatterns.SEARCH
    const val SEARCH_DESTINATION = CatalogRoutePatterns.SEARCH_DESTINATION
    const val PROVIDER_SETUP = ProviderRoutePatterns.PROVIDER_SETUP
    const val SINGLE_STREAM = ProviderRoutePatterns.SINGLE_STREAM
    const val MOVIE_DETAIL = CatalogRoutePatterns.MOVIE_DETAIL
    const val SERIES_DETAIL = CatalogRoutePatterns.SERIES_DETAIL
    const val PARENTAL_CONTROL_GROUPS = "parental_control_groups/{providerId}"
    const val MULTI_VIEW = PlaybackRoutePatterns.MULTI_VIEW
}

internal object AppRouteCodec {
    fun encode(destination: AppDestination): String = when (destination) {
        AppDestination.Welcome -> AppRoutePatterns.WELCOME
        AppDestination.Home -> AppRoutePatterns.HOME
        is AppDestination.LiveTv -> destination.categoryId?.let { categoryId ->
            "${AppRoutePatterns.LIVE_TV}?categoryId=$categoryId"
        } ?: AppRoutePatterns.LIVE_TV
        AppDestination.Sports -> AppRoutePatterns.SPORTS
        AppDestination.Movies -> AppRoutePatterns.MOVIES
        AppDestination.Series -> AppRoutePatterns.SERIES
        AppDestination.Vod -> AppRoutePatterns.VOD
        AppDestination.Downloads -> AppRoutePatterns.DOWNLOADS
        is AppDestination.Guide -> {
            val categoryId = destination.categoryId ?: -1L
            val anchorTime = destination.anchorTimeMs ?: -1L
            "${AppRoutePatterns.EPG}?categoryId=$categoryId" +
                "&anchorTime=$anchorTime&favoritesOnly=${destination.favoritesOnly}" +
                destination.channelId?.let { "&channelId=$it" }.orEmpty()
        }
        is AppDestination.Settings -> buildList {
            destination.backupUri?.takeIf(String::isNotBlank)?.let { uri ->
                add("backupUri=${Uri.encode(uri)}")
            }
            if (destination.openOpenSubtitlesSignIn) {
                add("openOpenSubtitlesSignIn=true")
            }
            if (destination.openTrakt) {
                add("openTrakt=true")
            }
        }.takeIf { it.isNotEmpty() }
            ?.joinToString(separator = "&", prefix = "${AppRoutePatterns.SETTINGS}?")
            ?: AppRoutePatterns.SETTINGS
        AppDestination.Plugins -> AppRoutePatterns.PLUGINS
        AppDestination.Addons -> AppRoutePatterns.ADDONS
        is AppDestination.Search -> destination.query?.takeIf(String::isNotBlank)?.let { query ->
            "${AppRoutePatterns.SEARCH}?query=${Uri.encode(query)}"
        } ?: AppRoutePatterns.SEARCH
        is AppDestination.ProviderSetup -> {
            val providerId = destination.providerId ?: -1L
            val importUri = Uri.encode(destination.importUri ?: "")
            val m3uUrl = destination.m3uUrl?.takeIf(String::isNotBlank)?.let { "&m3uUrl=${Uri.encode(it)}" }.orEmpty()
            "${AppRoutePatterns.PROVIDER_SETUP.substringBefore('?')}?providerId=$providerId&importUri=$importUri$m3uUrl"
        }
        is AppDestination.SingleStream ->
            "${AppRoutePatterns.SINGLE_STREAM.substringBefore('?')}?url=${Uri.encode(destination.prefillUrl.orEmpty())}"
        is AppDestination.MovieDetail -> {
            val returnRoute = destination.returnDestination?.let(::encode).orEmpty()
            "movie_detail/${destination.movieId}?returnRoute=${Uri.encode(returnRoute)}"
        }
        is AppDestination.SeriesDetail -> {
            val returnRoute = destination.returnDestination?.let(::encode).orEmpty()
            "series_detail/${destination.seriesId}?returnRoute=${Uri.encode(returnRoute)}"
        }
        is AppDestination.ParentalControlGroups ->
            "${AppRoutePatterns.PARENTAL_CONTROL_GROUPS.substringBefore("/{")}/${destination.providerId}"
        AppDestination.Player -> AppRoutePatterns.PLAYER
        AppDestination.MultiView -> AppRoutePatterns.MULTI_VIEW
    }

    fun decode(route: String): AppDestination? {
        val normalizedRoute = route.trim()
        if (normalizedRoute.isEmpty()) return null

        val path = normalizedRoute.substringBefore('?')
        val query = normalizedRoute.queryParameters()
        return when {
            path == AppRoutePatterns.WELCOME -> AppDestination.Welcome
            path == AppRoutePatterns.HOME -> AppDestination.Home
            path == AppRoutePatterns.LIVE_TV -> {
                when {
                    !query.containsKey("categoryId") -> AppDestination.LiveTv()
                    else -> query["categoryId"]?.toLongOrNull()?.let { categoryId ->
                        AppDestination.LiveTv(normalizeSentinel(categoryId))
                    }
                }
            }
            path == AppRoutePatterns.SPORTS -> AppDestination.Sports
            path == AppRoutePatterns.MOVIES -> AppDestination.Movies
            path == AppRoutePatterns.SERIES -> AppDestination.Series
            path == AppRoutePatterns.VOD -> AppDestination.Vod
            path == AppRoutePatterns.DOWNLOADS -> AppDestination.Downloads
            path == AppRoutePatterns.EPG -> decodeGuide(query)
            path == AppRoutePatterns.SETTINGS -> AppDestination.Settings(
                backupUri = query["backupUri"]?.takeIf(String::isNotBlank),
                openOpenSubtitlesSignIn = query["openOpenSubtitlesSignIn"]?.toBooleanStrictOrNull() ?: false,
                openTrakt = query["openTrakt"]?.toBooleanStrictOrNull() ?: false,
            )
            path == AppRoutePatterns.PLUGINS -> AppDestination.Plugins
            path == AppRoutePatterns.ADDONS -> AppDestination.Addons
            path == AppRoutePatterns.PLAYER -> AppDestination.Player
            path == AppRoutePatterns.MULTI_VIEW -> AppDestination.MultiView
            path == AppRoutePatterns.SEARCH -> AppDestination.Search(
                query["query"]?.takeIf(String::isNotBlank)
            )
            path == AppRoutePatterns.PROVIDER_SETUP.substringBefore('?') -> AppDestination.ProviderSetup(
                providerId = query.longOrNull("providerId")?.let(::normalizeSentinel),
                importUri = query["importUri"]?.takeIf(String::isNotBlank),
                m3uUrl = query["m3uUrl"]?.takeIf(String::isNotBlank)
            )
            path == AppRoutePatterns.SINGLE_STREAM.substringBefore('?') -> AppDestination.SingleStream(
                prefillUrl = query["url"]?.takeIf(String::isNotBlank)
            )
            path.startsWith("movie_detail/") -> decodeMovieDetail(path, query)
            path.startsWith("series_detail/") -> decodeSeriesDetail(path, query)
            path.startsWith("parental_control_groups/") -> path
                .substringAfter("parental_control_groups/")
                .toLongOrNull()
                ?.let { providerId -> runCatching { AppDestination.ParentalControlGroups(providerId) }.getOrNull() }
            else -> null
        }
    }

    fun decodeLegacyExternalRoute(route: String): AppDestination? = decode(route)?.let { destination ->
        when (destination) {
            AppDestination.Home,
            AppDestination.Plugins,
            AppDestination.Downloads,
            is AppDestination.ProviderSetup,
            is AppDestination.MovieDetail,
            is AppDestination.SeriesDetail -> destination
            else -> null
        }
    }

    private fun decodeGuide(query: Map<String, String>): AppDestination? {
        if (query.isEmpty()) return AppDestination.Guide()
        val categoryId = if (query.containsKey("categoryId")) {
            val rawCategoryId = query["categoryId"]?.toLongOrNull() ?: return null
            normalizeSentinel(rawCategoryId)
        } else {
            null
        }
        val anchorTime = if (query.containsKey("anchorTime")) {
            val rawAnchorTime = query["anchorTime"]?.toLongOrNull() ?: return null
            normalizeSentinel(rawAnchorTime)
        } else {
            null
        }
        val favoritesOnly = query["favoritesOnly"]?.toBooleanStrictOrNull()
            ?: if (query.containsKey("favoritesOnly")) return null else false
        val channelId = if (query.containsKey("channelId")) {
            val rawChannelId = query["channelId"]?.toLongOrNull() ?: return null
            normalizeSentinel(rawChannelId)
        } else {
            null
        }
        return AppDestination.Guide(categoryId, anchorTime, favoritesOnly, channelId)
    }

    private fun decodeMovieDetail(path: String, query: Map<String, String>): AppDestination? {
        val movieId = path.substringAfter("movie_detail/").toLongOrNull() ?: return null
        return runCatching {
            AppDestination.MovieDetail(movieId, decodeReturnDestination(query["returnRoute"]))
        }.getOrNull()
    }

    private fun decodeSeriesDetail(path: String, query: Map<String, String>): AppDestination? {
        val seriesId = path.substringAfter("series_detail/").toLongOrNull() ?: return null
        return runCatching {
            AppDestination.SeriesDetail(seriesId, decodeReturnDestination(query["returnRoute"]))
        }.getOrNull()
    }

    private fun decodeReturnDestination(value: String?): AppDestination? =
        value?.takeIf(String::isNotBlank)?.let(::decode)

    private fun normalizeSentinel(value: Long): Long? = value.takeUnless { it == -1L }

    private fun Map<String, String>.longOrNull(key: String): Long? = this[key]?.toLongOrNull()
}

/** Temporary compatibility facade for route-based consumers during navigation migration. */
internal object Routes {
    const val PROVIDER_SETUP = AppRoutePatterns.PROVIDER_SETUP
    const val HOME = AppRoutePatterns.HOME
    const val LIVE_TV = AppRoutePatterns.LIVE_TV
    const val LIVE_TV_DESTINATION = AppRoutePatterns.LIVE_TV_DESTINATION
    const val SPORTS = AppRoutePatterns.SPORTS
    const val MOVIES = AppRoutePatterns.MOVIES
    const val SERIES = AppRoutePatterns.SERIES
    const val VOD = AppRoutePatterns.VOD
    const val DOWNLOADS = AppRoutePatterns.DOWNLOADS
    const val EPG = AppRoutePatterns.EPG
    const val EPG_DESTINATION = AppRoutePatterns.EPG_DESTINATION
    const val SETTINGS = AppRoutePatterns.SETTINGS
    const val SETTINGS_DESTINATION = AppRoutePatterns.SETTINGS_DESTINATION
    const val PLUGINS = AppRoutePatterns.PLUGINS
    const val ADDONS = AppRoutePatterns.ADDONS
    const val PLAYER = AppRoutePatterns.PLAYER
    const val SEARCH = AppRoutePatterns.SEARCH
    const val SEARCH_DESTINATION = AppRoutePatterns.SEARCH_DESTINATION
    const val MOVIE_DETAIL = AppRoutePatterns.MOVIE_DETAIL
    const val SERIES_DETAIL = AppRoutePatterns.SERIES_DETAIL
    const val WELCOME = AppRoutePatterns.WELCOME
    const val PARENTAL_CONTROL_GROUPS = AppRoutePatterns.PARENTAL_CONTROL_GROUPS
    const val MULTI_VIEW = AppRoutePatterns.MULTI_VIEW

    fun providerSetup(providerId: Long? = null, importUri: String? = null, m3uUrl: String? = null): String =
        AppRouteCodec.encode(AppDestination.ProviderSetup(providerId, importUri, m3uUrl))

    fun liveTv(categoryId: Long? = null): String =
        AppRouteCodec.encode(AppDestination.LiveTv(categoryId))

    fun epg(categoryId: Long? = null, anchorTime: Long? = null, favoritesOnly: Boolean? = null): String =
        AppRouteCodec.encode(AppDestination.Guide(categoryId, anchorTime, favoritesOnly ?: false))

    fun search(query: String? = null): String =
        AppRouteCodec.encode(AppDestination.Search(query))

    fun settings(backupUri: String? = null): String =
        AppRouteCodec.encode(AppDestination.Settings(backupUri))

    fun movieDetail(movieId: Long, returnRoute: String? = null): String =
        AppRouteCodec.encode(
            AppDestination.MovieDetail(movieId, returnRoute?.let(AppRouteCodec::decode))
        )

    fun seriesDetail(seriesId: Long, returnRoute: String? = null): String =
        AppRouteCodec.encode(
            AppDestination.SeriesDetail(seriesId, returnRoute?.let(AppRouteCodec::decode))
        )

    fun parentalControlGroups(providerId: Long): String =
        AppRouteCodec.encode(AppDestination.ParentalControlGroups(providerId))
}

/**
 * Rebuilds the concrete route of a back-stack entry. [androidx.navigation.NavDestination.route]
 * is the registered pattern (for example `live_tv?categoryId={categoryId}`), so it must be filled
 * with the entry's arguments before it can be passed to [AppRouteCodec.decode].
 */
internal fun NavBackStackEntry.concreteRoute(): String? {
    val pattern = destination.route ?: return null
    val args = arguments ?: return fillRoutePattern(pattern, emptyMap())
    val values = args.keySet().associateWith { key ->
        @Suppress("DEPRECATION")
        args.get(key)
    }
    return fillRoutePattern(pattern, values)
}

private val ROUTE_PLACEHOLDER = Regex("""\{([^}]+)\}""")

/**
 * Substitutes `{name}` placeholders in [pattern] with [values]. Query parameters whose
 * placeholder has no value are dropped; path placeholders without a value are left untouched.
 */
internal fun fillRoutePattern(pattern: String, values: Map<String, Any?>): String {
    val path = pattern.substringBefore('?')
    val filledPath = ROUTE_PLACEHOLDER.replace(path) { match ->
        values[match.groupValues[1]]?.toString() ?: match.value
    }
    val query = pattern.substringAfter('?', missingDelimiterValue = "")
    if (query.isBlank()) return filledPath
    val filledQuery = query.split('&').mapNotNull { parameter ->
        val placeholder = ROUTE_PLACEHOLDER.matchEntire(parameter.substringAfter('=', ""))
            ?: return@mapNotNull parameter
        val value = values[placeholder.groupValues[1]] ?: return@mapNotNull null
        "${parameter.substringBefore('=')}=${URLEncoder.encode(value.toString(), Charsets.UTF_8.name())}"
    }
    return if (filledQuery.isEmpty()) filledPath else "$filledPath?${filledQuery.joinToString("&")}"
}

private fun String.queryParameters(): Map<String, String> {
    val query = substringAfter('?', missingDelimiterValue = "")
    if (query.isBlank()) return emptyMap()
    return query.split('&')
        .mapNotNull { entry ->
            val key = entry.substringBefore('=', missingDelimiterValue = "")
                .takeIf(String::isNotBlank)
                ?: return@mapNotNull null
            val rawValue = entry.substringAfter('=', missingDelimiterValue = "")
            val value = runCatching { URLDecoder.decode(rawValue, Charsets.UTF_8.name()) }
                .getOrNull()
                ?: return@mapNotNull null
            key to value
        }
        .toMap()
}
