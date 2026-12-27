package com.streamvault.data.remote.xtream

import com.google.common.truth.Truth.assertThat
import com.streamvault.data.remote.dto.XtreamAuthResponse
import com.streamvault.data.remote.dto.XtreamCategory
import com.streamvault.data.remote.dto.XtreamEpgListing
import com.streamvault.data.remote.dto.XtreamEpgResponse
import com.streamvault.data.remote.dto.XtreamSeriesInfoResponse
import com.streamvault.data.remote.dto.XtreamSeriesItem
import com.streamvault.data.remote.dto.XtreamServerInfo
import com.streamvault.data.remote.dto.XtreamStream
import com.streamvault.data.remote.dto.XtreamUserInfo
import com.streamvault.data.remote.dto.XtreamVodInfoResponse
import com.streamvault.data.remote.http.HttpRequestProfile
import kotlinx.coroutines.runBlocking
import org.junit.Test
import java.time.Instant

/** Time zone and timestamp handling of [XtreamProvider]: text EPG, catch-up start and `added`. */
class XtreamProviderTimeEdgeCasesTest {

    private fun epoch(iso: String) = Instant.parse(iso).toEpochMilli()

    private fun provider(
        listings: List<XtreamEpgListing> = emptyList(),
        serverTimezone: String? = null,
        panelTimezone: String? = null
    ) = XtreamProvider(
        providerId = 42,
        api = FakeApi(
            auth = XtreamAuthResponse(
                XtreamUserInfo(auth = 1),
                XtreamServerInfo(timezone = panelTimezone.orEmpty())
            ),
            epg = XtreamEpgResponse(epgListings = listings)
        ),
        serverUrl = "https://example.com",
        username = "user",
        password = "pass",
        allowedOutputFormats = listOf("m3u8"),
        serverTimezone = serverTimezone
    )

    private fun textListing(start: String, end: String) =
        XtreamEpgListing(id = "1", channelId = "news", title = "Show", start = start, end = end)

    private fun programs(xtream: XtreamProvider) =
        runBlocking { xtream.getEpg("42").getOrNull().orEmpty() }

    // ── text EPG timestamps ────────────────────────────────────────

    @Test
    fun `local text epg times are read in the server timezone`() {
        val result = programs(
            provider(
                listOf(textListing("2025-07-01 12:00:00", "2025-07-01 13:00:00")),
                serverTimezone = "Europe/Amsterdam"
            )
        )

        assertThat(result.single().startTime).isEqualTo(epoch("2025-07-01T10:00:00Z"))
        assertThat(result.single().endTime).isEqualTo(epoch("2025-07-01T11:00:00Z"))
    }

    @Test
    fun `local text epg times are utc without a known server timezone`() {
        val result = programs(provider(listOf(textListing("2025-07-01 12:00:00", "2025-07-01 13:00:00"))))

        assertThat(result.single().startTime).isEqualTo(epoch("2025-07-01T12:00:00Z"))
    }

    @Test
    fun `an invalid configured timezone falls back to utc for text epg times`() {
        val result = programs(
            provider(listOf(textListing("2025-07-01 12:00:00", "2025-07-01 13:00:00")), serverTimezone = "Mars/Base")
        )

        assertThat(result.single().startTime).isEqualTo(epoch("2025-07-01T12:00:00Z"))
    }

    @Test
    fun `iso t separated local text times also use the server timezone`() {
        val result = programs(
            provider(
                listOf(textListing("2025-01-15T20:00:00", "2025-01-15T21:00:00")),
                serverTimezone = "America/New_York"
            )
        )

        assertThat(result.single().startTime).isEqualTo(epoch("2025-01-16T01:00:00Z"))
    }

    @Test
    fun `explicit offsets in text epg times win over the server timezone`() {
        val result = programs(
            provider(
                listOf(textListing("2025-07-01T12:00:00+03:00", "2025-07-01 13:00:00+0300")),
                serverTimezone = "America/New_York"
            )
        )

        assertThat(result.single().startTime).isEqualTo(epoch("2025-07-01T09:00:00Z"))
        assertThat(result.single().endTime).isEqualTo(epoch("2025-07-01T10:00:00Z"))
    }

