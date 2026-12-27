package com.streamvault.app.navigation

import com.google.common.truth.Truth.assertThat
import com.streamvault.core.navigation.AppDestination
import com.streamvault.feature.system.navigation.SystemRoutePatterns
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class AppRouteCodecTest {
    @Test
    fun typedDestinationsPreserveExistingRoutes() {
        val cases = mapOf(
            AppDestination.Home to "home",
            AppDestination.LiveTv(42L) to "live_tv?categoryId=42",
            AppDestination.Guide(21L, 1_700_000_000_000L, true) to
                "epg?categoryId=21&anchorTime=1700000000000&favoritesOnly=true",
            AppDestination.Guide(21L, 1_700_000_000_000L, channelId = 5L) to
                "epg?categoryId=21&anchorTime=1700000000000&favoritesOnly=false&channelId=5",
            AppDestination.Search("night shift") to "search?query=night%20shift",
            AppDestination.Welcome to SystemRoutePatterns.WELCOME,
            AppDestination.Downloads to SystemRoutePatterns.DOWNLOADS,
            AppDestination.Plugins to SystemRoutePatterns.PLUGINS,
            AppDestination.ProviderSetup(7L, "content://playlist/1") to
                "provider_setup?providerId=7&importUri=content%3A%2F%2Fplaylist%2F1",
            AppDestination.ProviderSetup(m3uUrl = "http://p.example:8080/get.php?username=u&password=p&type=m3u") to
                "provider_setup?providerId=-1&importUri=&m3uUrl=http%3A%2F%2Fp.example%3A8080%2Fget.php%3Fusername%3Du%26password%3Dp%26type%3Dm3u"
        )

        cases.forEach { (destination, route) ->
            assertThat(AppRouteCodec.encode(destination)).isEqualTo(route)
            assertThat(AppRouteCodec.decode(route)).isEqualTo(destination)
        }
    }

    @Test
    fun nestedReturnDestinationRoundTrips() {
        val destination = AppDestination.SeriesDetail(
            seriesId = 42L,
            returnDestination = AppDestination.Search("night")
        )

        assertThat(AppRouteCodec.decode(AppRouteCodec.encode(destination)))
            .isEqualTo(destination)
    }

    @Test
    fun sentinelArgumentsDecodeAsNullValues() {
        assertThat(AppRouteCodec.decode("live_tv?categoryId=-1"))
            .isEqualTo(AppDestination.LiveTv())
        assertThat(
            AppRouteCodec.decode("epg?categoryId=-1&anchorTime=-1&favoritesOnly=false")
        ).isEqualTo(AppDestination.Guide())
        assertThat(
            AppRouteCodec.decode("epg?categoryId=-1&anchorTime=-1&favoritesOnly=false&channelId=-1")
        ).isEqualTo(AppDestination.Guide())
        assertThat(AppRouteCodec.decode("provider_setup?providerId=-1&importUri="))
            .isEqualTo(AppDestination.ProviderSetup())
    }

    @Test
    fun malformedArgumentsReturnNullWithoutThrowing() {
        assertThat(AppRouteCodec.decode("live_tv?categoryId=not-a-number")).isNull()
        assertThat(AppRouteCodec.decode("movie_detail/not-a-number?returnRoute=home")).isNull()
        assertThat(AppRouteCodec.decode("unknown?query=value")).isNull()
    }

    @Test
    fun legacyExternalRoutesDecodeToTypedDestinations() {
        assertThat(AppRouteCodec.decodeLegacyExternalRoute("home"))
            .isEqualTo(AppDestination.Home)
        assertThat(AppRouteCodec.decodeLegacyExternalRoute("plugins"))
            .isEqualTo(AppDestination.Plugins)
        assertThat(
            AppRouteCodec.decodeLegacyExternalRoute(
                "provider_setup?providerId=-1&importUri="
            )
        ).isEqualTo(AppDestination.ProviderSetup())
        assertThat(
            AppRouteCodec.decodeLegacyExternalRoute("series_detail/42?returnRoute=home")
        ).isEqualTo(AppDestination.SeriesDetail(42L, AppDestination.Home))
        assertThat(AppRouteCodec.decodeLegacyExternalRoute("settings")).isNull()
    }

    @Test
    fun settingsRouteRoundTripsOpenTraktAlongsideOtherFlags() {
        val cases = mapOf(
            AppDestination.Settings() to "settings",
            AppDestination.Settings(openTrakt = true) to "settings?openTrakt=true",
            AppDestination.Settings(openOpenSubtitlesSignIn = true, openTrakt = true) to
                "settings?openOpenSubtitlesSignIn=true&openTrakt=true",
            AppDestination.Settings(backupUri = "content://backup/1", openTrakt = true) to
                "settings?backupUri=content%3A%2F%2Fbackup%2F1&openTrakt=true"
        )

        cases.forEach { (destination, route) ->
            assertThat(AppRouteCodec.encode(destination)).isEqualTo(route)
            assertThat(AppRouteCodec.decode(route)).isEqualTo(destination)
        }
    }

    @Test
    fun settingsRouteTreatsAMalformedOpenTraktFlagAsOff() {
        assertThat(AppRouteCodec.decode("settings?openTrakt=yes"))
            .isEqualTo(AppDestination.Settings(openTrakt = false))
    }

    @Test
    fun registeredRoutePatternsDecodeOnceFilledWithEntryArguments() {
        // NavDestination.route is the pattern; decoding it directly yields null (finding 09#3).
        assertThat(AppRouteCodec.decode(AppRoutePatterns.LIVE_TV_DESTINATION)).isNull()

        assertThat(
            AppRouteCodec.decode(
                fillRoutePattern(AppRoutePatterns.LIVE_TV_DESTINATION, mapOf("categoryId" to -1L))
            )
        ).isEqualTo(AppDestination.LiveTv())
        assertThat(
            AppRouteCodec.decode(
                fillRoutePattern(AppRoutePatterns.LIVE_TV_DESTINATION, mapOf("categoryId" to 42L))
            )
        ).isEqualTo(AppDestination.LiveTv(42L))
        assertThat(
            AppRouteCodec.decode(
                fillRoutePattern(
                    AppRoutePatterns.EPG_DESTINATION,
                    mapOf("categoryId" to 3L, "anchorTime" to -1L, "favoritesOnly" to true)
                )
            )
        ).isEqualTo(AppDestination.Guide(3L, null, true))
        assertThat(fillRoutePattern(AppRoutePatterns.SEARCH_DESTINATION, emptyMap()))
            .isEqualTo(AppRoutePatterns.SEARCH)
        assertThat(fillRoutePattern("search?query={query}", mapOf("query" to "a&b c")))
            .isEqualTo("search?query=a%26b+c")
    }
}
