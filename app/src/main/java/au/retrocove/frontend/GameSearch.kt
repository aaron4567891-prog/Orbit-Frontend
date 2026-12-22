package au.retrocove.frontend

import android.app.Activity
import android.app.Dialog
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/**
 * Search across every system's games. The field and a controller keyboard are on the left and the matches
 * on the right; A on a match opens it, and B closes the search.
 */
internal object GameSearch {
    private const val SHOWN = 40

    /** The items whose title matches [query], best first: titles that start with it, then words that do, then any that contain it. */
    fun <T> rank(items: List<T>, query: String, title: (T) -> String): List<T> {
        val wanted = query.trim().lowercase()
        if (wanted.isEmpty()) return items.sortedBy { title(it).lowercase() }
        return items.mapNotNull { item ->
            val name = title(item).lowercase()
            val at = name.indexOf(wanted)
            when {
                at < 0 -> null
                at == 0 -> 0 to item
                !name[at - 1].isLetterOrDigit() -> 1 to item
                else -> 2 to item
            }
        }.sortedWith(compareBy({ it.first }, { title(it.second).lowercase() })).map { it.second }
    }

    fun matches(entries: List<Pair<SystemSpec, Game>>, query: String) = rank(entries, query) { it.second.title }

    fun show(activity: Activity, entries: List<Pair<SystemSpec, Game>>, open: (SystemSpec, Game) -> Unit) {
        val density = activity.resources.displayMetrics.density
        val dp = { n: Int -> (n * density).toInt() }
        val glass = OrbitPalette.glass
        val dialog = Dialog(activity, android.R.style.Theme_Material_NoActionBar_Fullscreen)
        HolidaySnow.cover(dialog.window)
        val field = EditText(activity).apply {
            hint = if (entries.size == 1) "Search 1 game…" else "Search ${entries.size} games…"
            setSingleLine(); keepKeyboardInline()
            textSize = 18f; setTextColor(Color.WHITE); setHintTextColor(Color.argb(150, 255, 255, 255))
            setPadding(dp(18), dp(10), dp(18), dp(10))
            background = GradientDrawable().apply {
                if (glass) OrbitPalette.glassRow(this, false, density) else { setColor(OrbitPalette.panel); setStroke(dp(1), OrbitPalette.outline) }
                cornerRadius = dp(24).toFloat()
            }
            // The controller keyboard types here; the field itself is not somewhere to stop.
            isFocusable = false; isFocusableInTouchMode = false
            showSoftInputOnFocus = false
        }
        val count = TextView(activity).apply { textSize = 13f; setTextColor(OrbitPalette.muted); setPadding(dp(6), dp(10), 0, dp(6)) }
        val results = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        val scroll = ScrollView(activity).apply { isVerticalScrollBarEnabled = false; addView(results) }
        val keyboard = CompactAppKeyboard(activity, field) { results.getChildAt(0)?.requestFocus() }

        fun update() {
            val found = matches(entries, field.text.toString())
            results.removeAllViews()
            count.text = when {
                found.isEmpty() -> "No games match"
                found.size > SHOWN -> "Showing $SHOWN of ${found.size} games"
                found.size == 1 -> "1 game"
                else -> "${found.size} games"
            }
            found.take(SHOWN).forEach { (spec, game) ->
                results.addView(LinearLayout(activity).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(16), dp(10), dp(16), dp(10))
                    isFocusable = true; isFocusableInTouchMode = true; isClickable = true
                    SelectionStyle.apply(this)
                    addView(TextView(activity).apply {
                        text = game.title; textSize = 16f; setTextColor(Color.WHITE)
                        isSingleLine = true; ellipsize = android.text.TextUtils.TruncateAt.END
                    }, LinearLayout.LayoutParams(0, -2, 1f))
                    addView(TextView(activity).apply {
                        text = spec.title; textSize = 13f; setTextColor(OrbitPalette.muted); isSingleLine = true
                        setPadding(dp(12), 0, 0, 0)
                    })
                    setOnClickListener { dialog.dismiss(); open(spec, game) }
                }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(4) })
            }
            scroll.scrollTo(0, 0)
        }
        field.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = update()
            override fun afterTextChanged(s: android.text.Editable?) = Unit
        })
        // A tap on the field brings the keyboard back after Done has put it away.
        field.setOnClickListener { keyboard.show() }

        val left = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            addView(TextView(activity).apply {
                text = "Search"; textSize = 24f; setTextColor(Color.WHITE); typeface = GlowStyle.MEDIUM
                setPadding(dp(6), 0, 0, dp(12))
            })
            addView(field, LinearLayout.LayoutParams(-1, -2))
            addView(keyboard, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(14) })
        }
        val right = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            addView(count)
            addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        }
        val body = LinearLayout(activity).apply {
            setPadding(dp(28), dp(26), dp(28), dp(8))
            addView(left, LinearLayout.LayoutParams(0, -1, 0.46f).apply { marginEnd = dp(22) })
            addView(right, LinearLayout.LayoutParams(0, -1, 0.54f))
        }
        val hints = listOf(DeckStyle.Hint("B", if (glass) "Close" else "CLOSE"), DeckStyle.Hint("A", if (glass) "Select" else "SELECT"))
        val screen = activity.resources.displayMetrics.heightPixels
        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            addView(body, LinearLayout.LayoutParams(-1, 0, 1f))
            if (glass) addView(GlowFooterView(activity, hints), LinearLayout.LayoutParams(-1, (screen * GlowStyle.FOOTER).toInt()))
            else if (OrbitPalette.filledRows) addView(DeckFooterView(activity, hints), LinearLayout.LayoutParams(-1, (screen * DeckStyle.FOOTER).toInt()))
        }
        dialog.setContentView(root)
        dialog.setOnKeyListener { _, key, event ->
            if (StickPress.ignored(event)) return@setOnKeyListener true
            when (key) {
                KeyEvent.KEYCODE_BUTTON_B, KeyEvent.KEYCODE_BACK -> {
                    if (event.action == KeyEvent.ACTION_UP && !event.isCanceled) dialog.dismiss()
                    true
                }
                // X takes back the last letter, wherever the selection is.
                KeyEvent.KEYCODE_BUTTON_X -> {
                    if (event.action == KeyEvent.ACTION_DOWN && field.text.isNotEmpty()) field.text.delete(field.text.length - 1, field.text.length)
                    true
                }
                // Y returns to the keyboard from the matches.
                KeyEvent.KEYCODE_BUTTON_Y -> {
                    if (event.action == KeyEvent.ACTION_UP && !event.isCanceled) keyboard.show()
                    true
                }
                else -> false
            }
        }
        dialog.window?.apply {
            setBackgroundDrawable(if (glass) GlowBackdrop(OrbitThemes.current()) else ColorDrawable(OrbitPalette.window))
            setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT)
            setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN)
            setWindowAnimations(0)
            addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN)
        }
        dialog.show()
        // Over the whole screen, with the system's bars away, like the page it opens from.
        if (android.os.Build.VERSION.SDK_INT >= 30) dialog.window?.apply {
            setDecorFitsSystemWindows(false)
            insetsController?.let {
                it.hide(android.view.WindowInsets.Type.systemBars())
                it.systemBarsBehavior = android.view.WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
        }
        update()
        keyboard.show()
    }
}
