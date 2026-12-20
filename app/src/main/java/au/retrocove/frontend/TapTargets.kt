package au.retrocove.frontend

import android.graphics.RectF
import android.view.View
import android.widget.ImageView
import android.widget.TextView

/**
 * Where pictures and titles are actually drawn, so a tap beside them doesn't count as a tap on them.
 * Rectangles are in the coordinates of the view's parent.
 */
internal object TapTargets {
    /** The picture inside [view], without the empty space around it; null while it has no picture. */
    fun picture(view: ImageView): RectF? {
        val drawable = view.drawable ?: return null
        if (view.visibility != View.VISIBLE || drawable.intrinsicWidth <= 0 || drawable.intrinsicHeight <= 0) return null
        val drawn = RectF(0f, 0f, drawable.intrinsicWidth.toFloat(), drawable.intrinsicHeight.toFloat())
        view.imageMatrix.mapRect(drawn)
        drawn.offset((view.left + view.paddingLeft).toFloat(), (view.top + view.paddingTop).toFloat())
        val bounds = RectF(view.left.toFloat(), view.top.toFloat(), view.right.toFloat(), view.bottom.toFloat())
        return drawn.takeIf { it.intersect(bounds) }
    }

    /** The words inside [view], without the empty space around them; null while it shows none. */
    fun words(view: TextView): RectF? {
        val layout = view.layout ?: return null
        if (view.visibility != View.VISIBLE || view.text.isNullOrBlank() || layout.lineCount == 0) return null
        val left = (0 until layout.lineCount).minOf(layout::getLineLeft)
        val right = (0 until layout.lineCount).maxOf(layout::getLineRight)
        val x = (view.left + view.totalPaddingLeft).toFloat()
        val y = (view.top + view.totalPaddingTop).toFloat()
        return RectF(x + left, y, x + right, y + layout.height)
    }

    /** True when the point is on [target] or within [slop] pixels of it. */
    fun hit(target: RectF?, x: Float, y: Float, slop: Float): Boolean = target != null &&
        x >= target.left - slop && x <= target.right + slop && y >= target.top - slop && y <= target.bottom + slop
}
