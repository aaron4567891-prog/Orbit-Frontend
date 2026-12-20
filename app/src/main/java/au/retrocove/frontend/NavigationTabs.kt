package au.retrocove.frontend

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.KeyEvent
import android.widget.*

object NavigationTabs {
    fun direction(key: Int) = when (key) {
        KeyEvent.KEYCODE_BUTTON_L1 -> -1
        KeyEvent.KEYCODE_BUTTON_R1 -> 1
        else -> 0
    }

    private const val HOLD_DELAY_MS = 350L
    private const val HOLD_STEP_MS = 170L
    private var lastStep = 0L

    /**
     * Whether a shoulder button's press moves the tabs one step: when pressed, then, held, after a short wait
     * and at a steady pace, so holding it runs through every tab without racing past them.
     */
    fun steps(event: KeyEvent): Boolean {
        if (event.action != KeyEvent.ACTION_DOWN || event.isCanceled) return false
        if (event.repeatCount == 0) { lastStep = event.eventTime; return true }
        if (event.eventTime - event.downTime < HOLD_DELAY_MS || event.eventTime - lastStep < HOLD_STEP_MS) return false
        lastStep = event.eventTime
        return true
    }
    fun openMain(activity: Activity, tab: Int) {
        activity.startActivity(Intent(activity, MainActivity::class.java).putExtra("navigationTab", tab)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_NO_ANIMATION))
        activity.overridePendingTransition(0, 0)
    }
    fun openApps(activity: Activity) {
        activity.startActivity(Intent(activity, AppsActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION))
        activity.overridePendingTransition(0, 0)
    }
    fun select(view:android.view.View,active:Int) {
        val row=(view as? HorizontalScrollView)?.getChildAt(0) as? LinearLayout ?: return
        val density=view.resources.displayMetrics.density
        for(index in 0 until row.childCount) {
            val button=row.getChildAt(index) as? Button ?: continue
            val selected = button.tag == active
            button.setTextColor(if(selected)OrbitPalette.highlight else Color.WHITE)
            button.background=GradientDrawable().apply {
                setColor(Color.TRANSPARENT)
                cornerRadius=10*density
                setStroke(density.toInt().coerceAtLeast(1),if(selected)OrbitPalette.highlight else OrbitPalette.outline)
            }
        }
    }
    fun view(activity: Activity, active: Int, choose: (Int) -> Unit): android.view.View {
        fun dp(value: Int) = (value * activity.resources.displayMetrics.density).toInt()
        val scroll = HorizontalScrollView(activity).apply {
            isHorizontalScrollBarEnabled = false; defaultFocusHighlightEnabled = false
            isSmoothScrollingEnabled = false
            isFocusable = false
            descendantFocusability = android.view.ViewGroup.FOCUS_BLOCK_DESCENDANTS
        }
        val row = LinearLayout(activity).apply { gravity = Gravity.CENTER_VERTICAL }
        listOf(0 to "Systems", 1 to "Android apps", 3 to "Themes", 4 to "Scraping").forEach { (index, label) ->
            row.addView(Button(activity).apply {
                tag = index
                text = label; isAllCaps = false; textSize = 14f
                isFocusable = false
                isFocusableInTouchMode = false
                setTextColor(if (active == index) OrbitPalette.highlight else Color.WHITE)
                backgroundTintList = null; defaultFocusHighlightEnabled = false
                fun paint(focused: Boolean) {
                    background = GradientDrawable().apply {
                        setColor(Color.TRANSPARENT)
                        cornerRadius = dp(10).toFloat()
                        setStroke(dp(1), if (focused || active == index) OrbitPalette.highlight else OrbitPalette.outline)
                    }
                }
                paint(false); setOnFocusChangeListener { _, focused -> paint(focused) }
                setOnClickListener { choose(index) }
            }, LinearLayout.LayoutParams(dp(140), dp(40)).apply { setMargins(0, 0, dp(8), 0) })
        }
        scroll.addView(row)
        return scroll
    }
}
