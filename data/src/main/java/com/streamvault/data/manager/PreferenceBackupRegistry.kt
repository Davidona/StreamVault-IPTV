package com.streamvault.data.manager

enum class PreferenceBackupClassification {
    PORTABLE_GLOBAL,
    PORTABLE_PROVIDER_CONTENT,
    DEVICE_BOUND,
    RUNTIME_CACHE
}

/** Single review point for every preference admitted to a portable backup. */
internal object PreferenceBackupRegistry {
    private val portableStorageKeys = setOf(
        "last_active_provider_id", "active_live_source_type", "active_live_source_id",
        "parental_control_level", "parental_pin_hash", "parental_pin_salt",
        "default_category_id", "app_language", "app_landing_destination", "dont_ask_provider_setup_again",
        "app_top_level_destinations",
        "sports_event_source_mode", "sports_event_source_instance_id",
        "sports_score_source_mode", "sports_score_source_instance_id",
        "sports_standings_source_mode", "sports_standings_source_instance_id",
        "sports_metadata_source_mode", "sports_metadata_source_instance_id",
        "sports_excluded_sports", "sports_excluded_leagues",
        "app_text_size", "app_home_dashboard_shelves", "app_time_format", "app_theme", "live_tv_channel_mode", "live_tv_auto_hide_categories",
        "show_live_source_switcher", "show_favorites_category", "show_all_channels_category",
        "show_recent_channels_category", "live_tv_category_filters", "live_tv_quick_filter_visibility",
        "default_live_channel_order", "hide_decorative_live_rows", "stream_check_colors", "live_channel_numbering_mode", "live_channel_grouping_mode",
        "grouped_channel_label_mode", "live_variant_preference_mode", "live_variant_selections",
        "vod_view_mode", "vod_type_badge_as_icon", "vod_infinite_scroll", "vod_portal_search",
        "movie_featured_mode", "series_featured_mode",
        "show_trakt_trending_movies", "show_trakt_popular_movies", "show_trakt_trending_series",
        "show_trakt_popular_series", "trakt_scrobbling_enabled", "trakt_history_sync_enabled", "trakt_remove_unmarked_enabled",
        "vod_duplicate_handling_mode",
        "vod_variant_preference_mode", "vod_variant_selections", "guide_density", "guide_channel_mode",
        "guide_default_category_id", "guide_favorites_only", "guide_anchor_time",
        "epg_time_shift_by_provider", "epg_timezone_by_provider", "promoted_live_group_ids", "multiview_preset_1",
        "multiview_preset_2", "multiview_preset_3", "multiview_performance_mode",
        "multiview_center_two_slot_layout", "multiview_respect_provider_connection_limit",
        "is_incognito_mode", "hide_stremio_addons", "tv_home_recommendations", "player_muted", "player_media_session_enabled", "player_back_button_visibility",
        "player_confirm_close_playback", "show_close_button", "search_include_guide", "search_guide_upcoming",
        "player_refresh_rate_matching_enabled",
        "player_fast_retry_on_transient_failures", "player_audio_decoder_mode", "player_video_decoder_mode",
        "player_playback_buffer_mode", "player_live_stream_format_mode", "player_vod_http_protocol_mode",
        "cast_audio_conversion_preference", "cast_open_behavior", "player_audio_output_preference", "player_compatibility_memory_enabled", "player_force_stereo_audio", "player_surface_mode",
        "player_playback_speed", "player_external_playback_mode", "player_av_sync_enabled",
        "player_av_offset_ms", "preferred_audio_language", "player_vod_track_global_preferences",
        "player_vod_track_preferences", "player_subtitle_text_scale",
        "player_subtitle_text_color", "player_subtitle_background_color", "pinned_subtitle_languages",
        "player_live_translation_enabled",
        "player_live_translation_endpoint", "m3u_catch_up_query_format", "player_controls_timeout_seconds",
        "player_live_overlay_timeout_seconds", "player_notice_timeout_seconds",
        "player_live_clock_enabled", "player_live_clock_position", "player_live_clock_size",
        "player_live_clock_font", "player_movie_clock_enabled", "player_series_clock_enabled",
        "player_diagnostics_timeout_seconds", "player_wifi_max_video_height",
        "player_ethernet_max_video_height", "player_quality_profile", "player_quality_custom_used", "player_quality_custom_max_video_height",
        "player_quality_custom_max_video_bitrate_bps", "player_wifi_max_video_bitrate_bps",
        "player_ethernet_max_video_bitrate_bps", "player_timeshift_enabled", "player_timeshift_depth_minutes",
        "player_timeshift_backend", "default_stop_playback_timer_minutes",
        "default_idle_standby_timer_minutes", "guide_scheduled_only", "xtream_text_classification",
        "xtream_base64_text_compatibility", "zap_auto_revert", "invert_live_zap_direction",
        "live_remote_zap_axis", "live_remote_swap_zap", "live_remote_first_key_press",
        "live_remote_first_key_hold", "live_remote_second_key_press", "live_remote_second_key_hold",
        "live_remote_swap_channel_keys",
        "prevent_standby_during_playback",
        "auto_play_next_episode", "auto_check_app_updates", "auto_download_app_updates",
        "recording_wifi_only", "recording_padding_before_minutes", "recording_padding_after_minutes",
        "automatic_sync_defaults", "pause_downloads_during_playback",
        "phone_rotate_on_playback_start", "continue_playback_in_background", "phone_player_level_gestures",
        "phone_double_tap_seek_seconds"
    )
    private val deviceBoundStorageKeys = setOf(
        "download_tree_uri", "history_cleared_at", "protected_recording_ids", "protected_download_ids",
        "watch_progress_sync_enabled", "watch_progress_sync_last_at",
        "watch_progress_sync_device_id", "watch_progress_sync_upload_hash", "watch_progress_sync_applied_markers",
        "watch_progress_sync_clock_offset_ms",
        "parental_recovery_code_hash", "parental_recovery_code_salt",
    )
    private val runtimeStorageKeys = setOf(
        "parental_v2_migrated", "parental_pin", "live_variant_observations", "vod_variant_observations",
        "player_decoder_mode", "player_movie_http_protocol_mode", "last_speed_test_megabits",
        "last_speed_test_timestamp", "last_speed_test_transport", "last_speed_test_recommended_height",
        "last_speed_test_estimated", "last_trakt_account", "recent_search_queries", "xtream_text_import_generation",
        "last_app_update_check_timestamp", "last_app_update_attempt_timestamp",
        "last_app_update_failure_timestamp", "last_app_update_outcome", "app_update_download_id",
        "app_update_download_version_name", "app_update_downloaded_version_name",
        "app_update_latest_version_name", "app_update_latest_version_code", "app_update_release_url",
        "app_update_download_url", "app_update_download_sha256", "app_update_release_notes",
        "app_update_published_at", "last_maintenance_at", "last_maintenance_deleted_programs",
        "last_maintenance_deleted_external_programmes", "last_maintenance_deleted_orphan_episodes",
        "last_maintenance_deleted_stale_favorites", "last_maintenance_vacuum_ran", "search_index_cleanup_done",
        "adult_category_check_version",
        "last_maintenance_main_db_bytes", "last_maintenance_wal_bytes",
        "last_maintenance_reclaimable_bytes", "last_maintenance_channel_rows",
        "last_maintenance_movie_rows", "last_maintenance_series_rows", "last_maintenance_episode_rows",
        "last_maintenance_program_rows", "last_maintenance_epg_programme_rows",
        "last_maintenance_playback_history_rows", "last_maintenance_favorite_rows"
    )
    private val providerStoragePrefixes = setOf(
        "hidden_channels_", "hidden_categories_", "pinned_categories_", "category_sort_", "automatic_sync_provider_"
    )
    private val globalStoragePrefixes = setOf("remote_shortcut_")
    private val runtimeStoragePrefixes = setOf(
        "xtream_text_import_applied_generation_", "last_live_category_id_",
        "last_split_catalog_type_", "aspect_ratio_", "guide_empty_keys_v1_", "automatic_sync_status_",
        "sports_event_channel_pick_", "catalog_sync_engine_", "catalog_sync_upgrade_started_",
        "trakt_upload_mark_", "trakt_unknown_uploads_", "trakt_unresolved_", "trakt_pending_unmarks_",
        "unlocked_series_categories_"
    )

