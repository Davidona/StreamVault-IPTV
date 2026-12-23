package com.streamvault.feature.settings.presentation

import androidx.lifecycle.ViewModel
import com.streamvault.domain.usecase.LocalMediaParentalAccess
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject

/** Gives the recordings list the parental rules; the list itself belongs to [SettingsViewModel]. */
@HiltViewModel
internal class RecordingParentalViewModel @Inject constructor(
    val access: LocalMediaParentalAccess
) : ViewModel()