    @Test
    fun `a spring forward gap in text epg times is shifted not dropped`() {
        val result = programs(
            provider(
                listOf(textListing("2025-03-30 02:30:00", "2025-03-30 04:30:00")),
                serverTimezone = "Europe/Amsterdam"
            )
        )

        // 02:30 does not exist on that day; it becomes 03:30 CEST (01:30 UTC).
        assertThat(result.single().startTime).isEqualTo(epoch("2025-03-30T01:30:00Z"))
    }

    @Test
    fun `timezone reported by the panel is used when none was persisted`() {
        val xtream = provider(
            listOf(textListing("2025-07-01 12:00:00", "2025-07-01 13:00:00")),
            panelTimezone = "Asia/Tokyo"
        )
        runBlocking { xtream.authenticate() }

        assertThat(programs(xtream).single().startTime).isEqualTo(epoch("2025-07-01T03:00:00Z"))
    }

    @Test
    fun `numeric timestamps win over text and each side is resolved independently`() {
        val result = programs(
            provider(
                listOf(
                    XtreamEpgListing(
                        id = "1", channelId = "news", title = "Mixed",
                        startTimestamp = 1_751_371_200L, // 2025-07-01T12:00:00Z
                        start = "2000-01-01 00:00:00",
                        end = "2025-07-01 15:00:00"
                    )
                ),
                serverTimezone = "Europe/Amsterdam"
            )
        )

        assertThat(result.single().startTime).isEqualTo(epoch("2025-07-01T12:00:00Z"))
        // The end only has text, so it is read in the server timezone (15:00 CEST = 13:00 UTC).
        assertThat(result.single().endTime).isEqualTo(epoch("2025-07-01T13:00:00Z"))
    }

    @Test
    fun `listings with unusable or inverted times are skipped`() {
        val result = programs(
            provider(
                listOf(
                    textListing("garbage", "2025-07-01 13:00:00"),
                    textListing("2025-07-01 13:00:00", "2025-07-01 13:00:00"),
                    textListing("2025-07-01 14:00:00", "2025-07-01 13:00:00"),
                    textListing("2025-07-01 12:00:00", "2025-07-01 13:00:00")
                )
            )
        )

        assertThat(result).hasSize(1)
        assertThat(result.single().startTime).isEqualTo(epoch("2025-07-01T12:00:00Z"))
    }

    // ── catch-up url ───────────────────────────────────────────────

    @Test
    fun `catch-up start honors half hour timezones`() = runBlocking {
        val urls = provider(serverTimezone = "Asia/Kolkata").buildCatchUpUrls(777, 1_710_000_000L, 1_710_003_600L)

        // 2024-03-09T16:00Z is 21:30 IST.
        assertThat(urls.first()).isEqualTo("https://example.com/timeshift/user/pass/60/2024-03-09%3A21-30/777.m3u8")
    }

    @Test
    fun `catch-up duration is at least one minute`() = runBlocking {
        val urls = provider().buildCatchUpUrls(777, 1_710_000_000L, 1_710_000_030L)

        assertThat(urls.first()).isEqualTo("https://example.com/timeshift/user/pass/1/2024-03-09%3A16-00/777.m3u8")
    }

    @Test
    fun `configured timezone takes precedence over the one the panel reports`() = runBlocking {
        val xtream = provider(serverTimezone = "Asia/Tokyo", panelTimezone = "Europe/Amsterdam")
        xtream.authenticate()

        val urls = xtream.buildCatchUpUrls(777, 1_710_000_000L, 1_710_003_600L)

        // 2024-03-09T16:00Z is 01:00 JST on the 10th.
        assertThat(urls.first()).isEqualTo("https://example.com/timeshift/user/pass/60/2024-03-10%3A01-00/777.m3u8")
    }

