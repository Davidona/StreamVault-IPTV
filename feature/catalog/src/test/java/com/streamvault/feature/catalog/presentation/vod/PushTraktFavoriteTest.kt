package com.streamvault.feature.catalog.presentation.vod

import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.trakt.TraktFavoriteActionResult
import com.streamvault.domain.trakt.TraktFavoriteFailure
import com.streamvault.domain.trakt.TraktFavoriteIdentity
import com.streamvault.domain.trakt.TraktFavoriteType
import com.streamvault.domain.trakt.TraktFavorites
import kotlinx.coroutines.runBlocking
import org.junit.Test

class PushTraktFavoriteTest {
    private class Recording(var result: TraktFavoriteActionResult = TraktFavoriteActionResult.Success) : TraktFavorites {
        val pushed = mutableListOf<Pair<TraktFavoriteIdentity, Boolean>>()
        override suspend fun setFavorited(identity: TraktFavoriteIdentity, favorited: Boolean): TraktFavoriteActionResult {
            pushed += identity to favorited
            return result
        }
    }

    @Test
    fun `pushes titles with a TMDB id and reports only real failures`() = runBlocking {
        val favorites = Recording()

        assertThat(pushTraktFavorite(favorites, TraktFavoriteType.MOVIE, 603L, true)).isTrue()
        assertThat(pushTraktFavorite(favorites, TraktFavoriteType.SHOW, null, true)).isTrue()
        assertThat(favorites.pushed)
            .containsExactly(TraktFavoriteIdentity(TraktFavoriteType.MOVIE, 603L) to true)

        favorites.result = TraktFavoriteActionResult.Failure(TraktFavoriteFailure.DISCONNECTED)
        assertThat(pushTraktFavorite(favorites, TraktFavoriteType.MOVIE, 603L, false)).isTrue()
    }
}
