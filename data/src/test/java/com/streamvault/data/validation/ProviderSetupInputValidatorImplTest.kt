package com.streamvault.data.validation

import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.manager.ValidatedXtreamProviderInput
import com.streamvault.domain.model.Result
import com.streamvault.domain.model.StalkerAuthMode
import com.streamvault.domain.provider.ProviderInputError
import com.streamvault.domain.provider.ProviderInputField
import com.streamvault.domain.provider.ProviderInputIssue
import com.streamvault.domain.provider.findProviderInputError
import org.junit.Test

class ProviderSetupInputValidatorImplTest {

    private val validator = ProviderSetupInputValidatorImpl()

    @Test
    fun `validateXtream rejects blank password for new providers`() {
        val result = validator.validateXtream(
            serverUrl = "https://example.com",
            username = "alice",
            password = "",
            allowBlankPassword = false,
            name = "Premium"
        )

        assertThat(result).isInstanceOf(Result.Error::class.java)
        assertThat((result as Result.Error).message).isEqualTo("Please enter password")
    }

    @Test
    fun `validateXtream allows blank password when editing existing providers`() {
        val result = validator.validateXtream(
            serverUrl = "https://example.com",
            username = "alice",
            password = "",
            allowBlankPassword = true,
            name = "Premium"
        )

        assertThat(result).isInstanceOf(Result.Success::class.java)
        assertThat((result as Result.Success).data.password).isEmpty()
    }

    @Test
    fun `validateXtream rejects control characters in password`() {
        val result = validator.validateXtream(
            serverUrl = "https://example.com",
            username = "alice",
            password = "sec\u0000ret",
            allowBlankPassword = false,
            name = "Premium"
        )

        assertThat(result).isInstanceOf(Result.Error::class.java)
        assertThat((result as Result.Error).message).isEqualTo("Password cannot contain control characters.")
    }

    // ── Stalker semantic validation ──────────────────────────────────────────

    private fun stalkerResult(
        timezone: String = "UTC",
        locale: String = "en",
        deviceProfile: String = "MAG250",
        authMode: StalkerAuthMode = StalkerAuthMode.AUTO,
        username: String = "",
        password: String = "",
        macAddress: String = "00:1A:79:12:34:56",
        httpHeaders: String = ""
    ) = validator.validateStalker(
        portalUrl = "https://portal.example.com",
        macAddress = macAddress,
        name = "MAG",
        authMode = authMode,
        username = username,
        password = password,
        httpUserAgent = "",
        httpHeaders = httpHeaders,
        deviceProfile = deviceProfile,
        timezone = timezone,
        locale = locale,
        serialNumber = "",
        deviceId = "",
        deviceId2 = "",
        signature = ""
    )

    @Test
    fun `validateStalker accepts blank optional fields and uses defaults`() {
        val result = stalkerResult(timezone = "", locale = "", deviceProfile = "")
        assertThat(result).isInstanceOf(Result.Success::class.java)
    }

    @Test
    fun `validateStalker allows blank custom header values for default-header removal`() {
        val result = stalkerResult(httpHeaders = "Referer: | X-Test: hello")
        assertThat(result).isInstanceOf(Result.Success::class.java)
    }

    @Test
    fun `validateStalker accepts valid timezone`() {
        assertThat(stalkerResult(timezone = "America/New_York")).isInstanceOf(Result.Success::class.java)
        assertThat(stalkerResult(timezone = "Europe/London")).isInstanceOf(Result.Success::class.java)
        assertThat(stalkerResult(timezone = "UTC")).isInstanceOf(Result.Success::class.java)
    }

    @Test
    fun `validateStalker rejects unknown timezone identifier`() {
        val result = stalkerResult(timezone = "Not/ATimezone")
        assertThat(result).isInstanceOf(Result.Error::class.java)
        assertThat((result as Result.Error).message).contains("recognized")
    }

    @Test
    fun `validateStalker rejects timezone with semicolon that would break cookie header`() {
        // Cookie header: "timezone=<value>" — a semicolon splits into a new cookie pair.
        val result = stalkerResult(timezone = "UTC;injected=value")
        assertThat(result).isInstanceOf(Result.Error::class.java)
        assertThat((result as Result.Error).message).contains("characters that are not allowed")
    }

    @Test
    fun `validateStalker rejects timezone with comma that would break cookie header`() {
        val result = stalkerResult(timezone = "UTC,extra")
        assertThat(result).isInstanceOf(Result.Error::class.java)
        assertThat((result as Result.Error).message).contains("characters that are not allowed")
    }