    // ── helpers ────────────────────────────────────────────────────

    @Test
    fun `server timezone normalization accepts zone ids and rejects everything else`() {
        assertThat(normalizeXtreamServerTimezone("  Europe/Berlin ")).isEqualTo("Europe/Berlin")
        assertThat(normalizeXtreamServerTimezone("+02:00")).isEqualTo("+02:00")
        assertThat(normalizeXtreamServerTimezone("UTC+3")).isEqualTo("UTC+03:00")
        assertThat(normalizeXtreamServerTimezone("Z")).isEqualTo("Z")
        listOf("europe/berlin", "Mars/Olympus", "not a zone", "   ", "").forEach { raw ->
            assertThat(normalizeXtreamServerTimezone(raw)).isNull()
        }
    }

    @Test
    fun `added timestamps switch from seconds to milliseconds at one hundred billion`() {
        assertThat(parseXtreamAddedAtMillis("99999999999")).isEqualTo(99_999_999_999_000L)
        assertThat(parseXtreamAddedAtMillis("100000000000")).isEqualTo(100_000_000_000L)
        assertThat(parseXtreamAddedAtMillis("1")).isEqualTo(1_000L)
        assertThat(parseXtreamAddedAtMillis("   ")).isEqualTo(0L)
        assertThat(parseXtreamAddedAtMillis("99999999999999999999")).isEqualTo(0L)
        assertThat(parseXtreamAddedAtMillis("1712345678.5")).isEqualTo(0L)
    }

    // ── NET-21 / NET-22 / NET-27 ───────────────────────────────────

    private fun authProvider(status: String, expDate: String? = null, timezone: String = "") = XtreamProvider(
        providerId = 42,
        api = FakeApi(
            auth = XtreamAuthResponse(
                XtreamUserInfo(auth = 1, status = status, expDate = expDate),
                XtreamServerInfo(timezone = timezone)
            ),
            epg = XtreamEpgResponse()
        ),
        serverUrl = "https://example.com",
        username = "user",
        password = "pass"
    )

    @Test
    fun `an active account with a null expiry never expires but a missing field stays unknown`() = runBlocking {
        val json = kotlinx.serialization.json.Json { ignoreUnknownKeys = true; explicitNulls = false; coerceInputValues = true }
        val nullDate = json.decodeFromString(XtreamUserInfo.serializer(), """{"auth":1,"exp_date":null}""")
        val noField = json.decodeFromString(XtreamUserInfo.serializer(), """{"auth":1}""")

        assertThat(nullDate.expDate).isNull()
        assertThat(noField.expDate).isEmpty()
        assertThat(authProvider("Active", expDate = null).authenticate().getOrNull()?.expirationDate)
            .isEqualTo(Long.MAX_VALUE)
        assertThat(authProvider("Active", expDate = "").authenticate().getOrNull()?.expirationDate).isNull()
        assertThat(authProvider("Banned", expDate = null).authenticate().getOrNull()?.expirationDate).isNull()
    }

    @Test
    fun `account status is matched case-insensitively`() = runBlocking {
        mapOf(
            "active" to com.streamvault.domain.model.ProviderStatus.ACTIVE,
            " ACTIVE " to com.streamvault.domain.model.ProviderStatus.ACTIVE,
            "Expired" to com.streamvault.domain.model.ProviderStatus.EXPIRED,
            "DISABLED" to com.streamvault.domain.model.ProviderStatus.DISABLED,
            "banned" to com.streamvault.domain.model.ProviderStatus.DISABLED,
            "Trial" to com.streamvault.domain.model.ProviderStatus.UNKNOWN
        ).forEach { (raw, expected) ->
            assertThat(authProvider(raw).authenticate().getOrNull()?.status).isEqualTo(expected)
        }
    }

