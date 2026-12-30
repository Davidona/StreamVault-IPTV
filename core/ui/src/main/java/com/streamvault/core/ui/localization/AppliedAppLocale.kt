package com.streamvault.core.ui.localization

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The language the application resources are in. A view model that keeps resolved strings in its
 * state collects this to build them again, because it outlives a language change.
 */
object AppliedAppLocale {
    private val state = MutableStateFlow("")
    val languageTag: StateFlow<String> = state.asStateFlow()

    /** Call after the application resources were updated. */
    fun publish(languageTag: String) {
        state.value = languageTag
    }
}
