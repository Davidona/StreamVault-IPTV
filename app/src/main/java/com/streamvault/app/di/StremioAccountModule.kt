package com.streamvault.app.di

import android.content.Context
import com.streamvault.data.security.CredentialCrypto
import com.streamvault.data.stremio.account.*
import com.streamvault.domain.model.stremio.StremioAccount
import com.streamvault.domain.repository.StremioAddonRepository
import com.streamvault.domain.repository.StremioPlaybackHistoryRepository
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton
import okhttp3.OkHttpClient

@Module
@InstallIn(SingletonComponent::class)
object StremioAccountModule {
    @Provides @Singleton
    fun streamingService(@ApplicationContext context: Context, crypto: CredentialCrypto, client: OkHttpClient): com.streamvault.domain.model.stremio.StremioStreamingService =
        StremioStreamingServiceImpl(EncryptedStremioAccountStore(context, crypto, "stremio_streaming_service"), client)
    @Provides @Singleton
    fun account(@ApplicationContext context: Context,crypto: CredentialCrypto,client: OkHttpClient,
        addons: StremioAddonRepository,histories: StremioPlaybackHistoryRepository,
        privacy: com.streamvault.domain.repository.PlaybackHistoryRepository,
        preferences: com.streamvault.domain.settings.SettingsPreferences): StremioAccount =
        StremioAccountService(StremioAccountApi(client),EncryptedStremioAccountStore(context,crypto),addons,histories,
            allowed={ !privacy.isIncognitoModeEnabled() },historyClearedAt={ preferences.getHistoryClearedAtMs() ?: 0L })
}
