package au.retrocove.frontend

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.text.TextPaint
import android.text.TextUtils
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.animation.DecelerateInterpolator
import kotlin.math.abs

/**
 * The glow look's Home. Recently played games run along the top as covers with their reflections, ending
 * in a tile for the whole library. Under them a tab bar switches the glass tiles along the bottom between
 * the library (every game, the Android apps, then each system) and the settings sections; X picks a tile up to move it.
 * The selected game's fan art lies behind everything.
 *
 * Positions are counted in one index space: the covers, the library tile, the library's tiles, then the settings.
 */
/** How the glow look's Home is arranged while the selection rests on the recent games. */
internal enum class GlowHomeLayout(val id: String, val label: String, val summary: String) {
    DEFAULT("default", "Default", "Recent games, the tabs and their tiles are always on screen."),
    ART_FORWARD("artForward", "Art Forward", "The selected game's art fills the screen; the tabs slide back in as you move down."),
    POP_TART("popTart", "Pop tart", "The games hang off the bottom edge and the selected one rises into the middle."),
    GLASS_STATION("glassStation", "GlassStation", "Art Forward with the game's details and a glass panel laid over the art."),
    DOOX("doox", "Doox", "Small covers along the top with glass panels of the game's details underneath.");

    companion object {
        private const val KEY = "glowHomeLayout"
        fun selected() = UserDataStore.cachedString("settings", KEY).let { saved -> entries.firstOrNull { it.id == saved } } ?: DEFAULT
        fun save(context: Context, layout: GlowHomeLayout) = UserDataStore.put(context, "settings", KEY, layout.id)
    }
}

