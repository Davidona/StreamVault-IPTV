package com.streamvault.player.playback

import android.content.Context
import com.streamvault.player.R
import com.streamvault.player.getLocalizedPlayerString

internal fun liveStartupTimeoutMessage(context: Context): String =
    context.getLocalizedPlayerString(R.string.player_error_live_startup_timeout)
