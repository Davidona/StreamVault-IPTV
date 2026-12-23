package com.streamvault.data.sports.highlightly

import com.google.common.truth.Truth.assertThat
import com.streamvault.data.sports.provider.SportsProviderHttpClient
import com.streamvault.domain.sports.provider.*
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import kotlinx.coroutines.test.runTest
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Test

/** Counts what a free account (100 requests a day, no league IDs) spends, with a fake server and clock. */
class HighlightlyRequestBudgetTest {
    private val day = LocalDate.parse("2026-10-17")
    private val clock = MutableClock(Instant.parse("2026-10-17T10:00:00Z"))
    private val server = FakeHighlightly()
    private val cache = HighlightlyResponseCache()
    private val quota = HighlightlyQuotaTracker()
    private val config = SportsProviderConfig(
        instanceId = "highlightly-budget",
        typeId = HighlightlyProviderFactory.TYPE_ID,
        baseUrl = HighlightlyProviderFactory.BASE_URL,
    )

    @Test
    fun `on now left open for twelve hours stays inside the daily allowance`() = runTest {
        server.games += Game("football", 1, day, LocalTime.of(14, 0))
        server.games += Game("nba", 2, day, LocalTime.of(15, 0))
        server.games += Game("cricket", 3, day, LocalTime.of(18, 0))

        var footballSeenLive = false
        var footballSeenFinished = false
        repeat(12 * 60) {
            val events = onNow()
            val football = events.firstOrNull { it.providerEventId == "football:1" }?.status?.state
            footballSeenLive = footballSeenLive || football == ProviderGameState.LIVE
            footballSeenFinished = footballSeenFinished || football == ProviderGameState.FINAL
            clock.advance(Duration.ofMinutes(1))
        }

        // Yesterday and today on all eleven routes are 22 requests; the rest keeps games current.
        assertThat(server.requests.size).isAtLeast(22)
        assertThat(server.requests.size).isAtMost(90)
        assertThat(footballSeenLive).isTrue()
        assertThat(footballSeenFinished).isTrue()
        // A route without games is asked at most twice in these twelve hours.
        assertThat(server.requests.count { it == "rugby|$day" }).isAtMost(2)
    }

    @Test
    fun `games on every route all day never use more than the allowance`() = runTest {
        clock.now = Instant.parse("2026-10-17T00:00:00Z")
        ROUTES.forEachIndexed { index, route ->
            server.games += Game(route, index + 1, day, LocalTime.of(0, 0), Duration.ofHours(24))
        }

        repeat(24 * 60 - 1) {
            onNow()
            clock.advance(Duration.ofMinutes(1))
        }

        assertThat(server.requests.size).isAtMost(100)
    }

    @Test
    fun `an upcoming press keeps part of the allowance and a second one costs nothing`() = runTest {
        ROUTES.forEachIndexed { index, route ->
            server.games += Game(route, index + 1, day.plusDays(1), LocalTime.of(14, 0))
        }
        val provider = provider()
        val request = ProviderEventRequest(
            from = Instant.parse("2026-10-18T00:00:00Z"),
            until = Instant.parse("2026-10-25T00:00:00Z"),
        )

        val first = provider.events(request)

        assertThat((first as SportsProviderResult.Success).value.items).hasSize(ROUTES.size)
        // Tomorrow in full, then later dates down to the part kept for today.
        assertThat(server.requests.size).isEqualTo(60)

        clock.advance(Duration.ofHours(1))
        val second = provider().events(request)

        assertThat((second as SportsProviderResult.Success).value.items).hasSize(ROUTES.size)
        assertThat(server.requests.size).isEqualTo(60)
    }

    @Test
    fun `nothing is sent after a 429 until its retry time`() = runTest {
        server.tooManyRequests = true

        repeat(10) {
            assertThat((provider().events(todayRequest()) as SportsProviderResult.Failure).category)
                .isEqualTo(SportsProviderError.RATE_LIMITED)
            clock.advance(Duration.ofMinutes(1))
        }
        assertThat(server.requests.size).isEqualTo(1)

        server.tooManyRequests = false
        clock.advance(Duration.ofHours(1))
        assertThat(provider().events(todayRequest()))
            .isInstanceOf(SportsProviderResult.Success::class.java)
    }

    @Test
    fun `a failing route leaves the games of the others and is not asked again at once`() = runTest {
        server.games += Game("football", 1, day, LocalTime.of(14, 0))
        server.failingRoutes += "nba"

        val first = provider().events(todayRequest())
        clock.advance(Duration.ofMinutes(1))
        val second = provider().events(todayRequest())

        listOf(first, second).forEach { result ->
            assertThat((result as SportsProviderResult.Success).value.items.map { it.providerEventId })
                .containsExactly("football:1")
        }
        assertThat(server.requests.count { it == "nba|$day" }).isEqualTo(1)
    }

