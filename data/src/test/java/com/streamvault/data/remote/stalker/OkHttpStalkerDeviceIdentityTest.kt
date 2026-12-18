package com.streamvault.data.remote.stalker

import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.DiscoveryBudget
import com.streamvault.domain.model.Result
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Test

class OkHttpStalkerDeviceIdentityTest {

    private val oldFirmware =
        """{"js":{"status":1,"msg":"Old firmware, missing metrics or hash","block_msg":"Your device is not supported."}}"""
    private val accepted = """{"js":{"name":"Living Room","status":"1"}}"""
    private val vectorHash = "a7b48b071a49ed4fe8eef23ede037a0bbc6c29d4"
    private val vectorSn = "2213785DC6113"
    private val vectorDeviceId = "667094E7E8FF0347F6EC27A8E8115BE76E2AA9CD5C8F13C6FA00BCEDFAC02B41"
    private val vectorDeviceId2 = "76BB47AD943CD405AE0D7B464481A95DAE3BF121E88D2C2AD0238B8335BD186D"

    private class ProfileRequest(
        val hwVersion2: String,
        val sn: String,
        val deviceId: String,
        val deviceId2: String,
        val metrics: String,
        val stbType: String,
        val ver: String,
        val authSecondStep: String
    )

    private fun service(
        requests: MutableList<ProfileRequest>,
        profileResponse: (Int) -> String
    ) = OkHttpStalkerApiService(
        okHttpClient = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val request = chain.request()
                val action = request.url.queryParameter("action").orEmpty()
                val body = when (action) {
                    "handshake" -> """{"js":{"token":"token-123","random":"challenge-456"}}"""
                    "get_profile" -> {
                        requests += ProfileRequest(
                            hwVersion2 = request.url.queryParameter("hw_version_2").orEmpty(),
                            sn = request.url.queryParameter("sn").orEmpty(),
                            deviceId = request.url.queryParameter("device_id").orEmpty(),
                            deviceId2 = request.url.queryParameter("device_id2").orEmpty(),
                            metrics = request.url.queryParameter("metrics").orEmpty(),
                            stbType = request.url.queryParameter("stb_type").orEmpty(),
                            ver = request.url.queryParameter("ver").orEmpty(),
                            authSecondStep = request.url.queryParameter("auth_second_step").orEmpty()
                        )
                        profileResponse(requests.size)
                    }
                    else -> error("Unexpected action '$action'")
                }
                Response.Builder()
                    .request(request)
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(body.toResponseBody("application/json".toMediaType()))
                    .build()
            }
            .build(),
        json = Json { ignoreUnknownKeys = true }
    )

    private fun profile(
        serial: String = "",
        deviceId: String = "",
        deviceId2: String = ""
    ) = buildStalkerDeviceProfile(
        portalUrl = "https://portal.example.com/c",
        macAddress = "00:1A:79:12:34:56",
        deviceProfile = "MAG250",
        timezone = "UTC",
        locale = "en",
        serialNumberOverride = serial,
        deviceIdOverride = deviceId,
        deviceId2Override = deviceId2,
        // Rejection tests walk every compatibility attempt; keep the budget from ending them early.
        discoveryBudget = DiscoveryBudget(maxRequests = 1_000)
    )

    @Test
    fun rejected_profile_is_retried_once_with_mac_derived_identity() = runTest {
        val requests = mutableListOf<ProfileRequest>()
        val service = service(requests) { count -> if (count == 1) oldFirmware else accepted }

        val result = service.authenticate(profile())

        assertThat(result).isInstanceOf(Result.Success::class.java)
        assertThat(requests).hasSize(2)
        assertThat(requests[0].hwVersion2).isEmpty()
        assertThat(requests[0].sn).isEmpty()
        val derived = requests[1]
        assertThat(derived.hwVersion2).isEqualTo(vectorHash)
        assertThat(derived.sn).isEqualTo(vectorSn)
        assertThat(derived.deviceId).isEqualTo(vectorDeviceId)
        assertThat(derived.deviceId2).isEqualTo(vectorDeviceId2)
        assertThat(derived.metrics).contains("\"sn\":\"$vectorSn\"")
        assertThat(derived.metrics).contains("\"uid\":\"$vectorDeviceId2\"")
        assertThat(requests[0].authSecondStep).isEqualTo("0")
        assertThat(derived.authSecondStep).isEqualTo("1")
        val providerProfile = (result as Result.Success).data.second
        assertThat(providerProfile.macDerivedIdentity).isTrue()
    }

    @Test
    fun once_identity_is_required_every_later_attempt_sends_it() = runTest {
        val requests = mutableListOf<ProfileRequest>()
        val service = service(requests) { oldFirmware }

        val result = service.authenticate(profile())

        assertThat(result).isInstanceOf(Result.Error::class.java)
        val error = (result as Result.Error).exception
        assertThat(error).isInstanceOf(StalkerApiError.DeviceIdentityRejected::class.java)
        assertThat(requests.size).isGreaterThan(2)
        // Only the very first attempt goes out blank; discovery keeps the derived identity after.
        assertThat(requests.first().hwVersion2).isEmpty()
        assertThat(requests.drop(1).map { it.hwVersion2 }.toSet()).containsExactly(vectorHash)
    }

    @Test
    fun derived_retry_keeps_user_entered_values() = runTest {
        val requests = mutableListOf<ProfileRequest>()
        val service = service(requests) { count -> if (count == 1) oldFirmware else accepted }

        val result = service.authenticate(profile(serial = "MYSERIAL", deviceId = "MYDEVICEID"))

        assertThat(result).isInstanceOf(Result.Success::class.java)
        val derived = requests[1]
        assertThat(derived.sn).isEqualTo("MYSERIAL")
        assertThat(derived.deviceId).isEqualTo("MYDEVICEID")
        assertThat(derived.deviceId2).isEqualTo(vectorDeviceId2)
        assertThat(derived.hwVersion2).isEqualTo(vectorHash)
    }

    @Test
    fun invalid_hash_does_not_trigger_a_derived_retry() = runTest {
        val requests = mutableListOf<ProfileRequest>()
        val service = service(requests) { """{"js":{"status":1,"msg":"Invalid hash"}}""" }

        val result = service.authenticate(profile())

        assertThat(result).isInstanceOf(Result.Error::class.java)
        val error = (result as Result.Error).exception
        assertThat(error).isInstanceOf(StalkerApiError.DeviceIdentityRejected::class.java)
        assertThat((error as StalkerApiError.DeviceIdentityRejected).invalidHash).isTrue()
        assertThat(requests.map { it.hwVersion2 }.toSet()).containsExactly("")
    }

    @Test
    fun generic_profile_rejection_does_not_stop_discovery() = runTest {
        val requests = mutableListOf<ProfileRequest>()
        val service = service(requests) { """{"js":{"status":1,"msg":"Something unexpected"}}""" }

        val result = service.authenticate(profile())

        assertThat(result).isInstanceOf(Result.Error::class.java)
        assertThat((result as Result.Error).exception).isInstanceOf(StalkerApiError.Authorization::class.java)
        assertThat(requests.size).isGreaterThan(1)
    }

    @Test
    fun default_profile_sends_empty_hardware_hash() = runTest {
        val requests = mutableListOf<ProfileRequest>()
        val service = service(requests) { accepted }

        val result = service.authenticate(profile())

        assertThat(result).isInstanceOf(Result.Success::class.java)
        assertThat(requests.single().hwVersion2).isEmpty()
        assertThat((result as Result.Success).data.second.macDerivedIdentity).isFalse()
        assertThat(requests.single().ver).contains("Player Engine version: 0x566")
        assertThat(requests.single().authSecondStep).isEqualTo("0")
    }

    @Test
    fun portal_that_checks_the_hash_only_on_the_first_auth_step_accepts_the_derived_retry() = runTest {
        // Behaviour seen on a real Ministra 5.6.8 portal: no hash is "missing", a made-up hash
        // is "Not valid hash" on step 0, and any non-empty hash passes on auth_second_step=1.
        val requests = mutableListOf<ProfileRequest>()
        val service = service(requests) {
            val request = requests.last()
            when {
                request.hwVersion2.isEmpty() -> oldFirmware
                request.authSecondStep != "1" ->
                    """{"js":{"status":1,"msg":"Not valid hash","block_msg":"Your device is not supported."}}"""
                else -> accepted
            }
        }

        val result = service.authenticate(profile())

        assertThat(result).isInstanceOf(Result.Success::class.java)
        assertThat(requests).hasSize(2)
        assertThat((result as Result.Success).data.second.macDerivedIdentity).isTrue()
    }
}