internal class GlowHomeView(
    context: Context,
    private val theme: OrbitThemes.Theme,
    private val recent: List<Pair<SystemSpec, Game>>,
    private val systems: List<SystemSpec>,
    private val artwork: GameLogoRows,
    private val gameCount: (SystemSpec) -> Int,
    private val settings: List<String>,
    initial: Int,
    private val selected: (Int) -> Unit,
    /** The selection has rested on a game for a moment (for fetching its achievements). */
    private val settled: (SystemSpec, Game) -> Unit,
    private val openGame: (SystemSpec, Game) -> Unit,
    private val openSystem: (SystemSpec) -> Unit,
    private val openLibrary: () -> Unit,
    private val openSettings: (Int) -> Unit,
    private val search: () -> Unit,
    private val openApps: () -> Unit,
    /** How many video apps the Theatre tile holds, and what opens it. */
    private val theatreCount: Int,
    private val openTheatre: () -> Unit,
    private val openRemotePlay: () -> Unit,
    private val play: (SystemSpec, Game) -> Unit,
    /** Y on a system: its options. */
    private val systemOptions: (SystemSpec) -> Unit = {},
    /** Drawn as it comes, without the player's own arrangement, for the theme gallery's picture. */
    private val sample: Boolean = false,
    /** The favourites and the games in collections, for the pictures on their cards. */
    private val listed: () -> Pair<List<Pair<SystemSpec, Game>>, List<Pair<SystemSpec, Game>>> = { emptyList<Pair<SystemSpec, Game>>() to emptyList() },
    private val openFavourites: () -> Unit = {},
    private val openCollections: () -> Unit = {}
) : View(context) {
    private val tabs = listOf("Library", "Settings")
    /**
     * The tiles of each tab in the order they stand, by key: the Library tab's own three (All Games, Theatre and
     * Apps) and a "system:" key for each system, then the settings sections by name. X picks a tile up to move it.
     */
    private val orders = listOf(
        (listOf(ALL_GAMES, THEATRE, REMOTE_PLAY, APPS) + systems.map { SYSTEM + it.id }).let { if (sample) it.toMutableList() else ordered(LIBRARY_ORDER_KEY, it) },
        if (sample) settings.toMutableList() else ordered(SETTINGS_ORDER_KEY, settings))
    private val systemsById = systems.associateBy { it.id }
    private val library get() = orders[0].size
    private fun systemTile(index: Int) = orders[0].getOrNull(index)?.takeIf { it.startsWith(SYSTEM) }?.let { systemsById[it.removePrefix(SYSTEM)] }
    /** The covers and, after them, the All Games, Favourites and Collections cards. */
    private val topCount = recent.size + CARDS.size
    private fun tileCount(tab: Int) = orders[tab].size

    /** Whether the selected tile has been picked up: Left and Right carry it along its line. */
    private var moving = false

    /** X: picks the selected tile up to move it, or sets it down where it is. */
    fun toggleMoving() {
        if (moving) stopMoving()
        else if (below && tileCount(tab) > 1) { moving = true; invalidate() }
    }
    val isMoving get() = moving

    /** The system whose logo the Y menu holds up; its place in the tile stays empty, and the hints name the menu's buttons. */
    var liftedSystem: SystemSpec? = null
        set(value) { field = value; invalidate() }

    /** The selected system's logo, if it has one, and where it stands in the window, for the Y menu to lift. */
    fun selectedLogo(): Pair<Bitmap?, RectF>? {
        val system = focusedSystem ?: return null
        val logo = systemLogo(system)
        val x = tileLeft + tile[0] * tileStep - tileScroll
        val at = RectF(x, tileTop, x + tileWidth, tileTop + tileHeight)
        val centreX = at.centerX(); val centreY = at.centerY()
        if (logo != null) at.set(logoPlace(logo, at))
        // As drawn: the selected tile stands a little larger.
        val scale = 1f + 0.1f * grow
        getLocationInWindow(location)
        return logo to RectF(centreX + (at.left - centreX) * scale + location[0], centreY + (at.top - centreY) * scale + location[1],
            centreX + (at.right - centreX) * scale + location[0], centreY + (at.bottom - centreY) * scale + location[1])
    }

    private fun logoPlace(logo: Bitmap, tile: RectF): RectF {
        val scale = minOf(tile.width() * 0.62f / logo.width, tile.height() * 0.46f / logo.height)
        val dw = logo.width * scale; val dh = logo.height * scale
        val cy = tile.top + tile.height() * 0.42f
        return RectF(tile.centerX() - dw / 2f, cy - dh / 2f, tile.centerX() + dw / 2f, cy + dh / 2f)
    }

    /** The colour a system's logo is drawn in here: the player's choice, or lightened where it would not show. */
    fun logoFilter(system: SystemSpec, logo: Bitmap): android.graphics.ColorFilter? = LogoHalo.systemFilter(system.id).takeIf { !sample }
        ?: if (GlowStyle.light || SystemsPanel.systemLogoColour(system.id) == SystemsPanel.SystemLogoColour.ORIGINAL) null else LogoHalo.onDark(logo)

    private fun moveTile(step: Int) {
        val order = orders[tab]
        val to = tile[tab] + step
        if (to !in order.indices) return
        java.util.Collections.swap(order, tile[tab], to)
        tile[tab] = to
        moved()
    }

    private fun stopMoving() {
        moving = false
        runCatching { UserDataStore.put(context, "settings", if (tab == 0) LIBRARY_ORDER_KEY else SETTINGS_ORDER_KEY, org.json.JSONArray(orders[tab]).toString()) }
        invalidate()
    }

    private var tab = 0
    /** Whether the selection is among the tiles rather than the covers. */
    private var below = false
    private var top = 0
    private val tile = IntArray(tabs.size)

    val cursor: Int
        get() = when {
            !below -> top
            tab == 0 -> topCount + tile[0]
            else -> topCount + library + tile[1]
        }

    /** What the second screen shows for the selection: the recent game, the system, or which other tile. */
    val focusedGame: Pair<SystemSpec, Game>? get() = if (!below) recent.getOrNull(top) else null
    val focusedSystem: SystemSpec? get() = if (below && tab == 0) systemTile(tile[0]) else null
    /** The Library tab's own tile (All Games, Theatre, PS Remote Play or Apps), the library tile counting as All Games. */
    val focusedLibraryTile: String? get() = when {
        !below -> CARDS.getOrNull(top - recent.size)
        tab == 0 -> orders[0].getOrNull(tile[0])?.takeIf { !it.startsWith(SYSTEM) }
        else -> null
    }
    /** The settings section selected, as its place in the list Home was given. */
    val focusedSetting: Int? get() = if (below && tab == 1) orders[1].getOrNull(tile[1])?.let(settings::indexOf)?.takeIf { it >= 0 } else null

    private val density = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val text = TextPaint(Paint.ANTI_ALIAS_FLAG)
    private val clip = Path()
    private val mark = Path()
    private val card = RectF()
    private val location = IntArray(2)
    private val fadeOut = PorterDuffXfermode(PorterDuff.Mode.DST_IN)

    /** One kind of art for the recent games, loaded as covers come into view. */
    private inner class Art(val media: String, val fallback: String?, private val games: List<Pair<SystemSpec, Game>> = recent) {
        private val bitmaps = HashMap<Int, Bitmap?>()
        private val owners = HashMap<Int, Any>()
        /** The games whose request has answered, with a picture or without one. */
        private val answered = HashSet<Int>()
        /** Whether [index]'s picture has been asked for and has not answered yet. */
        fun loading(index: Int) = index in bitmaps && index !in answered
        operator fun get(index: Int): Bitmap? {
            if (index !in games.indices) return null
            if (index !in bitmaps) {
                bitmaps[index] = null
                val owner = Any().also { owners[index] = it }
                val (spec, game) = games[index]
                artwork.artwork(spec, game, media, fallback, owner) { bitmap ->
                    bitmaps[index] = bitmap
                    answered += index
                    invalidate()
                    if (games === recent && !below && index == top) updateBackground()
                }
            }
            return bitmaps[index]
        }
        fun cancel() = owners.values.forEach(artwork::cancel)
    }

    private val covers = Art("cover", "3dbox")
    /** The covers behind the Favourites and Collections cards, read again when either has changed. */
    private var favouriteCovers: Art? = null
    private var collectionCovers: Art? = null
    private var listedVersion = -1
    private fun readListed() {
        if (listedVersion == CustomCollections.version) return
        listedVersion = CustomCollections.version
        favouriteCovers?.cancel(); collectionCovers?.cancel()
        val (favourites, collected) = listed()
        favouriteCovers = Art("cover", "3dbox", favourites.take(4))
        collectionCovers = Art("cover", "3dbox", collected.take(4))
    }
    private val wides = Art("fanart", "screenshot")
    private val logos = Art("marquee", null)

    /** For a view drawn off screen, which is never attached: asks for the picture behind the selection. */
    fun prepareOffscreen() = updateBackground()

    /** The arrangement; every one but the default parks the tabs and tiles while a recent game is selected. */
    var layout = if (sample) GlowHomeLayout.DEFAULT else GlowHomeLayout.selected()
        set(value) {
            if (field == value) return
            field = value
            parkAnimator?.cancel()
            park = parkTarget()
            topScroll = topTarget()
            invalidate()
        }
    /** 0 with everything on screen, 1 with the tabs and tiles parked and the art in full view. */
    private var park = 0f
    private var parkAnimator: ValueAnimator? = null
    private fun parkTarget() = if (layout != GlowHomeLayout.DEFAULT && !below) 1f else 0f
    private fun mix(from: Float, to: Float, amount: Float) = from + (to - from) * amount

    private var background: Bitmap? = null
    private var previousBackground: Bitmap? = null
    /** The same pictures before blurring, shown while the interface is parked. */
    private var sharp: Bitmap? = null
    private var previousSharp: Bitmap? = null
    /** Whether the picture is fan art (or a system's picture), shown sharp on every layout rather than only parked. */
    private var sharpWide = false
    private var previousWide = false
    /** The system whose picture is shown, drawn as the Systems screen draws it, cropped around its console. */
    private var sharpSystem: SystemSpec? = null
    private var previousSystem: SystemSpec? = null
    private val heroArea = RectF()
    private val playBounds = RectF()
    private val theatreBounds = RectF()
    private var played: GameStats.Play? = null
    private var progress: GameStats.Progress? = null
    private var fade = 1f
    private var fadeAnimator: ValueAnimator? = null
    /** Whether a frame has been drawn; the picture there before the first one shows without fading in. */
    private var drewFrame = false

    /** How far each line has slid left, in pixels, and how far the selected card has grown. */
    private var topScroll = 0f
    private var tileScroll = 0f
    private var topAnimator: ValueAnimator? = null
    private var tileAnimator: ValueAnimator? = null
    private var grow = 1f
    private var growAnimator: ValueAnimator? = null

    private val settle = Runnable { if (!below) recent.getOrNull(top)?.let { (spec, game) -> settled(spec, game) } }
    private var battery = -1
    private val tick = object : Runnable {
        override fun run() {
            battery = DeckStyle.readBattery(context)
            invalidate()
            postDelayed(this, 30_000L)
        }
    }

    init {
        isFocusable = true
        isFocusableInTouchMode = true
        defaultFocusHighlightEnabled = false
        val start = initial.coerceAtLeast(0)
        when {
            start < topCount -> top = start
            start < topCount + library -> { below = true; tab = 0; tile[0] = start - topCount }
            start < topCount + library + settings.size -> { below = true; tab = 1; tile[1] = start - topCount - library }
        }
        park = parkTarget()
        readInfo()
    }

    /** The selected game's time played and achievements, read once per selection rather than per frame. */
    private fun readInfo() {
        val entry = recent.getOrNull(top)
        played = entry?.let { (spec, game) -> GameStats.play(spec, game) }
        progress = entry?.let { (spec, game) -> GameStats.progress(context, spec, game) }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        removeCallbacks(tick)
        tick.run()
        updateBackground()
        removeCallbacks(settle)
        postDelayed(settle, SETTLE_MS)
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(settle)
        removeCallbacks(tick)
        topAnimator?.cancel(); tileAnimator?.cancel(); growAnimator?.cancel(); fadeAnimator?.cancel(); parkAnimator?.cancel()
        covers.cancel(); wides.cancel(); logos.cancel()
        favouriteCovers?.cancel(); collectionCovers?.cancel(); listedVersion = -1
        super.onDetachedFromWindow()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        topScroll = topTarget(); tileScroll = tileTarget()
    }

    /** Rereads the selected game's time played and achievements. */
    fun refreshInfo() { readInfo(); invalidate() }

    // ---- Layout (shares of the screen, measured from the front end this look follows) ----

    private val coverTop get() = height * when (layout) {
        GlowHomeLayout.ART_FORWARD -> mix(0.165f, 0.539f, park)
        GlowHomeLayout.DOOX -> mix(0.165f, 0.139f, park)
        else -> 0.165f
    }
    private val coverHeight get() = height * if (layout == GlowHomeLayout.DOOX) mix(0.33f, 0.246f, park) else 0.33f
    private val coverWidth get() = coverHeight * 0.668f
    private val coverLeft get() = width * if (layout == GlowHomeLayout.DOOX) mix(0.052f, 0.031f, park) else 0.052f
    private val coverStep get() = coverWidth + width * if (layout == GlowHomeLayout.DOOX) mix(0.0155f, 0.008f, park) else 0.0155f

    /**
     * Where a cover stands. In the Pop tart layout, parked, the row loops about the selected cover: it stands
     * large in the middle and the others hang off the bottom edge either side of it.
     */
    private fun coverRect(index: Int, out: RectF) {
        val x = coverLeft + index * coverStep - topScroll
        out.set(x, coverTop, x + coverWidth, coverTop + coverHeight)
        if (layout != GlowHomeLayout.POP_TART || park <= 0f) return
        val w = width.toFloat(); val h = height.toFloat()
        var away = ((index - top) % topCount + topCount) % topCount
        if (away > topCount / 2) away -= topCount
        val wide = w * 0.185f; val gap = w * 0.0155f
        val left: Float; val topEdge: Float; val boxW: Float
        if (away == 0) {
            // It rises from the line the others hang on, growing as it comes.
            val risen = if (below) 1f else grow
            boxW = mix(coverWidth, wide, risen)
            left = w / 2f - boxW / 2f
            topEdge = mix(h * 0.91f, h * 0.4f, risen)
        } else {
            boxW = coverWidth
            left = if (away > 0) w / 2f + wide / 2f + gap + (away - 1) * (boxW + gap)
            else w / 2f - wide / 2f - gap - (-away - 1) * (boxW + gap) - boxW
            topEdge = h * 0.91f
        }
        val boxH = boxW / 0.668f
        out.set(mix(out.left, left, park), mix(out.top, topEdge, park), mix(out.right, left + boxW, park), mix(out.bottom, topEdge + boxH, park))
    }
    private val tabsY get() = height * 0.585f
    private val tileTop get() = height * 0.675f
    private val tileHeight get() = height * 0.232f
    private val tileWidth get() = width * 0.232f
    private val tileLeft get() = width * 0.058f
    private val tileStep get() = width * 0.253f

    /** How far a line must slide to keep its selected card on the screen. */
    private fun target(index: Int, count: Int, left: Float, step: Float, size: Float, current: Float): Float {
        val most = (left + (count - 1) * step + size - (width - left)).coerceAtLeast(0f)
        val x = left + index * step
        return when {
            x - current < left -> x - left
            x + size - current > width - left -> x + size - (width - left)
            else -> current
        }.coerceIn(0f, most)
    }
    private fun topTarget() = target(top, topCount, coverLeft, coverStep, coverWidth, topScroll)
    private fun tileTarget() = target(tile[tab], tileCount(tab), tileLeft, tileStep, tileWidth, tileScroll)

    // ---- Selection ----

    private fun slide(animator: ValueAnimator?, from: Float, to: Float, set: (Float) -> Unit): ValueAnimator? {
        animator?.cancel()
        if (from == to) return null
        return ValueAnimator.ofFloat(from, to).apply {
            duration = 220L
            interpolator = DecelerateInterpolator(1.6f)
            addUpdateListener { set(it.animatedValue as Float); invalidate() }
            start()
        }
    }

    /** After the selection moves: slide it into view, grow it, and tell the page. */
    private fun moved() {
        // A line never trails its selection by more than half a card, so a quick run of presses keeps it in view.
        val topTo = topTarget(); val tileTo = tileTarget()
        topScroll = topScroll.coerceIn(topTo - coverStep / 2f, topTo + coverStep / 2f)
        tileScroll = tileScroll.coerceIn(tileTo - tileStep / 2f, tileTo + tileStep / 2f)
        topAnimator = slide(topAnimator, topScroll, topTo) { topScroll = it }
        tileAnimator = slide(tileAnimator, tileScroll, tileTo) { tileScroll = it }
        parkAnimator = slide(parkAnimator, park, parkTarget()) { park = it }
        readInfo()
        grow = 0f
        growAnimator = slide(growAnimator, 0f, 1f) { grow = it }
        selected(cursor)
        updateBackground()
        removeCallbacks(settle)
        postDelayed(settle, SETTLE_MS)
        invalidate()
    }

    private fun moveAlong(step: Int) {
        if (below) {
            val next = tile[tab] + step
            if (next !in 0 until tileCount(tab)) return
            tile[tab] = next
        } else {
            // The Pop tart row loops, so its ends lead round to each other.
            val next = if (layout == GlowHomeLayout.POP_TART) (top + step + topCount) % topCount else top + step
            if (next !in 0 until topCount || next == top) return
            top = next
        }
        moved()
    }

    /** Goes up to the recent games, the only place the layouts differ: among the tiles below they all look the same. */
    fun showRecent() {
        if (!below && top == 0) return
        if (moving) stopMoving()
        below = false
        top = 0
        moved()
    }

    private fun moveBetween(down: Boolean) {
        if (down == below || down && tileCount(tab) == 0) return
        below = down
        moved()
    }

    private fun switchTab(step: Int) {
        val next = (tab + step).coerceIn(tabs.indices)
        if (next == tab) return
        tab = next
        if (tileCount(tab) == 0) below = false
        tileAnimator?.cancel()
        tileScroll = 0f
        tileScroll = tileTarget()
        moved()
    }

    private fun open() {
        when {
            !below && top < recent.size -> recent[top].let { (spec, game) -> openGame(spec, game) }
            !below -> when (focusedLibraryTile) {
                FAVOURITES -> openFavourites()
                COLLECTIONS -> openCollections()
                else -> openLibrary()
            }
            tab == 0 -> when (orders[0].getOrNull(tile[0])) {
                ALL_GAMES -> openLibrary()
                THEATRE -> openTheatre()
                REMOTE_PLAY -> openRemotePlay()
                APPS -> openApps()
                else -> systemTile(tile[0])?.let(openSystem)
            }
            else -> settings.indexOf(orders[1].getOrNull(tile[1])).takeIf { it >= 0 }?.let(openSettings)
        }
    }

    /** Start: plays the selected game straight away, without opening its page. Nothing when no game is selected. */
    fun playSelected() {
        if (!below) recent.getOrNull(top)?.let { (spec, game) -> play(spec, game) }
    }

    private var lastAlong = 0L

    /**
     * Whether a press of Left or Right moves the selection: at once, then, held, after a short wait and at a
     * steady pace the row can follow, rather than the controller's own fast repeat that races past the cards.
     */
    private fun paced(event: KeyEvent): Boolean {
        if (event.repeatCount == 0) { lastAlong = event.eventTime; return true }
        if (event.eventTime - event.downTime < HOLD_DELAY_MS || event.eventTime - lastAlong < HOLD_STEP_MS) return false
        lastAlong = event.eventTime
        return true
    }

    /** Left and Right move along a line, Up and Down between the lines, the shoulders switch tabs, and A opens. */
    fun handle(event: KeyEvent): Boolean {
        val down = event.action == KeyEvent.ACTION_DOWN
        val released = event.action == KeyEvent.ACTION_UP && !event.isCanceled
        if (moving) {
            when (event.keyCode) {
                KeyEvent.KEYCODE_DPAD_LEFT -> if (down) moveTile(-1)
                KeyEvent.KEYCODE_DPAD_RIGHT -> if (down) moveTile(1)
                // A, B or Y sets the tile down where it is.
                KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_BUTTON_B, KeyEvent.KEYCODE_BUTTON_Y, KeyEvent.KEYCODE_BACK,
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> if (released) stopMoving()
                KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_BUTTON_L1, KeyEvent.KEYCODE_BUTTON_R1,
                KeyEvent.KEYCODE_BUTTON_X, KeyEvent.KEYCODE_BUTTON_START -> Unit
                else -> return false
            }
            return true
        }
        when (event.keyCode) {
            KeyEvent.KEYCODE_DPAD_LEFT -> if (down && paced(event)) moveAlong(-1)
            KeyEvent.KEYCODE_DPAD_RIGHT -> if (down && paced(event)) moveAlong(1)
            KeyEvent.KEYCODE_DPAD_UP -> if (down) moveBetween(false)
            KeyEvent.KEYCODE_DPAD_DOWN -> if (down) moveBetween(true)
            KeyEvent.KEYCODE_BUTTON_L1 -> if (NavigationTabs.steps(event)) switchTab(-1)
            KeyEvent.KEYCODE_BUTTON_R1 -> if (NavigationTabs.steps(event)) {
                // On Doox the shoulders switch between the recent games and the Theatre.
                if (layout == GlowHomeLayout.DOOX && !below) { if (event.repeatCount == 0) openTheatre() } else switchTab(1)
            }
            KeyEvent.KEYCODE_BUTTON_Y -> if (released) focusedSystem?.let(systemOptions)
            KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER ->
                if (event.action == KeyEvent.ACTION_UP && !event.isCanceled) open()
            else -> return false
        }
        return true
    }

    // ---- Touch: drag a line sideways; tap a card to select it, tap the selected card to open it ----

    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private var downX = 0f
    private var downScroll = 0f
    private var dragBelow: Boolean? = null
    private var dragging = false
    private var tabBounds: List<RectF> = emptyList()

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (moving) { if (event.actionMasked == MotionEvent.ACTION_UP) stopMoving(); return true }
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x; dragging = false
                dragBelow = when {
                    event.y in coverTop - height * 0.04f..coverTop + coverHeight ->
                        if (layout == GlowHomeLayout.POP_TART && park > 0f) null else false
                    park < 0.5f && event.y in tileTop - height * 0.02f..tileTop + tileHeight + height * 0.02f -> true
                    else -> null
                }
                if (dragBelow == true) { tileAnimator?.cancel(); downScroll = tileScroll }
                if (dragBelow == false) { topAnimator?.cancel(); downScroll = topScroll }
            }
            MotionEvent.ACTION_MOVE -> {
                val line = dragBelow ?: return true
                val dx = event.x - downX
                if (!dragging && abs(dx) > touchSlop) dragging = true
                if (dragging) {
                    if (line) {
                        val most = (tileLeft + (tileCount(tab) - 1) * tileStep + tileWidth - (width - tileLeft)).coerceAtLeast(0f)
                        tileScroll = (downScroll - dx).coerceIn(0f, most)
                    } else {
                        val most = (coverLeft + (topCount - 1) * coverStep + coverWidth - (width - coverLeft)).coerceAtLeast(0f)
                        topScroll = (downScroll - dx).coerceIn(0f, most)
                    }
                    invalidate()
                }
            }
            MotionEvent.ACTION_UP -> {
                val line = dragBelow
                if (!dragging) {
                    val parked = park >= 0.5f
                    val onTab = if (parked) -1 else tabBounds.indexOfFirst { it.contains(event.x, event.y) }
                    // The selected cover lies over its neighbours, so it is tried first.
                    val hit = (listOf(top) + (0 until topCount)).firstOrNull { coverRect(it, card); card.contains(event.x, event.y) }
                    if (DeckStyle.searchBounds.contains(event.x, event.y)) search()
                    else if (parked && layout == GlowHomeLayout.DOOX && theatreBounds.contains(event.x, event.y)) openTheatre()
                    else if (parked && layout == GlowHomeLayout.GLASS_STATION && playBounds.contains(event.x, event.y)) playSelected()
                    else if (onTab >= 0) switchTab(onTab - tab)
                    else if (hit != null) {
                        if (!below && hit == top) open() else { below = false; top = hit; moved() }
                    } else if (line == true) {
                        val hit = ((event.x + tileScroll - tileLeft) / tileStep).toInt()
                        if (hit in 0 until tileCount(tab) && event.x + tileScroll - tileLeft - hit * tileStep <= tileWidth) {
                            if (below && hit == tile[tab]) open() else { below = true; tile[tab] = hit; moved() }
                        }
                    }
                }
                dragBelow = null
            }
            MotionEvent.ACTION_CANCEL -> dragBelow = null
        }
        return true
    }

    // ---- Artwork ----

    /**
     * The selected game's fan art, or the selected system's picture, behind everything. A game with no fan art
     * shows its cover blurred instead, as a cover stretched across the screen would look coarse.
     */
    private fun updateBackground() {
        val system = if (below && tab == 0) systemTile(tile[0]) else null
        val wide = when {
            !below && top < recent.size -> wides[top]
            system != null -> hero(system)
            else -> null
        }
        if (!below) for (next in intArrayOf(top + 1, top - 1)) { wides[next]; logos[next] }
        // The game's fan art still on its way: the picture already up stays until it comes, then fades straight
        // into it, so nothing flashes between the two games.
        if (wide == null && !below && top < recent.size && wides.loading(top) && sharp != null) return
        showBackground(wide ?: if (!below && top < recent.size) covers[top] else null, wide != null,
            system?.takeIf { wide != null && wide === hero(system) })
    }

    private val heroRequests = HashSet<String>()
    private fun hero(system: SystemSpec): Bitmap? {
        val bitmap = OrbitThemeArtwork.image(context, theme, "hero", system)
        // The cache may only hold the small preview made for scrolling, so the full-size picture is always asked for;
        // it replaces the preview in place when it arrives.
        if (heroRequests.add(system.id)) OrbitThemeArtwork.requestHero(context, theme, system) {
            if (below && tab == 0 && systemTile(tile[0])?.id == system.id) updateBackground()
        }
        return bitmap
    }

    private fun drawSharp(canvas: Canvas, bitmap: Bitmap, system: SystemSpec?, top: Float, w: Float, h: Float, alpha: Int) {
        if (system == null) {
            GlowStyle.drawFill(canvas, paint, bitmap, 0f, top, w, h, alpha)
            return
        }
        heroArea.set(0f, top, w, h)
        val target = OrbitThemeArtwork.artworkScreen(context, theme = theme)
        val key = OrbitThemeArtwork.systemHeroKey(theme, system.id, target)
        val focus = OrbitThemeArtwork.heroFocus(context, key)
        // The bundled widescreen pictures have the system's logo printed low on the right, where it lay behind the
        // tile's own. Drawn larger from the top, that strip falls below the screen and the console stays in view.
        if (key == SystemDefaultBackgrounds.key(system.id) && bitmap.width < bitmap.height * 2.2f) {
            val extra = w * (PRINTED_LOGO_ZOOM - 1f)
            heroArea.set(-extra * 0.8f, top, w + extra * 0.2f, top + (h - top) * PRINTED_LOGO_ZOOM)
        }
        // Cropped around the console as the Systems screen does; the selected tile already shows the system's name.
        OrbitThemeArtwork.drawHero(canvas, bitmap, heroArea, alpha, focus)
    }

    private val brightness = java.util.WeakHashMap<Bitmap, Float>()
    /** How strongly (0–255) [picture] is shaded behind type: more the closer its brightness is to the type's. */
    private fun systemShade(picture: Bitmap?, system: SystemSpec?): Float {
        if (picture == null || system == null) return 0f
        val bright = brightness.getOrPut(picture) {
            runCatching {
                val small = Bitmap.createScaledBitmap(picture, 16, 9, true)
                val pixels = IntArray(16 * 9).also { small.getPixels(it, 0, 16, 0, 0, 16, 9) }
                if (small !== picture) small.recycle()
                LogoHalo.luminance(pixels)
            }.getOrDefault(0.5f)
        }
        return 150f + 70f * if (GlowStyle.light) 1f - bright else bright
    }

    private val logoRequests = HashSet<String>()
    private fun systemLogo(system: SystemSpec): Bitmap? {
        val bitmap = OrbitThemeArtwork.systemLogo(theme, system)
        if (bitmap == null && logoRequests.add(system.id)) OrbitThemeArtwork.requestSystemLogo(context, theme, system) { invalidate() }
        return bitmap
    }

    private fun showBackground(picture: Bitmap?, wide: Boolean, system: SystemSpec? = null) {
        if (picture === sharp) return
        if (system != null && system == sharpSystem && picture != null) {
            // The same system's full-size picture taking over from its preview: swapped in place, without another fade.
            sharp = picture
            invalidate()
            return
        }
        previousSharp = sharp
        previousWide = sharpWide
        previousSystem = sharpSystem
        sharp = picture
        sharpWide = wide
        sharpSystem = system
        previousBackground = background
        // A system's picture is shown sharp throughout, so it needs no blurred copy beneath it.
        background = if (system != null) null else picture?.let(GlowStyle::blur)
        fadeAnimator?.cancel()
        if (!drewFrame) {
            // Coming back to Home with the picture already loaded: it is there at once, as it was when Home was left.
            previousBackground = null; previousSharp = null
            fade = 1f
            invalidate()
            return
        }
        fade = 0f
        fadeAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 320L
            addUpdateListener { fade = it.animatedValue as Float; invalidate() }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: android.animation.Animator) { previousBackground = null; previousSharp = null }
            })
            start()
        }
    }

    // ---- Drawing ----

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        drewFrame = true
        getLocationInWindow(location)
        // The page sits under the status bar, so the picture and the clock reach up past the view's top edge.
        val screenTop = -location[1].toFloat()
        GlowStyle.drawBase(canvas, paint, theme, w, screenTop, h)
        previousBackground?.let { GlowStyle.drawFill(canvas, paint, it, 0f, screenTop, w, h, if (background == null) (255 * (1f - fade)).toInt() else 255) }
        background?.let { GlowStyle.drawFill(canvas, paint, it, 0f, screenTop, w, h, (255 * fade).toInt()) }
        // Fan art shows itself in place of its blur; any picture does while the interface is parked.
        val previousShown = if (previousWide) 1f else park
        val shown = if (sharpWide) 1f else park
        // An outgoing system picture fades out, as nothing blurred lies beneath it.
        if (previousShown > 0f) previousSharp?.let { drawSharp(canvas, it, previousSystem, screenTop, w, h,
            (255 * previousShown * if (sharp == null || previousSystem != null) 1f - fade else 1f).toInt()) }
        if (shown > 0f) sharp?.let { drawSharp(canvas, it, sharpSystem, screenTop, w, h, (255 * shown * fade).toInt()) }
        // A shade keeps white text readable over a bright picture, deepening under the tiles while they show.
        // A system's picture keeps a light shade so it stays clear, as on the Systems screen.
        val shade = if (sharpSystem != null) mix(40f, 20f, park) else mix(120f, 45f, park)
        paint.color = DeckStyle.withAlpha(theme.background, shade.toInt())
        canvas.drawRect(0f, screenTop, w, h, paint)
        // A system's picture can be white or crowded, so it is shaded behind the heading and from the tabs down.
        val cover = ((if (previousSharp != null) systemShade(previousSharp, previousSystem) else 0f) * (1f - fade) +
            systemShade(sharp, sharpSystem) * fade) * (1f - park)
        if (cover > 0f) {
            val tint = if (GlowStyle.light) theme.background else GlowStyle.mix(theme.background, Color.BLACK, 0.3f)
            fun at(amount: Float) = DeckStyle.withAlpha(tint, (cover * amount).toInt().coerceIn(0, 255))
            // Full strength: a gradient takes on the faintness of the colour drawn before it.
            paint.color = Color.WHITE
            paint.shader = LinearGradient(0f, 0f, 0f, h, intArrayOf(at(0.6f), at(0.55f), at(0f), at(0f), at(0.85f), at(1f), at(1f)),
                floatArrayOf(0f, 0.16f, 0.3f, 0.4f, 0.58f, 0.68f, 1f), Shader.TileMode.CLAMP)
            canvas.drawRect(0f, screenTop, w, h, paint)
            paint.shader = null
        }
        if (park < 1f && (sharpWide || previousWide) && sharpSystem == null) {
            paint.shader = LinearGradient(0f, h * 0.45f, 0f, h, Color.TRANSPARENT,
                DeckStyle.withAlpha(theme.background, (150 * (1f - park)).toInt()), Shader.TileMode.CLAMP)
            canvas.drawRect(0f, h * 0.45f, w, h, paint)
            paint.shader = null
        }

        val heading = if (layout == GlowHomeLayout.POP_TART || layout == GlowHomeLayout.DOOX) 1f - park else 1f
        if (heading > 0f) {
            text.typeface = Typeface.DEFAULT_BOLD
            text.textSize = h * 0.03f
            text.letterSpacing = 0f
            text.color = GlowStyle.ink((255 * heading).toInt())
            text.textAlign = Paint.Align.LEFT
            if (park > 0f || sharpSystem != null) text.setShadowLayer(h * 0.008f, 0f, h * 0.002f, GlowStyle.halo(170))
            canvas.drawText("Recent Games", w * 0.046f, coverTop - h * 0.049f, text)
            text.clearShadowLayer()
        }

        if (park > 0f) {
            val layer = if (park < 1f) canvas.saveLayerAlpha(0f, screenTop, w, h, (255 * park).toInt()) else -1
            drawParked(canvas, w, h)
            if (layer >= 0) canvas.restoreToCount(layer)
        }
        drawCovers(canvas, w, h)
        // The tabs, tiles and hints slide off the bottom and fade as the interface parks.
        if (park < 0.995f) {
            val layer = if (park > 0f) canvas.saveLayerAlpha(0f, 0f, w, h, (255 * (1f - park)).toInt()) else -1
            canvas.save()
            canvas.translate(0f, h * 0.38f * park)
            drawTabs(canvas, w, h)
            drawTiles(canvas, w, h)
            canvas.restore()
            GlowStyle.drawFooter(canvas, w, h, paint, text, if (moving) listOf(DeckStyle.Hint("A", "Place"))
                else if (liftedSystem != null) listOf(DeckStyle.Hint("Y", "Close"), DeckStyle.Hint("B", "Back"), DeckStyle.Hint("A", "Select"))
                else listOfNotNull(
                if (!below && top < recent.size) DeckStyle.Hint("START", "Play") else null,
                if (focusedSystem != null) DeckStyle.Hint("Y", "Options") else null,
                if (below && tileCount(tab) > 1) DeckStyle.Hint("X", "Move") else null,
                DeckStyle.Hint("SELECT+X", "Search"), DeckStyle.Hint("A", "Select")), density)
            if (layer >= 0) canvas.restoreToCount(layer)
        }
        DeckStyle.drawStatus(context, canvas, w, h, paint, text, battery, density, pill = true)
    }

    // ---- What lies over the art while the interface is parked ----

    private fun drawParked(canvas: Canvas, w: Float, h: Float) {
        text.setShadowLayer(h * 0.008f, 0f, h * 0.002f, GlowStyle.halo(170))
        text.letterSpacing = 0f
        if (layout == GlowHomeLayout.DOOX) drawFilters(canvas, w, h)
        val entry = recent.getOrNull(top)
        if (layout == GlowHomeLayout.POP_TART) drawNamePill(canvas, w, h, entry?.second?.title ?: cardName(focusedLibraryTile))
        if (entry != null) {
            val (spec, game) = entry
            val info = listOfNotNull(spec.title, GameStats.playSummary(played)).joinToString("  \u00b7  ")
            when (layout) {
                GlowHomeLayout.GLASS_STATION -> {
                    drawTitle(canvas, game, w * 0.037f, h * 0.62f, h * 0.785f, w * 0.34f, right = false)
                    drawInfo(canvas, info, w * 0.037f, h * 0.848f, h)
                    drawPlayPill(canvas, w, h)
                    card.set(w * 0.73f, h * 0.638f, w * 0.962f, h * 0.935f)
                    drawAchievements(canvas, "RECENT ACHIEVEMENTS", h)
                }
                GlowHomeLayout.DOOX -> {
                    drawInfo(canvas, info, w * 0.031f, h * 0.648f, h)
                    card.set(w * 0.031f, h * 0.667f, w * 0.265f, h * 0.808f)
                    drawFact(canvas, "Time played", played?.seconds?.takeIf { it >= 60 }?.let(GameStats::duration)
                        ?: if ((played?.lastPlayed ?: 0L) > 0) "Under a minute" else "Not played yet", h)
                    card.set(w * 0.031f, h * 0.82f, w * 0.265f, h * 0.965f)
                    drawFact(canvas, "Last played", played?.lastPlayed?.takeIf { it > 0 }
                        ?.let { GameStats.lastPlayed(it, System.currentTimeMillis(), java.time.ZoneId.systemDefault()).replaceFirstChar(Char::uppercase) } ?: "Never", h)
                    card.set(w * 0.272f, h * 0.667f, w * 0.506f, h * 0.965f)
                    drawAchievements(canvas, "Achievements", h)
                    drawTitle(canvas, game, w * 0.94f, h * 0.7f, h * 0.875f, w * 0.38f, right = true)
                }
                else -> {
                    drawTitle(canvas, game, w * 0.037f, h * 0.1f, h * 0.245f, w * 0.34f, right = false)
                    drawInfo(canvas, info, w * 0.037f, h * 0.3f, h)
                }
            }
        }
        text.clearShadowLayer()
        text.textAlign = Paint.Align.LEFT
    }

    /** The game's logo standing on [bottom], or its name where it has none. [edge] is its left side, or its right when [right]. */
    private fun drawTitle(canvas: Canvas, game: Game, edge: Float, topEdge: Float, bottom: Float, room: Float, right: Boolean) {
        val logo = logos[top]
        if (logo != null) {
            val scale = minOf(room / logo.width, (bottom - topEdge) / logo.height)
            val dw = logo.width * scale; val dh = logo.height * scale
            val left = if (right) edge - dw else edge
            paint.shader = null
            paint.color = Color.WHITE
            canvas.drawBitmap(logo, null, RectF(left, bottom - dh, left + dw, bottom), paint)
            return
        }
        text.typeface = Typeface.DEFAULT_BOLD
        text.textSize = height * 0.047f
        text.color = GlowStyle.ink()
        text.textAlign = if (right) Paint.Align.RIGHT else Paint.Align.LEFT
        canvas.drawText(ellipsize(game.title, room * 1.3f), edge, bottom - height * 0.012f, text)
        text.textAlign = Paint.Align.LEFT
    }

    private fun drawInfo(canvas: Canvas, info: String, left: Float, baseline: Float, h: Float) {
        text.typeface = GlowStyle.MEDIUM
        text.textSize = h * 0.0225f
        text.color = GlowStyle.ink()
        text.textAlign = Paint.Align.LEFT
        canvas.drawText(ellipsize(info, width * 0.6f), left, baseline, text)
    }

    /** GlassStation's Play button: a glass pill with a play mark. */
    private fun drawPlayPill(canvas: Canvas, w: Float, h: Float) {
        playBounds.set(w * 0.038f, h * 0.89f, w * 0.162f, h * 0.955f)
        GlowStyle.drawGlass(canvas, paint, playBounds, playBounds.height() / 2f, false, theme.accent, density)
        val cy = playBounds.centerY(); val side = h * 0.011f
        val x = playBounds.left + playBounds.width() * 0.36f
        clip.reset()
        clip.moveTo(x - side, cy - side); clip.lineTo(x + side * 0.8f, cy); clip.lineTo(x - side, cy + side); clip.close()
        paint.shader = null
        paint.color = GlowStyle.ink()
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = h * 0.0025f
        canvas.drawPath(clip, paint)
        paint.style = Paint.Style.FILL
        text.typeface = GlowStyle.MEDIUM
        text.textSize = h * 0.023f
        text.color = GlowStyle.ink()
        text.textAlign = Paint.Align.LEFT
        canvas.drawText("Play", x + side * 2.2f, cy - (text.ascent() + text.descent()) / 2f, text)
    }

    /** A glass panel in [card] with the selected game's achievements. */
    private fun drawAchievements(canvas: Canvas, title: String, h: Float) {
        GlowStyle.drawGlass(canvas, paint, card, h * 0.02f, false, theme.accent, density)
        val small = title == title.uppercase()
        text.typeface = GlowStyle.MEDIUM
        text.textSize = if (small) h * 0.0165f else h * 0.022f
        text.letterSpacing = if (small) 0.08f else 0f
        text.color = GlowStyle.ink()
        text.textAlign = Paint.Align.LEFT
        val left = card.left + h * 0.028f
        canvas.drawText(title, left, card.top + h * 0.042f, text)
        text.letterSpacing = 0f
        val found = progress?.takeIf { it.total > 0 }
        if (found == null) {
            text.typeface = Typeface.DEFAULT
            text.textSize = h * 0.019f
            text.textAlign = Paint.Align.CENTER
            canvas.drawText("No achievements available", card.centerX(), card.centerY() + h * 0.03f, text)
            text.textAlign = Paint.Align.LEFT
            return
        }
        text.typeface = Typeface.DEFAULT_BOLD
        text.textSize = h * 0.042f
        canvas.drawText("${found.earned} / ${found.total}", left, card.centerY() + h * 0.03f, text)
        text.typeface = Typeface.DEFAULT
        text.textSize = h * 0.018f
        canvas.drawText("earned", left, card.centerY() + h * 0.062f, text)
        // How far through the set the player is.
        val barTop = card.bottom - h * 0.045f; val barRight = card.right - h * 0.028f
        paint.shader = null
        paint.style = Paint.Style.FILL
        paint.color = GlowStyle.ink(if (GlowStyle.light) 40 else 70)
        canvas.drawRoundRect(left, barTop, barRight, barTop + h * 0.008f, h * 0.004f, h * 0.004f, paint)
        paint.color = theme.accent
        canvas.drawRoundRect(left, barTop, left + (barRight - left) * found.earned / found.total, barTop + h * 0.008f, h * 0.004f, h * 0.004f, paint)
    }

    /** A glass panel in [card] with one fact about the selected game. */
    private fun drawFact(canvas: Canvas, title: String, value: String, h: Float) {
        GlowStyle.drawGlass(canvas, paint, card, h * 0.02f, false, theme.accent, density)
        val left = card.left + h * 0.028f
        text.typeface = GlowStyle.MEDIUM
        text.textSize = h * 0.022f
        text.color = GlowStyle.ink()
        text.textAlign = Paint.Align.LEFT
        canvas.drawText(title, left, card.top + h * 0.042f, text)
        text.typeface = Typeface.DEFAULT_BOLD
        text.textSize = h * 0.027f
        canvas.drawText(ellipsize(value, card.width() - h * 0.056f), left, card.bottom - h * 0.04f, text)
    }

    /** Doox's filters in the top corner: the recent games, chosen, and the Theatre, between the shoulder marks. */
    private fun drawFilters(canvas: Canvas, w: Float, h: Float) {
        val cy = h * 0.068f
        GlowStyle.drawShoulder(canvas, paint, text, "L1", w * 0.048f, cy, h)
        text.typeface = Typeface.DEFAULT_BOLD
        text.textSize = h * 0.021f
        val name = "Recent games"
        val pad = h * 0.03f
        val left = w * 0.075f; val right = left + text.measureText(name) + pad * 2f
        card.set(left, cy - h * 0.024f, right, cy + h * 0.024f)
        paint.shader = null
        paint.style = Paint.Style.FILL
        paint.color = Color.argb(150, 0, 0, 0)
        canvas.drawRoundRect(card, card.height() / 2f, card.height() / 2f, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = density
        paint.color = Color.argb(70, 255, 255, 255)
        canvas.drawRoundRect(card, card.height() / 2f, card.height() / 2f, paint)
        paint.style = Paint.Style.FILL
        text.color = Color.WHITE
        text.textAlign = Paint.Align.LEFT
        val baseline = cy - (text.ascent() + text.descent()) / 2f
        canvas.drawText(name, left + pad, baseline, text)
        text.typeface = Typeface.DEFAULT
        text.color = GlowStyle.ink(200)
        val theatre = right + h * 0.02f
        val wide = text.measureText("Theatre")
        canvas.drawText("Theatre", theatre, baseline, text)
        theatreBounds.set(theatre - h * 0.015f, cy - h * 0.035f, theatre + wide + h * 0.015f, cy + h * 0.035f)
        GlowStyle.drawShoulder(canvas, paint, text, "R1", theatre + wide + h * 0.06f, cy, h)
    }

    /** Pop tart prints the selected game's name on a dark pill under its box. */
    private fun drawNamePill(canvas: Canvas, w: Float, h: Float, name: String) {
        text.typeface = Typeface.DEFAULT_BOLD
        text.textSize = h * 0.024f
        text.color = Color.WHITE
        val shown = ellipsize(name, w * 0.16f)
        val half = text.measureText(shown) / 2f + h * 0.02f
        card.set(w / 2f - half, h * 0.935f, w / 2f + half, h * 0.988f)
        paint.shader = null
        paint.style = Paint.Style.FILL
        paint.color = Color.argb(185, 0, 0, 0)
        canvas.drawRoundRect(card, h * 0.012f, h * 0.012f, paint)
        text.textAlign = Paint.Align.CENTER
        canvas.drawText(shown, w / 2f, card.centerY() - (text.ascent() + text.descent()) / 2f, text)
        text.textAlign = Paint.Align.LEFT
    }

    private fun drawCovers(canvas: Canvas, w: Float, h: Float) {
        readListed()
        var chosen = -1
        for (index in 0 until topCount) {
            // The selected cover is drawn last so its neighbours never cover its outline.
            if (!below && index == top) { chosen = index; continue }
            coverRect(index, card)
            if (card.left > w || card.right < 0f || card.top > h) continue
            drawCover(canvas, index, h, lit = false)
        }
        if (chosen >= 0) {
            coverRect(chosen, card)
            canvas.save()
            // It grows from the line the covers stand on; on Doox from the line they hang from. Pop tart's
            // selected box is already drawn large.
            val doox = layout == GlowHomeLayout.DOOX
            val amount = (if (doox) mix(0.1f, 0.15f, park) else 0.1f) * if (layout == GlowHomeLayout.POP_TART) 1f - park else 1f
            val scale = 1f + amount * grow
            canvas.scale(scale, scale, card.centerX(), if (doox) mix(card.bottom, card.top, park) else card.bottom)
            drawCover(canvas, chosen, h, lit = true)
            canvas.restore()
        }
    }

    /** Draws a cover in [card], with its reflection. */
    private fun drawCover(canvas: Canvas, index: Int, h: Float, lit: Boolean) {
        val radius = card.height() * 0.052f
        drawCoverFace(canvas, index, radius)
        if (lit) {
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 2f * density
            paint.color = theme.accent
            canvas.drawRoundRect(card, radius, radius, paint)
            paint.style = Paint.Style.FILL
        }
        // Pop tart's boxes hang off the bottom edge, where the selected one's name is printed instead.
        if (layout == GlowHomeLayout.POP_TART && park > 0.5f) return
        // Its reflection on the floor beneath it, fading out.
        val gap = h * 0.006f; val reach = h * 0.2f
        val floor = card.bottom + gap
        val layer = canvas.saveLayer(card.left, floor, card.right, floor + reach, null)
        canvas.save()
        canvas.scale(1f, -1f, 0f, card.bottom + gap / 2f)
        drawCoverFace(canvas, index, radius)
        canvas.restore()
        paint.xfermode = fadeOut
        paint.shader = LinearGradient(0f, floor, 0f, floor + reach, Color.argb(80, 0, 0, 0), Color.TRANSPARENT, Shader.TileMode.CLAMP)
        // Past the layer's own edges, so its last, part-covered line of pixels is faded too rather than left as a hard rule.
        canvas.drawRect(card.left - 2f, floor - 2f, card.right + 2f, floor + reach + 2f, paint)
        paint.shader = null
        paint.xfermode = null
        canvas.restoreToCount(layer)
    }

    private fun cardName(key: String?) = when (key) { FAVOURITES -> "Favourites"; COLLECTIONS -> "Collections"; else -> "All Games" }

    /** A cover's picture in [card], or one of the cards after them: a dim collage of its games with its mark and name. */
    private fun drawCoverFace(canvas: Canvas, index: Int, radius: Float) {
        canvas.save()
        clip.reset(); clip.addRoundRect(card, radius, radius, Path.Direction.CW)
        canvas.clipPath(clip)
        paint.shader = null
        paint.color = Color.rgb(24, 24, 30)
        canvas.drawRect(card, paint)
        if (index < recent.size) {
            val cover = covers[index]
            if (cover != null) GlowStyle.drawFill(canvas, paint, cover, card.left, card.top, card.right, card.bottom)
            else drawName(canvas, recent[index].second.title)
            GlowStyle.drawBadge(canvas, paint, text, recent[index].first.short, card, height.toFloat())
        } else {
            val key = CARDS[index - recent.size]
            val collage = when (key) { FAVOURITES -> favouriteCovers; COLLECTIONS -> collectionCovers; else -> covers }
            val halfW = card.width() / 2f; val halfH = card.height() / 2f
            for (i in 0 until 4) {
                val cover = collage?.get(i) ?: continue
                val left = card.left + (i % 2) * halfW; val top = card.top + (i / 2) * halfH
                GlowStyle.drawFill(canvas, paint, cover, left, top, left + halfW, top + halfH, 110)
            }
            val side = card.width() * 0.2f; val space = card.width() * 0.08f
            val cx = card.centerX(); val cy = card.top + card.height() * 0.44f
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = card.width() * 0.028f
            paint.color = Color.argb(235, 255, 255, 255)
            when (key) {
                FAVOURITES -> {
                    val r = side + space / 2f
                    mark.reset()
                    mark.moveTo(cx, cy + r)
                    mark.cubicTo(cx - r * 1.6f, cy, cx - r * 0.95f, cy - r * 1.35f, cx, cy - r * 0.45f)
                    mark.cubicTo(cx + r * 0.95f, cy - r * 1.35f, cx + r * 1.6f, cy, cx, cy + r)
                    mark.close()
                    canvas.drawPath(mark, paint)
                }
                COLLECTIONS -> {
                    // A stack: one card whole, the edges of two more behind it.
                    val r = side + space / 2f; val round = card.width() * 0.03f
                    canvas.drawRoundRect(cx - r, cy - r * 0.35f, cx + r, cy + r, round, round, paint)
                    canvas.drawLine(cx - r * 0.8f, cy - r * 0.68f, cx + r * 0.8f, cy - r * 0.68f, paint)
                    canvas.drawLine(cx - r * 0.6f, cy - r, cx + r * 0.6f, cy - r, paint)
                }
                else -> for (i in 0 until 4) {
                    val left = cx + if (i % 2 == 0) -space / 2f - side else space / 2f
                    val top = cy + if (i / 2 == 0) -space / 2f - side else space / 2f
                    canvas.drawRect(left, top, left + side, top + side, paint)
                }
            }
            paint.style = Paint.Style.FILL
            text.typeface = GlowStyle.MEDIUM
            text.textSize = card.width() * 0.1f
            text.color = Color.WHITE
            text.textAlign = Paint.Align.CENTER
            canvas.drawText(cardName(key), cx, card.top + card.height() * 0.76f, text)
            text.textAlign = Paint.Align.LEFT
        }
        canvas.restore()
    }

    private fun drawName(canvas: Canvas, name: String) {
        text.typeface = Typeface.DEFAULT_BOLD
        text.textSize = height * 0.022f
        text.color = Color.WHITE
        text.textAlign = Paint.Align.CENTER
        canvas.drawText(ellipsize(name, card.width() * 0.88f), card.centerX(), card.centerY(), text)
        text.textAlign = Paint.Align.LEFT
    }

    private fun ellipsize(value: String, room: Float) =
        TextUtils.ellipsize(value, text, room, TextUtils.TruncateAt.END).toString()

    private fun drawTabs(canvas: Canvas, w: Float, h: Float) {
        val total = GlowStyle.tabsWidth(text, tabs, tab, h)
        val left = (w - total) / 2f
        GlowStyle.drawShoulder(canvas, paint, text, "L1", left - h * 0.06f, tabsY, h)
        GlowStyle.drawShoulder(canvas, paint, text, "R1", left + total + h * 0.06f, tabsY, h)
        tabBounds = GlowStyle.drawTabs(canvas, paint, text, tabs, tab, left, tabsY, h, theme.accent)
    }

    private fun drawTiles(canvas: Canvas, w: Float, h: Float) {
        val radius = h * 0.016f
        val count = tileCount(tab)
        if (count == 0) {
            text.typeface = Typeface.DEFAULT
            text.textSize = h * 0.024f
            text.color = GlowStyle.ink(205)
            text.textAlign = Paint.Align.CENTER
            canvas.drawText("Add a ROM folder in Settings to see your systems here", w / 2f, tileTop + tileHeight / 2f, text)
            text.textAlign = Paint.Align.LEFT
            return
        }
        for (pass in 0..1) for (index in 0 until count) {
            val lit = below && index == tile[tab]
            // The selected tile is drawn in the second pass, over its neighbours.
            if (lit != (pass == 1)) continue
            val x = tileLeft + index * tileStep - tileScroll
            if (x > w || x + tileWidth < 0f) continue
            canvas.save()
            // A tile picked up to move stands a little larger and lifted.
            val lift = if (lit && moving) h * 0.025f else 0f
            if (lit) { val scale = 1f + (if (moving) 0.14f else 0.1f) * grow; canvas.scale(scale, scale, x + tileWidth / 2f, tileTop + tileHeight / 2f) }
            card.set(x, tileTop - lift, x + tileWidth, tileTop + tileHeight - lift)
            GlowStyle.drawGlass(canvas, paint, card, radius, lit, theme.accent, density)
            val key = orders[tab][index]
            if (tab == 1) drawSettingsTile(canvas, key, lit, h)
            else when (key) {
                ALL_GAMES -> drawLibraryTile(canvas, 0, lit, h)
                THEATRE -> drawLibraryTile(canvas, 1, lit, h)
                REMOTE_PLAY -> drawRemotePlayTile(canvas, lit, h)
                APPS -> drawLibraryTile(canvas, 2, lit, h)
                else -> systemTile(index)?.let { drawSystemTile(canvas, it, lit, h) }
            }
            if (lit && moving) drawMoveMarks(canvas, h)
            canvas.restore()
        }
    }

    /** Arrows either side of a tile being moved, pointing the ways it can go. */
    private fun drawMoveMarks(canvas: Canvas, h: Float) {
        val size = h * 0.016f; val cy = card.centerY(); val gap = h * 0.018f
        paint.shader = null
        paint.style = Paint.Style.FILL
        paint.color = GlowStyle.ink()
        for ((side, room) in listOf(-1f to (tile[tab] > 0), 1f to (tile[tab] < tileCount(tab) - 1))) {
            if (!room) continue
            val tip = if (side < 0) card.left - gap - size * 1.6f else card.right + gap + size * 1.6f
            val back = if (side < 0) card.left - gap else card.right + gap
            clip.reset()
            clip.moveTo(tip, cy); clip.lineTo(back, cy - size); clip.lineTo(back, cy + size); clip.close()
            canvas.drawPath(clip, paint)
        }
    }

    private val playstationMark: Bitmap? by lazy {
        runCatching { android.graphics.BitmapFactory.decodeResource(resources, R.drawable.glow_playstation) }.getOrNull()
    }

    /** PS Remote Play: the glass PlayStation mark on a pane tinted blue, as on the front end this look follows. */
    private fun drawRemotePlayTile(canvas: Canvas, lit: Boolean, h: Float) {
        val radius = h * 0.016f
        paint.shader = null
        paint.style = Paint.Style.FILL
        paint.color = Color.argb(if (lit) 70 else 54, 40, 96, 200)
        canvas.drawRoundRect(card, radius, radius, paint)
        val cx = card.centerX(); val cy = card.top + card.height() * 0.42f
        playstationMark?.let { mark ->
            val half = card.height() * 0.27f
            paint.color = Color.WHITE
            // The white mark turns dark on the light look's pale tile.
            if (GlowStyle.light) paint.colorFilter = android.graphics.PorterDuffColorFilter(GlowStyle.ink(), android.graphics.PorterDuff.Mode.SRC_IN)
            canvas.drawBitmap(mark, null, RectF(cx - half, cy - half, cx + half, cy + half), paint)
            paint.colorFilter = null
        }
        text.typeface = if (lit) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        text.textSize = h * 0.023f
        text.color = GlowStyle.ink()
        text.textAlign = Paint.Align.CENTER
        canvas.drawText("PS Remote Play", cx, card.top + card.height() * 0.87f, text)
        text.textAlign = Paint.Align.LEFT
    }

    /** All Games (four squares), Theatre (a strip of film) or Apps (a folder), each with its name underneath. */
    private fun drawLibraryTile(canvas: Canvas, index: Int, lit: Boolean, h: Float) {
        val cx = card.centerX(); val cy = card.top + card.height() * 0.42f
        val unit = card.height()
        paint.shader = null
        paint.color = GlowStyle.ink()
        when (index) {
            0 -> {
                val side = unit * 0.15f; val space = unit * 0.06f
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = unit * 0.022f
                for (i in 0 until 4) {
                    val left = cx + if (i % 2 == 0) -space / 2f - side else space / 2f
                    val top = cy + if (i / 2 == 0) -space / 2f - side else space / 2f
                    canvas.drawRect(left, top, left + side, top + side, paint)
                }
            }
            1 -> {
                // A frame of film: a rounded strip, a rail down each side with sprocket holes, and a bar across the middle.
                val half = unit * 0.2f; val rail = half * 0.56f
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = unit * 0.02f
                canvas.drawRoundRect(cx - half, cy - half, cx + half, cy + half, unit * 0.03f, unit * 0.03f, paint)
                canvas.drawLine(cx - rail, cy - half, cx - rail, cy + half, paint)
                canvas.drawLine(cx + rail, cy - half, cx + rail, cy + half, paint)
                canvas.drawLine(cx - rail, cy, cx + rail, cy, paint)
                paint.style = Paint.Style.FILL
                val hole = unit * 0.016f
                for (side in listOf(-1f, 1f)) for (i in 0 until 4) {
                    canvas.drawCircle(cx + side * (rail + half) / 2f, cy - half + half * 2f * (i + 0.5f) / 4f, hole, paint)
                }
            }
            else -> {
                // A folder: its tab behind, a sheet showing over the top, and the front flap.
                val half = unit * 0.21f; val tall = unit * 0.17f
                paint.style = Paint.Style.FILL
                paint.color = Color.rgb(118, 168, 132)
                canvas.drawRoundRect(cx - half, cy - tall, cx - half * 0.1f, cy, unit * 0.025f, unit * 0.025f, paint)
                canvas.drawRoundRect(cx - half, cy - tall * 0.72f, cx + half, cy + tall, unit * 0.025f, unit * 0.025f, paint)
                paint.color = Color.rgb(226, 232, 236)
                canvas.drawRoundRect(cx - half * 0.86f, cy - tall * 0.5f, cx + half * 0.86f, cy, unit * 0.015f, unit * 0.015f, paint)
                paint.color = Color.rgb(148, 196, 160)
                canvas.drawRoundRect(cx - half, cy - tall * 0.2f, cx + half, cy + tall, unit * 0.025f, unit * 0.025f, paint)
            }
        }
        paint.style = Paint.Style.FILL
        // The selected tile's name is bold, as on the front end this follows.
        text.typeface = if (lit) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        text.textSize = h * 0.023f
        text.color = GlowStyle.ink()
        text.textAlign = Paint.Align.CENTER
        val label = when (index) {
            0 -> "All Games (${systems.sumOf(gameCount)})"
            1 -> "Theatre ($theatreCount)"
            else -> "Apps"
        }
        canvas.drawText(label, cx, card.top + card.height() * 0.87f, text)
        text.textAlign = Paint.Align.LEFT
    }

    /** A system: its logo in the middle and its name with how many games it has underneath. */
    private fun drawSystemTile(canvas: Canvas, system: SystemSpec, lit: Boolean, h: Float) {
        val logo = systemLogo(system)
        val games = gameCount(system)
        val label = "${system.title} ($games)"
        text.typeface = if (lit) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        text.textSize = h * 0.023f
        text.color = GlowStyle.ink()
        text.textAlign = Paint.Align.CENTER
        if (logo != null) {
            if (system != liftedSystem) {
                // Full strength: the glass before it leaves the paint faint.
                paint.color = Color.WHITE
                paint.colorFilter = logoFilter(system, logo)
                canvas.drawBitmap(logo, null, logoPlace(logo, card), paint)
                paint.colorFilter = null
            }
            canvas.drawText(ellipsize(label, card.width() * 0.9f), card.centerX(), card.top + card.height() * 0.87f, text)
        } else {
            canvas.drawText(ellipsize(label, card.width() * 0.9f), card.centerX(), card.centerY() - (text.ascent() + text.descent()) / 2f, text)
        }
        text.textAlign = Paint.Align.LEFT
    }

    /** A settings section: its icon in the top corner, tinted when selected, and its name lower down. */
    private fun drawSettingsTile(canvas: Canvas, label: String, lit: Boolean, h: Float) {
        val size = h * 0.04f
        val left = card.left + card.width() * 0.085f; val top = card.top + card.height() * 0.15f
        drawSettingsIcon(canvas, label, left + size / 2f, top + size / 2f, size / 2f, if (lit) GlowStyle.accentInk() else GlowStyle.ink())
        text.typeface = GlowStyle.MEDIUM
        text.textSize = h * 0.036f
        text.color = GlowStyle.ink()
        text.textAlign = Paint.Align.LEFT
        // Long names shrink to fit the tile.
        val room = card.width() * 0.84f
        val wide = text.measureText(label)
        if (wide > room) text.textSize *= room / wide
        canvas.drawText(label, card.left + card.width() * 0.085f, card.top + card.height() * 0.66f, text)
    }

    /** A section's mark, drawn in fine lines about ([cx], [cy]) and reaching [r] each way. */
    private fun drawSettingsIcon(canvas: Canvas, label: String, cx: Float, cy: Float, r: Float, color: Int) {
        paint.shader = null
        paint.color = color
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = r * 0.14f
        paint.strokeCap = Paint.Cap.ROUND
        when (label) {
            "General" -> {
                // A cog: a ring with eight teeth and a hub.
                canvas.drawCircle(cx, cy, r * 0.62f, paint)
                canvas.drawCircle(cx, cy, r * 0.24f, paint)
                for (i in 0 until 8) {
                    val a = Math.toRadians(i * 45.0)
                    val dx = Math.cos(a).toFloat(); val dy = Math.sin(a).toFloat()
                    canvas.drawLine(cx + dx * r * 0.66f, cy + dy * r * 0.66f, cx + dx * r * 0.96f, cy + dy * r * 0.96f, paint)
                }
            }
            "Libraries" -> {
                val side = r * 0.74f; val space = r * 0.2f
                for (i in 0 until 4) {
                    val x = cx + if (i % 2 == 0) -space / 2f - side else space / 2f
                    val y = cy + if (i / 2 == 0) -space / 2f - side else space / 2f
                    canvas.drawRect(x, y, x + side, y + side, paint)
                }
            }
            "Emulation" -> {
                // A game cartridge: a body with its top corners cut, a label, and the contacts along the bottom.
                clip.reset()
                clip.moveTo(cx - r * 0.78f, cy + r * 0.9f); clip.lineTo(cx - r * 0.78f, cy - r * 0.7f)
                clip.lineTo(cx - r * 0.55f, cy - r * 0.92f); clip.lineTo(cx + r * 0.55f, cy - r * 0.92f)
                clip.lineTo(cx + r * 0.78f, cy - r * 0.7f); clip.lineTo(cx + r * 0.78f, cy + r * 0.9f); clip.close()
                canvas.drawPath(clip, paint)
                canvas.drawRect(cx - r * 0.46f, cy - r * 0.55f, cx + r * 0.46f, cy + r * 0.2f, paint)
                for (i in -1..1) canvas.drawLine(cx + i * r * 0.3f, cy + r * 0.52f, cx + i * r * 0.3f, cy + r * 0.72f, paint)
            }
            "Performance" -> {
                // A dial: the top half of a ring with a needle.
                canvas.drawArc(cx - r * 0.95f, cy - r * 0.6f, cx + r * 0.95f, cy + r * 1.3f, 180f, 180f, false, paint)
                canvas.drawLine(cx, cy + r * 0.35f, cx + r * 0.42f, cy - r * 0.3f, paint)
            }
            "Controller" -> {
                canvas.drawRoundRect(cx - r, cy - r * 0.55f, cx + r, cy + r * 0.55f, r * 0.42f, r * 0.42f, paint)
                canvas.drawLine(cx - r * 0.62f, cy, cx - r * 0.22f, cy, paint)
                canvas.drawLine(cx - r * 0.42f, cy - r * 0.2f, cx - r * 0.42f, cy + r * 0.2f, paint)
                paint.style = Paint.Style.FILL
                canvas.drawCircle(cx + r * 0.3f, cy + r * 0.12f, r * 0.09f, paint)
                canvas.drawCircle(cx + r * 0.58f, cy - r * 0.12f, r * 0.09f, paint)
            }
            "Integrations" -> {
                // Three points joined together.
                val ax = cx - r * 0.6f; val ay = cy
                val bx = cx + r * 0.55f; val by = cy - r * 0.62f
                val dx = cx + r * 0.55f; val dy = cy + r * 0.62f
                canvas.drawLine(ax, ay, bx, by, paint)
                canvas.drawLine(ax, ay, dx, dy, paint)
                canvas.drawCircle(ax, ay, r * 0.26f, paint)
                canvas.drawCircle(bx, by, r * 0.26f, paint)
                canvas.drawCircle(dx, dy, r * 0.26f, paint)
            }
            "PC Game Streaming" -> {
                // A screen on its stand, with a play mark.
                canvas.drawRoundRect(cx - r, cy - r * 0.78f, cx + r, cy + r * 0.42f, r * 0.14f, r * 0.14f, paint)
                canvas.drawLine(cx - r * 0.42f, cy + r * 0.82f, cx + r * 0.42f, cy + r * 0.82f, paint)
                clip.reset()
                clip.moveTo(cx - r * 0.2f, cy - r * 0.48f); clip.lineTo(cx + r * 0.3f, cy - r * 0.18f); clip.lineTo(cx - r * 0.2f, cy + r * 0.12f); clip.close()
                paint.style = Paint.Style.FILL
                canvas.drawPath(clip, paint)
            }
            else -> {
                // An arrow going round: most of a ring, with a head at its end.
                canvas.drawArc(cx - r * 0.85f, cy - r * 0.85f, cx + r * 0.85f, cy + r * 0.85f, -50f, 300f, false, paint)
                val tipX = cx + r * 0.85f * Math.cos(Math.toRadians(-50.0)).toFloat()
                val tipY = cy + r * 0.85f * Math.sin(Math.toRadians(-50.0)).toFloat()
                canvas.drawLine(tipX, tipY, tipX - r * 0.42f, tipY - r * 0.08f, paint)
                canvas.drawLine(tipX, tipY, tipX + r * 0.1f, tipY - r * 0.44f, paint)
            }
        }
        paint.strokeCap = Paint.Cap.BUTT
        paint.style = Paint.Style.FILL
    }

    companion object {
        private const val SETTLE_MS = 150L
        private const val HOLD_DELAY_MS = 300L
        private const val HOLD_STEP_MS = 110L
        /** How much larger than the screen a picture with a printed logo is drawn, to take the logo off its bottom. */
        private const val PRINTED_LOGO_ZOOM = 1.28f
        /** [systems] as their tiles stand on Home, where X moves them, so the library's tabs run in the same order. */
        fun inHomeOrder(systems: List<SystemSpec>): List<SystemSpec> {
            val byKey = systems.associateBy { SYSTEM + it.id }
            return ordered(LIBRARY_ORDER_KEY, listOf(ALL_GAMES, THEATRE, REMOTE_PLAY, APPS) + byKey.keys).mapNotNull(byKey::get)
        }
        private fun ordered(key: String, defaults: List<String>): MutableList<String> {
            val saved = runCatching { org.json.JSONArray(UserDataStore.cachedString("settings", key) ?: "[]") }.getOrNull()
            return arrange(saved?.let { list -> (0 until list.length()).map(list::optString) }.orEmpty(), defaults)
        }
        /** A saved order, keeping only tiles that still exist; a tile added since stands after the one it follows by default. */
        internal fun arrange(saved: List<String>, defaults: List<String>): MutableList<String> {
            val order = saved.filter { it in defaults }.distinct().toMutableList()
            defaults.forEachIndexed { index, tileKey ->
                if (tileKey !in order) order.add(if (index == 0) 0 else order.indexOf(defaults[index - 1]) + 1, tileKey)
            }
            return order
        }
        private const val LIBRARY_ORDER_KEY = "glowHomeLibraryOrder"
        private const val SETTINGS_ORDER_KEY = "glowHomeSettingsOrder"
        /** With no recent games: the first system, after the three cards above and the Library tab's own four. */
        const val FIRST_SYSTEM = 7
        const val FAVOURITES = "favourites"
        const val COLLECTIONS = "collections"
        const val ALL_GAMES = "allGames"
        /** The cards after the recent games, in order. */
        private val CARDS = listOf(ALL_GAMES, FAVOURITES, COLLECTIONS)
        const val THEATRE = "theatre"
        const val REMOTE_PLAY = "remotePlay"
        const val APPS = "apps"
        private const val SYSTEM = "system:"
    }
}
