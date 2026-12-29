package com.streamvault.app.streamcheck

import com.streamvault.app.plugins.StreamVaultPluginManager
import com.streamvault.domain.model.Channel
import com.streamvault.domain.model.Result
import com.streamvault.domain.model.StreamInfo
import com.streamvault.domain.repository.ChannelRepository
import com.streamvault.domain.streamcheck.ChannelStreamSource
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Inject

/** Resolves a channel's link the way playback does: the provider's own link first, then the plugins. */
class AppChannelStreamSource internal constructor(
    private val channelRepository: ChannelRepository,
    private val preparePlayback: suspend (StreamInfo) -> Result<StreamInfo>,
    private val stopPlayback: (StreamInfo) -> Unit
) : ChannelStreamSource {
    @Inject
    constructor(channelRepository: ChannelRepository, pluginManager: StreamVaultPluginManager) :
        this(channelRepository, pluginManager::preparePlaybackStreamInfo, pluginManager::stopPreviewPlayback)

    override suspend fun resolve(channel: Channel): Result<StreamInfo> =
        when (val resolved = channelRepository.getStreamInfo(channel)) {
            is Result.Success -> preparePlayback(resolved.data)
            else -> resolved
        }

    override fun release(streamInfo: StreamInfo) = stopPlayback(streamInfo)
}

@Module
@InstallIn(SingletonComponent::class)
abstract class AppStreamCheckBindings {
    @Binds
    abstract fun bindChannelStreamSource(source: AppChannelStreamSource): ChannelStreamSource
}
