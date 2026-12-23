package com.streamvault.feature.provider.setup

import android.content.Context
import com.streamvault.domain.model.ProviderType
import com.streamvault.domain.provider.HttpStatusFailure
import com.streamvault.domain.provider.ProviderSetupDetail
import com.streamvault.domain.provider.ProviderSetupDetailCarrier
import com.streamvault.domain.provider.ProviderSetupFailure
import com.streamvault.domain.provider.ProviderSetupFailureKind
import com.streamvault.domain.provider.findProviderInputError
import com.streamvault.domain.provider.findProviderSetupDetail
import com.streamvault.domain.usecase.ValidateAndAddProviderResult
import com.streamvault.feature.provider.R
import java.io.IOException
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
        val input = failure.findProviderInputError()
        return when {
            input != null -> ProviderInputMessages.format(context, input)

            failure.findProviderSetupDetail() == ProviderSetupDetail.INITIAL_SYNC_FAILED ->
                context.getString(R.string.setup_error_login_sync_playlist)

            providerFailure?.kind == ProviderSetupFailureKind.CREDENTIALS_UNREADABLE ->
                context.getString(R.string.setup_error_credentials_unreadable)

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

            else -> context.getString(R.string.setup_error_generic)
        }
    }

    fun m3u(context: Context, result: ValidateAndAddProviderResult.Error): String =
        if (result.exception.isStreamInsteadOfPlaylist()) {
            context.getString(R.string.setup_error_m3u_link_is_stream)
        } else if (result.exception.findProviderInputError() == null &&
            result.exception.findProviderSetupDetail() == ProviderSetupDetail.INITIAL_SYNC_FAILED
        ) {
            context.getString(R.string.setup_error_playlist_sync_content)
        } else {
            xtream(context, result)
        }

    fun stalker(context: Context, result: ValidateAndAddProviderResult.Error): String {
        val failure = result.exception
        val providerFailure = failure.findProviderSetupFailure()
        val detail = failure.findProviderSetupDetail()
        val input = failure.findProviderInputError()
        return when {
            input != null -> ProviderInputMessages.format(context, input)

            detail == ProviderSetupDetail.INITIAL_SYNC_FAILED ->
                context.getString(R.string.setup_error_login_sync_channels)

            detail == ProviderSetupDetail.STALKER_CREDENTIALS_REQUIRED ->
                context.getString(R.string.setup_error_stalker_credentials_required)

            detail == ProviderSetupDetail.STALKER_MAC_PARTIAL ->
                context.getString(R.string.setup_error_stalker_mac_partial)

            detail == ProviderSetupDetail.STALKER_STRICT_MAG ->
                context.getString(R.string.setup_error_stalker_strict_mag)

            detail == ProviderSetupDetail.STALKER_LEGACY_RETRY ->
                context.getString(R.string.setup_error_stalker_legacy_retry)

            detail == ProviderSetupDetail.STALKER_RECIPE_REDISCOVERY ->
                context.getString(R.string.setup_error_stalker_recipe_failed)

            detail == ProviderSetupDetail.STALKER_PROFILE_UNSUPPORTED ->
                context.getString(R.string.setup_error_stalker_profile_unsupported)

            detail == ProviderSetupDetail.STALKER_NO_RECIPE ->
                context.getString(R.string.setup_error_stalker_no_recipe)

            providerFailure?.kind == ProviderSetupFailureKind.CREDENTIALS_UNREADABLE ->
                context.getString(R.string.setup_error_credentials_unreadable)

            failure.hasCause<SSLPeerUnverifiedException>() ||
                failure.hasCause<CertificateException>() ||
                failure.hasCause<SSLException>() ->
                context.getString(R.string.setup_error_tls_untrusted)

            providerFailure?.kind == ProviderSetupFailureKind.AUTHENTICATION ->
                context.getString(R.string.setup_error_login_failed)

            failure.hasCause<SocketTimeoutException>() ||
                failure.hasCause<InterruptedIOException>() ||
                failure.hasCause<UnknownHostException>() ||
                failure.hasCause<ConnectException>() ||
                failure.hasCause<NoRouteToHostException>() ||
                providerFailure?.kind == ProviderSetupFailureKind.NETWORK ->
                context.getString(R.string.setup_error_cannot_reach_portal)

            else -> context.getString(R.string.setup_error_generic)
        }
    }

    fun jellyfin(context: Context, result: ValidateAndAddProviderResult.Error): String {
        val failure = result.exception
        val providerFailure = failure.findProviderSetupFailure()
        val input = failure.findProviderInputError()
        return when {
            input != null -> ProviderInputMessages.format(context, input)

            failure.findProviderSetupDetail() == ProviderSetupDetail.INITIAL_SYNC_FAILED ->
                context.getString(R.string.setup_error_login_sync_jellyfin)

            providerFailure?.kind == ProviderSetupFailureKind.CREDENTIALS_UNREADABLE ->
                context.getString(R.string.setup_error_credentials_unreadable)

            failure.hasCause<SSLPeerUnverifiedException>() ||
                failure.hasCause<CertificateException>() ||
                failure.hasCause<SSLException>() ->
                context.getString(R.string.setup_error_tls_untrusted)

            providerFailure?.kind == ProviderSetupFailureKind.AUTHENTICATION ->
                context.getString(R.string.setup_error_login_failed)

            providerFailure?.kind == ProviderSetupFailureKind.REQUEST &&
                (providerFailure.statusCode in setOf(403, 408, 429) ||
                    (providerFailure.statusCode ?: 0) in 500..599) ->
                context.getString(R.string.setup_error_server_busy)

            failure.hasCause<SocketTimeoutException>() ||
                failure.hasCause<InterruptedIOException>() ||
                failure.hasCause<UnknownHostException>() ||
                failure.hasCause<ConnectException>() ||
                failure.hasCause<NoRouteToHostException>() ||
                providerFailure?.kind == ProviderSetupFailureKind.NETWORK ->
                context.getString(R.string.setup_error_cannot_reach_server)

            else -> context.getString(R.string.setup_error_generic)
        }
    }

    /** The reason the sync of an already saved provider failed. */
    fun syncFailure(context: Context, failure: Throwable, type: ProviderType): String {
        val providerFailure = failure.findProviderSetupFailure()
        val input = failure.findProviderInputError()
        val status = generateSequence(failure) { it.cause }
            .filterIsInstance<HttpStatusFailure>().firstOrNull()?.statusCode
            ?: providerFailure?.statusCode
        return when {
            input != null -> ProviderInputMessages.format(context, input)

            failure.isStreamInsteadOfPlaylist() -> context.getString(R.string.setup_error_m3u_link_is_stream)

            providerFailure?.kind == ProviderSetupFailureKind.CREDENTIALS_UNREADABLE ->
                context.getString(R.string.setup_error_credentials_unreadable)

            failure.hasCause<SSLException>() || failure.hasCause<CertificateException>() ->
                context.getString(R.string.setup_error_tls_untrusted)

            providerFailure?.kind == ProviderSetupFailureKind.AUTHENTICATION || status == 401 ->
                context.getString(R.string.setup_error_login_failed)

            status == 408 || status == 429 || (status != null && status in 500..599) ->
                context.getString(R.string.setup_error_server_busy)

            status != null && status in 400..499 ->
                context.getString(R.string.setup_error_server_refused, status)

            providerFailure?.kind == ProviderSetupFailureKind.RESPONSE_TOO_LARGE ->
                context.getString(R.string.setup_error_response_too_large)

            providerFailure?.kind == ProviderSetupFailureKind.PARSING ->
                context.getString(R.string.setup_error_unreadable_data)

            failure.hasCause<IOException>() || providerFailure?.kind == ProviderSetupFailureKind.NETWORK ->
                context.getString(
                    if (type == ProviderType.STALKER_PORTAL) R.string.setup_error_cannot_reach_portal
                    else R.string.setup_error_cannot_reach_server
                )

            // The playlist importer reports unusable content (no entries, not M3U) this way.
            type == ProviderType.M3U && failure.hasCause<IllegalStateException>() ->
                context.getString(R.string.setup_error_unreadable_data)

            else -> context.getString(R.string.setup_error_generic)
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

    /** Looks through the whole chain: a saved-provider wrapper carries its own detail on top. */
    private fun Throwable?.isStreamInsteadOfPlaylist(): Boolean =
        generateSequence(this) { it.cause }.any {
            (it as? ProviderSetupDetailCarrier)?.detail == ProviderSetupDetail.M3U_LINK_IS_STREAM
        }

    private inline fun <reified T : Throwable> Throwable?.hasCause(): Boolean =
        generateSequence(this) { it.cause }.filterIsInstance<T>().any()

}
