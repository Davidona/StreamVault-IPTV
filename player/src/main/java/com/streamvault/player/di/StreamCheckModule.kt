package com.streamvault.player.di

import com.streamvault.domain.streamcheck.ChannelStreamProbe
import com.streamvault.player.streamcheck.Media3ChannelStreamProbe
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent

@Module
@InstallIn(SingletonComponent::class)
abstract class StreamCheckModule {
    @Binds
    abstract fun bindChannelStreamProbe(probe: Media3ChannelStreamProbe): ChannelStreamProbe
}
