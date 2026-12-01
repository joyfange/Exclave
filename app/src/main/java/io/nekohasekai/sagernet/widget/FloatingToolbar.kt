/******************************************************************************
 *                                                                            *
 * This program is free software: you can redistribute it and/or modify       *
 * it under the terms of the GNU General Public License as published by       *
 * the Free Software Foundation, either version 3 of the License, or          *
 *  (at your option) any later version.                                       *
 *                                                                            *
 * This program is distributed in the hope that it will be useful,            *
 * but WITHOUT ANY WARRANTY; without even the implied warranty of             *
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the              *
 * GNU General Public License for more details.                               *
 *                                                                            *
 * You should have received a copy of the GNU General Public License          *
 * along with this program. If not, see <http://www.gnu.org/licenses/>.       *
 *                                                                            *
 ******************************************************************************/

package io.nekohasekai.sagernet.widget

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View
import android.widget.ImageButton
import android.widget.TextView
import androidx.appcompat.widget.ActionMenuView
import com.google.android.material.appbar.MaterialToolbar
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.ktx.getColorAttr
import io.nekohasekai.sagernet.utils.Theme

/**
 * Round 14: Re-NekoBox's FloatingTopBar on a plain Toolbar. Only drawing changes: behind the
 * navigation button a 56dp circle, behind the title (or an expanded action view such as the search
 * box) a pill, behind the action icons another pill, all in surfaceContainer with 8dp between them
 * and a rim light on their top and bottom edges (round 19, Re-NekoBox glassStroke). Layout, menus and
 * clicks are the normal Toolbar's.
 */
class FloatingToolbar @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = androidx.appcompat.R.attr.toolbarStyle,
) : MaterialToolbar(context, attrs, defStyleAttr) {

    private val density = resources.displayMetrics.density
    private val gap = resources.getDimension(R.dimen.floating_bar_gap)
    private val menuPadding = 4 * density
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = context.getColorAttr(R.attr.topBarPillColor)
    }
    private val night = Theme.usingNightMode()

    // round 19: Re-NekoBox glassStroke, a rim light on the top and bottom edges of each pill (night
    // 0x28 / 0x14 white, day white) instead of an even grey outline around every pill
    private val rimWidth = density
    private val topRim = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = rimWidth
        color = if (night) Color.argb(0x28, 0xFF, 0xFF, 0xFF) else Color.WHITE
    }
    private val bottomRim = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = rimWidth * 2f / 3f
        color = if (night) Color.argb(0x14, 0xFF, 0xFF, 0xFF) else Color.WHITE
    }
    private val rect = RectF()
    private val edge = RectF()
    private val clip = Path()

    init {
        setWillNotDraw(false)
    }

    override fun inflateMenu(resId: Int) {
        super.inflateMenu(resId)
        menu.showIcons() // round 16: icons on every overflow / sub menu row (Re-NekoBox)
    }

    private fun pill(canvas: Canvas, left: Float, right: Float) {
        val h = height.toFloat()
        if (right - left < 1f || h <= 0f) return
        rect.set(left, 0f, right, h)
        val r = h / 2f
        canvas.drawRoundRect(rect, r, r, fill)
        clip.rewind()
        clip.addRoundRect(rect, r, r, Path.Direction.CW)
        val save = canvas.save()
        canvas.clipPath(clip)
        rim(canvas, topRim, r, upper = true)
        rim(canvas, bottomRim, r, upper = false)
        canvas.restoreToCount(save)
    }

    /** one edge of Re-NekoBox's drawGlassStroke: the outline moved half a stroke inwards */
    private fun rim(canvas: Canvas, paint: Paint, r: Float, upper: Boolean) {
        val half = paint.strokeWidth / 2f
        val dy = if (upper) half else -half
        edge.set(rect.left - half, rect.top + dy, rect.right + half, rect.bottom + dy)
        val save = canvas.save()
        if (upper) {
            canvas.clipRect(rect.left - half, rect.top, rect.right + half, minOf(rect.top + r * 2f, rect.bottom))
        } else {
            canvas.clipRect(rect.left - half, maxOf(rect.bottom - r * 2f, rect.top), rect.right + half, rect.bottom)
        }
        canvas.drawRoundRect(edge, r, r, paint)
        canvas.restoreToCount(save)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        var leadEnd = -1f
        var menuStart = -1f
        var customContent = false
        val hasTitle = !title.isNullOrEmpty() || !subtitle.isNullOrEmpty()
        for (i in 0 until childCount) {
            val child = getChildAt(i)
            if (child.visibility != View.VISIBLE || child.width == 0) continue
            when {
                child is ActionMenuView -> {
                    if (child.childCount > 0) menuStart = child.left - menuPadding
                }
                // navigation / collapse button at the start: a circle (56dp button on a 56dp bar)
                child is ImageButton && child.left < w / 2 -> {
                    pill(canvas, child.left.toFloat(), child.right.toFloat())
                    leadEnd = maxOf(leadEnd, child.right.toFloat())
                }
                child is TextView -> Unit // title / subtitle: inside the title pill
                else -> customContent = true // expanded action view (search) or custom view
            }
        }
        if (menuStart >= 0f) {
            menuStart = minOf(menuStart, w - height)
            pill(canvas, menuStart, w)
        }
        if (customContent || hasTitle) {
            val start = if (leadEnd >= 0f) leadEnd + gap else 0f
            val limit = if (menuStart >= 0f) menuStart - gap else w
            // round 19: as in Re-NekoBox's FloatingTopBar (title Row weight 1f), the title pill fills
            // the space between the start button and the actions; the round 16 pill that wrapped
            // the title left a stray gap between it and the actions pill
            val end = limit
            // round 15: a title squeezed to nothing by a wide action view (an always-expanded search
            // box in the actions) left a thin stray bar between the buttons: draw no sliver
            if (end - start >= height) pill(canvas, start, end)
        }
    }
}
