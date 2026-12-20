package au.retrocove.frontend

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.net.Uri
import android.view.View
import android.widget.FrameLayout

/** A background layer covers the complete window while controls keep their own insets. */
internal class GameMediaSurface(context:Context,val content:View, audioPriority: Int = 1):FrameLayout(context) {
    companion object {
        /** Setting (0/1, off by default): the top screen's art blends into the next instead of cutting. */
        const val ART_CROSSFADE_KEY="topArtCrossfade"
        const val ART_CROSSFADE_MS=220
        /** In Ember, how long the fan art shows before the game's video fades in over it. */
        const val VIDEO_AFTER_POSTER_MS=1000L
        fun artCrossfadeEnabled(view: TransitionSettings.View) = TransitionSettings.flag(ART_CROSSFADE_KEY, view)
    }
    private val backdrop=GameMediaBackground(context)
    private val video=LibraryVideoPreview(context, cropToFill = true, audioPriority = audioPriority, skipDarkOpening = true)
    private val shade=View(context).apply { setBackgroundColor(Color.argb(32,0,0,0));visibility=GONE }
    private var playing:Uri?=null
    /** The background currently shown (or being faded to), separate from a transition wrapper. */
    private var shown:Drawable=backdrop
    /** True while this page shows game artwork as its background. */
    val showingArtwork get() = shown === backdrop && backdrop.hasArtwork
    /** Called when game artwork becomes this page's background. */
    var artworkShown: (() -> Unit)?
        get() = backdrop.artworkShown
        set(value) { backdrop.artworkShown = value }
    init {
        background=backdrop
        video.frameReadyChanged = { ready ->
            shade.animate().cancel()
            if (ready && shade.visibility != VISIBLE) {
                shade.alpha = 0f
                shade.visibility = VISIBLE
                shade.animate().alpha(1f).setDuration(140L).start()
            } else if (!ready) {
                shade.visibility = GONE
                shade.alpha = 1f
            } else if (playing != null) shade.animate().alpha(1f).setDuration(140L).start()
        }
        addView(video,LayoutParams(-1,-1));addView(shade,LayoutParams(-1,-1));addView(content,LayoutParams(-1,-1))
    }
    private fun show(next: Drawable, animationView: TransitionSettings.View?) {
        if(next===shown)return
        val previous=shown
        shown=next
        background = if (animationView != null && artCrossfadeEnabled(animationView)) {
            CrossfadeDrawable(previous, next, ART_CROSSFADE_MS.toLong()).also { it.start() }
        } else next
    }
    fun prepareGameView() {
        if (!backdrop.syncSettings()) return
        // A cached background or fade can still contain the previous media choice.
        pause()
        video.visibility = GONE
        shade.visibility = GONE
        if (shown === backdrop) background = backdrop
    }

    fun update(media:Map<String,Bitmap>,videoUri:Uri?,hideBackground:Boolean) {
        prepareGameView()
        val next=videoUri.takeIf {
            !hideBackground && GameCustomArtwork.HERO !in media && ScreenMediaSettings.background(OrbitThemeArtwork.artworkScreen(context))=="videos"
        }
        show(backdrop, TransitionSettings.View.GAMES)
        backdrop.update(if (hideBackground) emptyMap() else media)
        if (next != playing) {
            playing = next
            if (next == null) {
                shade.animate().alpha(0f).setDuration(140L).start()
                video.fadeOut()
            } else {
                video.visibility = VISIBLE
                // Ember shows the game's fan art first and brings the video in a moment later.
                val wait = if (OrbitPalette.glass && GameMediaBackground.POSTER in media) VIDEO_AFTER_POSTER_MS else 0L
                if (wait > 0) video.fadeOut()
                video.show(next, wait)
            }
        }
    }
    /** Shows [still] (last time's picture of the game Home opens on) until that game's own media arrives; null drops it. */
    fun seed(still: Bitmap?) {
        backdrop.seed = still
        if (still != null) show(backdrop, null)
    }
    fun pause() { video.stop();playing=null }
    fun setWheelScrolling(scrolling: Boolean) = video.setWheelScrolling(scrolling)
    fun showBrowse(drawable: Drawable, systemArtwork: Boolean = false) {
        pause();video.visibility=GONE;shade.visibility=GONE
        // Native heroes implement their own selected background transition.
        show(drawable, TransitionSettings.View.SYSTEMS.takeIf { systemArtwork && drawable !is OrbitThemeArtwork.SystemHeroBackground })
    }
}