    @Test
    fun `non numeric channel ids return an empty epg without a request`() = runBlocking {
        val api = FakeApi(
            XtreamAuthResponse(XtreamUserInfo(auth = 1), XtreamServerInfo()),
            XtreamEpgResponse(listOf(textListing("2025-07-01 12:00:00", "2025-07-01 13:00:00")))
        )
        val xtream = XtreamProvider(42, api, "https://example.com", "user", "pass")

        assertThat(xtream.getEpg("bbc1.uk").getOrNull()).isEmpty()
        assertThat(xtream.getShortEpg("bbc1.uk", 4).getOrNull()).isEmpty()
        assertThat(xtream.getEpg("0").getOrNull()).isEmpty()
        assertThat(api.epgRequests).isEqualTo(0)

        assertThat(xtream.getShortEpg("42", 4).getOrNull()).hasSize(1)
        assertThat(api.epgRequests).isEqualTo(1)
    }

    @Test
    fun `text expiration dates are read in the server timezone`() {
        val amsterdam = java.time.ZoneId.of("Europe/Amsterdam")
        assertThat(parseXtreamExpirationDate("2025-07-01 12:00:00", amsterdam))
            .isEqualTo(epoch("2025-07-01T10:00:00Z"))
        assertThat(parseXtreamExpirationDate("2025-07-01", amsterdam))
            .isEqualTo(epoch("2025-06-30T22:00:00Z"))
        assertThat(parseXtreamExpirationDate("2025-07-01 12:00:00"))
            .isEqualTo(epoch("2025-07-01T12:00:00Z"))
    }

    @Test
    fun `non positive numeric expiration is null`() {
        assertThat(parseXtreamExpirationDate("0")).isNull()
        assertThat(parseXtreamExpirationDate("-1")).isNull()
        assertThat(parseXtreamExpirationDate("1710801000")).isEqualTo(1710801000000L)
    }

    @Test
    fun `authenticate applies the panel timezone to the expiration date`() = runBlocking {
        val provider = authProvider("Active", expDate = "2025-07-01 12:00:00", timezone = "Europe/Amsterdam")

        assertThat(provider.authenticate().getOrNull()?.expirationDate).isEqualTo(epoch("2025-07-01T10:00:00Z"))
        assertThat(authProvider("Active", expDate = "0").authenticate().getOrNull()?.expirationDate).isNull()
    }

    private class FakeApi(
        private val auth: XtreamAuthResponse,
        private val epg: XtreamEpgResponse
    ) : XtreamApiService {
        var epgRequests = 0
            private set

        override suspend fun authenticate(endpoint: String, requestProfile: HttpRequestProfile) = auth
        override suspend fun getLiveCategories(endpoint: String, requestProfile: HttpRequestProfile): List<XtreamCategory> = emptyList()
        override suspend fun getLiveStreams(endpoint: String, requestProfile: HttpRequestProfile): List<XtreamStream> = emptyList()
        override suspend fun getVodCategories(endpoint: String, requestProfile: HttpRequestProfile): List<XtreamCategory> = emptyList()
        override suspend fun getVodStreams(endpoint: String, requestProfile: HttpRequestProfile): List<XtreamStream> = emptyList()
        override suspend fun getVodInfo(endpoint: String, requestProfile: HttpRequestProfile) = XtreamVodInfoResponse()
        override suspend fun getSeriesCategories(endpoint: String, requestProfile: HttpRequestProfile): List<XtreamCategory> = emptyList()
        override suspend fun getSeriesList(endpoint: String, requestProfile: HttpRequestProfile): List<XtreamSeriesItem> = emptyList()
        override suspend fun getSeriesInfo(endpoint: String, requestProfile: HttpRequestProfile) = XtreamSeriesInfoResponse()
        override suspend fun getShortEpg(endpoint: String, requestProfile: HttpRequestProfile): XtreamEpgResponse {
            epgRequests++
            return epg
        }
        override suspend fun getFullEpg(endpoint: String, requestProfile: HttpRequestProfile): XtreamEpgResponse {
            epgRequests++
            return epg
        }
    }
}
