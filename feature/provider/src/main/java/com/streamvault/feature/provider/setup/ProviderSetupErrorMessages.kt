package com.streamvault.feature.provider.setup

import android.content.Context
import com.streamvault.domain.provider.ProviderSetupFailure
import com.streamvault.domain.provider.ProviderSetupFailureKind
import com.streamvault.domain.usecase.ValidateAndAddProviderResult
import com.streamvault.feature.provider.R
import java.io.InterruptedIOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.security.cert.CertificateException
import javax.net.ssl.SSLException
import javax.net.ssl.SSLPeerUnverifiedException

internal object ProviderSetupErrorMessages {
    fun xtream(context: Context, result: ValidateAndAddProviderResult.Error): String {
        val failure = result.exception
        val providerFailure = failure.findProviderSetupFailure()
        return when {
            result.message.startsWith(PROVIDER_LOGIN_SYNC_FAILED_PREFIX, ignoreCase = true) ->
                context.getString(R.string.setup_error_login_sync_playlist)

            providerFailure?.kind == ProviderSetupFailureKind.CREDENTIALS_UNREADABLE ->
                providerFailure.throwable.message ?: context.getString(R.string.setup_error_credentials_unreadable)

            failure.hasCause<SSLPeerUnverifiedException>() ||
                failure.hasCause<CertificateException>() ||
                failure.hasCause<SSLException>() ->
                context.getString(R.string.setup_error_tls_untrusted)

            providerFailure?.kind == ProviderSetupFailureKind.AUTHENTICATION ->
                context.getString(R.string.setup_error_login_failed)

            providerFailure?.kind == ProviderSetupFailureKind.REQUEST &&
                providerFailure.statusCode in setOf(403, 408, 429) ->
                context.getString(R.string.setup_error_server_busy)

            providerFailure?.kind == ProviderSetupFailureKind.REQUEST && providerFailure.statusCode == 401 ->
                context.getString(R.string.setup_error_login_failed)

            providerFailure?.kind == ProviderSetupFailureKind.REQUEST &&
                providerFailure.statusCode != null && providerFailure.statusCode in 500..599 ->
                context.getString(R.string.setup_error_server_busy)

            failure.hasCause<SocketTimeoutException>() ||
                failure.hasCause<InterruptedIOException>() ||
                failure.hasCause<UnknownHostException>() ||
                failure.hasCause<ConnectException>() ||
                failure.hasCause<NoRouteToHostException>() ||
                providerFailure?.kind == ProviderSetupFailureKind.NETWORK ->
                context.getString(R.string.setup_error_cannot_reach_server)

            providerFailure?.kind == ProviderSetupFailureKind.RESPONSE_TOO_LARGE ->
                context.getString(R.string.setup_error_response_too_large)

            providerFailure?.kind == ProviderSetupFailureKind.PARSING ->
                context.getString(R.string.setup_error_unreadable_data)

            else -> result.message
        }
    }

    fun m3u(context: Context, result: ValidateAndAddProviderResult.Error): String =
        if (result.message.startsWith(M3U_PLAYLIST_SYNC_FAILED_PREFIX, ignoreCase = true)) {
            context.getString(R.string.setup_error_playlist_sync_content)
        } else {
            xtream(context, result)
        }

    fun stalker(context: Context, result: ValidateAndAddProviderResult.Error): String {
        if (result.message.startsWith(PROVIDER_LOGIN_SYNC_FAILED_PREFIX, ignoreCase = true)) {
            return context.getString(R.string.setup_error_login_sync_channels)
        }
        val failure = result.exception
        val providerFailure = failure.findProviderSetupFailure()
        return when {
            result.message.contains("requires account credentials", ignoreCase = true) ->
                context.getString(R.string.setup_error_stalker_credentials_required)

            result.message.contains("partially accepted MAC identity", ignoreCase = true) ->
                context.getString(R.string.setup_error_stalker_mac_partial)

            result.message.contains("stricter MAG emulation", ignoreCase = true) ->
                context.getString(R.string.setup_error_stalker_strict_mag)

            result.message.contains("legacy MAG recipe", ignoreCase = true) ->
                context.getString(R.string.setup_error_stalker_legacy_retry)

            result.message.contains("rediscovery attempted", ignoreCase = true) ->
                context.getString(R.string.setup_error_stalker_recipe_failed)

            result.message.contains("unsupported portal profile", ignoreCase = true) ->
                context.getString(R.string.setup_error_stalker_profile_unsupported)

            result.message.contains("no working recipe succeeded", ignoreCase = true) ->
                context.getString(R.string.setup_error_stalker_no_recipe)

            providerFailure?.kind == ProviderSetupFailureKind.CREDENTIALS_UNREADABLE ->
                providerFailure.throwable.message ?: context.getString(R.string.setup_error_credentials_unreadable)

            failure.hasCause<SSLPeerUnverifiedException>() ||
                failure.hasCause<CertificateException>() ||
                failure.hasCause<SSLException>() ->
                context.getString(R.string.setup_error_tls_untrusted)

            failure.hasCause<SocketTimeoutException>() ||
                failure.hasCause<InterruptedIOException>() ||
                failure.hasCause<UnknownHostException>() ||
                failure.hasCause<ConnectException>() ||
                failure.hasCause<NoRouteToHostException>() ||
                providerFailure?.kind == ProviderSetupFailureKind.NETWORK ->
                context.getString(R.string.setup_error_cannot_reach_portal)

            else -> result.message
        }
    }

    fun jellyfin(context: Context, result: ValidateAndAddProviderResult.Error): String {
        val failure = result.exception
        val providerFailure = failure.findProviderSetupFailure()
        return when {
            result.message.startsWith(PROVIDER_LOGIN_SYNC_FAILED_PREFIX, ignoreCase = true) ->
                context.getString(R.string.setup_error_login_sync_jellyfin)

            providerFailure?.kind == ProviderSetupFailureKind.CREDENTIALS_UNREADABLE ->
                providerFailure.throwable.message ?: context.getString(R.string.setup_error_credentials_unreadable)

            failure.hasCause<SSLPeerUnverifiedException>() ||
                failure.hasCause<CertificateException>() ||
                failure.hasCause<SSLException>() ->
                context.getString(R.string.setup_error_tls_untrusted)

            failure.hasCause<SocketTimeoutException>() ||
                failure.hasCause<InterruptedIOException>() ||
                failure.hasCause<UnknownHostException>() ||
                failure.hasCause<ConnectException>() ||
                failure.hasCause<NoRouteToHostException>() ||
                providerFailure?.kind == ProviderSetupFailureKind.NETWORK ->
                context.getString(R.string.setup_error_cannot_reach_server)

            else -> result.message
        }
    }

    private data class FailureMatch(
        val throwable: Throwable,
        val failure: ProviderSetupFailure,
    ) {
        val kind: ProviderSetupFailureKind
            get() = failure.kind
        val statusCode: Int?
            get() = failure.statusCode
    }

    private fun Throwable?.findProviderSetupFailure(): FailureMatch? =
        generateSequence(this) { it.cause }
            .firstNotNullOfOrNull { throwable ->
                (throwable as? ProviderSetupFailure)?.let { FailureMatch(throwable, it) }
            }

    private inline fun <reified T : Throwable> Throwable?.hasCause(): Boolean =
        generateSequence(this) { it.cause }.filterIsInstance<T>().any()

    private const val PROVIDER_LOGIN_SYNC_FAILED_PREFIX =
        "Provider login succeeded, but initial sync failed"
    private const val M3U_PLAYLIST_SYNC_FAILED_PREFIX =
        "Playlist saved, but initial sync failed"
}
