package com.streamvault.data.remote.stalker

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class StalkerDerivedIdentityTest {

    private val expected = StalkerDerivedIdentity(
        serialNumber = "2213785DC6113",
        deviceId = "667094E7E8FF0347F6EC27A8E8115BE76E2AA9CD5C8F13C6FA00BCEDFAC02B41",
        deviceId2 = "76BB47AD943CD405AE0D7B464481A95DAE3BF121E88D2C2AD0238B8335BD186D",
        hardwareHash = "a7b48b071a49ed4fe8eef23ede037a0bbc6c29d4"
    )

    @Test
    fun derives_known_vectors() {
        assertThat(deriveStalkerIdentity("00:1A:79:12:34:56")).isEqualTo(expected)
    }

    @Test
    fun lowercase_dash_and_bare_macs_derive_the_same_identity() {
        assertThat(deriveStalkerIdentity("00:1a:79:12:34:56")).isEqualTo(expected)
        assertThat(deriveStalkerIdentity("00-1A-79-12-34-56")).isEqualTo(expected)
        assertThat(deriveStalkerIdentity("001a79123456")).isEqualTo(expected)
    }

    @Test
    fun device_ids_differ() {
        val identity = deriveStalkerIdentity("00:1A:79:12:34:56")!!
        assertThat(identity.deviceId).isNotEqualTo(identity.deviceId2)
    }

    @Test
    fun invalid_macs_return_null() {
        assertThat(deriveStalkerIdentity("")).isNull()
        assertThat(deriveStalkerIdentity("00:1A:79:12:34")).isNull()
        assertThat(deriveStalkerIdentity("00:1A:79:12:34:5G")).isNull()
        assertThat(deriveStalkerIdentity("00:1A:79:12:34:56:78")).isNull()
        assertThat(normalizeStalkerMac("00-1a-79-12-34-56")).isEqualTo("00:1A:79:12:34:56")
        assertThat(normalizeStalkerMac("nonsense")).isNull()
    }

    @Test
    fun advanced_options_flag_round_trips_and_defaults_to_false() {
        val encoded = StalkerAdvancedOptionsCodec.encode(StalkerAdvancedOptions(macDerivedIdentity = true))
        assertThat(StalkerAdvancedOptionsCodec.decode(encoded).macDerivedIdentity).isTrue()
        assertThat(StalkerAdvancedOptionsCodec.decode("""{"hwVersion":"1.7-BD-00"}""").macDerivedIdentity).isFalse()
        assertThat(StalkerAdvancedOptionsCodec.encode(StalkerAdvancedOptions())).isEmpty()
    }

    @Test
    fun device_profile_fills_only_blank_fields_when_flag_is_set() {
        val profile = buildStalkerDeviceProfile(
            portalUrl = "https://portal.example.com/c",
            macAddress = "00:1A:79:12:34:56",
            deviceProfile = "MAG250",
            timezone = "UTC",
            locale = "en",
            serialNumberOverride = "mine123",
            stalkerAdvancedOptionsJson = StalkerAdvancedOptionsCodec.encode(
                StalkerAdvancedOptions(macDerivedIdentity = true)
            )
        )
        assertThat(profile.serialNumber).isEqualTo("MINE123")
        assertThat(profile.deviceId).isEqualTo(expected.deviceId)
        assertThat(profile.deviceId2).isEqualTo(expected.deviceId2)
    }

    @Test
    fun device_profile_stays_blank_without_flag() {
        val profile = buildStalkerDeviceProfile(
            portalUrl = "https://portal.example.com/c",
            macAddress = "00:1A:79:12:34:56",
            deviceProfile = "MAG250",
            timezone = "UTC",
            locale = "en"
        )
        assertThat(profile.serialNumber).isEmpty()
        assertThat(profile.deviceId).isEmpty()
        assertThat(profile.deviceId2).isEmpty()
    }
}
