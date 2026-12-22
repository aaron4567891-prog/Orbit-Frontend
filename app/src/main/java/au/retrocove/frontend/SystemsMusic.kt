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

        /** How long the end of the track plays over its beginning. */
        const val BLEND_MS = 6000
        /** Time allowed for opening the second player before the blend is due. */
        private const val BLEND_LEAD_MS = 1500

        /** How long to wait before opening the player that takes over, [remaining] ms from the track's end. */
        internal fun blendWait(remaining: Int) = (remaining - BLEND_MS - BLEND_LEAD_MS).coerceAtLeast(0).toLong()
        /** The blend's length once that player is ready: over before the old one runs out, and never a click. */
        internal fun blendLength(remaining: Int) = (remaining - 200).coerceIn(260, BLEND_MS).toLong()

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
    /** Opened near the track's end, to play its beginning over the last seconds of [player]. */
    private var upcoming: MediaPlayer? = null
    /** The player fading out while the next one, now [player], fades in. */
    private var outgoing: MediaPlayer? = null
    /** Held while they run: a fade that is collected as garbage is undone. */
    private var fades = emptyList<android.media.VolumeShaper>()
    private val blend = Runnable { blendIntoStart() }
    private val endBlend = Runnable {
        outgoing?.release()
        outgoing = null
        fades = emptyList()
    }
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
                        watchForEnd()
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

    /** The track stops at full volume, and looping it left a gap of most of a second: its end is blended into its start instead. */
    private fun watchForEnd() {
        handler.removeCallbacks(blend)
        val remaining = remaining(player ?: return) ?: return
        handler.postDelayed(blend, blendWait(remaining))
    }

    private fun remaining(of: MediaPlayer) = runCatching { of.duration - of.currentPosition }.getOrNull()

    private fun blendIntoStart() {
        val current = player ?: return
        if (!prepared || !canPlay()) return
        // Running behind the clock, after a stall.
        if (blendWait(remaining(current) ?: return) > 500L) { watchForEnd(); return }
        val next = MediaPlayer()
        upcoming = next
        fun abandon() {
            if (upcoming !== next) return
            upcoming = null
            next.release()
            // The current player loops by itself; try again at the end of its next round.
            handler.removeCallbacks(blend)
            handler.postDelayed(blend, 30_000L)
        }
        try {
            next.setAudioAttributes(attributes)
            context.resources.openRawResourceFd(R.raw.orbit_systems_music).use { next.setDataSource(it) }
            next.setVolume(currentGain(), currentGain())
            next.setOnPreparedListener {
                if (upcoming === next && player === current) runCatching {
                    next.isLooping = true
                    val length = blendLength(remaining(current) ?: BLEND_MS)
                    val rising = fade(next, length, rising = true)
                    rising.apply(android.media.VolumeShaper.Operation.PLAY)
                    next.start()
                    upcoming = null
                    outgoing = current
                    player = next
                    fades = listOf(rising)
                    handler.postDelayed(endBlend, length + 50L)
                    runCatching {
                        val falling = fade(current, length, rising = false)
                        fades = listOf(rising, falling)
                        falling.apply(android.media.VolumeShaper.Operation.PLAY)
                    }
                    watchForEnd()
                }.onFailure { abandon() }
            }
            next.setOnErrorListener { failed, what, extra ->
                Log.w("OrbitSystemsMusic", "Could not blend the Systems track ($what, $extra)")
                if (player === failed) playbackFailed() else abandon()
                true
            }
            next.prepareAsync()
        } catch (failure: Exception) {
            Log.w("OrbitSystemsMusic", "Could not open the Systems track to blend", failure)
            abandon()
        }
    }

    /** A fade that keeps the two players together as loud as one. */
    private fun fade(target: MediaPlayer, length: Long, rising: Boolean): android.media.VolumeShaper {
        val times = FloatArray(9) { it / 8f }
        val levels = FloatArray(9) { step ->
            kotlin.math.sin((if (rising) step else 8 - step) / 8f * Math.PI.toFloat() / 2f).coerceIn(0f, 1f)
        }
        return target.createVolumeShaper(android.media.VolumeShaper.Configuration.Builder()
            .setDuration(length).setCurve(times, levels)
            .setInterpolatorType(android.media.VolumeShaper.Configuration.INTERPOLATOR_TYPE_LINEAR).build())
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
        upcoming?.setVolume(gain, gain)
        outgoing?.setVolume(gain, gain)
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
        handler.removeCallbacks(blend)
        handler.removeCallbacks(endBlend)
        upcoming?.release()
        upcoming = null
        endBlend.run()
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