    @Test
    fun `scores for more than thirty games come from the schedule without further requests`() = runTest {
        repeat(31) { server.games += Game("football", it + 1, day, LocalTime.of(9, 0)) }
        val provider = provider()
        provider.events(todayRequest())
        val sent = server.requests.size

        val ids = (1..31).map { "football:$it" }.toSet() + "football:999"
        val result = (provider as LiveScoreProvider).liveScores(ProviderScoreRequest(ids))

        assertThat((result as SportsProviderResult.Success).value.items).hasSize(31)
        assertThat(server.requests.size).isEqualTo(sent)
    }

    private fun todayRequest() = ProviderEventRequest(
        from = Instant.parse("2026-10-17T00:00:00Z"),
        until = Instant.parse("2026-10-18T00:00:00Z"),
    )

    /** What the sports hub asks for on each of its one-minute "On now" reloads. */
    private suspend fun onNow(): List<ProviderEvent> {
        val now = clock.instant()
        val startOfToday = now.atOffset(ZoneOffset.UTC).toLocalDate().atStartOfDay().toInstant(ZoneOffset.UTC)
        // A new provider each time, as the registry makes one for every load.
        val provider = provider()
        val result = provider.events(
            ProviderEventRequest(minOf(startOfToday, now.minus(Duration.ofHours(18))), now.plusMillis(1)),
        )
        val events = (result as SportsProviderResult.Success).value.items
        val live = events.filter { it.status?.state == ProviderGameState.LIVE }.map { it.providerEventId }
        if (live.isNotEmpty()) (provider as LiveScoreProvider).liveScores(ProviderScoreRequest(live.toSet()))
        return events
    }

    private fun provider(): EventProvider {
        val store = object : SportsProviderStore {
            override suspend fun configurations() = listOf(config)
            override suspend fun credentials(instanceId: String) =
                SportsProviderCredentials("highlightly-test-key")
            override suspend fun save(config: SportsProviderConfig, credentials: SportsProviderCredentials?) = Unit
            override suspend fun remove(instanceId: String) = Unit
        }
        val httpClient = SportsProviderHttpClient(
            userAgent = "StreamVault-highlightly-test",
            clock = clock,
            clientOverride = OkHttpClient.Builder().addInterceptor { server.answer(it.request()) }.build(),
        )
        val factory = HighlightlyProviderFactory(httpClient, store, cache, quota)
        return HighlightlyProvider(
            config = config,
            descriptor = factory.descriptor,
            store = store,
            httpClient = httpClient,
            cache = cache,
            quotaTracker = quota,
            clock = clock,
        )
    }

    private data class Game(
        val route: String,
        val id: Int,
        val date: LocalDate,
        val start: LocalTime,
        val length: Duration = Duration.ofHours(2),
    )

    private inner class FakeHighlightly {
        val games = mutableListOf<Game>()
        /** One "route|date" entry per request received. */
        val requests = mutableListOf<String>()
        val failingRoutes = mutableSetOf<String>()
        var tooManyRequests = false

        @Synchronized
        fun answer(request: okhttp3.Request): Response {
            val route = request.url.pathSegments.first()
            val date = request.url.queryParameter("date").orEmpty()
            requests += "$route|$date"
            val code = when {
                tooManyRequests -> 429
                route in failingRoutes -> 500
                else -> 200
            }
            val rows = games.filter { it.route == route && it.date.toString() == date }.map(::row)
            val body = """{"data":[${rows.joinToString(",")}],""" +
                """"pagination":{"totalCount":${rows.size},"offset":0,"limit":100}}"""
            return Response.Builder()
                .request(request)
                .protocol(Protocol.HTTP_1_1)
                .code(code)
                .message("fake")
                .header("x-ratelimit-requests-limit", "100")
                .header("x-ratelimit-requests-remaining", (100 - requests.size).coerceAtLeast(0).toString())
                .apply { if (code == 429) header("Retry-After", "1800") }
                .body(body.toResponseBody("application/json".toMediaType()))
                .build()
        }

        private fun row(game: Game): String {
            val start = game.date.atTime(game.start).toInstant(ZoneOffset.UTC)
            val state = when {
                clock.instant().isBefore(start) -> "Not started"
                clock.instant().isBefore(start.plus(game.length)) -> "In progress"
                else -> "Finished"
            }
            return """{"id":${game.id},"date":"$start","homeTeam":{"id":1,"name":"Home"},""" +
                """"awayTeam":{"id":2,"name":"Away"},"state":{"description":"$state"}}"""
        }
    }

    private class MutableClock(var now: Instant) : Clock() {
        override fun getZone(): ZoneId = ZoneOffset.UTC
        override fun withZone(zone: ZoneId): Clock = this
        override fun instant(): Instant = now
        fun advance(duration: Duration) {
            now = now.plus(duration)
        }
    }

    private companion object {
        val ROUTES = listOf(
            "football", "american-football", "nba", "baseball", "nhl", "cricket",
            "basketball", "hockey", "rugby", "volleyball", "handball",
        )
    }
}
