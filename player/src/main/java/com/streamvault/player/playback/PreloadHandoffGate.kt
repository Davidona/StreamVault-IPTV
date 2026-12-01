package com.streamvault.player.playback

import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import java.util.Collections
import java.util.IdentityHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import okhttp3.Interceptor
import okhttp3.Response

/**
 * Per-source switch for a preloaded VOD source. While closed, the source behaves as a background
 * preload: no foreground byte accounting and PRELOAD timeouts. The engine opens it once when the
 * preloaded item becomes the playing item; from then on, new transfers and requests behave like
 * those of a normally built foreground source.
 */
class PreloadHandoffGate(
    private val foregroundTimeoutProfile: PlayerTimeoutProfile
) {
    private val handedOff = AtomicBoolean(false)

    val isHandedOff: Boolean get() = handedOff.get()

    fun markHandedOff() {
        handedOff.set(true)
    }

    fun currentTimeoutProfile(): PlayerTimeoutProfile =
        if (isHandedOff) foregroundTimeoutProfile else PlayerTimeoutProfile.PRELOAD
}

/**
 * Forwards transfer events only after hand-off, so background preload bytes are never counted as
 * foreground bitrate. Start/end stay paired: only transfers started after hand-off get an end.
 * Bytes are forwarded for any transfer once handed off, so a long progressive read that started
 * during preload is measured from the hand-off onward.
 */
@UnstableApi
internal class HandoffGatedTransferListener(
    private val gate: PreloadHandoffGate,
    private val delegate: TransferListener
) : TransferListener {
    private val forwardedTransfers: MutableSet<DataSource> =
        Collections.synchronizedSet(Collections.newSetFromMap(IdentityHashMap()))

    override fun onTransferInitializing(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean) {
        if (gate.isHandedOff) delegate.onTransferInitializing(source, dataSpec, isNetwork)
    }

    override fun onTransferStart(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean) {
        if (!gate.isHandedOff) return
        forwardedTransfers += source
        delegate.onTransferStart(source, dataSpec, isNetwork)
    }

    override fun onBytesTransferred(
        source: DataSource,
        dataSpec: DataSpec,
        isNetwork: Boolean,
        bytesTransferred: Int
    ) {
        if (gate.isHandedOff) delegate.onBytesTransferred(source, dataSpec, isNetwork, bytesTransferred)
    }

    override fun onTransferEnd(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean) {
        if (forwardedTransfers.remove(source)) delegate.onTransferEnd(source, dataSpec, isNetwork)
    }
}

/** Applies the gate's current timeout profile to each new request (and its connection). */
internal class HandoffTimeoutInterceptor(
    private val gate: PreloadHandoffGate
) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        if (!gate.isHandedOff) return chain.proceed(chain.request())
        val profile = gate.currentTimeoutProfile()
        return chain
            .withConnectTimeout(profile.connectTimeoutMs.toInt(), TimeUnit.MILLISECONDS)
            .withReadTimeout(profile.readTimeoutMs.toInt(), TimeUnit.MILLISECONDS)
            .withWriteTimeout(profile.writeTimeoutMs.toInt(), TimeUnit.MILLISECONDS)
            .proceed(chain.request())
    }
}
