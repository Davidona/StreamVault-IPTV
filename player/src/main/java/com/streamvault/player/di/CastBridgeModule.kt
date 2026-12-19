package com.streamvault.player.di

import com.streamvault.player.castbridge.CastAudioBridge
import com.streamvault.player.castbridge.Media3CastAudioBridge
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent

@Module
@InstallIn(SingletonComponent::class)
abstract class CastBridgeModule {
    @Binds
    abstract fun bindCastAudioBridge(bridge: Media3CastAudioBridge): CastAudioBridge
}
