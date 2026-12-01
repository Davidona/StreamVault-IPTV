@file:androidx.media3.common.util.UnstableApi

package com.streamvault.app.tvinput

import android.content.Intent
import androidx.media3.common.C
import com.google.common.truth.Truth.assertThat
import com.streamvault.app.MainActivity
import com.streamvault.app.navigation.ExternalItemLinkCodec
import com.streamvault.core.navigation.ExternalItemAction
import com.streamvault.core.navigation.ExternalItemType
import com.streamvault.domain.model.Channel
import com.streamvault.domain.model.DrmInfo
import com.streamvault.domain.model.DrmScheme
import com.streamvault.domain.model.StaticClearKey
import com.streamvault.domain.model.StaticClearKeyLicense
import com.streamvault.domain.model.StreamInfo
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class TvInputLinkAndDrmTest {

    @Test
    fun channelAppLinkSurvivesIntentUriRoundTripAsLivePlayLink() {
        val context = RuntimeEnvironment.getApplication()
        val channel = Channel(id = 42L, name = "News", providerId = 3L, streamUrl = "https://example.com/news.m3u8")

        val restored = Intent.parseUri(buildChannelAppLinkUri(context, channel), Intent.URI_INTENT_SCHEME)
        val link = ExternalItemLinkCodec.decode(requireNotNull(restored.data))

        assertThat(restored.action).isEqualTo(Intent.ACTION_VIEW)
        assertThat(restored.component?.className).isEqualTo(MainActivity::class.java.name)
        assertThat(link?.type).isEqualTo(ExternalItemType.LIVE)
        assertThat(link?.id).isEqualTo(42L)
        assertThat(link?.providerId).isEqualTo(3L)
        assertThat(link?.action).isEqualTo(ExternalItemAction.PLAY)
        assertThat(restored.toUri(0)).doesNotContain("example.com")
    }

    @Test
    fun manifestLicenseDrmLeavesLicenseUriUnset() {
        val item = tvInputMediaItem(
            StreamInfo(
                url = "https://example.com/live.mpd",
                drmInfo = DrmInfo(scheme = DrmScheme.WIDEVINE, useManifestLicenseUrl = true)
            )
        )

        val drm = requireNotNull(item.localConfiguration?.drmConfiguration)
        assertThat(drm.scheme).isEqualTo(C.WIDEVINE_UUID)
        assertThat(drm.licenseUri).isNull()
    }

    @Test
    fun remoteLicenseDrmCarriesLicenseUriAndHeaders() {
        val item = tvInputMediaItem(
            StreamInfo(
                url = "https://example.com/live.mpd",
                drmInfo = DrmInfo(
                    scheme = DrmScheme.PLAYREADY,
                    licenseUrl = "https://license.example.com/pr",
                    headers = mapOf("X-Token" to "abc")
                )
            )
        )

        val drm = requireNotNull(item.localConfiguration?.drmConfiguration)
        assertThat(drm.scheme).isEqualTo(C.PLAYREADY_UUID)
        assertThat(drm.licenseUri.toString()).isEqualTo("https://license.example.com/pr")
        assertThat(drm.licenseRequestHeaders).containsEntry("X-Token", "abc")
    }

    @Test
    fun clearStreamHasNoDrmConfiguration() {
        val item = tvInputMediaItem(StreamInfo(url = "https://example.com/live.m3u8"))

        assertThat(item.localConfiguration?.drmConfiguration).isNull()
    }

    @Test
    fun staticClearKeyResponseListsEveryKey() {
        val license = StaticClearKeyLicense(
            keys = listOf(StaticClearKey("a1", "b1"), StaticClearKey("a2", "b2")),
            fingerprint = "fp"
        )

        val json = String(staticClearKeyLicenseResponse(license), Charsets.UTF_8)

        assertThat(json).isEqualTo(
            "{\"keys\":[{\"kty\":\"oct\",\"kid\":\"a1\",\"k\":\"b1\"}," +
                "{\"kty\":\"oct\",\"kid\":\"a2\",\"k\":\"b2\"}],\"type\":\"temporary\"}"
        )
    }
}
