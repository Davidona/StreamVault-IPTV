package com.streamvault.feature.settings.presentation

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.streamvault.feature.settings.R
import com.streamvault.core.ui.design.AppColors
import com.streamvault.core.ui.design.LocalAppSpacing
import com.streamvault.core.ui.design.requestFocusSafely
import com.streamvault.core.ui.layout.currentAppLayout
import com.streamvault.core.ui.device.rememberIsTelevisionDevice
import com.streamvault.domain.model.LiveRemoteLayout
import com.streamvault.domain.model.LiveStreamFormatMode
import com.streamvault.domain.model.LiveClockFont
import com.streamvault.domain.model.LiveClockPosition
import com.streamvault.domain.model.LiveClockSize
import com.streamvault.domain.model.PlayerBackButtonVisibility
import com.streamvault.domain.settings.PlaybackQualityProfile
import com.streamvault.player.playback.AudioDeviceCapabilities
import com.streamvault.player.playback.AudioRouteKind
import com.streamvault.player.playback.formatAudioCodecDisplayName

public fun LazyListScope.settingsPlaybackSection(
    uiState: SettingsUiState,
    page: SettingsPage? = null,
    viewModel: SettingsViewModel,
    timeshiftDepthLabel: String,
    timeshiftBackendLabel: String,
    audioDecoderModeLabel: String,
    videoDecoderModeLabel: String,
    playbackBufferModeLabel: String,
    audioOutputPreferenceLabel: String,
    castAudioConversionPreferenceLabel: String,
    externalPlaybackModeLabel: String,
    surfaceModeLabel: String,
    vodHttpProtocolLabel: String,
    playbackSpeedLabel: String,
    defaultStopTimerLabel: String,
    defaultIdleTimerLabel: String,
    audioVideoOffsetLabel: String,
    controlsTimeoutLabel: String,
    liveOverlayTimeoutLabel: String,
    noticeTimeoutLabel: String,
    diagnosticsTimeoutLabel: String,
    preferredAudioLanguageLabel: String,
    subtitleSizeLabel: String,
    subtitleTextColorLabel: String,
    subtitleBackgroundLabel: String,
    pinnedSubtitleLanguagesLabel: String,
    liveTranslationEndpointLabel: String,
    wifiQualityLabel: String,
    ethernetQualityLabel: String,
    lastSpeedTestLabel: String,
    lastSpeedTestSummary: String,
    speedTestRecommendationLabel: String,
    onShowTimeshiftDepthDialogChange: (Boolean) -> Unit,
    onShowTimeshiftBackendDialogChange: (Boolean) -> Unit,
    onShowAudioDecoderModeDialogChange: (Boolean) -> Unit,
    onShowVideoDecoderModeDialogChange: (Boolean) -> Unit,
    onShowPlaybackBufferModeDialogChange: (Boolean) -> Unit,
    onShowAudioOutputPreferenceDialogChange: (Boolean) -> Unit,
    onShowCastAudioConversionDialogChange: (Boolean) -> Unit,
    onShowExternalPlaybackModeDialogChange: (Boolean) -> Unit,
    onShowSurfaceModeDialogChange: (Boolean) -> Unit,
    onShowVodHttpProtocolDialogChange: (Boolean) -> Unit,
    onShowPlaybackSpeedDialogChange: (Boolean) -> Unit,
    onShowDefaultStopTimerDialogChange: (Boolean) -> Unit,
    onShowDefaultIdleTimerDialogChange: (Boolean) -> Unit,
    onShowAudioVideoOffsetDialogChange: (Boolean) -> Unit,
    onShowControlsTimeoutDialogChange: (Boolean) -> Unit,
    onShowLiveOverlayTimeoutDialogChange: (Boolean) -> Unit,
    onShowNoticeTimeoutDialogChange: (Boolean) -> Unit,
    onShowDiagnosticsTimeoutDialogChange: (Boolean) -> Unit,
    onShowAudioLanguageDialogChange: (Boolean) -> Unit,
    onShowSubtitleSizeDialogChange: (Boolean) -> Unit,
    onShowSubtitleTextColorDialogChange: (Boolean) -> Unit,
    onShowSubtitleBackgroundDialogChange: (Boolean) -> Unit,
    onShowPinnedSubtitleLanguagesDialogChange: (Boolean) -> Unit,
    onShowLiveTranslationEndpointDialogChange: (Boolean) -> Unit,
    onShowWifiQualityDialogChange: (Boolean) -> Unit,
    onShowEthernetQualityDialogChange: (Boolean) -> Unit,
    targetItemId: String? = null,
    targetFocusModifier: Modifier = Modifier,
    openOpenSubtitlesSignIn: Boolean = false,
) {
    item {
        val context = LocalContext.current
        val isPhone = currentAppLayout().isPhone
        val liveStreamFormatMode by viewModel.playerLiveStreamFormatMode.collectAsStateWithLifecycle()
        val m3uCatchUpQueryFormat by viewModel.m3uCatchUpQueryFormat.collectAsStateWithLifecycle()
        var showQualityProfileDialog by rememberSaveable { mutableStateOf(false) }
        var showCustomQualityHeightDialog by rememberSaveable { mutableStateOf(false) }
        var showCustomQualityBitrateDialog by rememberSaveable { mutableStateOf(false) }
        var showWifiQualityBitrateDialog by rememberSaveable { mutableStateOf(false) }
        var showEthernetQualityBitrateDialog by rememberSaveable { mutableStateOf(false) }
        var showSavedQualityLimitsDialog by rememberSaveable { mutableStateOf(false) }
        val savedQualityLimits by viewModel.savedPlaybackQualityLimits.collectAsStateWithLifecycle()
        var showM3uCatchUpQueryFormatDialog by rememberSaveable { mutableStateOf(false) }
        val qualityProfileOptions = remember { PlaybackQualityProfile.entries }
        val customQualityHeightOptions = remember { listOf(null, 480, 720, 1080, 2160) }
        val customQualityBitrateOptions = remember { listOf(null, 2_000_000L, 4_000_000L, 8_000_000L) }

        if (showQualityProfileDialog) {
            PremiumSelectionDialog(
                title = stringResource(R.string.settings_quality_profile_title),
                onDismiss = { showQualityProfileDialog = false }
            ) {
                qualityProfileOptions.forEachIndexed { index, profile ->
                    val label = when (profile) {
                        PlaybackQualityProfile.AUTO -> stringResource(R.string.settings_quality_cap_auto)
                        PlaybackQualityProfile.DATA_SAVER -> stringResource(R.string.settings_quality_profile_data_saver)
                        PlaybackQualityProfile.BALANCED -> stringResource(R.string.settings_quality_profile_balanced)
                        PlaybackQualityProfile.CUSTOM -> stringResource(R.string.settings_quality_profile_custom)
                    }
                    LevelOption(
                        level = index,
                        text = label,
                        currentLevel = if (uiState.playbackQualityPreferences.profile == profile) index else -1,
                        onSelect = {
                            viewModel.setPlaybackQualityProfile(profile)
                            showQualityProfileDialog = false
                        }
                    )
                }
            }
        }

        if (showSavedQualityLimitsDialog && savedQualityLimits.isNotEmpty()) {
            SavedQualityLimitsDialog(
                limits = savedQualityLimits,
                onRemove = { limit ->
                    viewModel.removeSavedPlaybackQualityLimit(limit.scope)
                    if (savedQualityLimits.size == 1) showSavedQualityLimitsDialog = false
                },
                onDismiss = { showSavedQualityLimitsDialog = false }
            )
        }

        if (showM3uCatchUpQueryFormatDialog) {
            SimpleTextValueDialog(
                title = stringResource(R.string.settings_m3u_catchup_query_format),
                subtitle = stringResource(R.string.settings_m3u_catchup_query_format_subtitle),
                initialValue = m3uCatchUpQueryFormat,
                onDismiss = { showM3uCatchUpQueryFormatDialog = false },
                onConfirm = { format ->
                    viewModel.setM3uCatchUpQueryFormat(format)
                    showM3uCatchUpQueryFormatDialog = false
                }
            )
        }

        if (showCustomQualityHeightDialog) {
            PremiumSelectionDialog(
                title = stringResource(R.string.settings_quality_custom_height),
                onDismiss = { showCustomQualityHeightDialog = false }
            ) {
                customQualityHeightOptions.forEachIndexed { index, height ->
                    LevelOption(
                        level = index,
                        text = formatQualityCapLabel(
                            height,
                            context.getString(R.string.settings_quality_cap_auto)
                        ),
                        currentLevel = if (uiState.playbackQualityPreferences.customLimit.maxVideoHeight == height) index else -1,
                        onSelect = {
                            viewModel.setCustomPlaybackMaxVideoHeight(height)
                            showCustomQualityHeightDialog = false
                        }
                    )
                }
            }
        }

        if (showCustomQualityBitrateDialog) {
            PremiumSelectionDialog(
                title = stringResource(R.string.settings_quality_custom_bitrate),
                onDismiss = { showCustomQualityBitrateDialog = false }
            ) {
                customQualityBitrateOptions.forEachIndexed { index, bitrate ->
                    val label = bitrate?.let { context.getString(R.string.settings_quality_cap_mbps, (it / 1_000_000L).toInt()) }
                        ?: stringResource(R.string.settings_quality_cap_no_limit)
                    LevelOption(
                        level = index,
                        text = label,
                        currentLevel = if (uiState.playbackQualityPreferences.customLimit.maxVideoBitrateBps == bitrate) index else -1,
                        onSelect = {
                            viewModel.setCustomPlaybackMaxVideoBitrate(bitrate)
                            showCustomQualityBitrateDialog = false
                        }
                    )
                }
            }
        }

        if (showWifiQualityBitrateDialog || showEthernetQualityBitrateDialog) {
            val isWifi = showWifiQualityBitrateDialog
            val currentBitrate = if (isWifi) {
                uiState.playbackQualityPreferences.wifiLimit.maxVideoBitrateBps
            } else {
                uiState.playbackQualityPreferences.ethernetLimit.maxVideoBitrateBps
            }
            PremiumSelectionDialog(
                title = stringResource(
                    if (isWifi) R.string.settings_wifi_quality_bitrate_cap
                    else R.string.settings_ethernet_quality_bitrate_cap
                ),
                onDismiss = {
                    showWifiQualityBitrateDialog = false
                    showEthernetQualityBitrateDialog = false
                }
            ) {
                customQualityBitrateOptions.forEachIndexed { index, bitrate ->
                    val label = bitrate?.let {
                        context.getString(R.string.settings_quality_cap_mbps, (it / 1_000_000L).toInt())
                    } ?: stringResource(R.string.settings_quality_cap_no_limit)
                    LevelOption(
                        level = index,
                        text = label,
                        currentLevel = if (currentBitrate == bitrate) index else -1,
                        onSelect = {
                            if (isWifi) viewModel.setWifiQualityBitrateCap(bitrate)
                            else viewModel.setEthernetQualityBitrateCap(bitrate)
                            showWifiQualityBitrateDialog = false
                            showEthernetQualityBitrateDialog = false
                        }
                    )
                }
            }
        }
        var showLiveStreamFormatDialog by rememberSaveable { mutableStateOf(false) }
        var showPlayerBackButtonVisibilityDialog by rememberSaveable { mutableStateOf(false) }
        val backButtonVisibilityOptions = remember { PlayerBackButtonVisibility.entries }
        val liveStreamFormatOptions = remember {
            listOf(
                LiveStreamFormatMode.AUTO,
                LiveStreamFormatMode.HLS,
                LiveStreamFormatMode.MPEG_TS
            )
        }
        if (showLiveStreamFormatDialog) {
            PremiumSelectionDialog(
                title = stringResource(R.string.settings_live_stream_format_title),
                onDismiss = { showLiveStreamFormatDialog = false }
            ) {
                liveStreamFormatOptions.forEachIndexed { index, mode ->
                    LevelOption(
                        level = index,
                        text = formatLiveStreamFormatModeLabel(mode),
                        currentLevel = if (liveStreamFormatMode == mode) index else -1,
                        onSelect = {
                            viewModel.setPlayerLiveStreamFormatMode(mode)
                            showLiveStreamFormatDialog = false
                        }
                    )
                }
            }
        }
        // Phone only: the row that opens it is not composed on a television.
        var showPhoneDoubleTapSeekDialog by rememberSaveable { mutableStateOf(false) }
        if (showPhoneDoubleTapSeekDialog) {
            PremiumSelectionDialog(
                title = stringResource(R.string.settings_phone_double_tap_seek),
                onDismiss = { showPhoneDoubleTapSeekDialog = false }
            ) {
                com.streamvault.domain.settings.PHONE_DOUBLE_TAP_SEEK_SECONDS_OPTIONS.forEachIndexed { index, seconds ->
                    LevelOption(
                        level = index,
                        text = stringResource(R.string.webhook_seconds, seconds),
                        currentLevel = if (uiState.phoneDoubleTapSeekSeconds == seconds) index else -1,
                        onSelect = {
                            viewModel.setPhoneDoubleTapSeekSeconds(seconds)
                            showPhoneDoubleTapSeekDialog = false
                        }
                    )
                }
            }
        }
        var showLiveClockPositionDialog by rememberSaveable { mutableStateOf(false) }
        var showLiveClockSizeDialog by rememberSaveable { mutableStateOf(false) }
        var showLiveClockFontDialog by rememberSaveable { mutableStateOf(false) }

        if (showLiveClockPositionDialog) {
            val positionLabels = mapOf(
                LiveClockPosition.TOP_START to stringResource(R.string.settings_live_clock_position_top_left),
                LiveClockPosition.TOP_END to stringResource(R.string.settings_live_clock_position_top_right),
                LiveClockPosition.BOTTOM_START to stringResource(R.string.settings_live_clock_position_bottom_left),
                LiveClockPosition.BOTTOM_END to stringResource(R.string.settings_live_clock_position_bottom_right)
            )
            PremiumSelectionDialog(
                title = stringResource(R.string.settings_select_live_clock_position),
                onDismiss = { showLiveClockPositionDialog = false }
            ) {
                LiveClockPosition.entries.forEachIndexed { index, position ->
                    LevelOption(
                        level = index,
                        text = positionLabels.getValue(position),
                        currentLevel = if (uiState.playerLiveClockPosition == position) index else -1,
                        onSelect = {
                            viewModel.setPlayerLiveClockPosition(position)
                            showLiveClockPositionDialog = false
                        }
                    )
                }
            }
        }

        if (showLiveClockSizeDialog) {
            val sizeLabels = mapOf(
                LiveClockSize.SMALL to stringResource(R.string.settings_live_clock_size_small),
                LiveClockSize.MEDIUM to stringResource(R.string.settings_live_clock_size_medium),
                LiveClockSize.LARGE to stringResource(R.string.settings_live_clock_size_large)
            )
            PremiumSelectionDialog(
                title = stringResource(R.string.settings_select_live_clock_size),
                onDismiss = { showLiveClockSizeDialog = false }
            ) {
                LiveClockSize.entries.forEachIndexed { index, size ->
                    LevelOption(
                        level = index,
                        text = sizeLabels.getValue(size),
                        currentLevel = if (uiState.playerLiveClockSize == size) index else -1,
                        onSelect = {
                            viewModel.setPlayerLiveClockSize(size)
                            showLiveClockSizeDialog = false
                        }
                    )
                }
            }
        }

        if (showLiveClockFontDialog) {
            val fontLabels = mapOf(
                LiveClockFont.CLEAN to stringResource(R.string.settings_live_clock_font_clean),
                LiveClockFont.DIGITAL_MONO to stringResource(R.string.settings_live_clock_font_digital_mono),
                LiveClockFont.CLASSIC_SERIF to stringResource(R.string.settings_live_clock_font_classic_serif)
            )
            PremiumSelectionDialog(
                title = stringResource(R.string.settings_select_live_clock_font),
                onDismiss = { showLiveClockFontDialog = false }
            ) {
                LiveClockFont.entries.forEachIndexed { index, font ->
                    LevelOption(
                        level = index,
                        text = fontLabels.getValue(font),
                        currentLevel = if (uiState.playerLiveClockFont == font) index else -1,
                        onSelect = {
                            viewModel.setPlayerLiveClockFont(font)
                            showLiveClockFontDialog = false
                        }
                    )
                }
            }
        }

        if (showPlayerBackButtonVisibilityDialog) {
            PremiumSelectionDialog(
                title = stringResource(R.string.settings_player_back_button_dialog_title),
                onDismiss = { showPlayerBackButtonVisibilityDialog = false }
            ) {
                backButtonVisibilityOptions.forEachIndexed { index, visibility ->
                    LevelOption(
                        level = index,
                        text = formatPlayerBackButtonVisibilityLabel(visibility, context),
                        currentLevel = if (uiState.playerBackButtonVisibility == visibility) index else -1,
                        onSelect = {
                            viewModel.setPlayerBackButtonVisibility(visibility)
                            showPlayerBackButtonVisibilityDialog = false
                        }
                    )
                }
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (page == null || page == SettingsPage.CLOCK) {
                SwitchSettingsRow(
                    label = stringResource(R.string.settings_live_clock),
                    value = stringResource(R.string.settings_live_clock_subtitle),
                    checked = uiState.playerLiveClockEnabled,
                    onCheckedChange = viewModel::setPlayerLiveClockEnabled
                ,
                    modifier = if (targetItemId == "live.clock_enabled") targetFocusModifier else Modifier,)
                SwitchSettingsRow(
                    label = stringResource(R.string.settings_movie_clock),
                    value = stringResource(R.string.settings_movie_clock_subtitle),
                    checked = uiState.playerMovieClockEnabled,
                    onCheckedChange = viewModel::setPlayerMovieClockEnabled,
                    modifier = if (targetItemId == "live.clock_movies") targetFocusModifier else Modifier,
                )
                SwitchSettingsRow(
                    label = stringResource(R.string.settings_series_clock),
                    value = stringResource(R.string.settings_series_clock_subtitle),
                    checked = uiState.playerSeriesClockEnabled,
                    onCheckedChange = viewModel::setPlayerSeriesClockEnabled,
                    modifier = if (targetItemId == "live.clock_series") targetFocusModifier else Modifier,
                )
                if (uiState.anyPlayerClockEnabled) {
                    ClickableSettingsRow(
                        label = stringResource(R.string.settings_live_clock_position),
                        value = when (uiState.playerLiveClockPosition) {
                            LiveClockPosition.TOP_START -> stringResource(R.string.settings_live_clock_position_top_left)
                            LiveClockPosition.TOP_END -> stringResource(R.string.settings_live_clock_position_top_right)
                            LiveClockPosition.BOTTOM_START -> stringResource(R.string.settings_live_clock_position_bottom_left)
                            LiveClockPosition.BOTTOM_END -> stringResource(R.string.settings_live_clock_position_bottom_right)
                        },
                        onClick = { showLiveClockPositionDialog = true }
                    ,
                        modifier = if (targetItemId == "live.clock_position") targetFocusModifier else Modifier,)
                    ClickableSettingsRow(
                        label = stringResource(R.string.settings_live_clock_size),
                        value = when (uiState.playerLiveClockSize) {
                            LiveClockSize.SMALL -> stringResource(R.string.settings_live_clock_size_small)
                            LiveClockSize.MEDIUM -> stringResource(R.string.settings_live_clock_size_medium)
                            LiveClockSize.LARGE -> stringResource(R.string.settings_live_clock_size_large)
                        },
                        onClick = { showLiveClockSizeDialog = true }
                    ,
                        modifier = if (targetItemId == "live.clock_size") targetFocusModifier else Modifier,)
                    ClickableSettingsRow(
                        label = stringResource(R.string.settings_live_clock_font),
                        value = when (uiState.playerLiveClockFont) {
                            LiveClockFont.CLEAN -> stringResource(R.string.settings_live_clock_font_clean)
                            LiveClockFont.DIGITAL_MONO -> stringResource(R.string.settings_live_clock_font_digital_mono)
                            LiveClockFont.CLASSIC_SERIF -> stringResource(R.string.settings_live_clock_font_classic_serif)
                        },
                        onClick = { showLiveClockFontDialog = true }
                    ,
                        modifier = if (targetItemId == "live.clock_font") targetFocusModifier else Modifier,)
                }
            }
            if (page == null || page == SettingsPage.TIMERS) {
                SwitchSettingsRow(
                    label = stringResource(R.string.settings_prevent_standby),
                    value = stringResource(R.string.settings_prevent_standby_subtitle),
                    checked = uiState.preventStandbyDuringPlayback,
                    onCheckedChange = viewModel::setPreventStandbyDuringPlayback
                ,
                    modifier = if (targetItemId == "playback.prevent_standby") targetFocusModifier else Modifier,)
                ClickableSettingsRow(
                    label = stringResource(R.string.settings_default_stop_timer),
                    value = defaultStopTimerLabel,
                    onClick = { onShowDefaultStopTimerDialogChange(true) }
                ,
                    modifier = if (targetItemId == "playback.stop_timer") targetFocusModifier else Modifier,)
                ClickableSettingsRow(
                    label = stringResource(R.string.settings_default_idle_standby_timer),
                    value = defaultIdleTimerLabel,
                    onClick = { onShowDefaultIdleTimerDialogChange(true) }
                ,
                    modifier = if (targetItemId == "playback.idle_timer") targetFocusModifier else Modifier,)
            }
            if (page == null || page == SettingsPage.CONTROLS) {
                // Touch settings of the phone player. A television has no touch player, so it never shows them.
                if (isPhone) {
                    SwitchSettingsRow(
                        label = stringResource(R.string.settings_phone_rotate_on_start),
                        value = stringResource(R.string.settings_phone_rotate_on_start_subtitle),
                        checked = uiState.phoneRotateOnPlaybackStart,
                        onCheckedChange = viewModel::setPhoneRotateOnPlaybackStart,
                        modifier = if (targetItemId == "playback.phone_rotate_on_start") targetFocusModifier else Modifier,
                    )
                    SwitchSettingsRow(
                        label = stringResource(R.string.settings_phone_background_playback),
                        value = stringResource(R.string.settings_phone_background_playback_subtitle),
                        checked = uiState.continuePlaybackInBackground,
                        onCheckedChange = viewModel::setContinuePlaybackInBackground,
                        modifier = if (targetItemId == "playback.phone_background_playback") targetFocusModifier else Modifier,
                    )
                    SwitchSettingsRow(
                        label = stringResource(R.string.settings_phone_level_gestures),
                        value = stringResource(R.string.settings_phone_level_gestures_subtitle),
                        checked = uiState.phonePlayerLevelGestures,
                        onCheckedChange = viewModel::setPhonePlayerLevelGestures,
                        modifier = if (targetItemId == "playback.phone_level_gestures") targetFocusModifier else Modifier,
                    )
                    ClickableSettingsRow(
                        label = stringResource(R.string.settings_phone_double_tap_seek),
                        value = stringResource(R.string.webhook_seconds, uiState.phoneDoubleTapSeekSeconds),
                        onClick = { showPhoneDoubleTapSeekDialog = true },
                        modifier = if (targetItemId == "playback.phone_double_tap_seek") targetFocusModifier else Modifier,
                    )
                }
                ClickableSettingsRow(
                    label = stringResource(R.string.settings_player_back_button),
                    value = formatPlayerBackButtonVisibilityLabel(uiState.playerBackButtonVisibility, context),
                    onClick = { showPlayerBackButtonVisibilityDialog = true }
                ,
                    modifier = if (targetItemId == "playback.back_button") targetFocusModifier else Modifier,)
                SwitchSettingsRow(
                    label = stringResource(R.string.settings_confirm_close_playback),
                    value = stringResource(R.string.settings_confirm_close_playback_subtitle),
                    checked = uiState.playerConfirmClosePlayback,
                    onCheckedChange = viewModel::setPlayerConfirmClosePlayback
                ,
                    modifier = if (targetItemId == "playback.confirm_close") targetFocusModifier else Modifier,)
                ClickableSettingsRow(
                    label = stringResource(R.string.settings_player_controls_timeout),
                    value = controlsTimeoutLabel,
                    onClick = { onShowControlsTimeoutDialogChange(true) }
                ,
                    modifier = if (targetItemId == "playback.controls_timeout") targetFocusModifier else Modifier,)
                ClickableSettingsRow(
                    label = stringResource(R.string.settings_live_overlay_timeout),
                    value = liveOverlayTimeoutLabel,
                    onClick = { onShowLiveOverlayTimeoutDialogChange(true) }
                ,
                    modifier = if (targetItemId == "playback.live_overlay_timeout") targetFocusModifier else Modifier,)
                ClickableSettingsRow(
                    label = stringResource(R.string.settings_player_notice_timeout),
                    value = noticeTimeoutLabel,
                    onClick = { onShowNoticeTimeoutDialogChange(true) }
                ,
                    modifier = if (targetItemId == "playback.notice_timeout") targetFocusModifier else Modifier,)
                ClickableSettingsRow(
                    label = stringResource(R.string.settings_player_diagnostics_timeout),
                    value = diagnosticsTimeoutLabel,
                    onClick = { onShowDiagnosticsTimeoutDialogChange(true) }
                ,
                    modifier = if (targetItemId == "playback.diagnostics_timeout") targetFocusModifier else Modifier,)
            }
            if (page == null || page == SettingsPage.VOD_PLAYBACK) {
                SwitchSettingsRow(
                    label = stringResource(R.string.settings_auto_play_next_episode),
                    value = stringResource(R.string.settings_auto_play_next_episode_subtitle),
                    checked = uiState.autoPlayNextEpisode,
                    onCheckedChange = viewModel::setAutoPlayNextEpisode
                ,
                    modifier = if (targetItemId == "vod.auto_next_episode") targetFocusModifier else Modifier,)
                ClickableSettingsRow(
                    label = stringResource(R.string.settings_vod_http_protocol_mode),
                    value = vodHttpProtocolLabel,
                    onClick = { onShowVodHttpProtocolDialogChange(true) }
                ,
                    modifier = if (targetItemId == "vod.http_protocol") targetFocusModifier else Modifier,)
            }
            if (page == null || page == SettingsPage.GENERAL) {
                // Display refresh-rate switching is a television feature: not offered on phones.
                if (!isPhone) SwitchSettingsRow(
                    label = stringResource(R.string.settings_refresh_rate_matching),
                    value = stringResource(R.string.settings_refresh_rate_matching_description),
                    checked = uiState.playerRefreshRateMatchingEnabled,
                    onCheckedChange = viewModel::setPlayerRefreshRateMatchingEnabled,
                    modifier = if (targetItemId == "playback.refresh_rate_matching") targetFocusModifier else Modifier,
                )
                SwitchSettingsRow(
                    label = stringResource(R.string.settings_media_session),
                    value = stringResource(R.string.settings_media_session_subtitle),
                    checked = uiState.playerMediaSessionEnabled,
                    onCheckedChange = viewModel::setPlayerMediaSessionEnabled,
                    modifier = if (targetItemId == "playback.media_session") targetFocusModifier else Modifier,
                )
                SwitchSettingsRow(
                    label = stringResource(R.string.settings_pause_downloads_during_playback),
                    value = stringResource(R.string.settings_pause_downloads_during_playback_subtitle),
                    checked = uiState.pauseDownloadsDuringPlayback,
                    onCheckedChange = viewModel::setPauseDownloadsDuringPlayback,
                    modifier = if (targetItemId == "playback.pause_downloads") targetFocusModifier else Modifier,
                )
                ClickableSettingsRow(
                    label = stringResource(R.string.settings_external_playback),
                    value = externalPlaybackModeLabel,
                    onClick = { onShowExternalPlaybackModeDialogChange(true) },
                    modifier = if (targetItemId == "playback.external") targetFocusModifier else Modifier,
                )
                ClickableSettingsRow(
                    label = stringResource(R.string.settings_default_playback_speed),
                    value = playbackSpeedLabel,
                    onClick = { onShowPlaybackSpeedDialogChange(true) },
                    modifier = if (targetItemId == "playback.speed") targetFocusModifier else Modifier,
                )
            }
            if (page == null || page == SettingsPage.NETWORK) {
                ClickableSettingsRow(
                    label = stringResource(R.string.settings_quality_profile_title),
                    value = when (uiState.playbackQualityPreferences.profile) {
                        PlaybackQualityProfile.AUTO -> stringResource(R.string.settings_quality_cap_auto)
                        PlaybackQualityProfile.DATA_SAVER -> stringResource(R.string.settings_quality_profile_data_saver)
                        PlaybackQualityProfile.BALANCED -> stringResource(R.string.settings_quality_profile_balanced)
                        PlaybackQualityProfile.CUSTOM -> stringResource(R.string.settings_quality_profile_custom)
                    },
                    onClick = { showQualityProfileDialog = true },
                    modifier = if (targetItemId == "playback.quality_profile") targetFocusModifier else Modifier
                )
                if (uiState.playbackQualityPreferences.profile == PlaybackQualityProfile.CUSTOM) {
                    ClickableSettingsRow(
                        label = stringResource(R.string.settings_quality_custom_height),
                        value = formatQualityCapLabel(
                            uiState.playbackQualityPreferences.customLimit.maxVideoHeight,
                            context.getString(R.string.settings_quality_cap_auto)
                        ),
                        onClick = { showCustomQualityHeightDialog = true },
                        modifier = if (targetItemId == "playback.quality_custom_height") targetFocusModifier else Modifier
                    )
                    ClickableSettingsRow(
                        label = stringResource(R.string.settings_quality_custom_bitrate),
                        value = uiState.playbackQualityPreferences.customLimit.maxVideoBitrateBps
                            ?.let { context.getString(R.string.settings_quality_cap_mbps, (it / 1_000_000L).toInt()) }
                            ?: stringResource(R.string.settings_quality_cap_no_limit),
                        onClick = { showCustomQualityBitrateDialog = true },
                        modifier = if (targetItemId == "playback.quality_custom_bitrate") targetFocusModifier else Modifier
                    )
                }
                SwitchSettingsRow(
                    label = stringResource(R.string.settings_fast_retry_on_transient_failures),
                    value = stringResource(R.string.settings_fast_retry_on_transient_failures_subtitle),
                    checked = uiState.playerFastRetryOnTransientFailures,
                    onCheckedChange = viewModel::setPlayerFastRetryOnTransientFailures
                ,
                    modifier = if (targetItemId == "playback.fast_retry") targetFocusModifier else Modifier,)
                ClickableSettingsRow(
                    label = stringResource(R.string.settings_live_buffer_size),
                    value = playbackBufferModeLabel,
                    onClick = { onShowPlaybackBufferModeDialogChange(true) }
                ,
                    modifier = if (targetItemId == "playback.buffer") targetFocusModifier else Modifier,)
                ClickableSettingsRow(
                    label = stringResource(R.string.settings_wifi_quality_cap),
                    value = wifiQualityLabel,
                    onClick = { onShowWifiQualityDialogChange(true) }
                ,
                    modifier = if (targetItemId == "playback.wifi_cap") targetFocusModifier else Modifier,)
                ClickableSettingsRow(
                    label = stringResource(R.string.settings_wifi_quality_bitrate_cap),
                    value = uiState.playbackQualityPreferences.wifiLimit.maxVideoBitrateBps
                        ?.let { context.getString(R.string.settings_quality_cap_mbps, (it / 1_000_000L).toInt()) }
                        ?: stringResource(R.string.settings_quality_cap_no_limit),
                    onClick = { showWifiQualityBitrateDialog = true },
                    modifier = if (targetItemId == "playback.wifi_bitrate_cap") targetFocusModifier else Modifier
                )
                ClickableSettingsRow(
                    label = stringResource(R.string.settings_ethernet_quality_cap),
                    value = ethernetQualityLabel,
                    onClick = { onShowEthernetQualityDialogChange(true) }
                ,
                    modifier = if (targetItemId == "playback.ethernet_cap") targetFocusModifier else Modifier,)
                ClickableSettingsRow(
                    label = stringResource(R.string.settings_ethernet_quality_bitrate_cap),
                    value = uiState.playbackQualityPreferences.ethernetLimit.maxVideoBitrateBps
                        ?.let { context.getString(R.string.settings_quality_cap_mbps, (it / 1_000_000L).toInt()) }
                        ?: stringResource(R.string.settings_quality_cap_no_limit),
                    onClick = { showEthernetQualityBitrateDialog = true },
                    modifier = if (targetItemId == "playback.ethernet_bitrate_cap") targetFocusModifier else Modifier
                )
                ClickableSettingsRow(
                    label = stringResource(R.string.settings_quality_saved_limits_title),
                    value = savedQualityLimits.size.takeIf { it > 0 }?.toString()
                        ?: stringResource(R.string.settings_quality_saved_limits_none),
                    onClick = { if (savedQualityLimits.isNotEmpty()) showSavedQualityLimitsDialog = true },
                    modifier = if (targetItemId == "playback.saved_quality_limits") targetFocusModifier else Modifier
                )
            }
            if (page == null || page == SettingsPage.SUBTITLES) {
                OpenSubtitlesAccountSettings(
                    uiState = uiState,
                    viewModel = viewModel,
                    targetFocusModifier = if (targetItemId == "playback.subtitles_provider") targetFocusModifier else Modifier,
                    openSignInOnStart = openOpenSubtitlesSignIn,
                )
                SwitchSettingsRow(
                    label = stringResource(R.string.settings_live_translation_enabled),
                    value = stringResource(R.string.settings_live_translation_enabled_subtitle),
                    checked = uiState.playerLiveTranslationEnabled,
                    onCheckedChange = viewModel::setPlayerLiveTranslationEnabled
                ,
                    modifier = if (targetItemId == "playback.live_translation") targetFocusModifier else Modifier,)
                ClickableSettingsRow(
                    label = stringResource(R.string.settings_live_translation_endpoint),
                    value = liveTranslationEndpointLabel,
                    onClick = { onShowLiveTranslationEndpointDialogChange(true) }
                ,
                    modifier = if (targetItemId == "playback.translation_endpoint") targetFocusModifier else Modifier,)
                ClickableSettingsRow(
                    label = stringResource(R.string.settings_subtitle_size),
                    value = subtitleSizeLabel,
                    onClick = { onShowSubtitleSizeDialogChange(true) }
                ,
                    modifier = if (targetItemId == "playback.subtitle_size") targetFocusModifier else Modifier,)
                ClickableSettingsRow(
                    label = stringResource(R.string.settings_subtitle_text_color),
                    value = subtitleTextColorLabel,
                    onClick = { onShowSubtitleTextColorDialogChange(true) }
                ,
                    modifier = if (targetItemId == "playback.subtitle_text_color") targetFocusModifier else Modifier,)
                ClickableSettingsRow(
                    label = stringResource(R.string.settings_subtitle_background),
                    value = subtitleBackgroundLabel,
                    onClick = { onShowSubtitleBackgroundDialogChange(true) }
                ,
                    modifier = if (targetItemId == "playback.subtitle_background") targetFocusModifier else Modifier,)
                ClickableSettingsRow(
                    label = stringResource(R.string.settings_pinned_subtitle_languages),
                    value = pinnedSubtitleLanguagesLabel,
                    onClick = { onShowPinnedSubtitleLanguagesDialogChange(true) }
                ,
                    modifier = if (targetItemId == "playback.subtitle_languages") targetFocusModifier else Modifier,)
            }
            if (page == null || page == SettingsPage.TIMESHIFT) {
                val spacing = LocalAppSpacing.current
                SwitchSettingsRow(
                    label = stringResource(R.string.settings_live_timeshift),
                    value = stringResource(R.string.settings_live_timeshift_subtitle),
                    checked = uiState.playerTimeshiftEnabled,
                    onCheckedChange = viewModel::setPlayerTimeshiftEnabled
                ,
                    modifier = if (targetItemId == "live.timeshift_enabled") targetFocusModifier else Modifier,)
                ClickableSettingsRow(
                    label = stringResource(R.string.settings_live_timeshift_depth),
                    value = timeshiftDepthLabel,
                    onClick = { onShowTimeshiftDepthDialogChange(true) }
                ,
                    modifier = if (targetItemId == "live.timeshift_depth") targetFocusModifier else Modifier,)
                ClickableSettingsRow(
                    label = stringResource(R.string.settings_live_timeshift_backend),
                    value = timeshiftBackendLabel,
                    onClick = { onShowTimeshiftBackendDialogChange(true) }
                ,
                    modifier = if (targetItemId == "live.timeshift_backend") targetFocusModifier else Modifier,)
                ClickableSettingsRow(
                    label = stringResource(R.string.settings_m3u_catchup_query_format),
                    value = m3uCatchUpQueryFormat.ifBlank {
                        stringResource(R.string.settings_m3u_catchup_query_format_disabled)
                    },
                    onClick = { showM3uCatchUpQueryFormatDialog = true },
                    modifier = if (targetItemId == "live.m3u_catchup_query_format") targetFocusModifier else Modifier,
                )
                Text(
                    text = stringResource(R.string.settings_m3u_catchup_query_format_subtitle),
                    style = MaterialTheme.typography.bodyMedium,
                    color = AppColors.current.textSecondary,
                    maxLines = 5,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = spacing.xs)
                )
                Text(
                    text = stringResource(R.string.settings_live_timeshift_backend_subtitle),
                    style = MaterialTheme.typography.bodyMedium,
                    color = AppColors.current.textSecondary,
                    maxLines = 5,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = spacing.xs)
                )
                ClickableSettingsRow(
                    label = stringResource(R.string.settings_live_stream_format_title),
                    value = formatLiveStreamFormatModeLabel(liveStreamFormatMode),
                    onClick = { showLiveStreamFormatDialog = true }
                ,
                    modifier = if (targetItemId == "playback.live_format") targetFocusModifier else Modifier,)
                // Channel up/down zapping is a remote-control gesture. A phone changes channel by swiping on the video,
                // which follows the remote layout's swap setting, so the phone row names the swipe instead.
                if (isPhone) SwitchSettingsRow(
                    label = stringResource(R.string.settings_phone_reverse_channel_swipe),
                    value = stringResource(R.string.settings_phone_reverse_channel_swipe_subtitle),
                    checked = uiState.liveRemoteLayout.swapZap,
                    onCheckedChange = { checked -> viewModel.updateLiveRemoteLayout { it.copy(swapZap = checked) } },
                    modifier = if (targetItemId == "live.phone_reverse_channel_swipe") targetFocusModifier else Modifier,
                )
                // Remote keys only matter with a D-pad; touch devices never see this section.
                if (rememberIsTelevisionDevice()) {
                    LiveRemoteSettingsSection(
                        layout = uiState.liveRemoteLayout,
                        onUpdate = viewModel::updateLiveRemoteLayout,
                        onReset = { viewModel.setLiveRemoteLayout(LiveRemoteLayout.DEFAULT) },
                        firstControlModifier = if (targetItemId == "live.remote_layout") targetFocusModifier else Modifier,
                    )
                }
                SwitchSettingsRow(
                    label = stringResource(R.string.settings_zap_auto_revert),
                    value = stringResource(R.string.settings_zap_auto_revert_subtitle),
                    checked = uiState.zapAutoRevert,
                    onCheckedChange = viewModel::setZapAutoRevert
                ,
                    modifier = if (targetItemId == "live.zap_auto_revert") targetFocusModifier else Modifier,)
            }
            if (page == null || page == SettingsPage.COMPATIBILITY) {
                ClickableSettingsRow(
                    label = stringResource(R.string.settings_audio_decoder_mode),
                    value = audioDecoderModeLabel,
                    onClick = { onShowAudioDecoderModeDialogChange(true) }
                ,
                    modifier = if (targetItemId == "playback.audio_decoder") targetFocusModifier else Modifier,)
                ClickableSettingsRow(
                    label = stringResource(R.string.settings_video_decoder_mode),
                    value = videoDecoderModeLabel,
                    onClick = { onShowVideoDecoderModeDialogChange(true) }
                ,
                    modifier = if (targetItemId == "playback.video_decoder") targetFocusModifier else Modifier,)
                SwitchSettingsRow(
                    label = stringResource(R.string.settings_ffmpeg_compatibility_memory),
                    value = stringResource(R.string.settings_ffmpeg_compatibility_memory_subtitle),
                    checked = uiState.playerCompatibilityMemoryEnabled,
                    onCheckedChange = viewModel::setPlayerCompatibilityMemoryEnabled
                ,
                    modifier = if (targetItemId == "playback.compatibility_memory") targetFocusModifier else Modifier,)
                ClickableSettingsRow(
                    label = stringResource(R.string.settings_ffmpeg_compatibility_clear),
                    value = stringResource(R.string.settings_ffmpeg_compatibility_clear_value),
                    onClick = viewModel::clearLearnedPlaybackCompatibility
                ,
                    modifier = if (targetItemId == "playback.clear_compatibility") targetFocusModifier else Modifier,)
                ClickableSettingsRow(
                    label = stringResource(R.string.settings_surface_mode),
                    value = surfaceModeLabel,
                    onClick = { onShowSurfaceModeDialogChange(true) }
                ,
                    modifier = if (targetItemId == "playback.surface") targetFocusModifier else Modifier,)
            }
            if (page == null || page == SettingsPage.AUDIO) {
                val stereoDownmixFocusRequester = remember { FocusRequester() }
                ClickableSettingsRow(
                    label = stringResource(R.string.settings_audio_output_mode),
                    value = audioOutputPreferenceLabel,
                    onClick = { onShowAudioOutputPreferenceDialogChange(true) }
                ,
                    modifier = if (targetItemId == "playback.audio_output") targetFocusModifier else Modifier,)
                SwitchSettingsRow(
                    label = stringResource(R.string.settings_audio_stereo_downmix),
                    value = stringResource(R.string.settings_audio_stereo_downmix_subtitle),
                    checked = uiState.playerAudioStereoDownmixEnabled,
                    onCheckedChange = viewModel::setPlayerAudioStereoDownmixEnabled,
                    modifier = Modifier
                        .focusRequester(stereoDownmixFocusRequester)
                        .then(if (targetItemId == "playback.audio_stereo_downmix") targetFocusModifier else Modifier),
                )
                if (uiState.blockedPassthroughMimeTypes.isNotEmpty()) {
                    val blockedCodecsLabel = uiState.blockedPassthroughMimeTypes
                        .map(::formatAudioCodecDisplayName)
                        .distinct()
                        .sorted()
                        .joinToString(", ")
                    ClickableSettingsRow(
                        label = stringResource(R.string.settings_audio_blocked_passthrough),
                        value = stringResource(R.string.settings_audio_blocked_passthrough_subtitle, blockedCodecsLabel),
                        onClick = {
                            stereoDownmixFocusRequester.requestFocusSafely(
                                tag = "SettingsPlaybackSection",
                                target = "Stereo downmix row",
                            )
                            viewModel.clearBlockedPassthroughCodecs()
                        },
                        modifier = if (targetItemId == "playback.audio_blocked_passthrough") targetFocusModifier else Modifier,
                    )
                }
                AudioCapabilitiesSummaryRow(
                    capabilities = uiState.audioDeviceCapabilities,
                    onRefresh = viewModel::refreshAudioDeviceCapabilities,
                    modifier = if (targetItemId == "playback.audio_capabilities") targetFocusModifier else Modifier,
                )
                ClickableSettingsRow(
                    label = stringResource(R.string.settings_cast_audio_conversion),
                    value = castAudioConversionPreferenceLabel,
                    onClick = { onShowCastAudioConversionDialogChange(true) }
                ,
                    modifier = if (targetItemId == "playback.cast_audio_conversion") targetFocusModifier else Modifier,)
                SwitchSettingsRow(
                    label = stringResource(R.string.settings_audio_video_sync_enabled),
                    value = stringResource(R.string.settings_audio_video_sync_enabled_subtitle),
                    checked = uiState.playerAudioVideoSyncEnabled,
                    onCheckedChange = viewModel::setPlayerAudioVideoSyncEnabled
                ,
                    modifier = if (targetItemId == "playback.av_sync") targetFocusModifier else Modifier,)
                if (uiState.playerAudioVideoSyncEnabled) {
                    ClickableSettingsRow(
                        label = stringResource(R.string.settings_audio_video_sync_default),
                        value = audioVideoOffsetLabel,
                        onClick = { onShowAudioVideoOffsetDialogChange(true) }
                    ,
                        modifier = if (targetItemId == "playback.av_offset") targetFocusModifier else Modifier,)
                }
                ClickableSettingsRow(
                    label = stringResource(R.string.settings_preferred_audio_language),
                    value = preferredAudioLanguageLabel,
                    onClick = { onShowAudioLanguageDialogChange(true) }
                ,
                    modifier = if (targetItemId == "playback.audio_language") targetFocusModifier else Modifier,)
            }
            if (page == null || page == SettingsPage.MULTIVIEW) {
                SwitchSettingsRow(
                    label = stringResource(R.string.settings_multiview_respect_provider_connection_limit),
                    value = stringResource(R.string.settings_multiview_respect_provider_connection_limit_subtitle),
                    checked = uiState.multiViewRespectProviderConnectionLimit,
                    onCheckedChange = viewModel::setMultiViewRespectProviderConnectionLimit
                ,
                    modifier = if (targetItemId == "live.multiview_connection_limit") targetFocusModifier else Modifier,)
                SwitchSettingsRow(
                    label = stringResource(R.string.settings_multiview_center_two_slot_layout),
                    value = stringResource(R.string.settings_multiview_center_two_slot_layout_subtitle),
                    checked = uiState.centerTwoSlotMultiviewLayout,
                    onCheckedChange = viewModel::setCenterTwoSlotMultiviewLayout
                ,
                    modifier = if (targetItemId == "live.multiview_center_two") targetFocusModifier else Modifier,)
            }
        }
    }

    if (page == null || page == SettingsPage.NETWORK) item {
        InternetSpeedTestCard(
            valueLabel = lastSpeedTestLabel,
            summary = lastSpeedTestSummary,
            recommendationLabel = speedTestRecommendationLabel,
            isRunning = uiState.isRunningInternetSpeedTest,
            canApplyRecommendation = uiState.lastSpeedTest != null,
            onRunTest = viewModel::runInternetSpeedTest,
            onApplyWifi = viewModel::applySpeedTestRecommendationToWifi,
            onApplyEthernet = viewModel::applySpeedTestRecommendationToEthernet,
            modifier = if (targetItemId == "playback.speed_test") targetFocusModifier else Modifier,
        )
    }
}

