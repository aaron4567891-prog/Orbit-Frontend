package au.retrocove.frontend

import android.content.Context
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
import android.widget.TextView
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.LinearSnapHelper
import androidx.recyclerview.widget.RecyclerView
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.exp

/** How game artwork moves as the wheel scrolls. Saved by [id] in the game list's animation settings. */
internal enum class GameWheelMotion(val id: Int, val label: String) {
    /** Games shrink and fade with distance from the selection. */
    STRAIGHT(0, "Straight"),
    /** Games also bend away along an arc and tilt, like the rim of a wheel. */
    CURVE(1, "Curve"),
    /** Games beside the selection turn in 3D to face it. */
    COVER_FLOW(2, "Cover flow"),
    /** The selected game gives a small bounce when the wheel stops on it. */
    POP(3, "Pop");

    companion object {
        const val KEY = "gameWheelMotion"
        fun selected(): GameWheelMotion {
            val id = TransitionSettings.int(KEY, STRAIGHT.id, TransitionSettings.View.GAMES)
            return entries.firstOrNull { it.id == id } ?: STRAIGHT
        }
    }
}

/** Scrolls game artwork along a wheel, emphasizing the game at its center. */
internal class GameWheelView(
    context: Context,
    private val games: List<Game>,
    private val vertical: Boolean,
    private val artworkScale: Float,
    initial: Int,
    private val theme: OrbitThemes.Theme,
    private val bindArtwork: (FrameLayout, TextView, Game, ((() -> Unit) -> Unit)?) -> Unit,
    private val recycleArtwork: (View) -> Unit,
    private val prioritizeArtwork: (View) -> Unit,
    private val selected: (Int) -> Unit,
    private val settled: () -> Unit,
    private val motionChanged: (Boolean) -> Unit,
    private val open: (Int) -> Unit
) : RecyclerView(context) {
    private val layout = object : LinearLayoutManager(context, if (vertical) VERTICAL else HORIZONTAL, false) {
        override fun calculateExtraLayoutSpace(state: State, extraLayoutSpace: IntArray) {
            // Prepare the next cell in both directions before it enters the viewport.
            extraLayoutSpace[0] = itemExtent
            extraLayoutSpace[1] = itemExtent
        }
    }
    private val snap = LinearSnapHelper()
    private val scrollEase = PathInterpolator(0.22f, 0.12f, 0.25f, 1f)
    private val coastEase = android.view.animation.DecelerateInterpolator(1.8f)
    private var itemExtent = 0
    private var cursor = initial.coerceIn(games.indices)
    private var touchScrolling = false
    private var moving = false
    private var stepInFlight = false
    private var confirmDownTime: Long? = null
    private var controllerTarget: Int? = null
    private var controllerPosition = 0f
    private var controllerVelocity = 0f
    private var lastFrameNanos = 0L
    private var pixelRemainder = 0f
    private val controllerFrame = android.view.Choreographer.FrameCallback(::moveControllerFrame)
    private val artworkUpdates = LinkedHashMap<View, () -> Unit>()
    private val applyNextArtwork = object : Runnable {
        override fun run() {
            val centered = layout.findViewByPosition(cursor)
            val next = centered?.takeIf(artworkUpdates::containsKey)
                ?: artworkUpdates.keys.minByOrNull { abs(itemCenter(it) - viewportCenter) }
            val apply = artworkUpdates.remove(next) ?: return
            apply()
            if (artworkUpdates.isNotEmpty()) postOnAnimation(this)
        }
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    /** True when a point in [cell] is on its artwork, or on its title while it has no artwork. */
    private fun touchesArtwork(cell: FrameLayout, x: Float, y: Float): Boolean {
        val target = (cell.getChildAt(1) as? android.widget.ImageView)?.let(TapTargets::picture)
            ?: TapTargets.words(cell.getChildAt(0) as TextView)
        return TapTargets.hit(target, x, y, dp(8).toFloat())
    }

    init {
        layoutManager = layout
        isFocusableInTouchMode = true
        defaultFocusHighlightEnabled = false
        descendantFocusability = FOCUS_BLOCK_DESCENDANTS
        clipToPadding = false
        overScrollMode = OVER_SCROLL_NEVER
        itemAnimator = null
        adapter = object : Adapter<ViewHolder>() {
            override fun getItemCount() = games.size

            override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
                val label = object : TextView(context) {
                    private var lastMaximum = 0

                    override fun onMeasure(widthSpec: Int, heightSpec: Int) {
                        val width = MeasureSpec.getSize(widthSpec) - compoundPaddingLeft - compoundPaddingRight
                        val height = MeasureSpec.getSize(heightSpec) - compoundPaddingTop - compoundPaddingBottom
                        if (width > 0 && height > 0) {
                            // Fit the title into the current artwork slot. Long names can wrap
                            // or use a smaller size without changing the slot's dimensions.
                            val maximum = minOf(height * 0.85f, width * 0.36f).roundToInt().coerceAtLeast(2)
                            if (maximum != lastMaximum) {
                                lastMaximum = maximum
                                val minimum = (maximum * 0.45f).roundToInt().coerceAtLeast(1)
                                setAutoSizeTextTypeUniformWithConfiguration(
                                    minimum, maximum, maxOf(1, (maximum - minimum) / 10), TypedValue.COMPLEX_UNIT_PX
                                )
                            }
                        }
                        super.onMeasure(widthSpec, heightSpec)
                    }
                }.apply {
                    gravity = Gravity.CENTER
                    typeface = android.graphics.Typeface.DEFAULT_BOLD
                    includeFontPadding = false
                    maxLines = 2
                    ellipsize = android.text.TextUtils.TruncateAt.END
                    setPadding(16, 6, 16, 6) // Match the wheel artwork's inset.
                }
                val cell = FrameLayout(context).apply {
                    addView(label, FrameLayout.LayoutParams(-1, -1))
                    // A distant camera keeps Cover flow's turned games from stretching at the edges.
                    cameraDistance = 9000 * resources.displayMetrics.density
                }
                // Cells are larger than their artwork. A tap beside the artwork is taken here so it doesn't
                // open or select the game; dragging still reaches the wheel.
                var onArtwork = true
                cell.setOnTouchListener { _, event ->
                    if (event.actionMasked == android.view.MotionEvent.ACTION_DOWN) onArtwork = touchesArtwork(cell, event.x, event.y)
                    !onArtwork
                }
                return object : ViewHolder(cell) {}.apply {
                    cell.setOnClickListener {
                        val position = bindingAdapterPosition
                        if (position == NO_POSITION) return@setOnClickListener
                        if (position == cursor) open(position) else select(position)
                    }
                }
            }

            override fun onBindViewHolder(holder: ViewHolder, position: Int) {
                val cell = holder.itemView as FrameLayout
                artworkUpdates.remove(cell)
                val width = if (vertical) -1 else itemExtent
                val height = if (vertical) itemExtent else -1
                val params = cell.layoutParams
                if (params == null || params.width != width || params.height != height) {
                    cell.layoutParams = LayoutParams(width, height)
                }
                val label = cell.getChildAt(0) as TextView
                label.text = games[position].title
                cell.setGameTileSelected(position == cursor)
                bindArtwork(cell, label, games[position], { apply ->
                    if (moving && cell.isAttachedToWindow) {
                        if (artworkUpdates.isEmpty()) {
                            removeCallbacks(applyNextArtwork)
                            postOnAnimation(applyNextArtwork)
                        }
                        artworkUpdates[cell] = apply
                    } else apply()
                })
                label.setTextColor(theme.text)
            }

            override fun onViewAttachedToWindow(holder: ViewHolder) {
                val centered = holder.bindingAdapterPosition == cursor
                holder.itemView.setGameTileSelected(centered)
                if (centered) prioritizeArtwork(holder.itemView)
            }

            override fun onViewRecycled(holder: ViewHolder) {
                artworkUpdates.remove(holder.itemView)
                holder.itemView.setGameTileSelected(false)
                recycleArtwork(holder.itemView)
            }
        }
        addOnScrollListener(object : OnScrollListener() {
            override fun onScrollStateChanged(recyclerView: RecyclerView, newState: Int) {
                if (newState == SCROLL_STATE_DRAGGING) {
                    clearSteps()
                    touchScrolling = true
                    setMoving(true)
                } else if (newState == SCROLL_STATE_IDLE) {
                    if (touchScrolling) {
                        touchScrolling = false
                        followCenter()
                        postOnAnimation {
                            if (scrollState == SCROLL_STATE_IDLE && controllerTarget == null && !stepInFlight) center(cursor)
                        }
                    } else if (stepInFlight) {
                        stepInFlight = false
                        followCenter()
                        finishMotion()
                    }
                }
            }

            override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                if (touchScrolling || stepInFlight) followCenter()
                updateWheelPositions()
            }
        })
    }

    override fun onMeasure(widthSpec: Int, heightSpec: Int) {
        val extent = MeasureSpec.getSize(if (vertical) heightSpec else widthSpec)
        if (extent > 0) {
            val visibleSlots = if (vertical) 5 else 4
            val nextExtent = (extent * artworkScale / visibleSlots).roundToInt()
                .coerceAtLeast(dp(48)).coerceAtMost(extent)
            if (nextExtent != itemExtent) {
                clearSteps()
                setMoving(false)
                itemExtent = nextExtent
                // Vertical wheels centre the selection; horizontal ones start at the left and run right.
                val inset = if (vertical) (extent - itemExtent) / 2 else (itemExtent * 0.12f).roundToInt()
                val trailingInset = extent - itemExtent - inset
                if (vertical) setPadding(0, inset, 0, trailingInset)
                else setPaddingRelative(inset, 0, trailingInset, 0)
                adapter?.notifyDataSetChanged()
                layout.scrollToPositionWithOffset(cursor, 0)
            }
        }
        super.onMeasure(widthSpec, heightSpec)
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        updateWheelPositions()
    }

    /** Where the selected game sits: the middle of a vertical wheel, the first slot of a horizontal one. */
    private val viewportCenter get() = if (vertical) height / 2
        else if (layoutDirection == LAYOUT_DIRECTION_RTL) width - paddingStart - itemExtent / 2 else paddingStart + itemExtent / 2
    private fun itemCenter(item: View) = if (vertical) (item.top + item.bottom) / 2 else (item.left + item.right) / 2

    private fun updateWheelPositions() {
        if (itemExtent <= 0) return
        val viewport = if (vertical) height else width
        val center = viewportCenter
        val motion = GameWheelMotion.selected()
        val selectedItem = if (popAmount > 0f) layout.findViewByPosition(cursor) else null
        for (index in 0 until childCount) {
            val item = getChildAt(index)
            val position = itemCenter(item) - pixelRemainder
            if (position < -itemExtent / 2f || position > viewport + itemExtent / 2f) continue
            // Slots from the selection: negative before it, positive after it, in reading order.
            val offset = (position - center) / itemExtent * axisDirection
            val distance = abs(offset)
            val emphasis = (1f - distance * 0.30f).coerceIn(0.4f, 1f)
            val pop = if (item === selectedItem) 1f + 0.09f * popAmount else 1f
            val scale = (0.65f + 0.35f * emphasis) * pop
            item.scaleX = scale
            item.scaleY = scale
            item.alpha = 0.72f + 0.28f * emphasis
            if (vertical) item.translationY = -pixelRemainder else item.translationX = -pixelRemainder
            // Every style sets the other properties too, so changing style leaves nothing behind.
            var across = 0f
            var tilt = 0f
            var turn = 0f
            when (motion) {
                GameWheelMotion.CURVE -> {
                    val bend = offset.coerceIn(-3f, 3f)
                    // Rows of a vertical wheel are wide, so they bend and tilt less.
                    across = itemExtent * (if (vertical) 0.07f else 0.11f) * bend * bend
                    tilt = bend * if (vertical) 2.5f else 7f
                }
                GameWheelMotion.COVER_FLOW -> turn = offset.coerceIn(-1f, 1f) * 48f
                else -> Unit
            }
            if (vertical) {
                item.translationX = across * axisDirection
                item.rotation = -tilt
                item.rotationX = -turn
                item.rotationY = 0f
            } else {
                item.translationY = across
                item.rotation = tilt * axisDirection
                item.rotationY = -turn * axisDirection
                item.rotationX = 0f
            }
        }
    }

    /** 0 at rest; rises and falls once as the selected game pops (the Pop style). */
    private var popAmount = 0f
    private var popAnimation: android.animation.ValueAnimator? = null

    private fun popSelected() {
        popAnimation?.cancel()
        if (GameWheelMotion.selected() != GameWheelMotion.POP) return
        popAnimation = android.animation.ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 260L
            interpolator = android.view.animation.LinearInterpolator()
            addUpdateListener {
                val t = it.animatedValue as Float
                // A quick rise and a softer settle.
                popAmount = kotlin.math.sin(Math.PI * t).toFloat() * (1f - 0.35f * t)
                updateWheelPositions()
            }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: android.animation.Animator) {
                    popAmount = 0f
                    updateWheelPositions()
                }
            })
            start()
        }
    }

    private fun stopPop() {
        popAnimation?.cancel()
        popAnimation = null
        if (popAmount != 0f) {
            popAmount = 0f
            updateWheelPositions()
        }
    }

    private fun moveCursor(position: Int) {
        if (cursor == position) return
        val previous = cursor
        cursor = position
        layout.findViewByPosition(previous)?.setGameTileSelected(false)
        layout.findViewByPosition(cursor)?.let { current ->
            current.setGameTileSelected(true)
            prioritizeArtwork(current)
        }
        selected(cursor)
    }

    private fun followCenter() {
        val center = snap.findSnapView(layout) ?: return
        val position = layout.getPosition(center)
        if (position in games.indices) moveCursor(position)
    }

    /** The row showing the selected game, while it is laid out. */
    fun selectedItemView(): View? = findViewHolderForAdapterPosition(cursor)?.itemView

    fun select(position: Int, animate: Boolean = true) {
        clearSteps()
        touchScrolling = false
        stopScroll()
        val target = position.coerceIn(games.indices)
        if (animate) center(target)
        else {
            moveCursor(target)
            layout.scrollToPositionWithOffset(target, 0)
            finishMotion()
        }
    }

    private val axisDirection get() = if (!vertical && layoutDirection == LAYOUT_DIRECTION_RTL) -1 else 1

    private fun center(target: Int, coast: Boolean = false) {
        val anchor = snap.findSnapView(layout)
        val anchorPosition = anchor?.let(layout::getPosition) ?: NO_POSITION
        if (anchor == null || anchorPosition == NO_POSITION || itemExtent <= 0) {
            moveCursor(target)
            layout.scrollToPositionWithOffset(target, 0)
            finishMotion()
            return
        }
        val item = layout.findViewByPosition(target)
        val targetCenter = item?.let(::itemCenter)
            ?: (itemCenter(anchor) + (target - anchorPosition) * itemExtent * axisDirection)
        val delta = targetCenter - viewportCenter
        if (delta == 0) {
            moveCursor(target)
            finishMotion()
            return
        }
        stepInFlight = true
        setMoving(true)
        val duration = if (coast) (220f + abs(delta) * 60f / itemExtent).toInt().coerceAtMost(900)
            else (abs(delta) * 185f / itemExtent).toInt().coerceIn(90, 280)
        smoothScrollBy(if (vertical) 0 else delta, if (vertical) delta else 0, if (coast) coastEase else scrollEase, duration)
    }

    // Touch movement selects the item passing through the center. A slow release settles on
    // that item; a quick flick carries on past a few more games, further the faster it is.
    override fun fling(velocityX: Int, velocityY: Int): Boolean {
        if (itemExtent <= 0) return false
        val speed = (if (vertical) velocityY else velocityX).toFloat() / itemExtent * axisDirection
        if (abs(speed) < 4f) return false
        val target = (cursor + (speed * 0.22f).coerceIn(-14f, 14f)).roundToInt().coerceIn(games.indices)
        if (target == cursor) return false
        touchScrolling = false
        center(target, coast = true)
        return true
    }

    private fun stepController(step: Int, repeat: Boolean) {
        val pending = controllerTarget
        // Keep a held key from building up a backlog as the wheel catches up.
        if (repeat && pending != null && (pending - cursor) * step >= 2) return
        val target = ((pending ?: cursor) + step).coerceIn(games.indices)
        if (target == (pending ?: cursor)) return
        if (pending == null) {
            touchScrolling = false
            stepInFlight = false
            stopScroll()
            val anchor = snap.findSnapView(layout)
            if (anchor == null || layout.getPosition(anchor) !in games.indices || itemExtent <= 0) {
                select(target, animate = false)
                return
            }
            controllerPosition = layout.getPosition(anchor) +
                (viewportCenter - itemCenter(anchor)).toFloat() / itemExtent * axisDirection
            android.view.Choreographer.getInstance().postFrameCallback(controllerFrame)
        }
        controllerTarget = target
        setMoving(true)
    }

    private fun moveControllerFrame(frameNanos: Long) {
        val target = controllerTarget ?: return
        if (!isShown) {
            endMotion()
            return
        }
        val dt = if (lastFrameNanos == 0L) 1f / 90f
            else ((frameNanos - lastFrameNanos) / 1_000_000_000f).coerceIn(0f, 0.032f)
        lastFrameNanos = frameNanos
        // Carry velocity through quick presses and reversals so the wheel does not
        // jump to a new speed when the target changes.
        val offset = controllerPosition - target
        val damping = 22f
        val decay = exp(-damping * dt)
        val slope = controllerVelocity + damping * offset
        val next = (target + (offset + slope * dt) * decay).coerceIn(0f, games.lastIndex.toFloat())
        controllerVelocity = (controllerVelocity - damping * slope * dt) * decay
        val distance = next - controllerPosition
        controllerPosition = next
        val pixels = distance * itemExtent * axisDirection + pixelRemainder
        val wholePixels = pixels.roundToInt()
        pixelRemainder = pixels - wholePixels
        if (wholePixels != 0) scrollBy(if (vertical) 0 else wholePixels, if (vertical) wholePixels else 0)
        moveCursor(controllerPosition.roundToInt().coerceIn(games.indices))
        if (abs(target - controllerPosition) * itemExtent > 0.25f || abs(controllerVelocity) > 0.02f) {
            if (wholePixels == 0) updateWheelPositions()
            android.view.Choreographer.getInstance().postFrameCallback(controllerFrame)
        } else {
            val child = layout.findViewByPosition(target)
            val correction = if (child == null) 0 else itemCenter(child) - viewportCenter
            clearSteps()
            if (correction != 0) scrollBy(if (vertical) 0 else correction, if (vertical) correction else 0)
            moveCursor(target)
            updateWheelPositions()
            finishMotion()
        }
    }

    private fun clearSteps() {
        android.view.Choreographer.getInstance().removeFrameCallback(controllerFrame)
        controllerTarget = null
        controllerVelocity = 0f
        lastFrameNanos = 0L
        pixelRemainder = 0f
        stepInFlight = false
    }

    private fun setMoving(value: Boolean) {
        if (moving == value) return
        moving = value
        if (value) stopPop()
        motionChanged(value)
    }

    private fun finishMotion() {
        val wasMoving = moving
        settled()
        setMoving(false)
        // Only a scroll that just stopped pops; jumping straight to a game does not.
        if (wasMoving) popSelected()
    }

    fun endMotion() {
        clearSteps()
        touchScrolling = false
        stopScroll()
        setMoving(false)
    }

    override fun onDetachedFromWindow() {
        stopPop()
        removeCallbacks(applyNextArtwork)
        // Cached holders can be reused when the wheel is shown again.
        artworkUpdates.values.forEach { it() }
        artworkUpdates.clear()
        endMotion()
        confirmDownTime = null
        super.onDetachedFromWindow()
    }

    fun handle(event: KeyEvent): Boolean {
        val step = when (event.keyCode) {
            if (vertical) KeyEvent.KEYCODE_DPAD_UP else KeyEvent.KEYCODE_DPAD_LEFT ->
                if (!vertical && layoutDirection == LAYOUT_DIRECTION_RTL) 1 else -1
            if (vertical) KeyEvent.KEYCODE_DPAD_DOWN else KeyEvent.KEYCODE_DPAD_RIGHT ->
                if (!vertical && layoutDirection == LAYOUT_DIRECTION_RTL) -1 else 1
            else -> 0
        }
        if (step != 0) {
            if (event.action == KeyEvent.ACTION_DOWN && !event.isCanceled) {
                stepController(step, event.repeatCount > 0)
            } else if (event.action == KeyEvent.ACTION_UP && event.isCanceled) {
                if (controllerTarget != null) controllerTarget = cursor
            }
            return true
        }
        return when (event.keyCode) {
            KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                    confirmDownTime = event.downTime.takeUnless { event.isCanceled }
                } else if (event.action == KeyEvent.ACTION_UP) {
                    val confirmed = event.downTime == confirmDownTime && !event.isCanceled
                    confirmDownTime = null
                    if (confirmed) open(cursor)
                }
                true
            }
            else -> false
        }
    }
}