    private val providerKeys = setOf(
        "guideDefaultCategoryId",
        "lastActiveProviderId",
        "promotedLiveGroupIds"
    )
    private val providerPrefixes = setOf(
        "hiddenChannels_",
        "hiddenCategories_",
        "pinnedCategories_",
        "categorySortMode_",
        "epgTimeShift_",
        "epgTimezone_",
        "liveVariantSelections_",
        "vodVariantSelections_", "automaticSyncProvider_"
    )
    private val globalKeys = setOf(
        "automaticSyncDefaults", "parentalControlLevel", "parentalPinHash", "parentalPinSalt", "appLanguage", "appTimeFormat", "appTheme",
        "appLandingDestination", "dontAskProviderSetupAgain", "appTopLevelDestinations",
        "appHomeDashboardShelves",
        "sportsEventSourceMode", "sportsEventSourceInstanceId",
        "sportsScoreSourceMode", "sportsScoreSourceInstanceId",
        "sportsStandingsSourceMode", "sportsStandingsSourceInstanceId",
        "sportsMetadataSourceMode", "sportsMetadataSourceInstanceId",
        "sportsExcludedSports", "sportsExcludedLeagues", "appTextSize",
        "remoteShortcutPreferences", "liveTvCategoryFilters", "liveTvQuickFilterVisibility", "liveTvChannelMode",
        "liveTvAutoHideCategories",
        "showLiveSourceSwitcher", "showFavoritesCategory", "showAllChannelsCategory", "showRecentChannelsCategory",
        "defaultLiveChannelOrder", "hideDecorativeLiveRows", "streamCheckColors", "liveChannelNumberingMode", "liveChannelGroupingMode", "groupedChannelLabelMode",
        "liveVariantPreferenceMode", "vodViewMode", "vodTypeBadgeAsIcon", "vodInfiniteScroll", "vodPortalSearch",
        "movieFeaturedMode", "seriesFeaturedMode",
        "showTraktTrendingMovies", "showTraktPopularMovies", "showTraktTrendingSeries", "showTraktPopularSeries",
        "traktScrobblingEnabled", "traktHistorySyncEnabled", "traktRemoveUnmarkedEnabled",
        "vodDuplicateHandlingMode", "vodVariantPreferenceMode", "playerMediaSessionEnabled", "playerBackButtonVisibility",
        "playerConfirmClosePlayback", "showCloseButton", "searchIncludeGuide", "searchGuideUpcoming",
        "playerFastRetryOnTransientFailures", "playerAudioDecoderMode", "playerVideoDecoderMode",
        "playerPlaybackBufferMode", "castAudioConversionPreference", "castOpenBehavior", "playerAudioOutputPreference", "playerForceStereoAudio", "playerCompatibilityMemoryEnabled",
        "playerSurfaceMode", "playerLiveStreamFormatMode", "playerVodHttpProtocolMode", "playerPlaybackSpeed",
        "playerExternalPlaybackMode", "playerAudioVideoSyncEnabled", "playerAudioVideoOffsetMs", "playerMuted",
        "multiViewPerformanceMode", "multiViewCenterTwoSlotLayout", "multiViewRespectProviderConnectionLimit",
        "preferredAudioLanguage", "playerVodTrackPreferences", "playerSubtitleTextScale", "playerSubtitleTextColor",
        "playerSubtitleBackgroundColor", "pinnedSubtitleLanguages", "playerLiveTranslationEnabled",
        "playerLiveTranslationEndpoint", "m3uCatchUpQueryFormat",
        "playerControlsTimeoutSeconds", "playerLiveOverlayTimeoutSeconds", "playerNoticeTimeoutSeconds",
        "playerLiveClockEnabled", "playerLiveClockPosition", "playerLiveClockSize", "playerLiveClockFont",
        "playerMovieClockEnabled", "playerSeriesClockEnabled",
        "playerDiagnosticsTimeoutSeconds", "playerWifiMaxVideoHeight", "playerEthernetMaxVideoHeight",
        "playbackQualityPreferences",
        "playerTimeshiftEnabled", "playerTimeshiftDepthMinutes", "playerTimeshiftBackend",
        "defaultStopPlaybackTimerMinutes", "defaultIdleStandbyTimerMinutes", "preventStandbyDuringPlayback",
        "playerRefreshRateMatchingEnabled",
        "zapAutoRevert", "invertLiveZapDirection",
        "liveRemoteZapAxis", "liveRemoteSwapZap", "liveRemoteFirstKeyPress", "liveRemoteFirstKeyHold",
        "liveRemoteSecondKeyPress", "liveRemoteSecondKeyHold", "liveRemoteSwapChannelKeys",
        "autoPlayNextEpisode", "autoCheckAppUpdates", "autoDownloadAppUpdates",
        "recordingWifiOnly", "pauseDownloadsDuringPlayback", "recordingPaddingBeforeMinutes", "recordingPaddingAfterMinutes",
        "phoneRotateOnPlaybackStart", "continuePlaybackInBackground", "phonePlayerLevelGestures", "phoneDoubleTapSeekSeconds",
        "isIncognitoMode", "hideStremioAddons", "tvHomeRecommendations", "useXtreamTextClassification",
        "xtreamBase64TextCompatibility", "guideDensity", "guideChannelMode", "guideFavoritesOnly",
        "guideScheduledOnly", "guideAnchorTime",
        // Secure DNS lives in its own DataStore (UniversalPrivateDnsResolver) but travels in the
        // preferences map, so the restore rollback snapshot must classify these keys.
        "privateDnsMode", "privateDnsHostname", "privateDnsDohUrl", "privateDnsStrictFailClosed"
    )

