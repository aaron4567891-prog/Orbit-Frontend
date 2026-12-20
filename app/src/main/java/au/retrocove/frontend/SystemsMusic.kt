package au.retrocove.frontend

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.util.Log

internal class SystemsMusic(private val context: Context) {
    companion object {
        // AudioService sends this when media volume changes through the buttons or panel.
        private const val VOLUME_CHANGED = "android.media.VOLUME_CHANGED_ACTION"
        private const val VOLUME_STREAM_TYPE = "android.media.EXTRA_VOLUME_STREAM_TYPE"
        private val instances = java.util.Collections.newSetFromMap(java.util.WeakHashMap<SystemsMusic, Boolean>())

        fun refocusAll() = instances.toList().forEach { it.refocus() }
        fun anyHoldsFocus() = instances.any { it.hasFocus && it.canPlay() }
    }

    init {
        instances.add(this)
    }

    private val audio = context.getSystemService(AudioManager::class.java)
    private val power = context.getSystemService(PowerManager::class.java)
    private val isThor = Build.MANUFACTURER.equals("AYN", ignoreCase = true) &&
        Build.MODEL.contains("Thor", ignoreCase = true)
    private var prepared = false
    private var focusPaused = false
    private var visible = false
    /** Where the music was when its player was released, so the next player carries on from there. */
    private var resumeAt = 0
    private val handler = Handler(Looper.getMainLooper())
    private val retryFocus = Runnable { updatePlayback() }
    private val refreshVolume = Runnable {
        if (canPlay()) applyMediaVolume()
    }
    private var focusAttempts = 0
    private var recoveries = 0
    /** After the audio service restarts, the player is gone: build it again. */
    private val recover = Runnable {
        if (canPlay()) {
            Log.i("OrbitSystemsMusic", "Restoring the Systems track after a playback error")
            updatePlayback()
            refreshVolumeAfterReturn()
        }
    }
    private var browsing = false
    private var listening = false
    private var hasFocus = false
    private var player: MediaPlayer? = null
    private val playing get() = player != null
    private val refocusNow = Runnable { refocusIfHeld() }

