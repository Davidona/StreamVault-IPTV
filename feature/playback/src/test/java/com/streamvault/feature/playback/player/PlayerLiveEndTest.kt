package com.streamvault.feature.playback.player

import android.content.Context
import com.streamvault.domain.model.ContentType
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.mock
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever

/** A live stream the player could not keep open must not stay on a frozen picture. */
class PlayerLiveEndTest {

    @Test
    fun `a live stream that ends offers retry`() {
        val context: Context = mock { on { getString(any()) } doReturn "Connection lost" }
        val viewModel: PlayerViewModel = mock()
        whenever(viewModel.appContext).thenReturn(context)
        whenever(viewModel.isCatchUpPlayback).thenReturn(MutableStateFlow(false))
        whenever(viewModel.currentContentType).thenReturn(ContentType.LIVE)

        viewModel.handlePlaybackEnded()

        verify(viewModel).showPlaybackFailure("Connection lost")
    }
}