    @Test
    fun `validateStalker accepts valid BCP-47 locale`() {
        assertThat(stalkerResult(locale = "en")).isInstanceOf(Result.Success::class.java)
        assertThat(stalkerResult(locale = "en-US")).isInstanceOf(Result.Success::class.java)
        assertThat(stalkerResult(locale = "fr")).isInstanceOf(Result.Success::class.java)
        assertThat(stalkerResult(locale = "zh-Hans")).isInstanceOf(Result.Success::class.java)
    }

    @Test
    fun `validateStalker rejects locale with semicolon that would break cookie header`() {
        val result = stalkerResult(locale = "en;injected=value")
        assertThat(result).isInstanceOf(Result.Error::class.java)
        assertThat((result as Result.Error).message).contains("language tag")
    }

    @Test
    fun `validateStalker rejects locale that does not match BCP-47 pattern`() {
        val result = stalkerResult(locale = "not a locale")
        assertThat(result).isInstanceOf(Result.Error::class.java)
        assertThat((result as Result.Error).message).contains("language tag")
    }

    @Test
    fun `validateStalker accepts valid device profile tokens`() {
        assertThat(stalkerResult(deviceProfile = "MAG250")).isInstanceOf(Result.Success::class.java)
        assertThat(stalkerResult(deviceProfile = "MAG254")).isInstanceOf(Result.Success::class.java)
        assertThat(stalkerResult(deviceProfile = "Model.X-1")).isInstanceOf(Result.Success::class.java)
    }

    @Test
    fun `validateStalker rejects device profile with semicolon that would break cookie header`() {
        val result = stalkerResult(deviceProfile = "MAG250;injected=evil")
        assertThat(result).isInstanceOf(Result.Error::class.java)
        assertThat((result as Result.Error).message).contains("Device profile must contain only")
    }

    @Test
    fun `validateStalker rejects device profile with spaces`() {
        val result = stalkerResult(deviceProfile = "MAG 250")
        assertThat(result).isInstanceOf(Result.Error::class.java)
        assertThat((result as Result.Error).message).contains("Device profile must contain only")
    }

    @Test
    fun `validateStalker auto mode accepts credentials without mac`() {
        val result = stalkerResult(
            authMode = StalkerAuthMode.AUTO,
            username = "portalUser",
            password = "portalPass",
            macAddress = ""
        )
        assertThat(result).isInstanceOf(Result.Success::class.java)
    }

    @Test
    fun `validateStalker credentials only requires username and password`() {
        val success = stalkerResult(
            authMode = StalkerAuthMode.CREDENTIALS_ONLY,
            username = "portalUser",
            password = "portalPass",
            macAddress = ""
        )
        assertThat(success).isInstanceOf(Result.Success::class.java)

        val failure = stalkerResult(
            authMode = StalkerAuthMode.CREDENTIALS_ONLY,
            username = "portalUser",
            password = "",
            macAddress = ""
        )
        assertThat(failure).isInstanceOf(Result.Error::class.java)
    }

    @Test
    fun `validateStalker mac plus credentials requires both identities`() {
        val result = stalkerResult(
            authMode = StalkerAuthMode.MAC_PLUS_CREDENTIALS,
            username = "portalUser",
            password = "portalPass",
            macAddress = "00:1A:79:12:34:56"
        )
        assertThat(result).isInstanceOf(Result.Success::class.java)

        val missingMac = stalkerResult(
            authMode = StalkerAuthMode.MAC_PLUS_CREDENTIALS,
            username = "portalUser",
            password = "portalPass",
            macAddress = ""
        )
        assertThat(missingMac).isInstanceOf(Result.Error::class.java)
    }

    @Test
    fun `validateXtream adds http scheme to scheme-less hosts`() {
        val result = validator.validateXtream(
            serverUrl = "myiptv.example:8080",
            username = "alice",
            password = "secret",
            allowBlankPassword = false,
            name = "Premium"
        )

        assertThat(result).isInstanceOf(Result.Success::class.java)
        assertThat((result as Result.Success).data.serverUrl).isEqualTo("http://myiptv.example:8080")
    }

    @Test
    fun `validateXtream records whether the scheme was added`() {
        fun schemeAdded(url: String) =
            (validator.validateXtream(url, "u", "p", false, "", "", "") as Result.Success).data.serverUrlSchemeAdded

        assertThat(schemeAdded("panel.example.com")).isTrue()
        assertThat(schemeAdded("http://panel.example.com")).isFalse()
        assertThat(schemeAdded("HTTPS://panel.example.com")).isFalse()
    }

