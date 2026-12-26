package com.streamvault.player.audio

import android.content.Context
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.util.Log
import androidx.annotation.RequiresApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class PlayerAudioFocusController(
    context: Context,
    private val applyVolume: (Float) -> Unit,
    private val setPlayWhenReady: (Boolean) -> Unit,
    private val onAudioFocusDenied: (() -> Unit)? = null,
    /**
     * Invoked when focus returns (or an unmute re-acquires it) and playback should resume. The
     * engine decides whether to actually play (quality gate, user pause intent). When null the
     * controller falls back to `setPlayWhenReady(true)`.
     */
    private val onResumeRequested: (() -> Unit)? = null
) {
    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private var audioFocusRequest: Any? = null
    private var hasAudioFocus = false
    private var shouldResumeOnAudioFocusGain = false
    /** A play request was refused focus; unmuting retries it. A user pause clears it. */
    private var playbackBlockedByFocusDenial = false
    private var isDucked = false
    private var currentVolume = 1f
    private var volumeBeforeMute = 1f
    private var currentOsContentType = android.media.AudioAttributes.CONTENT_TYPE_MOVIE

    private val _isMuted = MutableStateFlow(false)
    val isMuted: StateFlow<Boolean> = _isMuted.asStateFlow()

    val hasFocus: Boolean
        get() = hasAudioFocus

    val effectiveVolume: Float
        get() = when {
            _isMuted.value -> 0f
            isDucked -> (currentVolume * 0.2f).coerceAtLeast(0.05f)
            else -> currentVolume
        }

    // Volatile for visibility: set from the engine constructor (Main) and read by
    // audioFocusChangeListener (also delivered on Main). @Volatile is defensive; the
    // current call-site guarantees Main-thread-only access via Hilt constructor sequencing.
    @Volatile
    var bypassAudioFocus: Boolean = false

    private val audioFocusChangeListener = AudioManager.OnAudioFocusChangeListener { focusChange ->
        when (focusChange) {
            AudioManager.AUDIOFOCUS_GAIN -> {
                hasAudioFocus = true
                isDucked = false
                dispatchVolume()
                if (shouldResumeOnAudioFocusGain) {
                    shouldResumeOnAudioFocusGain = false
                    resumePlayback()
                }
            }

            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                isDucked = true
                dispatchVolume()
            }

            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                hasAudioFocus = false
                isDucked = false
                shouldResumeOnAudioFocusGain = true
                setPlayWhenReady(false)
                dispatchVolume()
            }

            AudioManager.AUDIOFOCUS_LOSS -> {
                hasAudioFocus = false
                isDucked = false
                shouldResumeOnAudioFocusGain = false
                setPlayWhenReady(false)
                dispatchVolume()
            }
        }
    }

    fun requestAudioFocusIfNeeded(
        osContentType: Int = currentOsContentType
    ): Boolean {
        if (bypassAudioFocus || hasAudioFocus) {
            isDucked = false
            dispatchVolume()
            return true
        }
        applyOsContentType(osContentType)
        val granted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val request = (audioFocusRequest as? AudioFocusRequest)
                ?: buildAudioFocusRequest().also { audioFocusRequest = it }
            audioManager.requestAudioFocus(request) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        } else {
            @Suppress("DEPRECATION")
            audioManager.requestAudioFocus(
                audioFocusChangeListener,
                AudioManager.STREAM_MUSIC,
                AudioManager.AUDIOFOCUS_GAIN
            ) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        }
        hasAudioFocus = granted
        if (!granted) {
            Log.w(TAG, "audio-focus denied")
            playbackBlockedByFocusDenial = true
            return false
        }
        playbackBlockedByFocusDenial = false
        isDucked = false
        dispatchVolume()
        return true
    }

    /**
     * Records the content type for the next focus request without requesting focus, so a
     * deferred request (quality gate, paused prepare) uses the right attributes.
     */
    fun applyOsContentType(osContentType: Int) {
        if (osContentType != currentOsContentType) {
            currentOsContentType = osContentType
            abandonAudioFocusRequestObject()
            audioFocusRequest = null
            hasAudioFocus = false
        }
    }

    private fun resumePlayback() {
        onResumeRequested?.invoke() ?: setPlayWhenReady(true)
    }

    fun onPauseOrStop() {
        shouldResumeOnAudioFocusGain = false
        playbackBlockedByFocusDenial = false
        abandonAudioFocusIfHeld()
    }

    fun onPlaybackStarted() {
        shouldResumeOnAudioFocusGain = false
    }

    fun setVolume(volume: Float) {
        currentVolume = volume.coerceIn(0f, 1f)
        if (currentVolume > 0f) {
            volumeBeforeMute = currentVolume
            _isMuted.value = false
        }
        dispatchVolume()
    }

    fun setMuted(muted: Boolean) {
        if (muted == _isMuted.value) {
            dispatchVolume()
            return
        }
        if (muted) {
            if (currentVolume > 0f) {
                volumeBeforeMute = currentVolume.coerceAtLeast(0.1f)
            }
            _isMuted.value = true
        } else {
            _isMuted.value = false
            if (currentVolume <= 0f) {
                currentVolume = volumeBeforeMute.coerceIn(0.1f, 1f)
            }
            // Re-request audio focus on unmute to unblock playback if focus was previously denied.
            // A paused player (which abandoned focus) must stay paused.
            if (!hasAudioFocus && !bypassAudioFocus && playbackBlockedByFocusDenial) {
                if (requestAudioFocusIfNeeded()) {
                    resumePlayback()
                } else {
                    onAudioFocusDenied?.invoke()
                }
            }
        }
        dispatchVolume()
    }

    fun toggleMute() {
        setMuted(!_isMuted.value)
    }

    /** Abandons any stale cached focus grant and re-requests cleanly from AudioManager. */
    fun forceReacquireAudioFocus(osContentType: Int = currentOsContentType): Boolean {
        if (bypassAudioFocus) {
            isDucked = false
            dispatchVolume()
            return true
        }
        abandonAudioFocusRequestObject()
        audioFocusRequest = null
        hasAudioFocus = false
        isDucked = false
        currentOsContentType = osContentType
        return requestAudioFocusIfNeeded(osContentType)
    }

    fun reapplyVolume() {
        dispatchVolume()
    }

    fun release() {
        shouldResumeOnAudioFocusGain = false
        abandonAudioFocusIfHeld()
    }

    private fun dispatchVolume() {
        applyVolume(
            when {
                _isMuted.value -> 0f
                isDucked -> (currentVolume * 0.2f).coerceAtLeast(0.05f)
                else -> currentVolume
            }
        )
    }

    private fun abandonAudioFocusIfHeld() {
        if (!hasAudioFocus) return
        abandonAudioFocusRequestObject()
        hasAudioFocus = false
        isDucked = false
    }

    private fun abandonAudioFocusRequestObject() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            (audioFocusRequest as? AudioFocusRequest)?.let(audioManager::abandonAudioFocusRequest)
        } else {
            @Suppress("DEPRECATION")
            audioManager.abandonAudioFocus(audioFocusChangeListener)
        }
    }

    @RequiresApi(Build.VERSION_CODES.O)
    private fun buildAudioFocusRequest(): AudioFocusRequest {
        val attributes = android.media.AudioAttributes.Builder()
            .setUsage(android.media.AudioAttributes.USAGE_MEDIA)
            .setContentType(currentOsContentType)
            .build()
        return AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(attributes)
            .setAcceptsDelayedFocusGain(false)
            .setWillPauseWhenDucked(false)
            .setOnAudioFocusChangeListener(audioFocusChangeListener)
            .build()
    }

    companion object {
        private const val TAG = "PlayerAudioFocus"
    }
}
