package au.retrocove.frontend

import android.app.Activity
import android.graphics.Color
import android.graphics.Typeface
import android.text.TextUtils
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.AbsListView
import android.widget.BaseAdapter
import android.widget.Button
import android.widget.GridView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import au.retrocove.frontend.NeoAssetsStore.Pack

/**
 * Browses the packs' pictures before the user chooses to download one. [exit] and [download] can be set again, so the
 * same gallery can be shown in another place, as when it goes from being previewed to being opened.
 */
internal class NeoAssetsPackGallery(
    private val activity: Activity,
    val packs: List<Pack>,
    var exit: () -> Unit,
    var download: (String) -> Unit
) {
    private var selectedPack = 0
    private var details: View? = null

    val view = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
    private val grid = GridView(activity).apply {
        numColumns = if (OrbitPalette.glass) 2 else if (resources.configuration.screenWidthDp >= 720) 3 else 2
        horizontalSpacing = dp(10)
        verticalSpacing = dp(10)
        isFocusableInTouchMode = true
        defaultFocusHighlightEnabled = false
        selector = artworkOutline(activity)
        setDrawSelectorOnTop(true)
        adapter = object : BaseAdapter() {
            override fun getCount() = packs.size
            override fun getItem(position: Int) = packs[position]
            override fun getItemId(position: Int) = position.toLong()
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                val card = convertView as? PackCard ?: PackCard()
                val pack = getItem(position)
                card.name.text = pack.name
                card.author.text = pack.author
                preview(card.image, pack, pack.previews.firstOrNull(), cover = true)
                return card
            }
        }
        setOnItemClickListener { _, _, position, _ ->
            selectedPack = position
            showPack(packs[position])
        }
    }
    val initialFocus: View = if (packs.isEmpty()) view else grid

    init {
        if (packs.isEmpty()) {
            view.isFocusableInTouchMode = true
            view.addView(label("No artwork packs are available.", 16f))
        } else view.addView(grid, LinearLayout.LayoutParams(-1, -1))
    }

    private fun dp(value: Int) = (value * activity.resources.displayMetrics.density).toInt()
    private fun label(value: String, size: Float, color: Int = if (OrbitPalette.glass) GlowStyle.ink() else Color.WHITE) = TextView(activity).apply {
        text = value
        textSize = size
        setTextColor(color)
    }
    private fun button(title: String, click: () -> Unit) = Button(activity).apply {
        text = title
        isAllCaps = false
        isFocusableInTouchMode = true
        setTextColor(if (OrbitPalette.glass) GlowStyle.ink() else Color.WHITE)
        if (OrbitPalette.glass) { textSize = 13f; minWidth = 0; minimumWidth = 0; setPadding(dp(10), 0, dp(10), 0) }
        SelectionStyle.apply(this)
        setOnClickListener { click() }
    }

    private inner class PackCard : LinearLayout(activity) {
        val image = ImageView(activity).apply { scaleType = ImageView.ScaleType.FIT_CENTER }
        val name = label("", 17f).apply { typeface = Typeface.DEFAULT_BOLD; maxLines = 1; ellipsize = TextUtils.TruncateAt.END }
        val author = label("", 13f, OrbitPalette.muted).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }
        init {
            orientation = VERTICAL
            setPadding(dp(8), dp(8), dp(8), dp(8))
            SelectionStyle.apply(this)
            layoutParams = AbsListView.LayoutParams(-1, dp(if (OrbitPalette.glass) 140 else 168))
            addView(image, LayoutParams(-1, 0, 1f))
            addView(name)
            addView(author)
        }
    }

    private fun showPack(pack: Pack) {
        val panel = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(8), 0, dp(8), 0)
        }
        // Ember's panel is smaller and already carries a heading, so the pack is named on one line to leave room for its art.
        val compact = OrbitPalette.glass
        if (compact) panel.addView(label(listOf(pack.name, pack.author).filter { it.isNotBlank() }.joinToString("  ·  "), 15f).apply {
            maxLines = 1; ellipsize = TextUtils.TruncateAt.END
        })
        else panel.addView(label(pack.name, 22f).apply { typeface = Typeface.DEFAULT_BOLD; maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
        if (!compact && pack.author.isNotBlank()) panel.addView(label("By ${pack.author}", 14f, OrbitPalette.muted))
        if (!compact && pack.description.isNotBlank()) panel.addView(label(pack.description, 14f).apply {
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        })
        val image = ImageView(activity).apply { scaleType = ImageView.ScaleType.FIT_CENTER }
        panel.addView(image, LinearLayout.LayoutParams(-1, 0, 1f))
        val actions = LinearLayout(activity).apply { gravity = Gravity.CENTER_VERTICAL }
        val counter = label("", 14f).apply { gravity = Gravity.CENTER }
        var position = 0
        fun showPreview() {
            val path = pack.previews.getOrNull(position)
            val count = "${position + 1} / ${pack.previews.size}"
            counter.text = if (path == null) "No previews available" else count
            image.contentDescription = if (path == null) null else "${pack.name} artwork preview $count"
            if (path != null) preview(image, pack, path, cover = false) { loaded ->
                if (!loaded) counter.text = "Preview unavailable · $count"
            }
        }
        val previous = button("‹ Prev") {
            position = (position + pack.previews.size - 1) % pack.previews.size
            showPreview()
        }
        val next = button("Next ›") {
            position = (position + 1) % pack.previews.size
            showPreview()
        }
        val downloadButton = button("Download pack") { download(pack.folder) }
        if (pack.previews.size > 1) actions.addView(previous)
        actions.addView(counter, LinearLayout.LayoutParams(0, -2, 1f))
        if (pack.previews.size > 1) actions.addView(next)
        actions.addView(downloadButton)
        panel.addView(actions)
        details = panel
        // The others are read too, so going through them does not wait.
        pack.previews.drop(1).forEach { NeoAssetsStore.picture(activity, pack, it, cover = false) {} }
        grid.visibility = View.GONE
        view.addView(panel, LinearLayout.LayoutParams(-1, -1))
        showPreview()
        (if (pack.previews.size > 1) next else downloadButton).requestFocus()
    }

    fun back() {
        val panel = details
        if (panel == null) {
            exit()
        } else {
            closeDetails()
            grid.requestFocus()
            // Still selected, the grid stays where it was scrolled to.
            if (grid.selectedItemPosition != selectedPack) grid.setSelection(selectedPack)
        }
    }

    /** Goes back to the packs from the one open, if any. */
    fun closeDetails() {
        details?.let(view::removeView) ?: return
        details = null
        grid.visibility = View.VISIBLE
    }

    fun handle(event: KeyEvent): Boolean {
        // Up and Down stay in the page: beyond its edges are the settings tabs, which would close it.
        if (OrbitPalette.glass && (event.keyCode == KeyEvent.KEYCODE_DPAD_UP || event.keyCode == KeyEvent.KEYCODE_DPAD_DOWN)) {
            if (details != null) return true
            if (event.keyCode == KeyEvent.KEYCODE_DPAD_UP && grid.hasFocus() && grid.selectedItemPosition < grid.numColumns) return true
        }
        if (event.keyCode != KeyEvent.KEYCODE_BUTTON_A || !grid.hasFocus()) return false
        if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0 && !event.isCanceled) {
            val position = grid.selectedItemPosition.takeIf { it in packs.indices } ?: selectedPack
            grid.performItemClick(grid.selectedView, position, grid.getItemIdAtPosition(position))
        }
        return true
    }

    private fun preview(target: ImageView, pack: Pack, path: String?, cover: Boolean, finished: (Boolean) -> Unit = {}) {
        target.tag = path
        val ready = path?.let { NeoAssetsStore.ready(pack, it, cover) }
        // Until the full picture is read, its cover stands in for it.
        target.setImageBitmap(ready ?: path?.takeIf { !cover }?.let { NeoAssetsStore.ready(pack, it, cover = true) })
        if (path == null || ready != null) { finished(ready != null); return }
        NeoAssetsStore.picture(activity, pack, path, cover) { bitmap ->
            if (activity.isDestroyed || target.tag != path) return@picture
            if (bitmap != null) target.setImageBitmap(bitmap)
            finished(bitmap != null)
        }
    }
}
