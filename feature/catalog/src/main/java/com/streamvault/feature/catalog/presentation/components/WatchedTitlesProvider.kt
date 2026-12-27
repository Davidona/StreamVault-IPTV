package com.streamvault.feature.catalog.presentation.components

import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.streamvault.data.preferences.PreferencesRepository
import com.streamvault.domain.model.Movie
import com.streamvault.domain.model.Result
import com.streamvault.domain.model.WatchedTitles
import com.streamvault.domain.repository.PlaybackHistoryRepository
import com.streamvault.domain.usecase.SetWatchedState
import com.streamvault.feature.catalog.api.CatalogMessage
import com.streamvault.feature.catalog.presentation.catalogMessageText
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** What posters and their menus need to know about watched titles. Posters outside a catalog screen show no tick. */
class WatchedTitlesState(
    val titles: WatchedTitles = WatchedTitles(),
    /** Marks or unmarks a movie. Null in incognito, which saves nothing. */
    val onToggleMovie: ((Movie) -> Unit)? = null
)

val LocalWatchedTitles = compositionLocalOf { WatchedTitlesState() }

@HiltViewModel
class WatchedTitlesViewModel @Inject constructor(
    playbackHistoryRepository: PlaybackHistoryRepository,
    preferencesRepository: PreferencesRepository,
    private val setWatchedState: SetWatchedState
) : ViewModel() {
    val titles: StateFlow<WatchedTitles> = playbackHistoryRepository.observeWatchedTitles()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), WatchedTitles())

    val isIncognito: StateFlow<Boolean> = preferencesRepository.isIncognitoMode
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    private val _failures = MutableSharedFlow<CatalogMessage>(extraBufferCapacity = 1)
    val failures: SharedFlow<CatalogMessage> = _failures.asSharedFlow()

    private var job: Job? = null

    fun toggleMovie(movie: Movie) {
        if (job?.isActive == true) return
        val watched = movie in titles.value
        job = viewModelScope.launch {
            val result = if (watched) {
                setWatchedState.markMovieUnwatched(movie, movie.variants.map { it.rawMovieId })
            } else {
                setWatchedState.markMovieWatched(movie)
            }
            if (result is Result.Error) _failures.emit(CatalogMessage.WatchedChangeFailed)
        }
    }
}

/** Gives every poster in [content] its watched tick, and movie menus their mark action. */
@Composable
internal fun ProvideWatchedTitles(
    viewModel: WatchedTitlesViewModel = hiltViewModel(),
    content: @Composable () -> Unit
) {
    val titles by viewModel.titles.collectAsStateWithLifecycle()
    val isIncognito by viewModel.isIncognito.collectAsStateWithLifecycle()
    val context = LocalContext.current
    LaunchedEffect(viewModel) {
        viewModel.failures.collect { message ->
            Toast.makeText(context, context.catalogMessageText(message), Toast.LENGTH_SHORT).show()
        }
    }
    val state = remember(titles, isIncognito, viewModel) {
        WatchedTitlesState(titles, (viewModel::toggleMovie).takeUnless { isIncognito })
    }
    CompositionLocalProvider(LocalWatchedTitles provides state, content = content)
}