    private val attributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
        .build()
    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
        .setAudioAttributes(attributes)
        .setOnAudioFocusChangeListener { change ->
            if (hasFocus) {
                when (change) {
                    AudioManager.AUDIOFOCUS_GAIN -> {
                        focusPaused = false
                        updatePlayback()
                    }
                    AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                        focusPaused = true
                        releasePlayer()
                    }
                    AudioManager.AUDIOFOCUS_LOSS -> {
                        releasePlayer()
                        releaseFocus()
                    }
                }
            }
        }
        .build()
    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                Intent.ACTION_SCREEN_OFF -> updatePlayback()
                Intent.ACTION_SCREEN_ON -> {
                    updatePlayback()
                    refreshVolumeAfterReturn()
                }
                VOLUME_CHANGED -> {
                    if (intent.getIntExtra(VOLUME_STREAM_TYPE, -1) == AudioManager.STREAM_MUSIC) applyMediaVolume()
                }
            }
        }
    }

    fun setBrowsing(active: Boolean, visible: Boolean) {
        val returning = active && !browsing
        this.visible = visible
        if (browsing != active) focusAttempts = 0
        browsing = active
        if (!listening && visible) {
            val filter = IntentFilter(Intent.ACTION_SCREEN_OFF).apply {
                addAction(Intent.ACTION_SCREEN_ON)
                addAction(VOLUME_CHANGED)
            }
            if (Build.VERSION.SDK_INT >= 33) {
                context.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                context.registerReceiver(receiver, filter)
            }
            listening = true
        }
        updatePlayback()
        if (returning) refreshVolumeAfterReturn()
    }

    private fun refreshVolumeAfterReturn() {
        handler.removeCallbacks(refreshVolume)
        // AYN can restore display-specific routing after the first resume event.
        handler.postDelayed(refreshVolume, 250L)
        handler.postDelayed(refreshVolume, 750L)
    }

    private fun canPlay() = browsing && power.isInteractive

    private fun updatePlayback() {
        if (!canPlay()) {
            handler.removeCallbacks(retryFocus)
            handler.removeCallbacks(refreshVolume)
            focusAttempts = 0
            // The next start carries on from where this player was.
            releasePlayer()
            releaseFocus()
            return
        }
        if (hasFocus && playing) {
            applyMediaVolume()
            return
        }
        if (!hasFocus) {
            hasFocus = audio.requestAudioFocus(focus) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
            if (!hasFocus) {
                // The Home activity can become visible before Android considers
                // it eligible for audio focus. Don't wait for the user to navigate.
                handler.removeCallbacks(retryFocus)
                if (visible && focusAttempts < 10) {
                    focusAttempts++
                    handler.postDelayed(retryFocus, 300L)
                }
                return
            }
            focusPaused = false
            ThorAudioFocus.musicGainedFocus()
        }
        handler.removeCallbacks(retryFocus)
        focusAttempts = 0
        if (focusPaused || playing) return
        startMediaPlayer()
    }

    /** Asks for audio focus again, so Thor records it against the top screen; see [ThorAudioFocus]. */
    fun refocus() {
        if (!isThor) return
        handler.removeCallbacks(refocusNow)
        // The audio service learns about the focused window shortly after the window does.
        handler.postDelayed(refocusNow, 300L)
    }

    private fun refocusIfHeld() {
        if (!hasFocus || !canPlay()) return
        // Android ignores a repeat request from the app already holding focus, so give it up and ask again.
        audio.abandonAudioFocusRequest(focus)
        if (audio.requestAudioFocus(focus) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
            hasFocus = false
            releasePlayer()
            updatePlayback()
        }
    }

    private fun startMediaPlayer() {
        val next = MediaPlayer()
        player = next
        try {
            next.setAudioAttributes(attributes)
            context.resources.openRawResourceFd(R.raw.orbit_systems_music).use { next.setDataSource(it) }
            next.setVolume(currentGain(), currentGain())
            next.setOnPreparedListener {
                if (player === next) {
                    prepared = true
                    recoveries = 0
                    next.isLooping = true
                    fun begin() {
                        if (player !== next || !canPlay() || !hasFocus || focusPaused) return
                        applyMediaVolume()
                        startWithFade(next)
                    }
                    // Start only once the seek has landed: starting first played a moment from the
                    // beginning of the track before jumping, which popped.
                    if (resumeAt > 0 && resumeAt < next.duration) {
                        next.setOnSeekCompleteListener { it.setOnSeekCompleteListener(null); begin() }
                        next.seekTo(resumeAt)
                    } else begin()
                }
            }
            next.setOnErrorListener { failed, what, extra ->
                Log.w("OrbitSystemsMusic", "Could not play the Systems track ($what, $extra)")
                if (player === failed) playbackFailed()
                true
            }
            next.prepareAsync()
        } catch (failure: Exception) {
            Log.w("OrbitSystemsMusic", "Could not open the Systems track", failure)
            stop()
        }
    }

    /** Starts [target] from silence, so resuming part-way through the track doesn't click. */
    private fun startWithFade(target: MediaPlayer) {
        val fade = runCatching {
            target.createVolumeShaper(
                android.media.VolumeShaper.Configuration.Builder()
                    .setDuration(260L)
                    .setCurve(floatArrayOf(0f, 1f), floatArrayOf(0f, 1f))
                    .setInterpolatorType(android.media.VolumeShaper.Configuration.INTERPOLATOR_TYPE_CUBIC)
                    .build()
            )
        }.getOrNull()
        // Applied before starting, the fade holds the player silent until playback begins.
        runCatching { fade?.apply(android.media.VolumeShaper.Operation.PLAY) }
        target.start()
    }

    private fun playbackFailed() {
        stop()
        // A media server restart ends playback without the app knowing; rebuild the track
        // a few times rather than staying silent until Orbit is relaunched.
        if (recoveries < 3) {
            recoveries++
            handler.removeCallbacks(recover)
            handler.postDelayed(recover, 1000L * recoveries)
        }
    }

    private fun currentGain(): Float {
        val stream = AudioManager.STREAM_MUSIC
        // Boost Thor's quiet media steps without duplicating Android's volume
        // attenuation. Elsewhere keep a constant track gain.
        return SystemsMusicVolume.gain(audio.getStreamVolume(stream),
            audio.getStreamMaxVolume(stream), softwareVolume = isThor,
            muted = audio.isStreamMute(stream))
    }

    private fun applyMediaVolume() {
        val gain = currentGain()
        player?.setVolume(gain, gain)
    }

    fun destroy() {
        setBrowsing(false, false)
        if (listening) {
            context.unregisterReceiver(receiver)
            listening = false
        }
        stop()
    }

    /** Releases the player but remembers its position for the next one. */
    private fun releasePlayer() {
        val current = player ?: return
        if (prepared) resumeAt = runCatching { current.currentPosition }.getOrDefault(resumeAt)
        current.release()
        player = null
        prepared = false
    }

    private fun stop() {
        handler.removeCallbacks(refocusNow)
        handler.removeCallbacks(retryFocus)
        handler.removeCallbacks(recover)
        handler.removeCallbacks(refreshVolume)
        releasePlayer()
        releaseFocus()
    }

    private fun releaseFocus() {
        focusPaused = false
        if (hasFocus) {
            hasFocus = false
            audio.abandonAudioFocusRequest(focus)
        }
    }
}
