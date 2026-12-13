package com.streamvault.domain.repository

import com.streamvault.domain.model.Movie
import com.streamvault.domain.model.Series
import com.streamvault.domain.model.VodCopy

/**
 * Finds the same title in the other enabled members of the active combined source ("Also on").
 * Both calls return an empty list unless the active live source is a combined profile and the
 * item's provider is one of its enabled members. At most one copy per member, in member priority order.
 */
interface VodCopyRepository {
    suspend fun otherMovieCopies(movie: Movie): List<VodCopy>
    suspend fun otherSeriesCopies(series: Series): List<VodCopy>
}