    @Test
    fun `validateXtream splits pasted get php link into server username and password`() {
        val result = validator.validateXtream(
            serverUrl = "http://myiptv.example:8080/get.php?username=u1&password=p%401&type=m3u_plus&output=ts",
            username = "",
            password = "",
            allowBlankPassword = false,
            name = "Premium"
        )

        assertThat(result).isInstanceOf(Result.Success::class.java)
        val data = (result as Result.Success).data
        assertThat(data.serverUrl).isEqualTo("http://myiptv.example:8080")
        assertThat(data.username).isEqualTo("u1")
        assertThat(data.password).isEqualTo("p@1")
    }

    @Test
    fun `validateXtream splits pasted player_api php link into server username and password`() {
        val data = splitGetPhp("http://myiptv.example:8080/panel/player_api.php?username=u1&password=p%401")
        assertThat(data.serverUrl).isEqualTo("http://myiptv.example:8080/panel")
        assertThat(data.username).isEqualTo("u1")
        assertThat(data.password).isEqualTo("p@1")
        assertThat(splitGetPhp("myiptv.example/player_api.php?username=u&password=p&action=get_live_streams").serverUrl)
            .isEqualTo("http://myiptv.example")
    }

    private fun splitGetPhp(link: String): ValidatedXtreamProviderInput {
        val result = validator.validateXtream(
            serverUrl = link,
            username = "",
            password = "",
            allowBlankPassword = false,
            name = "Premium"
        )
        assertThat(result).isInstanceOf(Result.Success::class.java)
        return (result as Result.Success).data
    }

    @Test
    fun `validateXtream keeps literal plus in pasted get php password`() {
        assertThat(splitGetPhp("http://h.example/get.php?username=u&password=ab+12&type=m3u").password)
            .isEqualTo("ab+12")
        assertThat(splitGetPhp("http://h.example/get.php?username=u&password=ab%2B12&type=m3u").password)
            .isEqualTo("ab+12")
        assertThat(splitGetPhp("http://h.example/get.php?username=u&password=a%20b&type=m3u").password)
            .isEqualTo("a b")
    }

    @Test
    fun `validateXtream keeps path prefix of pasted get php link`() {
        val data = splitGetPhp("http://h.example:8080/panel/get.php?username=u&password=p&type=m3u")

        assertThat(data.serverUrl).isEqualTo("http://h.example:8080/panel")
    }

    private fun issueOf(result: Result<*>): ProviderInputError? =
        (result as Result.Error).exception.findProviderInputError()

    @Test
    fun `validation failures carry typed issues instead of relying on message text`() {
        assertThat(issueOf(validator.validateXtream("", "u", "p", false, "", "", "")))
            .isEqualTo(ProviderInputError(ProviderInputIssue.SERVER_URL_REQUIRED))
        assertThat(issueOf(validator.validateXtream("http://h.example", "", "p", false, "", "", "")))
            .isEqualTo(ProviderInputError(ProviderInputIssue.USERNAME_REQUIRED))
        assertThat(issueOf(validator.validateXtream("ftp://h.example", "u", "p", false, "", "", "")))
            .isEqualTo(ProviderInputError(ProviderInputIssue.XTREAM_URL_SCHEME))
        assertThat(issueOf(validator.validateM3u("", "", "", "")))
            .isEqualTo(ProviderInputError(ProviderInputIssue.M3U_URL_REQUIRED))
        assertThat(issueOf(validator.validateJellyfin("", "u", "p", "")))
            .isEqualTo(ProviderInputError(ProviderInputIssue.JELLYFIN_SERVER_URL_REQUIRED))
    }

    @Test
    fun `stalker issues carry arguments and fields`() {
        assertThat(issueOf(stalkerResult(timezone = "Nowhere/Land")))
            .isEqualTo(ProviderInputError(ProviderInputIssue.TIMEZONE_UNKNOWN))
        assertThat(issueOf(stalkerResult(macAddress = "")))
            .isEqualTo(ProviderInputError(ProviderInputIssue.MAC_OR_USERNAME_REQUIRED))
        assertThat(issueOf(stalkerResult(httpHeaders = "X-A: 1 | X-A: 2")))
            .isEqualTo(ProviderInputError(ProviderInputIssue.HEADERS_DUPLICATE, listOf("X-A")))
        val bad = validator.validateStalker(
            "https://portal.example.com", "00:1A:79:12:34:56", "MAG", StalkerAuthMode.AUTO, "", "", false,
            "", "", "MAG250", "UTC", "en", "", "zz!", "", "", ""
        )
        val error = issueOf(bad)
        assertThat(error?.issue).isEqualTo(ProviderInputIssue.IDENTITY_UNSUPPORTED)
        assertThat(error?.identityField).isEqualTo(ProviderInputField.DEVICE_ID)
        assertThat(error?.englishMessage).isEqualTo((bad as Result.Error).message)
    }