    fun classification(key: String): PreferenceBackupClassification? = when {
        key in globalKeys -> PreferenceBackupClassification.PORTABLE_GLOBAL
        key in providerKeys || providerPrefixes.any(key::startsWith) ->
            PreferenceBackupClassification.PORTABLE_PROVIDER_CONTENT
        else -> null
    }

    fun storageClassification(key: String): PreferenceBackupClassification? = when {
        key in portableStorageKeys -> if (
            key in setOf(
                "last_active_provider_id", "active_live_source_type", "active_live_source_id",
                "default_category_id", "guide_default_category_id", "epg_time_shift_by_provider", "epg_timezone_by_provider",
                "promoted_live_group_ids", "live_variant_selections", "vod_variant_selections",
                "player_vod_track_preferences"
            )
        ) PreferenceBackupClassification.PORTABLE_PROVIDER_CONTENT
        else PreferenceBackupClassification.PORTABLE_GLOBAL
        key in deviceBoundStorageKeys -> PreferenceBackupClassification.DEVICE_BOUND
        key in runtimeStorageKeys -> PreferenceBackupClassification.RUNTIME_CACHE
        providerStoragePrefixes.any(key::startsWith) -> PreferenceBackupClassification.PORTABLE_PROVIDER_CONTENT
        globalStoragePrefixes.any(key::startsWith) -> PreferenceBackupClassification.PORTABLE_GLOBAL
        runtimeStoragePrefixes.any(key::startsWith) -> PreferenceBackupClassification.RUNTIME_CACHE
        else -> null
    }

    fun portableCodecForStorageKey(key: String): String? = when {
        key.startsWith("automatic_sync_provider_") -> "preferences"
        storageClassification(key) == PreferenceBackupClassification.PORTABLE_GLOBAL -> "preferences"
        storageClassification(key) == PreferenceBackupClassification.PORTABLE_PROVIDER_CONTENT -> when (key) {
            "active_live_source_type", "active_live_source_id" -> "activeLiveSource"
            "live_variant_selections", "vod_variant_selections" -> "portableVariantChoices"
            "epg_time_shift_by_provider", "epg_timezone_by_provider", "last_active_provider_id", "default_category_id",
            "guide_default_category_id", "promoted_live_group_ids" -> "portableProviderPreferences"
            else -> "portableProviderPreferences"
        }
        else -> null
    }

    fun requirePortableCodecs(keys: Set<String>) {
        val unclassified = keys.filter { classification(it) == null }
        require(unclassified.isEmpty()) {
            "Portable preference codec/classification missing for: ${unclassified.sorted().joinToString()}"
        }
    }
}
