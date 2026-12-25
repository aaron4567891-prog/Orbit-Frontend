package au.retrocove.frontend

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Color
import android.graphics.Rect
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.text.Editable
import android.text.TextWatcher
import android.view.KeyEvent
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.*

/** System-wide emulator preferences, independent of the currently browsed collection. */
object EmulatorSettings {
    interface PageHost {
        val activity: Activity
        val isTabbed: Boolean
        val smoothSelection: Boolean get() = false
        fun selectCompanionOption(label: String)
        fun showPage(title: String, content: android.view.View, backLabel: String = "Back",
            back: () -> Unit, handle: (Int, KeyEvent) -> Boolean = { _, _ -> false })
    }
    private val menus=mutableListOf<java.lang.ref.WeakReference<MenuWindow>>()
    private fun register(window:MenuWindow) {
        menus.removeAll { it.get()==null || it.get()===window }
        menus.add(java.lang.ref.WeakReference(window))
    }
    fun companionBrowse(activity:Activity):CompanionBrowse? = menus.asReversed().asSequence().mapNotNull { it.get() }
        .firstOrNull { it.activity===activity && it.dialog.isShowing }?.browseSelection()
    fun menuVisible(activity:Activity)=companionBrowse(activity)!=null
    /** The focused row owns its highlight; there is no separate ListView selector to drift. */
    private class Rows(
        private val activity: Activity,
        private val styled: Boolean = false,
        private val smoothSelection: Boolean = false,
        private val onSelection: (String) -> Unit
    ) {
        val view = ScrollView(activity).apply {
            isSmoothScrollingEnabled = false
            isFocusableInTouchMode = true
            // The rows draw their own selection. Android's container focus overlay
            // otherwise washes out the entire page when this viewport receives focus.
            defaultFocusHighlightEnabled = false
            descendantFocusability = android.view.ViewGroup.FOCUS_BLOCK_DESCENDANTS
        }
        private val content = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        private val buttons = mutableListOf<Button>()
        private var titles = emptyList<String>()
        /** What a row says in the glow look: the state under its name, what it does for the glass panel, and whether it opens a page. */
        class Info(val state: String = "", val about: String = "", val opens: Boolean = false)
        /**
         * Set before [populate], the glow look draws the rows as its settings rows and the glass panel beside the
         * page explains the selected one.
         */
        var describe: ((Int) -> Info)? = null
        private val described get() = describe != null && OrbitPalette.glass
        private fun rowText(index: Int, label: String): CharSequence {
            val info = describe?.takeIf { described }?.invoke(index) ?: return label
            if (info.state.isBlank()) return label
            // The state on a second, smaller line in the accent, as the settings rows show it.
            return android.text.SpannableStringBuilder(label).append("\n").also { text ->
                val start = text.length
                text.append(info.state)
                text.setSpan(android.text.style.RelativeSizeSpan(0.76f), start, text.length, 0)
                text.setSpan(android.text.style.ForegroundColorSpan(GlowStyle.accentInk()), start, text.length, 0)
            }
        }
        private fun showDetail(index: Int) {
            if (drawPage != null && described) { drawSoon(); return }
            describeIn(GlowDetailPanel.find(view.rootView) ?: return, index)
        }
        private fun describeIn(panel: GlowDetailPanel, index: Int) {
            val info = describe?.takeIf { described }?.invoke(index) ?: return
            panel.showText(titles.getOrElse(index) { "" }.removePrefix("✓  ").trim(), info.about, info.state) {
                buttons.getOrNull(index)?.performClick()
            }
        }
        /**
         * Draws the page a row opens into the glass panel, without giving it the selection. Set before [populate],
         * a row's page then shows as soon as the row is selected, as the settings rows do, and A moves into it.
         */
        var drawPage: ((Int) -> Unit)? = null
        /** The row whose page the panel is showing. */
        private var drawn = -1
        private val drawTask = Runnable {
            val panel = GlowDetailPanel.find(view.rootView) ?: return@Runnable
            // A page that has been opened keeps the panel.
            if (!view.isAttachedToWindow || panel.hasFocus()) return@Runnable
            val row = buttons.getOrNull(cursor)
            if (drawn == cursor && panel.nested && row != null) return@Runnable
            panel.closeNested()
            if (row == null) return@Runnable
            describeIn(panel, cursor)
            runCatching { drawPage?.invoke(cursor) }.onFailure { android.util.Log.w("OrbitSettings", "Preview failed", it) }
            drawn = cursor
            // Touched, the page opens properly first, as it does with A.
            if (panel.nested) panel.preview = { row.performClick() }
        }
        /** After a moment, so scrolling quickly past rows does not draw each one's page; the last one stays until then. */
        private fun drawSoon() {
            view.removeCallbacks(drawTask)
            if (!view.isAttachedToWindow) return
            if (GlowDetailPanel.find(view.rootView)?.blank != false) view.post(drawTask) else view.postDelayed(drawTask, 90L)
        }
        /** A row pressed before its page was drawn: the panel still describes the row before it. */
        private fun openingPage(index: Int) {
            if (drawPage == null || !described) return
            view.removeCallbacks(drawTask)
            val panel = GlowDetailPanel.find(view.rootView) ?: return
            if (drawn != index || !panel.nested) { panel.closeNested(); describeIn(panel, index) }
            drawn = -1
        }
        /** Shows a row as the current one without taking the selection, for a page only drawn in the panel. */
        fun showAt(index: Int) {
            val row = buttons.getOrNull(index) ?: return
            val previous = cursor
            cursor = index
            paint(previous); paint(index)
            if (row.height == 0 || view.height == 0) row.post { if (view.isAttachedToWindow && cursor == index) reveal(row, animate = false) }
            else reveal(row, animate = false)
        }
        private var cursor = 0
        val selectedIndex get()=cursor
        var onLongPress:((Int)->Unit)?=null
        private var revealAnimation: android.animation.ValueAnimator? = null

        /**
         * In Ember only the row under the selection is outlined: a list previewed in the glass panel, or one
         * the selection has left, shows no row as chosen until it has focus again.
         */
        private fun lit(index: Int) = index == cursor &&
            (!OrbitPalette.glass || view.hasFocus() || view.rootView.findFocus() == null)
        private val repaint = android.view.ViewTreeObserver.OnGlobalFocusChangeListener { _, focused ->
            if (cursor in buttons.indices) paint(cursor)
            // Coming back from a page a row opened, the panel still carries that page's name, and the row may have a new state.
            if (focused === view) {
                buttons.getOrNull(cursor)?.let { row ->
                    val shown = rowText(cursor, titles[cursor])
                    if (row.text.toString() != shown.toString()) row.text = shown
                }
                showDetail(cursor)
            }
        }

        private fun paint(index: Int) {
            val background = buttons[index].background as GradientDrawable
            if (OrbitPalette.glass) OrbitPalette.glassRow(background, lit(index), activity.resources.displayMetrics.density)
            else if (OrbitPalette.filledRows) {
                // The console look fills the chosen row instead of outlining it.
                background.setColor(if (index == cursor) OrbitPalette.rowFill else OrbitPalette.row)
                background.cornerRadius = dp(3).toFloat()
                background.setStroke(0, Color.TRANSPARENT)
            } else background.setStroke(dp(2), if (index == cursor) OrbitPalette.highlight else OrbitPalette.outline)
        }

        init {
            view.addView(content)
            view.setOnTouchListener { _, event ->
                if (event.actionMasked == android.view.MotionEvent.ACTION_DOWN) revealAnimation?.cancel()
                false
            }
            view.addOnAttachStateChangeListener(object : android.view.View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(view: android.view.View) {
                    view.viewTreeObserver.addOnGlobalFocusChangeListener(repaint)
                    if (cursor in buttons.indices) paint(cursor)
                }
                override fun onViewDetachedFromWindow(view: android.view.View) {
                    revealAnimation?.cancel()
                    view.viewTreeObserver.removeOnGlobalFocusChangeListener(repaint)
                }
            })
        }
        fun populate(labels: List<String>, choose: (Int) -> Unit) {
            revealAnimation?.cancel()
            content.removeAllViews(); buttons.clear()
            cursor = 0
            titles = labels
            view.tag = if (described) GlowDetailPanel.DESCRIBED else null
            drawn = -1
            // The panel leaves a list that draws its own pages to show them.
            if (described && drawPage != null) { GlowDetailPanel.pages[view] = true; drawSoon() }
            labels.forEachIndexed { index, label ->
                val row = Button(activity).apply {
                    text = rowText(index, label); isAllCaps = false; gravity = android.view.Gravity.CENTER_VERTICAL
                    if (described) {
                        minHeight = dp(56)
                        if (describe?.invoke(index)?.opens == true) {
                            setCompoundDrawablesRelativeWithIntrinsicBounds(null, null, GlowStyle.ArrowMark(activity.resources.displayMetrics.density), null)
                        }
                    }
                    textSize = 16f; setTextColor(GlowStyle.ink())
                    backgroundTintList = null
                    background = GradientDrawable().apply {
                        setColor(Color.TRANSPARENT)
                        if (styled) cornerRadius = dp(12).toFloat()
                    }
                    defaultFocusHighlightEnabled = false
                    isFocusableInTouchMode = true
                    setPadding(dp(18), dp(10), dp(18), dp(10))
                    setOnClickListener { focus(index);openingPage(index);choose(index) }
                    setOnLongClickListener { onLongPress?.invoke(index);onLongPress!=null }
                    setOnKeyListener { _, key, event ->
                        when (key) {
                            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN -> {
                                if (event.action == KeyEvent.ACTION_DOWN) {
                                    val next = (index + if (key == KeyEvent.KEYCODE_DPAD_DOWN) 1 else -1).coerceIn(buttons.indices)
                                    if (key == KeyEvent.KEYCODE_DPAD_UP && index == 0) false
                                    else { focus(next, animate = true); true }
                                } else true
                            }
                            KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                                if (event.action == KeyEvent.ACTION_UP && !event.isCanceled) performClick()
                                true
                            }
                            else -> false
                        }
                    }
                }
                buttons.add(row)
                paint(index)
                content.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(3) })
            }
        }

        fun focus(index: Int, animate: Boolean = false) {
            val row = buttons.getOrNull(index) ?: return
            val previous = cursor
            cursor = index
            view.contentDescription = row.text
            if (!view.hasFocus()) view.requestFocus()
            if (previous != index) {
                paint(previous)
                paint(index)
            }
            if (view.isAttachedToWindow) onSelection(titles.getOrElse(index) { row.text.toString() })
            showDetail(index)
            if (row.height == 0 || view.height == 0) {
                row.post { if (view.isAttachedToWindow && cursor == index) reveal(row, animate = false) }
            } else {
                reveal(row, animate && smoothSelection)
            }
        }

        private fun reveal(row: Button, animate: Boolean) {
            val start = view.scrollY
            val lastScrollPosition = (content.height - (view.height - view.paddingTop - view.paddingBottom)).coerceAtLeast(0)
            val target = when {
                row.top < start -> row.top
                row.bottom > start + view.height -> row.bottom - view.height
                else -> start
            }.coerceIn(0, lastScrollPosition)
            revealAnimation?.cancel()
            if (start == target) return
            if (!animate) {
                view.scrollTo(0, target)
                return
            }
            revealAnimation = android.animation.ValueAnimator.ofInt(start, target).apply {
                duration = 120
                interpolator = android.view.animation.DecelerateInterpolator()
                addUpdateListener { view.scrollTo(0, it.animatedValue as Int) }
                start()
            }
        }
        fun updateLabels(labels: List<String>) {
            titles = labels
            drawn = -1
            labels.forEachIndexed { index, label -> buttons.getOrNull(index)?.let { row ->
                val shown = rowText(index, label)
                if(row.text.toString()!=shown.toString())row.text=shown
            } }
            showDetail(cursor)
            view.contentDescription=buttons.getOrNull(cursor)?.text
        }
        fun handle(key: Int, event: KeyEvent): Boolean {
            if (buttons.isEmpty()) return false
            return when (key) {
                KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN -> {
                    if (event.action == KeyEvent.ACTION_DOWN && !event.isCanceled) {
                        val next = (cursor + if (key == KeyEvent.KEYCODE_DPAD_DOWN) 1 else -1).coerceIn(buttons.indices)
                        if (next != cursor) focus(next, animate = true)
                    }
                    true
                }
                KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                    if (event.action == KeyEvent.ACTION_UP && !event.isCanceled) buttons[cursor].performClick()
                    true
                }
                else -> false
            }
        }
        private fun dp(n: Int) = (n * activity.resources.displayMetrics.density).toInt()
    }
    class MenuWindow(
        override val activity: Activity,
        private val compact: Boolean = false,
        internal val fullScreen: Boolean = false,
        override val smoothSelection: Boolean = false
    ) : PageHost {
        private val browse=MenuBrowseState()
        override fun selectCompanionOption(label:String) { browse.select(label);DualScreenCoordinator.refreshMedia() }
        fun browseSelection():CompanionBrowse {
            val icon=when(browse.icon) {
                MenuBrowseState.Icon.SETTINGS -> R.drawable.ic_companion_settings
                MenuBrowseState.Icon.ARTWORK -> R.drawable.ic_companion_artwork
                MenuBrowseState.Icon.EMULATOR -> R.drawable.ic_companion_emulator
                MenuBrowseState.Icon.STORAGE -> R.drawable.ic_companion_storage
                MenuBrowseState.Icon.DISPLAY -> R.drawable.ic_companion_display
                MenuBrowseState.Icon.SEARCH -> R.drawable.ic_companion_search
            }
            return CompanionBrowse(browse.key,browse.title,"Retro Cove menu",iconResource=icon)
        }
        var onShoulder: ((Int) -> Unit)? = null
        override var isTabbed=false
            private set
        private var tabsView:android.view.View?=null
        private var sectionTitle:TextView?=null
        private var tabButtons=emptyList<TextView>()
        private var tabbedLayoutApplied = false
        fun tabs(title:String,subtitle:String,labels:List<String>,selected:Int,compactTabs:Boolean=false,choose:(Int)->Unit) {
            browse.scope(title)
            isTabbed=true
            val dp={ n:Int -> (n*activity.resources.displayMetrics.density).toInt() }
            val header=LinearLayout(activity).apply {
                orientation=LinearLayout.VERTICAL;setPadding(dp(22),dp(16),dp(22),dp(8))
            }
            val heading=LinearLayout(activity).apply { gravity=android.view.Gravity.CENTER_VERTICAL }
            val titles=LinearLayout(activity).apply { orientation=LinearLayout.VERTICAL }
            titles.addView(TextView(activity).apply { text=title;textSize=23f;setTextColor(Color.WHITE) })
            titles.addView(TextView(activity).apply { text=subtitle;textSize=14f;setTextColor(OrbitPalette.muted);maxLines=1;ellipsize=android.text.TextUtils.TruncateAt.END })
            heading.addView(titles,LinearLayout.LayoutParams(0,-2,1f))
            heading.addView(Button(activity).apply { text="×";textSize=25f;setTextColor(OrbitPalette.highlight);backgroundTintList=null;setBackgroundColor(Color.TRANSPARENT);setOnClickListener { dialog.dismiss() } },LinearLayout.LayoutParams(dp(48),dp(48)))
            header.addView(heading)
            dialog.setCustomTitle(header)
            val tabRow = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                val inset = dp(if (compactTabs) 2 else 8)
                setPadding(inset, 0, inset, dp(12))
            }
            tabsView = if (compactTabs) HorizontalScrollView(activity).apply {
                isFillViewport = true
                isHorizontalScrollBarEnabled = false
                isFocusable = false
                addView(tabRow, FrameLayout.LayoutParams(-2, -2))
            } else tabRow
            tabButtons=labels.mapIndexed { index,label ->
                TextView(activity).apply {
                    text=label;textSize=17f;gravity=android.view.Gravity.CENTER;isFocusable=false
                    if (compactTabs) isSingleLine = true
                    val inset = dp(if (compactTabs) 4 else 10)
                    setPadding(inset, dp(12), inset, dp(12))
                    setOnClickListener { choose(index) }
                    tabRow.addView(this,LinearLayout.LayoutParams(if (compactTabs) -2 else 0,-2,1f))
                }
            }
            sectionTitle=TextView(activity).apply { textSize=13f;setTextColor(OrbitPalette.muted);setPadding(dp(12),0,dp(12),dp(8)) }
            selectTab(selected)
        }
        fun selectTab(selected:Int) {
            tabButtons.forEachIndexed { index,tab ->
                tab.setTextColor(if(index==selected)OrbitPalette.highlight else OrbitPalette.muted)
                tab.background=GradientDrawable().apply {
                    setColor(Color.TRANSPARENT)
                    cornerRadius=8*activity.resources.displayMetrics.density
                    setStroke(if(index==selected)(2*activity.resources.displayMetrics.density).toInt() else 0,OrbitPalette.highlight)
                }
            }
            if (tabsView !is HorizontalScrollView) return
            val tab = tabButtons.getOrNull(selected) ?: return
            tab.post {
                if (tabButtons.getOrNull(selected) === tab && tab.currentTextColor == OrbitPalette.highlight) {
                    tab.requestRectangleOnScreen(Rect(0, 0, tab.width, tab.height), true)
                }
            }
        }
        private var sidebarView: LinearLayout? = null
        private var sidebarRow: LinearLayout? = null
        private var sidebarTabs = emptyList<TextView>()
        private var sidebarIndex = 0
        private var sidebarSelect: (Int) -> Unit = {}
        private var sidebarLeave: (Int) -> Unit = {}
        private var pageContent: android.view.View? = null
        /** While set, pages opened from the sidebar cannot take focus away from it. */
        private var holdSidebar = false
        private var sidebarFillApplied = false
        /** The glow look: the sections are a tab bar across the top instead of a column down the side. */
        /** Space at each side of a page that brings none of its own. */
        internal var sideRoom = 0
        internal var glassTabs = false
            private set
        private var detailPanel: GlowDetailPanel? = null
        private var detailListening = false

        /**
         * A full-height column of section tabs beside every page. Moving between tabs shows that
         * section straight away; Right or A moves into it, and Left or B comes back.
         */
        fun sidebar(labels: List<String>, selected: Int, slideIn: Boolean = true, startInPage: Boolean = false,
            leave: (Int) -> Unit = { dialog.dismiss() }, select: (Int) -> Unit) {
            val dp = { n: Int -> (n * activity.resources.displayMetrics.density).toInt() }
            sidebarSelect = select
            sidebarLeave = leave
            // The glow look lays the sections out as a tab bar across the top, between the shoulder buttons.
            val glass = OrbitPalette.glass
            glassTabs = glass
            // As in Winhanced, the shoulder marks stand right beside the first and last tabs, the group centred.
            val strip = if (glass) LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL; gravity = android.view.Gravity.CENTER } else null
            fun shoulder(name: String) = TextView(activity).apply {
                text = name; textSize = 10f; setTextColor(Color.WHITE); typeface = android.graphics.Typeface.DEFAULT_BOLD
                gravity = android.view.Gravity.CENTER
                background = GradientDrawable().apply { setColor(Color.rgb(24, 27, 36)); cornerRadius = dp(6).toFloat() }
            }
            strip?.addView(shoulder("L1"), LinearLayout.LayoutParams(dp(30), dp(19)).apply { marginEnd = dp(8) })
            val column = LinearLayout(activity).apply {
                if (glass) {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = android.view.Gravity.CENTER
                    setPadding(dp(18), 0, dp(18), 0)
                    background = android.graphics.drawable.LayerDrawable(arrayOf(
                        ColorDrawable(GlowStyle.shade(60)), ColorDrawable(Color.argb(40, 255, 255, 255)))).apply {
                        setLayerGravity(1, android.view.Gravity.BOTTOM or android.view.Gravity.FILL_HORIZONTAL)
                        setLayerHeight(1, dp(1))
                    }
                    addView(object : HorizontalScrollView(activity) {
                        // Sized as the bar is measured, before it is first drawn, so the names never change size in view.
                        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                            fitGlassTabs(android.view.View.MeasureSpec.getSize(widthMeasureSpec) - dp(2 * (30 + 8)))
                            super.onMeasure(widthMeasureSpec, heightMeasureSpec)
                        }
                    }.apply {
                        isHorizontalScrollBarEnabled = false
                        isFocusable = false
                        isFillViewport = true
                        addView(strip, FrameLayout.LayoutParams(-2, -1))
                    }, LinearLayout.LayoutParams(0, -1, 1f))
                    return@apply
                }
                orientation = LinearLayout.VERTICAL
                setPadding(dp(8), dp(8), dp(8), dp(8))
                background = GradientDrawable().apply {
                    setColor(OrbitPalette.panel)
                    // Square in the console look, rounded on its open side otherwise.
                    val r = if (OrbitPalette.filledRows) 0f else dp(18).toFloat()
                    cornerRadii = floatArrayOf(0f, 0f, r, r, r, r, 0f, 0f)
                }
            }
            glassTabsRoom = -1
            sidebarTabs = labels.mapIndexed { index, label ->
                if (strip != null) return@mapIndexed TextView(activity).apply {
                    text = label; textSize = 14f; setTextColor(GlowStyle.ink())
                    gravity = android.view.Gravity.CENTER
                    isSingleLine = true
                    setPadding(dp(11), 0, dp(11), 0)
                    isFocusable = true; isFocusableInTouchMode = true; defaultFocusHighlightEnabled = false
                    setOnFocusChangeListener { _, _ -> paintSidebar() }
                    setOnClickListener { chooseSidebar(index, hold = true) }
                    strip.addView(this, LinearLayout.LayoutParams(-2, -1))
                }
                TextView(activity).apply {
                    text = label; textSize = 14f; setTextColor(GlowStyle.ink())
                    gravity = if (OrbitPalette.filledRows) android.view.Gravity.CENTER_VERTICAL or android.view.Gravity.START
                        else android.view.Gravity.CENTER
                    isSingleLine = true
                    setAutoSizeTextTypeUniformWithConfiguration(10, 14, 1, android.util.TypedValue.COMPLEX_UNIT_SP)
                    setPadding(dp(8), dp(8), dp(8), dp(8))
                    if (OrbitPalette.filledRows) DeckIcons.forLabel(label, dp(18))?.let {
                        setCompoundDrawables(it, null, null, null); compoundDrawablePadding = dp(12)
                    }
                    isFocusable = true; isFocusableInTouchMode = true; defaultFocusHighlightEnabled = false
                    setOnFocusChangeListener { _, _ -> paintSidebar() }
                    setOnClickListener { chooseSidebar(index, hold = true) }
                    column.addView(this, LinearLayout.LayoutParams(-1, dp(48)).apply { bottomMargin = dp(4) })
                }
            }
            strip?.addView(shoulder("R1"), LinearLayout.LayoutParams(dp(30), dp(19)).apply { marginStart = dp(8) })
            sidebarView = column
            dialog.window?.decorView?.viewTreeObserver?.addOnGlobalFocusChangeListener { _, focused ->
                if (focused == null || focused in sidebarTabs) return@addOnGlobalFocusChangeListener
                if (holdSidebar) sidebarTabs.getOrNull(sidebarIndex)?.requestFocus()
                // Once the page has focus the tabs stop taking it. Otherwise a page that rebuilds
                // hands focus to the first tab (General) for a frame before its new rows take it.
                else allowSidebarFocus(false)
            }
            // Starting in the page, the bar never has the selection, not even for the window's first frame.
            if (startInPage) allowSidebarFocus(false)
            chooseSidebar(selected.coerceIn(labels.indices), hold = !startInPage)
            // Ember's tab bar never keeps focus: the window opens on the page's first row, not on the bar.
            if (glass) sidebarTabs[sidebarIndex].post { if (sidebarTabs.any { it.hasFocus() }) enterPage() }
            // The drawer slides in from the left edge as the window opens.
            if (slideIn && !glass) androidx.core.view.OneShotPreDrawListener.add(column) {
                column.translationX = -column.width.toFloat()
                column.animate().translationX(0f).setDuration(180)
                    .setInterpolator(android.view.animation.DecelerateInterpolator()).start()
            }
        }
        private var glassTabsRoom = -1
        /**
         * Keeps every tab on screen, as Winhanced's do: when they are too wide together for [room], their text and
         * spacing shrink to fit. Each tab is as wide as its bold name, so choosing one never nudges the others along.
         */
        private fun fitGlassTabs(room: Int) {
            if (room <= 0 || room == glassTabsRoom || sidebarTabs.isEmpty()) return
            glassTabsRoom = room
            val metrics = activity.resources.displayMetrics
            val paint = android.text.TextPaint(android.graphics.Paint.ANTI_ALIAS_FLAG)
            fun widths(scale: Float): List<Int> {
                paint.textSize = android.util.TypedValue.applyDimension(android.util.TypedValue.COMPLEX_UNIT_SP, 14f * scale, metrics)
                return sidebarTabs.map { tab ->
                    val name = tab.text.toString()
                    val widest = listOf(android.graphics.Typeface.DEFAULT, android.graphics.Typeface.DEFAULT_BOLD)
                        .maxOf { paint.typeface = it; paint.measureText(name) }
                    kotlin.math.ceil(widest + 2 * 11 * metrics.density * scale).toInt() + 1
                }
            }
            val wanted = widths(1f).sum()
            val scale = if (wanted <= room) 1f else (room.toFloat() / wanted * 0.98f).coerceIn(0.6f, 1f)
            widths(scale).forEachIndexed { index, width ->
                val tab = sidebarTabs[index]
                tab.textSize = 14f * scale
                // The width already holds the spacing on each side of the centred name.
                tab.setPadding(0, 0, 0, 0)
                tab.layoutParams = tab.layoutParams.apply { this.width = width }
            }
        }
        /** Redraws the window in the theme's current colours, after Ember's background or accent changes. */
        fun restyle() {
            if (!glassTabs) return
            val theme = OrbitThemes.current()
            dialog.window?.apply { setBackgroundDrawable(GlowBackdrop(theme)); decorView.background = GlowBackdrop(theme) }
            (sidebarView?.background as? android.graphics.drawable.LayerDrawable)?.let { band ->
                (band.getDrawable(0) as? ColorDrawable)?.color = GlowStyle.shade(60)
                band.invalidateSelf()
            }
            paintSidebar()
            fun invalidateAll(view: android.view.View) {
                view.invalidate()
                (view as? android.view.ViewGroup)?.let { group -> for (i in 0 until group.childCount) invalidateAll(group.getChildAt(i)) }
            }
            dialog.window?.decorView?.let(::invalidateAll)
        }
        private fun paintSidebar() {
            val density = activity.resources.displayMetrics.density
            sidebarTabs.forEachIndexed { index, tab ->
                if (glassTabs) {
                    // The open tab is bold over a short accent bar; a faint pill shows when the bar itself has focus.
                    val chosen = index == sidebarIndex
                    tab.typeface = if (chosen) android.graphics.Typeface.DEFAULT_BOLD else android.graphics.Typeface.DEFAULT
                    tab.setTextColor(if (chosen) GlowStyle.ink() else GlowStyle.ink(205))
                    val focused = tab.hasFocus()
                    tab.background = if (!chosen) null else object : android.graphics.drawable.Drawable() {
                        private val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
                        override fun draw(canvas: android.graphics.Canvas) {
                            val b = bounds
                            if (focused) {
                                paint.color = Color.argb(40, 255, 255, 255)
                                val inset = 14 * density
                                canvas.drawRoundRect(b.left.toFloat(), b.top + inset, b.right.toFloat(), b.bottom - inset, 12 * density, 12 * density, paint)
                            }
                            paint.color = OrbitPalette.highlight
                            val half = 17 * density; val top = b.bottom - 13 * density
                            canvas.drawRoundRect(b.exactCenterX() - half, top, b.exactCenterX() + half, top + 5 * density, 3 * density, 3 * density, paint)
                        }
                        override fun setAlpha(alpha: Int) = Unit
                        override fun setColorFilter(filter: android.graphics.ColorFilter?) = Unit
                        @Deprecated("Deprecated in Java") override fun getOpacity() = android.graphics.PixelFormat.TRANSLUCENT
                    }
                    if (chosen) tab.post { tab.requestRectangleOnScreen(Rect(0, 0, tab.width, tab.height), true) }
                    return@forEachIndexed
                }
                if (OrbitPalette.filledRows) {
                    // The chosen tab glows blue from its left edge, brighter while the sidebar has focus.
                    tab.background = if (index == sidebarIndex) OrbitPalette.sidebarGlow(tab.hasFocus()) else null
                    tab.setPadding((16 * density).toInt(), 0, (8 * density).toInt(), 0)
                    return@forEachIndexed
                }
                tab.background = GradientDrawable().apply {
                    cornerRadius = 18 * density
                    setColor(if (index == sidebarIndex) OrbitPalette.chosen else Color.TRANSPARENT)
                    setStroke((if (tab.hasFocus()) 2 else 1) * density.toInt().coerceAtLeast(1),
                        if (tab.hasFocus()) OrbitPalette.highlight else OrbitPalette.outline)
                }
            }
        }
        private fun allowSidebarFocus(allow: Boolean) {
            sidebarView?.descendantFocusability =
                if (allow) android.view.ViewGroup.FOCUS_BEFORE_DESCENDANTS else android.view.ViewGroup.FOCUS_BLOCK_DESCENDANTS
        }
        /** Set while a tab shows its page, which always fills the window rather than opening beside the last tab's. */
        private var choosingTab = false
        private fun chooseSidebar(index: Int, hold: Boolean) {
            sidebarIndex = index
            holdSidebar = hold
            if (hold) allowSidebarFocus(true)
            if (hold) sidebarTabs[index].requestFocus()
            paintSidebar()
            choosingTab = true
            try { sidebarSelect(index) } finally { choosingTab = false }
            if (hold) sidebarTabs[index].requestFocus()
        }
        /**
         * Returns focus to the sidebar; false when this window has none. Ember's tab bar never takes focus, as in
         * Winhanced: only L1 and R1 move along it, so B leaves the settings instead.
         */
        fun focusSidebar(): Boolean {
            if (glassTabs) return false
            val tab = sidebarTabs.getOrNull(sidebarIndex) ?: return false
            holdSidebar = true
            allowSidebarFocus(true)
            tab.requestFocus()
            return true
        }
        private fun enterPage() {
            holdSidebar = false
            pageContent?.requestFocus(if (glassTabs) android.view.View.FOCUS_DOWN else android.view.View.FOCUS_RIGHT)
            paintSidebar()
        }
        /** Handles a key for the sidebar, or returns null to leave it to the page. */
        private fun sidebarKey(key: Int, event: KeyEvent): Boolean? {
            if (sidebarTabs.isEmpty()) return null
            val down = event.action == KeyEvent.ACTION_DOWN
            val released = event.action == KeyEvent.ACTION_UP && !event.isCanceled
            val onSidebar = sidebarTabs.any { it.hasFocus() }
            val shoulder = NavigationTabs.direction(key)
            if (shoulder != 0) {
                if (NavigationTabs.steps(event)) chooseSidebar((sidebarIndex + shoulder + sidebarTabs.size) % sidebarTabs.size, hold = onSidebar)
                return true
            }
            // Along a tab bar the tabs run left to right and the page is below; beside a sidebar they run down and it is to the right.
            val back = if (glassTabs) KeyEvent.KEYCODE_DPAD_LEFT else KeyEvent.KEYCODE_DPAD_UP
            val forward = if (glassTabs) KeyEvent.KEYCODE_DPAD_RIGHT else KeyEvent.KEYCODE_DPAD_DOWN
            val into = if (glassTabs) KeyEvent.KEYCODE_DPAD_DOWN else KeyEvent.KEYCODE_DPAD_RIGHT
            val away = if (glassTabs) KeyEvent.KEYCODE_DPAD_UP else KeyEvent.KEYCODE_DPAD_LEFT
            if (onSidebar) return when (key) {
                back, forward -> {
                    if (down) {
                        val next = (sidebarIndex + if (key == forward) 1 else -1).coerceIn(sidebarTabs.indices)
                        if (next != sidebarIndex) chooseSidebar(next, hold = true)
                    }
                    true
                }
                into -> { if (down) enterPage(); true }
                KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> { if (released) enterPage(); true }
                KeyEvent.KEYCODE_BUTTON_B, KeyEvent.KEYCODE_BACK -> { if (released) sidebarLeave(sidebarIndex); true }
                away -> true
                else -> null
            }
            if (key != away) return null
            val focused = dialog.currentFocus
            if (focused is android.widget.EditText) return null
            if (keys(key, event)) return true
            if (down) {
                // Leave the page only from its edge nearest the tabs, so grids and button rows still move inside it.
                val next = focused?.focusSearch(if (glassTabs) android.view.View.FOCUS_UP else android.view.View.FOCUS_LEFT)
                if (next != null && next !in sidebarTabs) return false
                // Up from the first row stays there in Ember; its tab bar answers only to L1 and R1.
                focusSidebar()
            }
            return true
        }
        fun clearTabs(title:String) {
            browse.scope(title)
            isTabbed=false;tabsView=null;sectionTitle=null;tabButtons=emptyList();onShoulder=null
            tabbedLayoutApplied = false
            dialog.setCustomTitle(null);dialog.setTitle(title)
        }
        private val frame = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        val dialog = AlertDialog.Builder(activity,if(fullScreen)android.R.style.Theme_Material_NoActionBar_Fullscreen else 0)
            .setTitle("Retro Cove menu").setView(frame).setNegativeButton("Back", null).create()
        var revision=0
            private set
        private var goBack: () -> Unit = { dialog.dismiss() }
        private var keys: (Int, KeyEvent) -> Boolean = { _, _ -> false }
        private var handledBackDown: Long? = null
        /** The page an A press went down on, so its release can't also choose something on a page it opened. */
        private var confirmDown: Pair<Long, Int>? = null
        init {
            dialog.setOnDismissListener { DualScreenCoordinator.refreshMedia() }
            if (fullScreen) HolidaySnow.cover(dialog.window)
            dialog.setOnKeyListener { _, key, event ->
                if (StickPress.ignored(event)) return@setOnKeyListener true
                if(key==KeyEvent.KEYCODE_BUTTON_START && activity is MainActivity && activity.handleStartShortcut(event))return@setOnKeyListener true
                if (key == KeyEvent.KEYCODE_BUTTON_A || key == KeyEvent.KEYCODE_DPAD_CENTER || key == KeyEvent.KEYCODE_ENTER) {
                    if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) confirmDown = event.downTime to revision
                    else if (event.action == KeyEvent.ACTION_UP) {
                        val pressedHere = confirmDown == event.downTime to revision
                        confirmDown = null
                        // A press that opened this page lets go on it: that release is not a choice.
                        if (!pressedHere) return@setOnKeyListener true
                        // A on a text box brings up the keyboard, as a tap does: a controller's A does not by itself.
                        val editor = dialog.currentFocus as? android.widget.EditText
                        if (editor != null && !event.isCanceled) {
                            activity.getSystemService(android.view.inputmethod.InputMethodManager::class.java)
                                ?.showSoftInput(editor, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT)
                            return@setOnKeyListener true
                        }
                    }
                }
                sidebarKey(key, event)?.let { return@setOnKeyListener it }
                if(fullScreen && (key==KeyEvent.KEYCODE_BUTTON_B || key==KeyEvent.KEYCODE_BACK)) {
                    if(event.action==KeyEvent.ACTION_DOWN && keys(key,event))handledBackDown=event.downTime
                    if(event.action==KeyEvent.ACTION_UP) {
                        if(!event.isCanceled && handledBackDown!=event.downTime)goBack()
                        handledBackDown=null
                    }
                    return@setOnKeyListener true
                }
                val direction = NavigationTabs.direction(key)
                if (direction != 0 && onShoulder != null) {
                    if (NavigationTabs.steps(event)) onShoulder?.invoke(direction)
                    return@setOnKeyListener true
                }
                when (key) {
                    KeyEvent.KEYCODE_BUTTON_START -> { if (event.action == KeyEvent.ACTION_UP) dialog.dismiss(); true }
                    KeyEvent.KEYCODE_BUTTON_B -> { if (event.action == KeyEvent.ACTION_UP) goBack(); true }
                    else -> keys(key, event)
                }
            }
        }
        /** Pages opened in Ember's glass panel from a setting in the list, each one's Back, the first one's last. */
        private val nestedBacks = ArrayList<() -> Unit>()
        /** The setting the first of them was opened from, and the list's own Back and keys while they are open. */
        private var nestedFrom: android.view.View? = null
        private var outerBack: () -> Unit = {}
        private var outerKeys: (Int, KeyEvent) -> Boolean = { _, _ -> false }
        /** Set while a panel page's Back runs, so the page it goes back to is not stacked again. */
        private var nestReturning = false

        /**
         * In Ember, a page opened from a setting in the list opens in the glass panel beside the list, under the
         * setting's name, rather than in place of the list. Whole pages of settings always fill the window.
         */
        private fun nestPage(panel: GlowDetailPanel, title: String, content: android.view.View, back: () -> Unit,
            handle: (Int, KeyEvent) -> Boolean) {
            browse.page(title);register(this)
            revision++
            if (nestedBacks.isEmpty()) { nestedFrom = dialog.currentFocus; outerBack = goBack; outerKeys = keys }
            if (nestReturning) nestReturning = false else nestedBacks += back
            content.setBackgroundColor(Color.TRANSPARENT)
            goBack = ::leaveNested
            // Only B leaves the panel for the list; Left moves about in the page, which the panel keeps it inside.
            keys = handle
            panel.openView(title, content)
            if (!content.hasFocus()) content.requestFocus()
        }

        private fun leaveNested() {
            if (nestedBacks.size > 1) {
                val back = nestedBacks.removeAt(nestedBacks.lastIndex)
                nestReturning = true
                try { back() } finally { nestReturning = false }
                return
            }
            val from = nestedFrom
            val back = nestedBacks.lastOrNull() ?: {}
            // A row that draws its own page again keeps this one in sight until then.
            val redraws = from != null && from.isAttachedToWindow && !from.hasFocus() && GlowDetailPanel.pages.containsKey(from)
            closeNested(keepShown = redraws)
            // Back at the setting it was opened from; if that has gone, the page's own Back finds the way.
            if (from != null && from.isAttachedToWindow) { from.requestFocus(); detailPanel?.follow(from) } else back()
        }

        private fun closeNested(keepShown: Boolean = false) {
            if (nestedBacks.isEmpty() && nestedFrom == null) return
            detailPanel?.closeNested(keepShown)
            goBack = outerBack; keys = outerKeys
            nestedBacks.clear(); nestedFrom = null
            revision++
        }

        /** Set while a setting's page is drawn into Ember's panel only to show it, with the list keeping the selection. */
        var previewOnly = false

        fun page(title: String, content: android.view.View, backLabel: String = "Back", back: () -> Unit = { dialog.dismiss() }, handle: (Int, KeyEvent) -> Boolean = { _, _ -> false }) {
            val panel = detailPanel?.takeIf { it.isAttachedToWindow }
            if (previewOnly) {
                if (panel != null && glassTabs && content.tag != GlowDetailPanel.SETTINGS_PAGE) {
                    content.setBackgroundColor(Color.TRANSPARENT)
                    panel.openView(title, content)
                }
                return
            }
            if (!choosingTab && panel != null && glassTabs && content.tag != GlowDetailPanel.SETTINGS_PAGE && content !== pageContent &&
                (pageContent?.hasFocus() == true || panel.hasFocus())) {
                nestPage(panel, title, content, back, handle)
                return
            }
            nestedBacks.clear(); nestedFrom = null; nestReturning = false
            browse.page(title);register(this)
            revision++
            goBack = back; keys = handle
            if (isTabbed) {
                val tabs = checkNotNull(tabsView)
                val heading = checkNotNull(sectionTitle)
                heading.text = title
                if (tabs.parent !== frame || heading.parent !== frame) {
                    frame.removeAllViews()
                    frame.addView(tabs)
                    frame.addView(heading)
                } else if (frame.getChildAt(2) !== content && frame.childCount > 2) {
                    frame.removeViewAt(2)
                }
                if (content.parent !== frame) frame.addView(content, LinearLayout.LayoutParams(-1, 0, 1f))
            } else {
                val side = sidebarView
                // Beside the drawer the title sits over the page, so the drawer runs the full height.
                dialog.setTitle(if (side == null) title else "")
                if (side == null) {
                    frame.removeAllViews()
                    frame.addView(content, LinearLayout.LayoutParams(-1, -1))
                } else {
                    val row = sidebarRow ?: object : LinearLayout(activity) {
                        // Touching the page lets it take focus from the sidebar.
                        override fun onInterceptTouchEvent(event: android.view.MotionEvent): Boolean {
                            if (event.actionMasked == android.view.MotionEvent.ACTION_DOWN && (if (glassTabs) event.y > side.bottom else event.x > side.right)) holdSidebar = false
                            return false
                        }
                    }.also { sidebarRow = it }
                    if (glassTabs) row.orientation = LinearLayout.VERTICAL
                    if (row.parent !== frame) {
                        frame.removeAllViews()
                        if (fullScreen && glassTabs) {
                            // The glow look's glass strip of button hints along the bottom.
                            frame.addView(row, LinearLayout.LayoutParams(-1, 0, 1f))
                            frame.addView(GlowFooterView(activity, listOf(DeckStyle.Hint("B", "Back"), DeckStyle.Hint("A", "Select"))),
                                LinearLayout.LayoutParams(-1, (activity.resources.displayMetrics.heightPixels * GlowStyle.FOOTER).toInt()))
                        } else if (fullScreen && OrbitPalette.filledRows) {
                            // The console look's black bar of button hints along the bottom.
                            frame.addView(row, LinearLayout.LayoutParams(-1, 0, 1f))
                            frame.addView(DeckFooterView(activity, listOf(DeckStyle.Hint("A", "SELECT"), DeckStyle.Hint("B", "BACK"))),
                                LinearLayout.LayoutParams(-1, (activity.resources.displayMetrics.heightPixels * DeckStyle.FOOTER).toInt()))
                        } else frame.addView(row, LinearLayout.LayoutParams(-1, -1))
                    }
                    if (side.parent !== row) {
                        (side.parent as? android.view.ViewGroup)?.removeView(side)
                        if (glassTabs) row.addView(side, 0, LinearLayout.LayoutParams(-1, (activity.resources.displayMetrics.heightPixels * 0.132f).toInt()))
                        else row.addView(side, 0, LinearLayout.LayoutParams(((if (OrbitPalette.filledRows) 236 else 168) * activity.resources.displayMetrics.density).toInt(), -1))
                    }
                    while (row.childCount > 1) row.removeViewAt(1)
                    (content.parent as? android.view.ViewGroup)?.removeView(content)
                    // Pages bring their own solid backing; the glow look shows its backdrop through them.
                    if (glassTabs) content.setBackgroundColor(Color.TRANSPARENT)
                    val dp = { n: Int -> (n * activity.resources.displayMetrics.density).toInt() }
                    val header = LinearLayout(activity).apply {
                        gravity = android.view.Gravity.CENTER_VERTICAL
                        setPadding(dp(18), dp(10), dp(12), dp(4))
                        addView(TextView(activity).apply {
                            // Winhanced names a settings page in a quieter, medium-weight title.
                            text = title; textSize = if (glassTabs) 18f else 21f; setTextColor(GlowStyle.ink())
                            typeface = if (glassTabs) GlowStyle.MEDIUM else android.graphics.Typeface.DEFAULT_BOLD; isSingleLine = true
                            ellipsize = android.text.TextUtils.TruncateAt.END
                        }, LinearLayout.LayoutParams(0, -2, 1f))
                        // The glow look names Back in its hint strip instead.
                        if (backLabel.isNotBlank() && !glassTabs) addView(Button(activity).apply {
                            text = backLabel; isAllCaps = false; textSize = 14f; setTextColor(Color.WHITE)
                            isFocusable = false; backgroundTintList = null
                            background = GradientDrawable().apply {
                                setColor(Color.TRANSPARENT); cornerRadius = dp(18).toFloat(); setStroke(dp(1), OrbitPalette.outline)
                            }
                            setOnClickListener { goBack() }
                        }, LinearLayout.LayoutParams(-2, dp(40)))
                    }
                    val body = LinearLayout(activity).apply {
                        orientation = LinearLayout.VERTICAL
                        addView(header)
                        addView(content, LinearLayout.LayoutParams(-1, 0, 1f).apply { marginStart = sideRoom; marginEnd = sideRoom })
                    }
                    detailPanel = null
                    if (!glassTabs) row.addView(body, LinearLayout.LayoutParams(0, -1, 1f))
                    else if (fullScreen && GlowDetailPanel.suits(content)) {
                        // A page of settings keeps its rows on the left; a glass panel on the right explains the focused one.
                        val panel = GlowDetailPanel(activity).also { detailPanel = it }
                        row.addView(LinearLayout(activity).apply {
                            addView(body, LinearLayout.LayoutParams(0, -1, 0.44f))
                            addView(panel, LinearLayout.LayoutParams(0, -1, 0.56f).apply {
                                setMargins(dp(10), dp(18), dp(22), dp(18))
                            })
                        }, LinearLayout.LayoutParams(-1, 0, 1f))
                        if (!detailListening) {
                            detailListening = true
                            dialog.window?.decorView?.viewTreeObserver?.addOnGlobalFocusChangeListener { _, focused -> detailPanel?.follow(focused) }
                        }
                        content.post { panel.follow(dialog.currentFocus) }
                        // A row that opens a page shows itself with it; should it not have, it is at least named.
                        content.postDelayed({ if (panel.blank) panel.show(dialog.currentFocus) }, 150L)
                    } else row.addView(body, LinearLayout.LayoutParams(-1, 0, 1f))
                }
                pageContent = content
            }
            if (!dialog.isShowing) {
                dialog.window?.apply {
                    if(fullScreen) {
                        setBackgroundDrawable(if (OrbitPalette.glass) GlowBackdrop(OrbitThemes.current()) else ColorDrawable(OrbitPalette.window))
                        setLayout(WindowManager.LayoutParams.MATCH_PARENT,WindowManager.LayoutParams.MATCH_PARENT)
                        if(Build.VERSION.SDK_INT>=30) {
                            setDecorFitsSystemWindows(false)
                            attributes=attributes.apply { setFitInsetsTypes(0) }
                        }
                        if (OrbitPalette.glass) decorView.background = GlowBackdrop(OrbitThemes.current()) else decorView.setBackgroundColor(OrbitPalette.window)
                        clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
                        addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN)
                    }
                    setWindowAnimations(0)
                }
                dialog.show()
                dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN)
                frame.layoutParams = frame.layoutParams.apply {
                    height = when {
                        fullScreen -> WindowManager.LayoutParams.MATCH_PARENT
                        compact -> minOf((120 * activity.resources.displayMetrics.density).toInt(), (activity.resources.displayMetrics.heightPixels * 0.32f).toInt())
                        else -> height(activity)
                    }
                }
            }
            if (sidebarView != null && !sidebarFillApplied) {
                sidebarFillApplied = true
                // The dialog's panels wrap their content; stretch them so the drawer keeps the full
                // height whatever page is beside it.
                var view: android.view.View = frame
                while (true) {
                    val parent = view.parent as? android.view.ViewGroup ?: break
                    view.layoutParams = view.layoutParams?.apply {
                        if (this is LinearLayout.LayoutParams && (parent as? LinearLayout)?.orientation == LinearLayout.VERTICAL) {
                            height = 0; weight = 1f
                        } else height = android.view.ViewGroup.LayoutParams.MATCH_PARENT
                    }
                    if (parent.id == android.R.id.content) break
                    view = parent
                }
            }
            if (isTabbed && !tabbedLayoutApplied) {
                tabbedLayoutApplied = true
                frame.setPadding((16*activity.resources.displayMetrics.density).toInt(),0,(16*activity.resources.displayMetrics.density).toInt(),0)
                if(!fullScreen) {
                    frame.layoutParams=frame.layoutParams.apply { height=(activity.resources.displayMetrics.heightPixels*0.60f).toInt() }
                    dialog.window?.apply {
                        setLayout((activity.resources.displayMetrics.widthPixels*0.94f).toInt(),WindowManager.LayoutParams.WRAP_CONTENT)
                        setBackgroundDrawable(GradientDrawable().apply { setColor(OrbitPalette.panel);cornerRadius=24*activity.resources.displayMetrics.density })
                        addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);attributes=attributes.apply { dimAmount=0.35f }
                    }
                }
            }
            if (compact && !isTabbed) dialog.window?.apply {
                setLayout(minOf((320 * activity.resources.displayMetrics.density).toInt(), (activity.resources.displayMetrics.widthPixels * 0.48f).toInt()), WindowManager.LayoutParams.WRAP_CONTENT)
                clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            }
            dialog.getButton(AlertDialog.BUTTON_NEGATIVE).apply {
                visibility = if (backLabel.isBlank() || sidebarView != null) android.view.View.GONE else android.view.View.VISIBLE
                text = backLabel
                setOnClickListener { goBack() }
            }
            FrontendNavigationBar.apply(activity,dialog.window)
            if(fullScreen && Build.VERSION.SDK_INT>=30)dialog.window?.insetsController?.hide(WindowInsets.Type.systemBars())
            DualScreenCoordinator.refreshMedia()
        }
        override fun showPage(title: String, content: android.view.View, backLabel: String,
            back: () -> Unit, handle: (Int, KeyEvent) -> Boolean) = page(title, content, backLabel, back, handle)

        fun liveActions(title: String, labels: List<() -> String>, choose: (Int) -> Unit, back: () -> Unit,
            initialSelection: Int = 0) {
            val rows = Rows(activity, isTabbed, smoothSelection, ::selectCompanionOption)
            rows.populate(labels.map { it() }) { index ->
                val expected=revision
                choose(index)
                if(dialog.isShowing && revision==expected) {
                    rows.updateLabels(labels.map { it() })
                    selectCompanionOption(labels[index]())
                }
            }
            page(title, rows.view, "← Back", back, rows::handle)
            rows.focus(initialSelection)
        }
        fun actions(title: String, actions: List<Pair<String, () -> Unit>>, back: (() -> Unit)? = null) {
            val rows = Rows(activity, isTabbed, smoothSelection, ::selectCompanionOption)
            rows.populate(actions.map { it.first }) { actions[it].second() }
            page(title, rows.view, if (back == null) "Close" else "← Back", back ?: { dialog.dismiss() }, rows::handle)
            if (compact && !isTabbed) {
                frame.layoutParams = frame.layoutParams.apply {
                    height = (minOf(actions.size * 52, 156) * activity.resources.displayMetrics.density).toInt()
                }
                dialog.getButton(AlertDialog.BUTTON_NEGATIVE).visibility = android.view.View.GONE
            }
            rows.focus(0)
        }
    }
    private fun height(activity: Activity) = minOf((300 * activity.resources.displayMetrics.density).toInt(), (activity.resources.displayMetrics.heightPixels * 0.45f).toInt())
    fun show(activity: Activity, changed: () -> Unit = {}) {
        val window = MenuWindow(activity)
        window.page("Choose emulator", TextView(activity).apply { text = "Loading scanned systems…" }, "Close")
        Thread {
            val result = runCatching { LibraryRepository(activity).populatedSystems() }
            activity.runOnUiThread {
                if (!activity.isDestroyed && !activity.isFinishing && window.dialog.isShowing) {
                    result.onSuccess { showIn(window, it, changed) }.onFailure {
                        window.page("Unable to load systems", TextView(activity).apply { text = it.message }, "Close")
                    }
                }
            }
        }.start()
    }
    fun showForSystem(activity: Activity, system: SystemSpec) {
        val window = MenuWindow(activity)
        showPlayers(window, system, {}, { window.dialog.dismiss() })
    }
    fun showForSystemIn(window: MenuWindow, system: SystemSpec, changed: () -> Unit, back: () -> Unit) {
        showPlayers(window, system, changed, back)
    }
    fun showForGame(window: MenuWindow, system: SystemSpec, game: Game, back: () -> Unit = { window.dialog.dismiss() }) {
        showPlayers(window, system, {}, back, game)
    }
    fun showIn(window: MenuWindow, catalogue: List<SystemSpec>, changed: () -> Unit = {}, back: () -> Unit = { window.dialog.dismiss() },
        title: String = "Choose system for emulator") =
        showIn(window as PageHost, catalogue, changed, back, title)

    internal fun showIn(window: PageHost, catalogue: List<SystemSpec>, changed: () -> Unit = {}, back: () -> Unit,
        title: String = "Choose system for emulator") {
        val activity = window.activity
        val sorted = catalogue.sortedBy { it.title.lowercase() }
        if (sorted.isEmpty()) {
            window.showPage("No games found", TextView(activity).apply { text = "Add ROM folders and scan in ROM library to see your systems here." }, back = back)
            return
        }
        val panel = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        if ((window as? MenuWindow)?.glassTabs == true) {
            // In line with the rows of the other tabs, which stand in from the edge of the window.
            val side = (28 * activity.resources.displayMetrics.density).toInt()
            panel.setPadding(side, side / 4, side, 0)
        }
        val search = EditText(activity).apply { hint = "Search systems"; setSingleLine(); keepKeyboardInline() }
        if (OrbitPalette.glass) search.apply {
            // A glass search box, as Winhanced's "Find a game".
            val density = activity.resources.displayMetrics.density
            background = GradientDrawable().also { OrbitPalette.glassRow(it, false, density) }
            setTextColor(GlowStyle.ink()); setHintTextColor(GlowStyle.ink(170)); textSize = 15f
            setPadding((16 * density).toInt(), (10 * density).toInt(), (16 * density).toInt(), (10 * density).toInt())
        }
        val rows = Rows(activity,onSelection=window::selectCompanionOption)
        panel.addView(search, LinearLayout.LayoutParams(-1, -2).apply { if (OrbitPalette.glass) bottomMargin = (8 * activity.resources.displayMetrics.density).toInt() })
        panel.addView(rows.view, LinearLayout.LayoutParams(-1, 0, 1f))
        val repository = EmulatorProfileRepository(activity)
        var matches = sorted
        rows.describe = { index ->
            val system = matches[index]
            val chosen = runCatching { repository.selected(system)?.let { shownName(activity, it) } }.getOrNull()
            Rows.Info(chosen ?: "Not chosen", "Choose the emulator that opens ${system.title} games. A game can have its own from its page.", opens = true)
        }
        // In Ember a system's emulators show in the panel as soon as it is selected.
        if (OrbitPalette.glass) (window as? MenuWindow)?.let { menu ->
            rows.drawPage = { index ->
                menu.previewOnly = true
                try { showPlayers(menu, matches[index], changed, {}) } finally { menu.previewOnly = false }
            }
        }
        fun filter(query: String) {
            matches = sorted.filter { it.title.contains(query, true) || it.id.contains(query, true) }
            rows.populate(matches.map { it.title }) { index ->
                val scroll = rows.view.scrollY
                showPlayers(window, matches[index], changed, {
                    // Back on the list, the system shows the emulator just chosen.
                    rows.updateLabels(matches.map { it.title })
                    window.showPage(title, panel, back = back, handle = rows::handle)
                    rows.focus(index); rows.view.post { rows.view.scrollTo(0, scroll) }
                })
            }
        }
        search.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) { filter(s.toString()) }
            override fun afterTextChanged(s: Editable?) {}
        })
        filter(""); window.showPage(title, panel, back = back, handle = rows::handle)
        rows.view.post { rows.focus(0) }
    }
    /** An emulator's name to show: some carry their app's package name, so the app's own label stands in for it. */
    private fun shownName(activity: Activity, profile: EmulatorProfile): String {
        val name = profile.name
        if (!name.matches(Regex("[a-z][a-z0-9_]*(\\.[A-Za-z0-9_]+)+"))) return name
        return runCatching {
            activity.packageManager.getApplicationLabel(activity.packageManager.getApplicationInfo(name, 0)).toString()
        }.getOrNull()?.takeIf { it.isNotBlank() } ?: name
    }
    private fun showPlayers(window: PageHost, system: SystemSpec, changed: () -> Unit, back: () -> Unit, game: Game? = null, showHidden:Boolean=false) {
        val activity=window.activity
        // Only drawn in Ember's panel: the list it opens from keeps the selection.
        val previewOnly=(window as? MenuWindow)?.previewOnly==true
        val repository=EmulatorProfileRepository(activity)
        // Every core of a RetroArch build is the same app, so Android is asked about each app once.
        val apps=HashMap<android.content.ComponentName,Boolean>()
        val installed = InstalledEmulators.available(activity, repository.choices(system, game), showHidden)
            .associateWith { profile -> apps.getOrPut(profile.component) { profile.installed(activity) } }
        val profiles = installed.keys.sortedWith(
            compareBy<EmulatorProfile> { "LIBRETRO" in it.stringExtras }.thenBy { !installed.getValue(it) }
        )
        var selected=if(game==null)repository.selected(system)?.id else repository.gameOverride(system,game)?.id
        val rows=Rows(activity, window.isTabbed, smoothSelection = window.smoothSelection || game != null,
            onSelection = window::selectCompanionOption)
        // Keep the final emulator row steady when scrolling reaches the end.
        rows.view.overScrollMode = android.view.View.OVER_SCROLL_NEVER
        val offset=if(game==null)0 else 1
        val automatic=game?.let { repository.automatic(system,it) }
        val entries=EmulatorGroups.group(profiles)
        // A RetroArch build opens to show its cores; the build holding the current choice starts open.
        val expanded=entries.filterIsInstance<EmulatorGroups.Entry.Build>()
            .filter { build -> build.cores.any { it.id==selected } }.map { it.key }.toMutableSet()
        fun listRows()=EmulatorGroups.rows(entries,expanded)
        fun profileAt(index:Int)=(listRows().getOrNull(index-offset) as? EmulatorGroups.Row.Choose)?.profile
        fun refresh() { showPlayers(window,system,changed,back,game,showHidden) }
        fun toggleHidden(index:Int) {
            val profile=profileAt(index) ?: return
            runCatching { InstalledEmulators.hide(activity,profile,!InstalledEmulators.hidden(activity,profile)) }
                .onSuccess { refresh() }.onFailure { Toast.makeText(activity,"Could not save visibility",Toast.LENGTH_SHORT).show() }
        }
        fun profileLabel(profile:EmulatorProfile,core:Boolean)=
            "${if(core) "        " else ""}${if(profile.id==selected) "✓  " else ""}${if(core) EmulatorGroups.coreLabel(profile) else shownName(activity, profile)}" +
            "${if(!installed.getValue(profile) && !OrbitPalette.glass) " · Not installed" else ""}${if(InstalledEmulators.hidden(activity,profile)) " · Hidden" else ""}"
        fun labels()=(if(game==null)emptyList() else listOf("${if(selected==null) "✓  " else ""}${if(automatic==null) "Use system default" else "Automatic · ${automatic.name}"}")) +
            listRows().map { row -> when(row) {
                is EmulatorGroups.Row.Choose -> profileLabel(row.profile,row.core)
                is EmulatorGroups.Row.Toggle -> {
                    val chosen=row.build.cores.firstOrNull { it.id==selected }
                    "${if(chosen!=null) "✓  " else ""}${row.build.label}${chosen?.let { " · ${EmulatorGroups.coreLabel(it)}" } ?: ""}" +
                        if(row.build.key in expanded) "  ▾" else "  ▸"
                }
            } } +
            listOf(if(showHidden) "Hide hidden entries" else "Show hidden entries")
        rows.describe = { index ->
            val row = listRows().getOrNull(index - offset)
            when {
                index < offset -> Rows.Info(about = "Open ${game?.title ?: "this game"} with ${automatic?.name ?: "the emulator chosen for ${system.title}"}.")
                row is EmulatorGroups.Row.Toggle -> Rows.Info(about = "${row.build.label} runs cores. A shows or hides them; choose a core to use it.")
                row is EmulatorGroups.Row.Choose -> Rows.Info(
                    state = if (!installed.getValue(row.profile)) "Not installed" else if (row.profile.id == selected) "Chosen" else "",
                    about = if (!installed.getValue(row.profile)) "Install ${row.profile.name} to choose it. Y hides it from this list."
                        else "A makes this the emulator for ${game?.title ?: "${system.title} games"}. Y hides it from this list.")
                else -> Rows.Info(about = "Show or hide the emulators you have hidden with Y.")
            }
        }
        lateinit var choose:(Int)->Unit
        fun repopulate(focus:Int) { rows.populate(labels(),choose); rows.focus(focus) }
        choose = choose@{ index ->
            val row=listRows().getOrNull(index-offset)
            if(index==listRows().size+offset) {
                showPlayers(window,system,changed,back,game,!showHidden)
            } else if(row is EmulatorGroups.Row.Toggle) {
                if(!expanded.remove(row.build.key))expanded.add(row.build.key)
                repopulate(index)
            } else {
                val profile=(row as? EmulatorGroups.Row.Choose)?.profile
                if(profile!=null && !profile.installed(activity)) {
                    Toast.makeText(activity,"Install ${profile.name} first",Toast.LENGTH_SHORT).show()
                    return@choose
                }
                runCatching {
                    if(game==null)repository.select(system,profile) else repository.selectForGame(system,game,profile)
                }.onSuccess {
                    selected=profile?.id;rows.updateLabels(labels());rows.focus(index);changed()
                }.onFailure { Toast.makeText(activity,"Unable to save emulator: ${it.message}",Toast.LENGTH_LONG).show() }
            }
        }
        rows.populate(labels(),choose)
        rows.onLongPress=::toggleHidden
        val panel=LinearLayout(activity).apply { orientation=LinearLayout.VERTICAL }
        panel.addView(TextView(activity).apply {
            text="Y to ${if(showHidden) "hide or restore" else "hide"}"
            textSize=12f;setTextColor(OrbitPalette.muted);setPadding(20,8,20,12)
        })
        if(profiles.isEmpty())panel.addView(TextView(activity).apply { text="No visible emulators for this system.";setTextColor(GlowStyle.ink());setPadding(20,12,20,12) })
        panel.addView(rows.view,LinearLayout.LayoutParams(-1,0,1f))
        window.showPage(if(game==null) "${system.title} emulator" else "${game.title} · Emulator",panel,if(game==null) "← Back" else "Close",back) { key,event ->
            if(key==KeyEvent.KEYCODE_BUTTON_Y) {
                if(event.action==KeyEvent.ACTION_UP && !event.isCanceled)toggleHidden(rows.selectedIndex)
                true
            } else rows.handle(key,event)
        }
        fun chosenRow()=(listRows().indexOfFirst { (it as? EmulatorGroups.Row.Choose)?.profile?.id==selected }+offset).coerceAtLeast(0)
        if(previewOnly)rows.showAt(chosenRow()) else rows.view.post { rows.focus(chosenRow()) }
    }
}
