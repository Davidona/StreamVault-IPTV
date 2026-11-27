@file:androidx.media3.common.util.UnstableApi

package com.streamvault.app.tvinput

import androidx.media3.common.C
import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.DrmInfo
import com.streamvault.domain.model.DrmScheme
import com.streamvault.domain.model.StaticClearKey
import com.streamvault.domain.model.StaticClearKeyLicense
import com.streamvault.domain.model.StreamInfo
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class TvInputDrmConfigurationTest {
    @Test
    fun `drm flags are carried into the media item configuration`() {
        val config = DrmInfo(
            scheme = DrmScheme.WIDEVINE,
            licenseUrl = "https://license.example.com/w",
            multiSession = true,
            forceDefaultLicenseUrl = true,
            playClearContentWithoutKey = true
        ).toDrmConfiguration()

        assertThat(config.scheme).isEqualTo(C.WIDEVINE_UUID)
        assertThat(config.multiSession).isTrue()
        assertThat(config.forceDefaultLicenseUri).isTrue()
        assertThat(config.playClearContentWithoutKey).isTrue()
    }

    @Test
    fun `drm flags default to off`() {
        val config = DrmInfo(scheme = DrmScheme.WIDEVINE, licenseUrl = "https://license.example.com/w")
            .toDrmConfiguration()

        assertThat(config.multiSession).isFalse()
        assertThat(config.forceDefaultLicenseUri).isFalse()
        assertThat(config.playClearContentWithoutKey).isFalse()
        assertThat(config.licenseRequestHeaders).isEmpty()
    }

    @Test
    fun `scheme maps to the matching drm uuid`() {
        val clearKey = StaticClearKeyLicense(listOf(StaticClearKey("a", "b")), "fp")

        assertThat(DrmInfo(DrmScheme.PLAYREADY, useManifestLicenseUrl = true).toDrmConfiguration().scheme)
            .isEqualTo(C.PLAYREADY_UUID)
        assertThat(DrmInfo(DrmScheme.CLEARKEY, staticClearKeyLicense = clearKey).toDrmConfiguration().scheme)
            .isEqualTo(C.CLEARKEY_UUID)
    }

    @Test
    fun `static clear key stream keeps the url and still gets a drm configuration`() {
        val clearKey = StaticClearKeyLicense(listOf(StaticClearKey("a", "b")), "fp")
        val item = tvInputMediaItem(
            StreamInfo(
                url = "https://example.com/live.mpd",
                drmInfo = DrmInfo(DrmScheme.CLEARKEY, staticClearKeyLicense = clearKey)
            )
        )

        assertThat(item.localConfiguration?.uri.toString()).isEqualTo("https://example.com/live.mpd")
        assertThat(item.localConfiguration?.drmConfiguration?.scheme).isEqualTo(C.CLEARKEY_UUID)
        assertThat(item.localConfiguration?.drmConfiguration?.licenseUri).isNull()
    }

    @Test
    fun `clear key response escapes quotes and backslashes in key material`() {
        val license = StaticClearKeyLicense(listOf(StaticClearKey("k\"id", "v\\al")), "fp")

        val json = String(staticClearKeyLicenseResponse(license), Charsets.UTF_8)

        assertThat(json).contains("\"kid\":\"k\\\"id\"")
        assertThat(json).contains("\"k\":\"v\\\\al\"")
    }

    @Test
    fun `single key response has no trailing comma`() {
        val license = StaticClearKeyLicense(listOf(StaticClearKey("a", "b")), "fp")

        assertThat(String(staticClearKeyLicenseResponse(license), Charsets.UTF_8))
            .isEqualTo("{\"keys\":[{\"kty\":\"oct\",\"kid\":\"a\",\"k\":\"b\"}],\"type\":\"temporary\"}")
    }
}