    @Test
    fun `validateJellyfin keeps a scheme-less LAN address for the http-https probe and trims trailing slash`() {
        val result = validator.validateJellyfin("  192.168.1.10:8096/  ", "alice", "pw", "")

        val data = (result as Result.Success).data
        assertThat(data.serverUrl).isEqualTo("192.168.1.10:8096")
        assertThat(data.name).isEqualTo("192.168.1.10:8096")
    }

    @Test
    fun `validateJellyfin lowercases an uppercase scheme and rejects whitespace in the host`() {
        val ok = validator.validateJellyfin("HTTP://Jelly.local:8096/", "alice", "pw", "")
        assertThat((ok as Result.Success).data.serverUrl).isEqualTo("http://Jelly.local:8096")

        assertThat(issueOf(validator.validateJellyfin("http://my host:8096", "alice", "pw", "")))
            .isEqualTo(ProviderInputError(ProviderInputIssue.URL_WHITESPACE))
    }

    @Test
    fun `validateJellyfin drops the web client page from a pasted browser address`() {
        fun url(typed: String) =
            (validator.validateJellyfin(typed, "alice", "pw", "") as Result.Success).data.serverUrl

        assertThat(url("http://host:8096/web/index.html#!/home")).isEqualTo("http://host:8096")
        assertThat(url("http://host:8096/web/#/home.html?x=1")).isEqualTo("http://host:8096")
        assertThat(url("https://host/jellyfin/web/index.html")).isEqualTo("https://host/jellyfin")
        assertThat(url("host:8096/web")).isEqualTo("host:8096")
        assertThat(url("http://web")).isEqualTo("http://web")
        assertThat(url("http://host/webtv")).isEqualTo("http://host/webtv")
    }

    @Test
    fun `validateJellyfin keeps the password as typed and accepts an empty one`() {
        fun password(typed: String) =
            (validator.validateJellyfin("http://h.example", "alice", typed, "") as Result.Success).data.password

        assertThat(password(" pw ")).isEqualTo(" pw ")
        assertThat(password("")).isEmpty()
    }

    @Test
    fun `validateJellyfin requires a username`() {
        assertThat(issueOf(validator.validateJellyfin("http://h.example:8096", "   ", "pw", "")))
            .isEqualTo(ProviderInputError(ProviderInputIssue.JELLYFIN_USERNAME_REQUIRED))
    }

    @Test
    fun `validateJellyfinQuickConnect normalises the url without forcing https`() {
        val result = validator.validateJellyfinQuickConnect("192.168.1.10:8096/", "")

        assertThat((result as Result.Success).data.serverUrl).isEqualTo("192.168.1.10:8096")
    }

    @Test
    fun `validateM3u adds http to a scheme-less Xtream get php link`() {
        val result = validator.validateM3u("host.example:8080/get.php?username=u&password=p&type=m3u_plus", "", "", "")

        assertThat((result as Result.Success).data.url)
            .isEqualTo("http://host.example:8080/get.php?username=u&password=p&type=m3u_plus")
    }

    @Test
    fun `validateM3u adds http to a scheme-less Stalker live php link`() {
        val result = validator.validateM3u(
            "host.example:8080/play/live.php?mac=00:1A:79:12:34:56&stream=1&extension=ts", "", "", ""
        )

        assertThat((result as Result.Success).data.url)
            .isEqualTo("http://host.example:8080/play/live.php?mac=00:1A:79:12:34:56&stream=1&extension=ts")
    }

    @Test
    fun `validateM3u leaves plain playlists and local sources untouched`() {
        listOf(
            "host.example/list.m3u",
            "file:///storage/emulated/0/list.m3u"
        ).forEach { input ->
            val result = validator.validateM3u(input, "", "", "")
            assertThat((result as Result.Success).data.url).isEqualTo(input)
        }
    }
}