@Composable
private fun AudioCapabilitiesSummaryRow(
    capabilities: AudioDeviceCapabilities,
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = SettingsDesignTokens.colors(AppColors.current)
    val spacing = LocalAppSpacing.current
    val routeLabel = when (capabilities.routeKind) {
        AudioRouteKind.HDMI_EARC -> "HDMI eARC"
        AudioRouteKind.HDMI_ARC -> "HDMI ARC"
        AudioRouteKind.HDMI -> "HDMI"
        AudioRouteKind.SPDIF -> "S/PDIF"
        AudioRouteKind.BLUETOOTH -> stringResource(R.string.settings_audio_route_bluetooth)
        AudioRouteKind.SPEAKER -> stringResource(R.string.settings_audio_route_speakers)
        AudioRouteKind.UNKNOWN -> stringResource(R.string.settings_audio_route_unknown)
    }
    val maxPcmLabel = when {
        capabilities.maxPcmChannelCount >= 8 -> "7.1"
        capabilities.maxPcmChannelCount >= 6 -> "5.1"
        capabilities.maxPcmChannelCount <= 2 -> "2.0"
        else -> "${capabilities.maxPcmChannelCount}.0"
    }
    val noneLabel = stringResource(R.string.settings_audio_codecs_none)
    val passthroughLabel = capabilities.passthroughMimeTypes
        .map(::formatAudioCodecDisplayName)
        .distinct()
        .sorted()
        .joinToString(", ")
        .ifEmpty { noneLabel }
    val ffmpegLabel = capabilities.ffmpegDecodedMimeTypes
        .map(::formatAudioCodecDisplayName)
        .distinct()
        .sorted()
        .joinToString(", ")
        .ifEmpty { noneLabel }
    SettingsActionSurface(onClick = onRefresh, modifier = modifier) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = SettingsDesignTokens.explanatoryRowMinHeight)
                .padding(horizontal = spacing.md, vertical = spacing.xs),
            verticalArrangement = Arrangement.spacedBy(spacing.xxs),
        ) {
            Text(
                text = stringResource(R.string.settings_audio_device_capabilities),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Medium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                color = colors.primaryText,
            )
            Text(
                text = stringResource(
                    R.string.settings_audio_capabilities_summary,
                    routeLabel,
                    maxPcmLabel,
                    passthroughLabel,
                    ffmpegLabel,
                ),
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 4,
                overflow = TextOverflow.Ellipsis,
                color = colors.secondaryText,
            )
        }
    }
}
